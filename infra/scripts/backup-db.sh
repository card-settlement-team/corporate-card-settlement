#!/usr/bin/env bash
# ==============================================================================
# 법인카드 정산 시스템 Oracle & PostgreSQL 백업 스크립트
#
# 기능:
#   - PostgreSQL(postgres-db): pg_dumpall 논리 백업 (.sql.gz + .sha256)
#   - Oracle(oracle-db): 데이터 볼륨 정합성 스냅샷 (oracle-db 안전 중지 -> tar.gz -> 재기동 + healthy 대기 + .sha256)
#   - 보관 기간(--retention-days) 초과 백업 파일 자동 정리
#   - 기존 Docker 볼륨을 절대 삭제하지 않음
#
# 사용 예시:
#   ./infra/scripts/backup-db.sh --backup-dir /var/backups/card-settlement
#   ./infra/scripts/backup-db.sh --postgres-only --dry-run
# ==============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

BACKUP_DIR="${BACKUP_DIR:-/var/tmp/card-settlement-backups}"
RETENTION_DAYS="${RETENTION_DAYS:-7}"
BACKUP_POSTGRES="true"
BACKUP_ORACLE="true"
DRY_RUN="false"
ORACLE_HEALTH_TIMEOUT="${ORACLE_HEALTH_TIMEOUT:-120}"
TIMESTAMP="$(date '+%Y%m%d_%H%M%S')"
COMPOSE_ARGS=()

log() { printf '[%s] [INFO] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*"; }
warn() { printf '[%s] [WARN] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*" >&2; }
error() { printf '[%s] [ERROR] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*" >&2; }

usage() {
  cat <<'EOF'
Usage: ./infra/scripts/backup-db.sh [OPTIONS]

Options:
  --backup-dir <dir>         백업 저장 디렉터리 (기본값: /var/tmp/card-settlement-backups)
  --retention-days <days>    백업 보관 일수 (기본값: 7, 0이면 삭제 안 함)
  --postgres-only            PostgreSQL만 백업
  --oracle-only              Oracle만 백업
  --dry-run                  실제 백업 없이 대상 및 계획만 출력
  --help                     도움말 출력
EOF
}

parse_args() {
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --backup-dir)
        [[ $# -ge 2 ]] || { error "--backup-dir 값이 필요합니다."; exit 1; }
        BACKUP_DIR="$2"; shift 2 ;;
      --retention-days)
        [[ $# -ge 2 ]] || { error "--retention-days 값이 필요합니다."; exit 1; }
        RETENTION_DAYS="$2"; shift 2 ;;
      --postgres-only)
        BACKUP_POSTGRES="true"; BACKUP_ORACLE="false"; shift ;;
      --oracle-only)
        BACKUP_POSTGRES="false"; BACKUP_ORACLE="true"; shift ;;
      --dry-run)
        DRY_RUN="true"; shift ;;
      --help|-h)
        usage; exit 0 ;;
      *)
        error "알 수 없는 옵션입니다: $1"; usage; exit 1 ;;
    esac
  done

  if ! [[ "${RETENTION_DAYS}" =~ ^[0-9]+$ ]]; then
    error "--retention-days는 0 이상의 정수여야 합니다: ${RETENTION_DAYS}"
    exit 1
  fi
}

build_compose_args() {
  COMPOSE_ARGS=(-f "${REPO_ROOT}/docker-compose.yml")
  if [[ -f "${REPO_ROOT}/docker-compose.prod.yml" && "${USE_PROD_COMPOSE:-true}" == "true" ]]; then
    COMPOSE_ARGS+=(-f "${REPO_ROOT}/docker-compose.prod.yml")
  fi
  if [[ -f "${REPO_ROOT}/docker-compose.override.yml" ]]; then
    COMPOSE_ARGS+=(-f "${REPO_ROOT}/docker-compose.override.yml")
  fi
}

write_sha256() {
  local file="$1"
  if command -v sha256sum >/dev/null 2>&1; then
    (cd "$(dirname "${file}")" && sha256sum "$(basename "${file}")" > "$(basename "${file}").sha256")
  else
    (cd "$(dirname "${file}")" && shasum -a 256 "$(basename "${file}")" > "$(basename "${file}").sha256")
  fi
}

get_oracle_volume_name() {
  local cid
  cid="$(docker compose "${COMPOSE_ARGS[@]}" ps -a -q oracle-db)"
  [[ -n "${cid}" ]] || { error "oracle-db 컨테이너를 찾을 수 없습니다."; return 1; }
  docker inspect --format '{{range .Mounts}}{{if eq .Destination "/opt/oracle/oradata"}}{{.Name}}{{end}}{{end}}' "${cid}"
}

wait_oracle_healthy() {
  local deadline=$((SECONDS + ORACLE_HEALTH_TIMEOUT))
  local cid status
  cid="$(docker compose "${COMPOSE_ARGS[@]}" ps -q oracle-db)"
  while (( SECONDS < deadline )); do
    status="$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "${cid}" 2>/dev/null || true)"
    if [[ "${status}" == "healthy" ]]; then
      return 0
    fi
    sleep 3
  done
  error "oracle-db 재기동 후 healthy 대기 시간 초과 (${ORACLE_HEALTH_TIMEOUT}초)"
  return 1
}

backup_postgres() {
  local out_file="${BACKUP_DIR}/postgres_${TIMESTAMP}.sql.gz"
  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] PostgreSQL 논리 백업 예정: ${out_file}"
    return 0
  fi

  log "PostgreSQL 논리 백업 시작: ${out_file}"
  docker compose "${COMPOSE_ARGS[@]}" exec -T postgres-db \
    sh -c 'pg_dumpall --clean --if-exists -U "$POSTGRES_USER"' \
    | gzip -c > "${out_file}"
  chmod 600 "${out_file}"
  write_sha256 "${out_file}"
  log "PostgreSQL 백업 완료: ${out_file} ($(du -h "${out_file}" | awk '{print $1}'))"
}

backup_oracle() {
  local out_file="${BACKUP_DIR}/oracle_data_${TIMESTAMP}.tar.gz"
  local vol_name
  vol_name="$(get_oracle_volume_name)"
  [[ -n "${vol_name}" ]] || { error "oracle_data 볼륨 이름을 확인할 수 없습니다."; return 1; }

  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] Oracle 볼륨(${vol_name}) 스냅샷 백업 예정: ${out_file}"
    return 0
  fi

  local oracle_was_running="false"
  if [[ -n "$(docker compose "${COMPOSE_ARGS[@]}" ps -q --status running oracle-db)" ]]; then
    oracle_was_running="true"
  fi

  log "Oracle 정합성 볼륨 백업 시작 (볼륨=${vol_name}, 컨테이너 일시 중지)"
  if [[ "${oracle_was_running}" == "true" ]]; then
    docker compose "${COMPOSE_ARGS[@]}" stop oracle-db >/dev/null
  fi

  local rc=0
  docker run --rm \
    -v "${vol_name}:/source:ro" \
    -v "${BACKUP_DIR}:/backup" \
    alpine:3.20 \
    tar czf "/backup/$(basename "${out_file}")" -C /source . || rc=$?

  if [[ "${oracle_was_running}" == "true" ]]; then
    log "Oracle 컨테이너 재기동 및 healthy 대기"
    docker compose "${COMPOSE_ARGS[@]}" start oracle-db >/dev/null
    wait_oracle_healthy || rc=1
  fi

  if [[ "${rc}" -ne 0 ]]; then
    error "Oracle 볼륨 백업 실패"
    rm -f "${out_file}"
    return 1
  fi

  chmod 600 "${out_file}"
  write_sha256 "${out_file}"
  log "Oracle 백업 완료: ${out_file} ($(du -h "${out_file}" | awk '{print $1}'))"
}

prune_old_backups() {
  if [[ "${RETENTION_DAYS}" -eq 0 || "${DRY_RUN}" == "true" ]]; then
    return 0
  fi
  find "${BACKUP_DIR}" -maxdepth 1 -type f \( -name 'postgres_*.sql.gz*' -o -name 'oracle_data_*.tar.gz*' \) \
    -mtime "+${RETENTION_DAYS}" -delete
}

main() {
  parse_args "$@"
  build_compose_args

  if [[ "${DRY_RUN}" != "true" ]]; then
    mkdir -p "${BACKUP_DIR}"
    chmod 700 "${BACKUP_DIR}"
  fi

  if [[ "${BACKUP_POSTGRES}" == "true" ]]; then
    backup_postgres
  fi
  if [[ "${BACKUP_ORACLE}" == "true" ]]; then
    backup_oracle
  fi

  prune_old_backups
  log "DB 백업 절차가 완료되었습니다."
}

main "$@"
