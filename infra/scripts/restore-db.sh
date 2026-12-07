#!/usr/bin/env bash
# ==============================================================================
# 법인카드 정산 시스템 Oracle & PostgreSQL 복구 스크립트
#
# 안전 장치:
#   - --confirm 플래그 없이는 실제 DB 덮어쓰기 복구를 수행하지 않음
#   - .sha256 체크섬 파일 존재 시 복구 전 무결성 자동 검증
#   - 기존 볼륨을 삭제하지 않고 안전하게 복원
#
# 사용 예시:
#   ./infra/scripts/restore-db.sh --confirm \
#     --postgres-backup /var/backups/card-settlement/postgres_20261207_160000.sql.gz \
#     --oracle-backup /var/backups/card-settlement/oracle_data_20261207_160000.tar.gz
# ==============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

POSTGRES_BACKUP=""
ORACLE_BACKUP=""
CONFIRM="false"
ORACLE_HEALTH_TIMEOUT="${ORACLE_HEALTH_TIMEOUT:-120}"
COMPOSE_ARGS=()

log() { printf '[%s] [INFO] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*"; }
warn() { printf '[%s] [WARN] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*" >&2; }
error() { printf '[%s] [ERROR] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*" >&2; }

usage() {
  cat <<'EOF'
Usage: ./infra/scripts/restore-db.sh --confirm [OPTIONS]

Options:
  --postgres-backup <file.sql.gz>   복구할 PostgreSQL 백업 파일
  --oracle-backup <file.tar.gz>     복구할 Oracle 볼륨 백업 파일
  --confirm                         실제 DB 복구 실행 승인 (필수 안전 플래그)
  --help                            도움말 출력
EOF
}

parse_args() {
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --postgres-backup)
        [[ $# -ge 2 ]] || { error "--postgres-backup 경로가 필요합니다."; exit 1; }
        POSTGRES_BACKUP="$2"; shift 2 ;;
      --oracle-backup)
        [[ $# -ge 2 ]] || { error "--oracle-backup 경로가 필요합니다."; exit 1; }
        ORACLE_BACKUP="$2"; shift 2 ;;
      --confirm)
        CONFIRM="true"; shift ;;
      --help|-h)
        usage; exit 0 ;;
      *)
        error "알 수 없는 옵션입니다: $1"; usage; exit 1 ;;
    esac
  done

  if [[ -z "${POSTGRES_BACKUP}" && -z "${ORACLE_BACKUP}" ]]; then
    error "--postgres-backup 또는 --oracle-backup 중 최소 하나를 지정하세요."
    usage
    exit 1
  fi

  if [[ "${CONFIRM}" != "true" ]]; then
    error "안전 장치: 실제 DB 데이터를 덮어쓰려면 --confirm 플래그를 명시해야 합니다."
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

verify_sha256() {
  local file="$1"
  [[ -f "${file}" ]] || { error "백업 파일을 찾을 수 없습니다: ${file}"; exit 1; }
  if [[ -f "${file}.sha256" ]]; then
    log "SHA256 무결성 검증: ${file}"
    if command -v sha256sum >/dev/null 2>&1; then
      (cd "$(dirname "${file}")" && sha256sum -c "$(basename "${file}").sha256" >/dev/null)
    else
      (cd "$(dirname "${file}")" && shasum -a 256 -c "$(basename "${file}").sha256" >/dev/null)
    fi
  else
    warn "체크섬 파일(${file}.sha256)이 없어 무결성 검증을 생략합니다."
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
  error "oracle-db 복구 후 healthy 대기 시간 초과 (${ORACLE_HEALTH_TIMEOUT}초)"
  return 1
}

restore_postgres() {
  verify_sha256 "${POSTGRES_BACKUP}"
  log "PostgreSQL 복구 시작: ${POSTGRES_BACKUP}"

  # 모의 서버 연결을 잠시 정리해 DROP DATABASE 충돌 방지
  local stopped_mocks=()
  for svc in mock-card mock-bank; do
    if [[ -n "$(docker compose "${COMPOSE_ARGS[@]}" ps -q --status running "${svc}" 2>/dev/null || true)" ]]; then
      docker compose "${COMPOSE_ARGS[@]}" stop "${svc}" >/dev/null
      stopped_mocks+=("${svc}")
    fi
  done

  docker compose "${COMPOSE_ARGS[@]}" exec -T postgres-db sh -c \
    'psql -U "$POSTGRES_USER" -d postgres -c "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname IN ('\''mock_card'\'','\''mock_bank'\'','\''mock_erp'\'') AND pid <> pg_backend_pid();"' >/dev/null

  gunzip -c "${POSTGRES_BACKUP}" | docker compose "${COMPOSE_ARGS[@]}" exec -T postgres-db \
    sh -c 'psql -v ON_ERROR_STOP=0 -U "$POSTGRES_USER" -d postgres' >/dev/null

  if [[ ${#stopped_mocks[@]} -gt 0 ]]; then
    docker compose "${COMPOSE_ARGS[@]}" start "${stopped_mocks[@]}" >/dev/null
  fi
  log "PostgreSQL 복구 완료"
}

restore_oracle() {
  verify_sha256 "${ORACLE_BACKUP}"
  local abs_backup backup_dir backup_base vol_name
  backup_dir="$(cd "$(dirname "${ORACLE_BACKUP}")" && pwd)"
  backup_base="$(basename "${ORACLE_BACKUP}")"
  abs_backup="${backup_dir}/${backup_base}"
  vol_name="$(get_oracle_volume_name)"
  [[ -n "${vol_name}" ]] || { error "oracle_data 볼륨 이름을 확인할 수 없습니다."; return 1; }

  log "Oracle 볼륨 복구 시작: ${abs_backup} -> 볼륨 ${vol_name}"

  local backend_was_running="false"
  if [[ -n "$(docker compose "${COMPOSE_ARGS[@]}" ps -q --status running backend 2>/dev/null || true)" ]]; then
    backend_was_running="true"
    docker compose "${COMPOSE_ARGS[@]}" stop backend >/dev/null
  fi

  docker compose "${COMPOSE_ARGS[@]}" stop oracle-db >/dev/null || true

  docker run --rm \
    -v "${vol_name}:/target" \
    -v "${backup_dir}:/backup:ro" \
    alpine:3.20 \
    sh -c 'rm -rf /target/* /target/.[!.]* /target/..?* && tar xzf "/backup/$1" -C /target' -- "${backup_base}"

  log "Oracle 컨테이너 재기동 및 healthy 대기"
  docker compose "${COMPOSE_ARGS[@]}" start oracle-db >/dev/null
  wait_oracle_healthy

  if [[ "${backend_was_running}" == "true" ]]; then
    docker compose "${COMPOSE_ARGS[@]}" start backend >/dev/null
  fi
  log "Oracle 복구 완료"
}

main() {
  parse_args "$@"
  build_compose_args

  if [[ -n "${POSTGRES_BACKUP}" ]]; then
    restore_postgres
  fi
  if [[ -n "${ORACLE_BACKUP}" ]]; then
    restore_oracle
  fi

  log "DB 복구 절차가 완료되었습니다."
}

main "$@"
