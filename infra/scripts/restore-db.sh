#!/usr/bin/env bash
# ==============================================================================
# 법인카드 정산 시스템 Oracle & PostgreSQL 복구 스크립트
#
# 안전 장치:
#   - --confirm 플래그 없이는 실제 DB 덮어쓰기 복구를 수행하지 않음
#   - .sha256 체크섬 파일 존재 시 복구 전 무결성 자동 검증
#   - 복구 시작 전 backend를 main에서 한 번만 중지하고 전체 복구 완료 후 재기동
#   - PostgreSQL 복구 시 mock-card, mock-bank, mock-erp 3개 모의 서버 모두 중지
#   - psql 출력을 로그 파일에 기록하고 예상 오류(현재 접속 계정 postgres 롤 관련) 외 ERROR 발견 시 실패 종료
#   - 복구 후 각 DB flyway_schema_history 존재 여부 및 manifest 행 수 대조 검증
#   - 기존 볼륨을 삭제하지 않고 안전하게 복원
#
# 사용 예시:
#   ./infra/scripts/restore-db.sh --confirm \
#     --postgres-backup /var/backups/card-settlement/postgres_20261209_160000.sql.gz \
#     --oracle-backup /var/backups/card-settlement/oracle_data_20261209_160000.tar.gz
# ==============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

POSTGRES_BACKUP=""
ORACLE_BACKUP=""
MANIFEST_FILE=""
CONFIRM="false"
DRY_RUN="false"
ORACLE_HEALTH_TIMEOUT="${ORACLE_HEALTH_TIMEOUT:-120}"
TIMESTAMP="$(date '+%Y%m%d_%H%M%S')"
COMPOSE_ARGS=()
BACKEND_WAS_RUNNING="false"

log() { printf '[%s] [INFO] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*"; }
warn() { printf '[%s] [WARN] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*" >&2; }
error() { printf '[%s] [ERROR] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*" >&2; }

usage() {
  cat <<'EOF'
Usage: ./infra/scripts/restore-db.sh --confirm [OPTIONS]

Options:
  --postgres-backup <file.sql.gz>   복구할 PostgreSQL 백업 파일
  --oracle-backup <file.tar.gz>     복구할 Oracle 볼륨 백업 파일
  --manifest <manifest_*.txt>       복구 후 행 수 대조용 매니페스트 (미지정 시 동일 타임스탬프 자동 탐색)
  --dry-run                         실제 복구 없이 대상·체크섬·매니페스트 점검만 수행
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
      --manifest)
        [[ $# -ge 2 ]] || { error "--manifest 경로가 필요합니다."; exit 1; }
        MANIFEST_FILE="$2"; shift 2 ;;
      --dry-run)
        DRY_RUN="true"; shift ;;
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

  if [[ "${DRY_RUN}" != "true" && "${CONFIRM}" != "true" ]]; then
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

resolve_manifest_file() {
  if [[ -n "${MANIFEST_FILE}" ]]; then
    [[ -f "${MANIFEST_FILE}" ]] || { error "지정한 매니페스트 파일을 찾을 수 없습니다: ${MANIFEST_FILE}"; exit 1; }
    verify_sha256 "${MANIFEST_FILE}"
    return 0
  fi

  local ref_file="${POSTGRES_BACKUP:-${ORACLE_BACKUP}}"
  local ref_dir ref_base ts candidate
  ref_dir="$(dirname "${ref_file}")"
  ref_base="$(basename "${ref_file}")"
  if [[ "${ref_base}" =~ ([0-9]{8}_[0-9]{6}) ]]; then
    ts="${BASH_REMATCH[1]}"
    candidate="${ref_dir}/manifest_${ts}.txt"
    if [[ -f "${candidate}" ]]; then
      MANIFEST_FILE="${candidate}"
      verify_sha256 "${MANIFEST_FILE}"
      log "동일 시점 매니페스트 자동 감지: ${MANIFEST_FILE}"
    fi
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

verify_postgres_restore() {
  local db
  for db in mock_card mock_bank mock_erp; do
    local has_flyway
    has_flyway="$(docker compose "${COMPOSE_ARGS[@]}" exec -T postgres-db sh -c \
      'psql -U "$POSTGRES_USER" -d "$1" -Atc "SELECT to_regclass('\''public.flyway_schema_history'\'') IS NOT NULL;"' -- "${db}" 2>/dev/null | tr -d '[:space:]')"
    if [[ "${has_flyway}" != "t" ]]; then
      error "PostgreSQL 복구 검증 실패: ${db} DB에 flyway_schema_history 테이블이 없습니다."
      return 1
    fi
  done
  log "PostgreSQL 3개 DB(mock_card, mock_bank, mock_erp) flyway_schema_history 존재 확인 완료"

  if [[ -z "${MANIFEST_FILE}" ]]; then
    warn "매니페스트 파일이 없어 PostgreSQL 테이블 행 수 대조를 생략합니다."
    return 0
  fi

  local mismatches=0
  local kind db_name table expected actual
  while IFS='|' read -r kind db_name table expected; do
    [[ "${kind}" == "PG" ]] || continue
    actual="$(docker compose "${COMPOSE_ARGS[@]}" exec -T postgres-db sh -c \
      'psql -U "$POSTGRES_USER" -d "$1" -Atc "SELECT COUNT(*) FROM public.\"$2\";"' -- "${db_name}" "${table}" </dev/null 2>/dev/null | tr -d '[:space:]')"
    if [[ "${actual}" != "${expected}" ]]; then
      error "PostgreSQL 행 수 불일치: ${db_name}.${table} (기대=${expected}, 실제=${actual:-error})"
      mismatches=$((mismatches + 1))
    fi
  done < "${MANIFEST_FILE}"

  if [[ "${mismatches}" -gt 0 ]]; then
    error "PostgreSQL 매니페스트 행 수 검증 실패 (불일치 ${mismatches}건)"
    return 1
  fi
  log "PostgreSQL 매니페스트 행 수 검증 통과"
}

verify_oracle_restore() {
  if [[ -z "${MANIFEST_FILE}" ]]; then
    warn "매니페스트 파일이 없어 Oracle 테이블 행 수 대조를 생략합니다."
    return 0
  fi

  local mismatches=0
  local kind owner table expected actual
  while IFS='|' read -r kind owner table expected; do
    [[ "${kind}" == "ORA" ]] || continue
    actual="$(docker compose "${COMPOSE_ARGS[@]}" exec -T oracle-db sqlplus -s / as sysdba <<SQL 2>/dev/null | tr -d '[:space:]'
SET HEADING OFF
SET FEEDBACK OFF
SET PAGESIZE 0
ALTER SESSION SET CONTAINER = FREEPDB1;
SELECT COUNT(*) FROM ${owner}."${table}";
EXIT;
SQL
)"
    if [[ "${actual}" != "${expected}" ]]; then
      error "Oracle 행 수 불일치: ${owner}.${table} (기대=${expected}, 실제=${actual:-error})"
      mismatches=$((mismatches + 1))
    fi
  done < "${MANIFEST_FILE}"

  if [[ "${mismatches}" -gt 0 ]]; then
    error "Oracle 매니페스트 행 수 검증 실패 (불일치 ${mismatches}건)"
    return 1
  fi
  log "Oracle 매니페스트 행 수 검증 통과"
}

restore_postgres() {
  verify_sha256 "${POSTGRES_BACKUP}"
  local backup_dir restore_log
  backup_dir="$(cd "$(dirname "${POSTGRES_BACKUP}")" && pwd)"
  restore_log="${backup_dir}/restore_${TIMESTAMP}.log"

  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] PostgreSQL 복구 예정: ${POSTGRES_BACKUP} (mock-card, mock-bank, mock-erp 중지 -> 복구 로그 ${restore_log} -> 오류/행수 검증)"
    return 0
  fi

  log "PostgreSQL 복구 시작: ${POSTGRES_BACKUP} (로그: ${restore_log})"

  # 모의 서버 3개 연결을 모두 정리해 DROP DATABASE 충돌 방지
  local stopped_mocks=()
  local svc
  for svc in mock-card mock-bank mock-erp; do
    if is_service_running "${svc}"; then
      docker compose "${COMPOSE_ARGS[@]}" stop "${svc}" >/dev/null
      stopped_mocks+=("${svc}")
    fi
  done

  docker compose "${COMPOSE_ARGS[@]}" exec -T postgres-db sh -c \
    'psql -U "$POSTGRES_USER" -d postgres -c "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname IN ('\''mock_card'\'','\''mock_bank'\'','\''mock_erp'\'') AND pid <> pg_backend_pid();"' >/dev/null

  gunzip -c "${POSTGRES_BACKUP}" | docker compose "${COMPOSE_ARGS[@]}" exec -T postgres-db \
    sh -c 'psql -v ON_ERROR_STOP=0 -U "$POSTGRES_USER" -d postgres' >"${restore_log}" 2>&1 || true
  chmod 600 "${restore_log}"

  # pg_dumpall --clean이 현재 접속 계정(postgres) 롤을 drop/create할 때 내는 예상 오류만 제외하고
  # 나머지 ERROR 줄이 하나라도 있으면 복구 실패로 종료
  local unexpected_errors
  unexpected_errors="$(grep -E '^ERROR:' "${restore_log}" \
    | grep -Ev '^ERROR:[[:space:]]+(current user cannot be dropped|role "postgres" already exists)$' || true)"

  if [[ -n "${unexpected_errors}" ]]; then
    error "PostgreSQL 복구 중 예상치 못한 오류가 발생했습니다 (로그: ${restore_log}):"
    printf '%s\n' "${unexpected_errors}" >&2
    if [[ ${#stopped_mocks[@]} -gt 0 ]]; then
      start_services_preserving_scope "${stopped_mocks[@]}" || true
    fi
    return 1
  fi

  if ! verify_postgres_restore; then
    if [[ ${#stopped_mocks[@]} -gt 0 ]]; then
      start_services_preserving_scope "${stopped_mocks[@]}" || true
    fi
    return 1
  fi

  if [[ ${#stopped_mocks[@]} -gt 0 ]]; then
    start_services_preserving_scope "${stopped_mocks[@]}" || return 1
  fi
  log "PostgreSQL 복구 및 검증 완료 (로그: ${restore_log})"
}

restore_oracle() {
  verify_sha256 "${ORACLE_BACKUP}"
  local abs_backup backup_dir backup_base vol_name
  backup_dir="$(cd "$(dirname "${ORACLE_BACKUP}")" && pwd)"
  backup_base="$(basename "${ORACLE_BACKUP}")"
  abs_backup="${backup_dir}/${backup_base}"
  vol_name="$(get_oracle_volume_name)"
  [[ -n "${vol_name}" ]] || { error "oracle_data 볼륨 이름을 확인할 수 없습니다."; return 1; }

  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] Oracle 볼륨 복구 예정: ${abs_backup} -> 볼륨 ${vol_name}"
    return 0
  fi

  log "Oracle 볼륨 복구 시작: ${abs_backup} -> 볼륨 ${vol_name}"

  docker compose "${COMPOSE_ARGS[@]}" stop oracle-db >/dev/null || true

  docker run --rm \
    -v "${vol_name}:/target" \
    -v "${backup_dir}:/backup:ro" \
    alpine:3.20 \
    sh -c 'rm -rf /target/* /target/.[!.]* /target/..?* && tar xzf "/backup/$1" -C /target' -- "${backup_base}"

  log "Oracle 컨테이너 재기동 및 healthy 대기"
  docker compose "${COMPOSE_ARGS[@]}" start oracle-db >/dev/null
  wait_oracle_healthy
  verify_oracle_restore
  log "Oracle 복구 및 검증 완료"
}

main() {
  parse_args "$@"
  build_compose_args
  resolve_manifest_file

  if [[ "${DRY_RUN}" == "true" ]]; then
    [[ -n "${POSTGRES_BACKUP}" ]] && restore_postgres
    [[ -n "${ORACLE_BACKUP}" ]] && restore_oracle
    log "[DRY-RUN] 복구 사전 점검이 완료되었습니다."
    exit 0
  fi

  # 복구 중 backend가 모의 서버 재조회 등 호출을 하지 않도록 main에서 한 번만 중지
  if is_service_running "backend"; then
    BACKEND_WAS_RUNNING="true"
    log "복구 시작 전 backend 서비스 일시 중지"
    docker compose "${COMPOSE_ARGS[@]}" stop backend >/dev/null
  fi

  local rc=0
  if [[ -n "${POSTGRES_BACKUP}" ]]; then
    restore_postgres || rc=1
  fi
  if [[ "${rc}" -eq 0 && -n "${ORACLE_BACKUP}" ]]; then
    restore_oracle || rc=1
  fi

  if [[ "${BACKEND_WAS_RUNNING}" == "true" ]]; then
    log "복구 종료 후 backend 서비스 재기동"
    start_services_preserving_scope backend || rc=1
  fi

  if [[ "${rc}" -ne 0 ]]; then
    error "DB 복구 절차가 실패했습니다."
    exit 1
  fi

  log "DB 복구 절차가 완료되었습니다."
}

main "$@"
