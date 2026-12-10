#!/usr/bin/env bash
# ==============================================================================
# 법인카드 정산 시스템 운영 배포 자동화 스크립트
#
# 기능:
#   1. 사전 점검 (필수 도구, .env 존재 및 기본 비밀번호 잔존 여부, Git 상태)
#   2. 롤백 대비 현재 커밋 및 애플리케이션 Docker 이미지 스냅샷(:rollback) 저장
#   3. 지정된 Git ref(브랜치/태그/SHA) 최신 코드 반영
#   4. Docker 이미지 빌드 및 docker compose config 검증
#   5. DB 볼륨을 유지한 채 서비스 업데이트 (절대 down -v 미사용)
#   6. DB/애플리케이션/Nginx 헬스체크 검증
#   7. 실패 시 직전 정상 커밋 및 :rollback 이미지로 자동 롤백
#
# 사용 예시:
#   ./infra/scripts/deploy.sh --ref develop --dry-run
#   ./infra/scripts/deploy.sh --ref develop --health-timeout 180
#   ./infra/scripts/deploy.sh --rollback-only
# ==============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

TARGET_REF="${TARGET_REF:-develop}"
HEALTH_TIMEOUT="${HEALTH_TIMEOUT:-180}"
HEALTH_INTERVAL="${HEALTH_INTERVAL:-5}"
DRY_RUN="${DRY_RUN:-false}"
SKIP_GIT="${SKIP_GIT:-false}"
ROLLBACK_ONLY="${ROLLBACK_ONLY:-false}"
ALLOW_PLACEHOLDER_ENV="${ALLOW_PLACEHOLDER_ENV:-false}"
DEPLOY_STATE_DIR="${DEPLOY_STATE_DIR:-/var/tmp/card-settlement-deploy}"
DEPLOY_BACKUP_DIR="${DEPLOY_BACKUP_DIR:-/var/backups/card-settlement}"
IMAGE_PREFIX="${IMAGE_PREFIX:-card-settlement}"

# 롤백 대상 애플리케이션 이미지 목록 (DB 이미지는 공식 고정 태그 사용)
APP_IMAGES=(
  "${IMAGE_PREFIX}/mock-card"
  "${IMAGE_PREFIX}/mock-bank"
  "${IMAGE_PREFIX}/mock-erp"
  "${IMAGE_PREFIX}/backend"
  "${IMAGE_PREFIX}/frontend"
  "${IMAGE_PREFIX}/nginx"
)

# DB 및 애플리케이션 서비스 목록
DB_SERVICES=("oracle-db" "postgres-db")
APP_SERVICES=("mock-card" "mock-bank" "mock-erp" "backend" "frontend" "nginx")

PREVIOUS_COMMIT=""
SNAPSHOT_CREATED="false"
SNAPSHOT_IMAGE_COUNT=0
COMPOSE_ARGS=()

log() {
  printf '[%s] [INFO] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*"
}

warn() {
  printf '[%s] [WARN] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*" >&2
}

error() {
  printf '[%s] [ERROR] %s\n' "$(date '+%Y-%m-%d %H:%M:%S%z')" "$*" >&2
}

usage() {
  cat <<'EOF'
Usage: ./infra/scripts/deploy.sh [OPTIONS]

Options:
  --ref <branch|tag|sha>     배포할 Git ref (기본값: develop)
  --health-timeout <sec>     헬스체크 최대 대기 시간(초) (기본값: 180)
  --skip-git                 git fetch/checkout 생략 (현재 워킹트리 기준 빌드/배포)
  --dry-run                  실제 변경 없이 실행 계획 및 사전 점검만 수행
  --rollback-only            직전 정상 스냅샷으로 수동 롤백 수행
  --help                     도움말 출력
EOF
}

parse_args() {
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --ref)
        [[ $# -ge 2 ]] || { error "--ref 값이 필요합니다."; exit 1; }
        TARGET_REF="$2"
        shift 2
        ;;
      --health-timeout)
        [[ $# -ge 2 ]] || { error "--health-timeout 값이 필요합니다."; exit 1; }
        HEALTH_TIMEOUT="$2"
        shift 2
        ;;
      --skip-git)
        SKIP_GIT="true"
        shift
        ;;
      --dry-run)
        DRY_RUN="true"
        shift
        ;;
      --rollback-only)
        ROLLBACK_ONLY="true"
        shift
        ;;
      --help|-h)
        usage
        exit 0
        ;;
      *)
        error "알 수 없는 옵션입니다: $1"
        usage
        exit 1
        ;;
    esac
  done

  if ! [[ "${HEALTH_TIMEOUT}" =~ ^[0-9]+$ ]] || [[ "${HEALTH_TIMEOUT}" -lt 10 ]]; then
    error "--health-timeout은 10 이상의 정수여야 합니다: ${HEALTH_TIMEOUT}"
    exit 1
  fi

  if ! [[ "${TARGET_REF}" =~ ^[A-Za-z0-9._/@-]+$ ]] || [[ "${TARGET_REF}" == -* ]] || [[ "${TARGET_REF}" == *".."* ]]; then
    error "허용되지 않은 형식의 Git ref입니다: ${TARGET_REF}"
    exit 1
  fi
}

build_compose_args() {
  COMPOSE_ARGS=(-f "${REPO_ROOT}/docker-compose.yml" -f "${REPO_ROOT}/docker-compose.prod.yml")
  if [[ -f "${REPO_ROOT}/docker-compose.override.yml" ]]; then
    COMPOSE_ARGS+=(-f "${REPO_ROOT}/docker-compose.override.yml")
  fi
}

require_cmd() {
  if ! command -v "$1" >/dev/null 2>&1; then
    error "필수 명령어가 설치되어 있지 않습니다: $1"
    exit 1
  fi
}

preflight_checks() {
  log "사전 점검 시작 (REPO_ROOT=${REPO_ROOT}, TARGET_REF=${TARGET_REF}, DRY_RUN=${DRY_RUN})"

  require_cmd git
  require_cmd docker

  if ! docker compose version >/dev/null 2>&1; then
    error "Docker Compose v2 플러그인(docker compose)이 필요합니다."
    exit 1
  fi

  if [[ ! -f "${REPO_ROOT}/docker-compose.yml" || ! -f "${REPO_ROOT}/docker-compose.prod.yml" ]]; then
    error "docker-compose.yml 또는 docker-compose.prod.yml을 찾을 수 없습니다."
    exit 1
  fi

  if [[ ! -f "${REPO_ROOT}/.env" ]]; then
    if [[ "${DRY_RUN}" == "true" ]]; then
      warn ".env 파일이 없습니다 (dry-run 모드이므로 계속 진행합니다)."
    else
      error "운영 환경변수 파일(.env)이 존재하지 않습니다. .env.example을 복사해 설정하세요."
      exit 1
    fi
  elif [[ "${ALLOW_PLACEHOLDER_ENV}" != "true" ]] && grep -qE 'change_me_' "${REPO_ROOT}/.env"; then
    if [[ "${DRY_RUN}" == "true" ]]; then
      warn ".env 파일에 change_me_* 플레이스홀더 값이 남아 있습니다 (실배포 전 교체 필수)."
    else
      error ".env 파일에 change_me_* 플레이스홀더 값이 남아 있습니다. 운영 비밀번호로 교체 후 재시도하세요."
      exit 1
    fi
  fi

  if [[ "${SKIP_GIT}" != "true" ]] && [[ -n "$(git -C "${REPO_ROOT}" status --porcelain --untracked-files=no)" ]]; then
    error "추적 중인 파일에 커밋되지 않은 변경 사항이 있습니다. 배포 전 워킹트리를 정리하세요."
    exit 1
  fi

  mkdir -p "${DEPLOY_STATE_DIR}"
  log "사전 점검 통과"
}

snapshot_current_state() {
  PREVIOUS_COMMIT="$(git -C "${REPO_ROOT}" rev-parse HEAD)"
  log "현재 커밋 기록: ${PREVIOUS_COMMIT}"

  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] 롤백용 상태 파일(${DEPLOY_STATE_DIR}/previous_commit) 및 :rollback 이미지 태그 생성 예정"
    return 0
  fi

  printf '%s\n' "${PREVIOUS_COMMIT}" > "${DEPLOY_STATE_DIR}/previous_commit"

  SNAPSHOT_IMAGE_COUNT=0
  for img in "${APP_IMAGES[@]}"; do
    if docker image inspect "${img}:local" >/dev/null 2>&1; then
      docker tag "${img}:local" "${img}:rollback"
      log "이미지 스냅샷 저장: ${img}:local -> ${img}:rollback"
      SNAPSHOT_IMAGE_COUNT=$((SNAPSHOT_IMAGE_COUNT + 1))
    else
      warn "기존 이미지가 없어 스냅샷 생략: ${img}:local"
    fi
  done

  SNAPSHOT_CREATED="true"
  log "이미지 스냅샷 완료 (${SNAPSHOT_IMAGE_COUNT}/${#APP_IMAGES[@]}개)"
}

checkout_target_ref() {
  if [[ "${SKIP_GIT}" == "true" ]]; then
    log "--skip-git 옵션으로 Git 업데이트를 생략합니다."
    return 0
  fi

  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] git -C ${REPO_ROOT} fetch --prune origin"
    log "[DRY-RUN] git -C ${REPO_ROOT} checkout target ref: ${TARGET_REF}"
    return 0
  fi

  log "원격 저장소 최신화: git fetch --prune origin"
  git -C "${REPO_ROOT}" fetch --prune origin || return 1

  if git -C "${REPO_ROOT}" rev-parse --verify --quiet "refs/remotes/origin/${TARGET_REF}" >/dev/null; then
    log "원격 브랜치 origin/${TARGET_REF} 체크아웃"
    git -C "${REPO_ROOT}" checkout -B "${TARGET_REF}" "origin/${TARGET_REF}" || return 1
  elif git -C "${REPO_ROOT}" rev-parse --verify --quiet "${TARGET_REF}^{commit}" >/dev/null; then
    log "커밋/태그 ${TARGET_REF} 체크아웃"
    git -C "${REPO_ROOT}" checkout --detach "${TARGET_REF}" || return 1
  else
    error "대상 Git ref를 찾을 수 없습니다: ${TARGET_REF}"
    return 1
  fi

  log "배포 대상 커밋 확정: $(git -C "${REPO_ROOT}" rev-parse --short HEAD) ($(git -C "${REPO_ROOT}" log -1 --pretty=%s))"
}

validate_compose_config() {
  if [[ "${DRY_RUN}" == "true" ]]; then
    if [[ -f "${REPO_ROOT}/.env" ]]; then
      log "[DRY-RUN] docker compose config 유효성 검증 실행"
      docker compose "${COMPOSE_ARGS[@]}" config --quiet
      log "[DRY-RUN] docker compose config 검증 성공"
    else
      log "[DRY-RUN] .env 미존재로 docker compose config 검증 생략"
    fi
    return 0
  fi

  log "Docker Compose 설정 검증"
  docker compose "${COMPOSE_ARGS[@]}" config --quiet || return 1
}

build_images() {
  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] docker compose ${COMPOSE_ARGS[*]} build ${APP_SERVICES[*]}"
    return 0
  fi

  log "애플리케이션 Docker 이미지 빌드 시작: ${APP_SERVICES[*]}"
  docker compose "${COMPOSE_ARGS[@]}" build "${APP_SERVICES[@]}" || return 1
  log "애플리케이션 Docker 이미지 빌드 완료"
}

pre_deploy_backup() {
  local oracle_cid
  oracle_cid="$(docker compose "${COMPOSE_ARGS[@]}" ps -a -q oracle-db 2>/dev/null || true)"
  if [[ -z "${oracle_cid}" ]]; then
    log "첫 배포 감지(oracle-db 컨테이너 없음): 배포 전 DB 백업을 생략합니다."
    return 0
  fi

  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] 배포 전 DB 백업 예정: ${SCRIPT_DIR}/backup-db.sh --backup-dir ${DEPLOY_BACKUP_DIR} (결과 경로를 ${DEPLOY_STATE_DIR}/last_backup에 기록)"
    return 0
  fi

  log "배포 전 DB 백업 시작 (저장 위치: ${DEPLOY_BACKUP_DIR})"
  if ! "${SCRIPT_DIR}/backup-db.sh" --backup-dir "${DEPLOY_BACKUP_DIR}"; then
    error "배포 전 DB 백업에 실패하여 배포를 중단합니다 (서비스는 아직 변경되지 않았습니다)."
    return 1
  fi

  local latest_pg latest_ora latest_manifest
  latest_pg="$(find "${DEPLOY_BACKUP_DIR}" -maxdepth 1 -type f -name 'postgres_*.sql.gz' | sort | tail -n 1 || true)"
  latest_ora="$(find "${DEPLOY_BACKUP_DIR}" -maxdepth 1 -type f -name 'oracle_data_*.tar.gz' | sort | tail -n 1 || true)"
  latest_manifest="$(find "${DEPLOY_BACKUP_DIR}" -maxdepth 1 -type f -name 'manifest_*.txt' | sort | tail -n 1 || true)"

  {
    printf 'BACKUP_DIR=%s\n' "${DEPLOY_BACKUP_DIR}"
    [[ -n "${latest_pg}" ]] && printf 'POSTGRES_BACKUP=%s\n' "${latest_pg}"
    [[ -n "${latest_ora}" ]] && printf 'ORACLE_BACKUP=%s\n' "${latest_ora}"
    [[ -n "${latest_manifest}" ]] && printf 'MANIFEST=%s\n' "${latest_manifest}"
  } > "${DEPLOY_STATE_DIR}/last_backup"
  chmod 600 "${DEPLOY_STATE_DIR}/last_backup"
  log "배포 전 백업 경로 기록 완료: ${DEPLOY_STATE_DIR}/last_backup"
}

update_services() {
  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] DB 서비스 기동 확인: docker compose ... up -d --no-recreate ${DB_SERVICES[*]}"
    log "[DRY-RUN] 앱 서비스 업데이트: docker compose ... up -d --no-build --remove-orphans ${APP_SERVICES[*]}"
    return 0
  fi

  # DB 컨테이너는 기존 데이터 볼륨을 유지하며 미기동 시에만 기동
  log "DB 서비스 상태 확인 및 기동 (데이터 볼륨 유지)"
  docker compose "${COMPOSE_ARGS[@]}" up -d --no-recreate "${DB_SERVICES[@]}" || return 1

  log "애플리케이션 및 Nginx 서비스 업데이트"
  docker compose "${COMPOSE_ARGS[@]}" up -d --no-build --remove-orphans "${APP_SERVICES[@]}" || return 1
}

check_container_healthy() {
  local service="$1"
  local cid status
  cid="$(docker compose "${COMPOSE_ARGS[@]}" ps -q "${service}")"
  [[ -n "${cid}" ]] || return 1

  status="$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "${cid}" 2>/dev/null || true)"
  [[ "${status}" == "healthy" || "${status}" == "running" ]]
}

check_actuator_up_via_nginx() {
  local url="$1"
  docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c \
    'wget -qO- -T 3 "$1" 2>/dev/null | grep -q "\"UP\""' -- "${url}" >/dev/null 2>&1
}

check_backend_ready_via_nginx() {
  # backend는 현재 Actuator 미포함이므로 실존 엔드포인트(/api/transfers)에서
  # 404 및 5xx를 제외한 정상 제어 응답(200/400/401)으로만 기동 완료를 검증합니다.
  # (추후 backend에 내부 전용 /actuator/health 추가 시 "UP" 검증으로 전환 권장)
  docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c \
    'wget -qS -T 3 --spider "http://backend:8080/api/transfers" 2>&1 | grep -qE "HTTP/1\.[01] (200|400|401)"' >/dev/null 2>&1
}

check_frontend_ready_via_nginx() {
  # frontend 정적 컨테이너 헬스체크 및 SPA 라우팅(/login -> index.html 200) 검증
  docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c \
    'wget -qO- -T 3 "http://frontend:80/healthz" 2>/dev/null | grep -q "OK" && wget -qS -T 3 --spider "http://frontend:80/login" 2>&1 | grep -qE "HTTP/1\.[01] 200"' >/dev/null 2>&1
}

check_nginx_gateway() {
  # nginx:1.27-alpine의 BusyBox wget은 HTTPS 미지원이므로 내장 openssl s_client로 TLS + /healthz 200 검증
  docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c '
    nginx -t >/dev/null 2>&1 &&
    resp="$(printf "GET /healthz HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n" | openssl s_client -quiet -connect 127.0.0.1:443 2>/dev/null || true)" &&
    printf "%s" "${resp}" | grep -q "HTTP/1.1 200" &&
    printf "%s" "${resp}" | grep -q "OK"
  ' >/dev/null 2>&1
}

verify_healthchecks() {
  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] 헬스체크 검증 대상 (timeout=${HEALTH_TIMEOUT}s): oracle-db, postgres-db, mock-card, mock-bank, mock-erp, backend, frontend, nginx(/healthz)"
    return 0
  fi

  log "전체 서비스 헬스체크 검증 시작 (최대 ${HEALTH_TIMEOUT}초 대기)"
  local deadline=$((SECONDS + HEALTH_TIMEOUT))
  local failed_services=()

  while (( SECONDS < deadline )); do
    failed_services=()

    for svc in "${DB_SERVICES[@]}"; do
      if ! check_container_healthy "${svc}"; then
        failed_services+=("${svc}")
      fi
    done

    if ! check_container_healthy "nginx" || ! check_nginx_gateway; then
      failed_services+=("nginx")
    fi

    if ! check_container_healthy "mock-card" || ! check_actuator_up_via_nginx "http://mock-card:8081/actuator/health"; then
      failed_services+=("mock-card")
    fi

    if ! check_container_healthy "mock-bank" || ! check_actuator_up_via_nginx "http://mock-bank:8082/actuator/health"; then
      failed_services+=("mock-bank")
    fi

    if ! check_container_healthy "mock-erp" || ! check_actuator_up_via_nginx "http://mock-erp:8083/actuator/health"; then
      failed_services+=("mock-erp")
    fi

    if ! check_container_healthy "backend" || ! check_backend_ready_via_nginx; then
      failed_services+=("backend")
    fi

    if ! check_container_healthy "frontend" || ! check_frontend_ready_via_nginx; then
      failed_services+=("frontend")
    fi

    if [[ ${#failed_services[@]} -eq 0 ]]; then
      log "전체 서비스 헬스체크 통과 (oracle-db, postgres-db, mock-card, mock-bank, mock-erp, backend, frontend, nginx)"
      return 0
    fi

    sleep "${HEALTH_INTERVAL}"
  done

  error "헬스체크 시간 초과 (${HEALTH_TIMEOUT}초). 미통과 서비스: ${failed_services[*]}"
  docker compose "${COMPOSE_ARGS[@]}" ps >&2 || true
  return 1
}

rollback() {
  local target_commit="${PREVIOUS_COMMIT}"
  if [[ -z "${target_commit}" && -f "${DEPLOY_STATE_DIR}/last_good_commit" ]]; then
    target_commit="$(cat "${DEPLOY_STATE_DIR}/last_good_commit")"
  elif [[ -z "${target_commit}" && -f "${DEPLOY_STATE_DIR}/previous_commit" ]]; then
    target_commit="$(cat "${DEPLOY_STATE_DIR}/previous_commit")"
  fi

  warn "롤백 절차를 시작합니다 (복구 대상 커밋: ${target_commit:-unknown})"

  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] :rollback 이미지 복구 및 커밋 ${target_commit:-unknown} 체크아웃 후 서비스 재기동 예정"
    return 0
  fi

  local restored_images=0
  for img in "${APP_IMAGES[@]}"; do
    if docker image inspect "${img}:rollback" >/dev/null 2>&1; then
      docker tag "${img}:rollback" "${img}:local"
      log "이미지 롤백 복원: ${img}:rollback -> ${img}:local"
      restored_images=$((restored_images + 1))
    fi
  done

  if [[ "${restored_images}" -eq 0 && ! -f "${DEPLOY_STATE_DIR}/last_good_commit" ]]; then
    warn "초기 배포 실패: 복원할 :rollback 이미지 및 직전 정상 배포 이력이 없습니다."
    warn "데이터 볼륨(oracle_data, mock_postgres_data)은 보존한 채 자동 롤백을 생략하고 종료합니다."
    if [[ -n "${target_commit}" && "${SKIP_GIT}" != "true" ]]; then
      git -C "${REPO_ROOT}" checkout --detach "${target_commit}" >/dev/null 2>&1 || true
    fi
    docker compose "${COMPOSE_ARGS[@]}" ps >&2 || true
    return 1
  fi

  if [[ -n "${target_commit}" && "${SKIP_GIT}" != "true" ]]; then
    git -C "${REPO_ROOT}" checkout --detach "${target_commit}" || warn "Git 롤백 체크아웃 실패: ${target_commit}"
  fi

  if [[ "${restored_images}" -gt 0 ]]; then
    docker compose "${COMPOSE_ARGS[@]}" up -d --no-build --remove-orphans "${APP_SERVICES[@]}"
  else
    warn "저장된 :rollback 이미지가 없어 직전 정상 커밋(${target_commit:-unknown}) 기준으로 재빌드합니다."
    docker compose "${COMPOSE_ARGS[@]}" up -d --build --remove-orphans "${APP_SERVICES[@]}"
  fi

  if verify_healthchecks; then
    warn "롤백 완료 및 기존 서비스 정상 복구 확인 (커밋: ${target_commit:-unknown})"
  else
    error "롤백 후에도 헬스체크가 실패했습니다. 즉시 수동 점검이 필요합니다."
  fi

  warn "============================================================================"
  warn "앱은 되돌렸지만 DB는 되돌리지 않았습니다."
  warn "마이그레이션이 실패했으면 ${DEPLOY_STATE_DIR}/last_backup 경로의 백업으로 restore-db.sh --confirm 복구가 필요합니다."
  if [[ -f "${DEPLOY_STATE_DIR}/last_backup" ]]; then
    while IFS= read -r line; do
      warn "  ${line}"
    done < "${DEPLOY_STATE_DIR}/last_backup"
  else
    warn "  (기록된 last_backup 파일 없음)"
  fi
  warn "============================================================================"
}

record_success() {
  if [[ "${DRY_RUN}" == "true" ]]; then
    log "[DRY-RUN] 배포 성공 시 last_good_commit 기록 및 dangling 이미지 정리 예정"
    return 0
  fi

  local deployed_commit
  deployed_commit="$(git -C "${REPO_ROOT}" rev-parse HEAD)"
  printf '%s\n' "${deployed_commit}" > "${DEPLOY_STATE_DIR}/last_good_commit"

  # 데이터 볼륨은 절대 건드리지 않고 미사용 dangling 이미지만 정리
  docker image prune -f >/dev/null 2>&1 || true
  log "배포 성공 기록 완료: ${deployed_commit}"
}

main() {
  parse_args "$@"
  build_compose_args
  preflight_checks

  if [[ "${ROLLBACK_ONLY}" == "true" ]]; then
    rollback
    exit 0
  fi

  snapshot_current_state

  # 서비스 업데이트 전 단계(Git 체크아웃·설정 검증·빌드·배포 전 백업) 실패 시에는
  # 아직 운영 컨테이너를 변경하지 않았으므로 롤백 없이 즉시 중단한다.
  if ! (
    checkout_target_ref &&
    validate_compose_config &&
    build_images &&
    pre_deploy_backup
  ); then
    error "배포 사전 단계(체크아웃·빌드·DB 백업) 중 오류가 발생하여 배포를 중단합니다."
    if [[ -n "${PREVIOUS_COMMIT}" && "${SKIP_GIT}" != "true" && "${DRY_RUN}" != "true" ]]; then
      git -C "${REPO_ROOT}" checkout --detach "${PREVIOUS_COMMIT}" >/dev/null 2>&1 || true
    fi
    exit 1
  fi

  if ! (
    update_services &&
    verify_healthchecks
  ); then
    error "서비스 업데이트 또는 헬스체크 단계에서 오류가 발생했습니다."
    if [[ "${SNAPSHOT_CREATED}" == "true" && "${DRY_RUN}" != "true" ]]; then
      rollback || true
    fi
    exit 1
  fi

  record_success
  log "운영 배포 절차가 정상적으로 완료되었습니다."
}

main "$@"
