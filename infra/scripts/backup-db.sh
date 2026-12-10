#!/usr/bin/env bash
# ==============================================================================
# 법인카드 정산 시스템 Oracle & PostgreSQL 백업 스크립트
#
# 기능:
#   - 백업 시작 전 쓰기 서비스(backend, mock-card, mock-bank, mock-erp) 일시 중지 후
#     백업 완료 시 원래 실행 중이던 서비스만 복구 (--keep-backend-running으로 비활성화 가능)
#   - 백업 시점 각 DB 주요 테이블 행 수를 manifest_YYYYMMDD_HHMMSS.txt (+ .sha256)로 기록
#   - PostgreSQL(postgres-db): pg_dumpall 논리 백업 (.sql.gz + .sha256)
#   - Oracle(oracle-db): 데이터 볼륨 정합성 스냅샷 (oracle-db 안전 중지 -> tar.gz -> 재기동 + healthy 대기 + .sha256)
#   - 보관 기간(--retention-days) 초과 백업 파일 자동 정리
#   - 기존 Docker 볼륨을 절대 삭제하지 않음
#
# 사용 예시:
#   ./infra/scripts/backup-db.sh --backup-dir /var/backups/card-settlement
#   ./infra/scripts/backup-db.sh --postgres-only --dry-run
#   ./infra/scripts/backup-db.sh --keep-backend-running
# ==============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

BACKUP_DIR="${BACKUP_DIR:-/var/tmp/card-settlement-backups}"
RETENTION_DAYS="${RETENTION_DAYS:-7}"
BACKUP_POSTGRES="true"
BACKUP_ORACLE="true"
KEEP_BACKEND_RUNNING="false"
DRY_RUN="false"
ORACLE_HEALTH_TIMEOUT="${ORACLE_HEALTH_TIMEOUT:-120}"
TIMESTAMP="$(date '+%Y%m%d_%H%M%S')"
COMPOSE_ARGS=()
STOPPED_WRITERS=()
POSTGRES_OUT_FILE=""
ORACLE_OUT_FILE=""
MANIFEST_FILE=""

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
  --keep-backend-running     백업 중 backend 및 모의 서버 일시 중지 생략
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
      --keep-backend-running)
        KEEP_BACKEND_RUNNING="true"; shift ;;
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

is_service_running() {
  local svc="$1"
  [[ -n "$(docker compose "${COMPOSE_ARGS[@]}" ps -q --status running "${svc}" 2>/dev/null || true)" ]]
}

has_compose_service() {
  local svc="$1"
  grep -qx "${svc}" < <(docker compose "${COMPOSE_ARGS[@]}" config --services 2>/dev/null)
}

start_services_preserving_scope() {
  local mock_svcs=()
  local has_backend="false"
  local svc
  for svc in "$@"; do
    if [[ "${svc}" == "backend" ]]; then
      has_backend="true"
    else
      mock_svcs+=("${svc}")
    fi
  done

  if [[ ${#mock_svcs[@]} -gt 0 ]]; then
    if ! docker compose "${COMPOSE_ARGS[@]}" up -d --no-build --no-deps "${mock_svcs[@]}" >/dev/null; then
      error "서비스 재기동 실패: ${mock_svcs[*]}"
      return 1
    fi
  fi

  if [[ "${has_backend}" == "true" ]]; then
    if has_compose_service "db-migrate"; then
      log "backend 재기동 전 db-migrate 실행 및 성공 확인"
      if ! docker compose "${COMPOSE_ARGS[@]}" up --no-build --no-deps --exit-code-from db-migrate db-migrate >/dev/null; then
        error "db-migrate 실행에 실패하여 backend를 재기동할 수 없습니다."
        return 1
      fi
    fi
    if ! docker compose "${COMPOSE_ARGS[@]}" up -d --no-build --no-deps backend >/dev/null; then
      error "backend 서비스 재기동 실패"
      return 1
    fi
  fi
}

stop_writers_for_backup() {
  if [[ "${KEEP_BACKEND_RUNNING}" == "true" ]]; then
    log "--keep-backend-running 옵션으로 쓰기 서비스 중지를 생략합니다."
    return 0
  fi

  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] 백업 시점 일관성 확보를 위해 실행 중인 backend, mock-card, mock-bank, mock-erp 일시 중지 후 백업 완료 시 재기동 예정"
    return 0
  fi

  local svc
  for svc in backend mock-card mock-bank mock-erp; do
    if is_service_running "${svc}"; then
      log "백업 정합성 확보를 위해 서비스 일시 중지: ${svc}"
      docker compose "${COMPOSE_ARGS[@]}" stop "${svc}" >/dev/null
      STOPPED_WRITERS+=("${svc}")
    fi
  done
}

restart_stopped_writers() {
  if [[ ${#STOPPED_WRITERS[@]} -eq 0 ]]; then
    return 0
  fi
  local targets=("${STOPPED_WRITERS[@]}")
  STOPPED_WRITERS=()
  log "백업 전 중지했던 서비스 재기동: ${targets[*]}"
  start_services_preserving_scope "${targets[@]}"
}

cleanup_on_exit() {
  if [[ ${#STOPPED_WRITERS[@]} -gt 0 ]]; then
    restart_stopped_writers || warn "비정상 종료 복구 중 일부 서비스 재기동 실패"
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

collect_postgres_manifest_rows() {
  local db table cnt
  for db in mock_card mock_bank mock_erp; do
    local tables
    tables="$(docker compose "${COMPOSE_ARGS[@]}" exec -T postgres-db sh -c \
      'psql -U "$POSTGRES_USER" -d "$1" -Atc "SELECT tablename FROM pg_tables WHERE schemaname = '\''public'\'' ORDER BY tablename;"' -- "${db}" </dev/null 2>/dev/null || true)"
    if [[ -z "${tables}" ]]; then
      continue
    fi
    while IFS= read -r table; do
      [[ -n "${table}" ]] || continue
      cnt="$(docker compose "${COMPOSE_ARGS[@]}" exec -T postgres-db sh -c \
        'psql -U "$POSTGRES_USER" -d "$1" -Atc "SELECT COUNT(*) FROM public.\"$2\";"' -- "${db}" "${table}" </dev/null | tr -d '[:space:]')"
      printf 'PG|%s|%s|%s\n' "${db}" "${table}" "${cnt}"
    done <<< "${tables}"
  done
}

collect_oracle_manifest_rows() {
  if ! is_service_running "oracle-db"; then
    return 0
  fi
  docker compose "${COMPOSE_ARGS[@]}" exec -T oracle-db sqlplus -s / as sysdba <<'SQL' 2>/dev/null | grep '^ORA|' || true
SET HEADING OFF
SET FEEDBACK OFF
SET PAGESIZE 0
SET LINESIZE 200
SET TRIMSPOOL ON
ALTER SESSION SET CONTAINER = FREEPDB1;
SET SERVEROUTPUT ON SIZE UNLIMITED
DECLARE
  v_cnt NUMBER;
BEGIN
  FOR t IN (SELECT table_name FROM dba_tables WHERE owner = 'CCS_OWNER' ORDER BY table_name) LOOP
    EXECUTE IMMEDIATE 'SELECT COUNT(*) FROM CCS_OWNER."' || t.table_name || '"' INTO v_cnt;
    DBMS_OUTPUT.PUT_LINE('ORA|CCS_OWNER|' || t.table_name || '|' || v_cnt);
  END LOOP;
END;
/
EXIT;
SQL
}

write_manifest() {
  MANIFEST_FILE="${BACKUP_DIR}/manifest_${TIMESTAMP}.txt"
  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] 백업 매니페스트 생성 예정: ${MANIFEST_FILE}"
    return 0
  fi

  log "백업 시점 테이블 행 수 매니페스트 생성: ${MANIFEST_FILE}"
  {
    printf 'TIMESTAMP=%s\n' "${TIMESTAMP}"
    [[ -n "${POSTGRES_OUT_FILE}" ]] && printf 'POSTGRES_BACKUP=%s\n' "$(basename "${POSTGRES_OUT_FILE}")"
    [[ -n "${ORACLE_OUT_FILE}" ]] && printf 'ORACLE_BACKUP=%s\n' "$(basename "${ORACLE_OUT_FILE}")"
    if [[ "${BACKUP_POSTGRES}" == "true" ]]; then
      collect_postgres_manifest_rows
    fi
    if [[ "${BACKUP_ORACLE}" == "true" ]]; then
      collect_oracle_manifest_rows
    fi
  } > "${MANIFEST_FILE}"
  chmod 600 "${MANIFEST_FILE}"
  write_sha256 "${MANIFEST_FILE}"
  log "매니페스트 생성 완료: ${MANIFEST_FILE}"
}

backup_postgres() {
  local out_file="${BACKUP_DIR}/postgres_${TIMESTAMP}.sql.gz"
  POSTGRES_OUT_FILE="${out_file}"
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
  ORACLE_OUT_FILE="${out_file}"
  local vol_name
  vol_name="$(get_oracle_volume_name)"
  [[ -n "${vol_name}" ]] || { error "oracle_data 볼륨 이름을 확인할 수 없습니다."; return 1; }

  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] Oracle 볼륨(${vol_name}) 스냅샷 백업 예정: ${out_file}"
    return 0
  fi

  local oracle_was_running="false"
  if is_service_running "oracle-db"; then
    oracle_was_running="true"
  fi

  log "Oracle 정합성 볼륨 백업 시작 (볼륨=${vol_name}, 컨테이너 일시 중지)"
  if [[ "${oracle_was_running}" == "true" ]]; then
    docker compose "${COMPOSE_ARGS[@]}" stop oracle-db >/dev/null
  fi

  local rc=0
  local host_uid host_gid
  host_uid="$(id -u)"
  host_gid="$(id -g)"
  docker run --rm \
    -v "${vol_name}:/source:ro" \
    -v "${BACKUP_DIR}:/backup" \
    alpine:3.20 \
    sh -c 'tar czf "/backup/$1" -C /source . && chown "$2:$3" "/backup/$1" && chmod 600 "/backup/$1"' \
    -- "$(basename "${out_file}")" "${host_uid}" "${host_gid}" || rc=$?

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
  find "${BACKUP_DIR}" -maxdepth 1 -type f \( -name 'postgres_*.sql.gz*' -o -name 'oracle_data_*.tar.gz*' -o -name 'manifest_*.txt*' \) \
    -mtime "+${RETENTION_DAYS}" -delete
}

main() {
  parse_args "$@"
  build_compose_args

  if [[ "${DRY_RUN}" != "true" ]]; then
    mkdir -p "${BACKUP_DIR}"
    chmod 700 "${BACKUP_DIR}"
    trap cleanup_on_exit EXIT
  fi

  stop_writers_for_backup

  # Oracle이 살아 있는 시점(쓰기 서비스 중지 완료 후)에 두 DB의 행 수 매니페스트 기록
  if [[ "${BACKUP_POSTGRES}" == "true" ]]; then
    POSTGRES_OUT_FILE="${BACKUP_DIR}/postgres_${TIMESTAMP}.sql.gz"
  fi
  if [[ "${BACKUP_ORACLE}" == "true" ]]; then
    ORACLE_OUT_FILE="${BACKUP_DIR}/oracle_data_${TIMESTAMP}.tar.gz"
  fi
  write_manifest

  if [[ "${BACKUP_POSTGRES}" == "true" ]]; then
    backup_postgres
  fi
  if [[ "${BACKUP_ORACLE}" == "true" ]]; then
    backup_oracle
  fi

  restart_stopped_writers
  prune_old_backups
  log "DB 백업 절차가 완료되었습니다."
}

main "$@"
