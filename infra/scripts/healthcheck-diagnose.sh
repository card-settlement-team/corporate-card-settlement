#!/usr/bin/env bash
# ==============================================================================
# 법인카드 정산 시스템 전체 서비스 헬스체크 및 장애 진단 스크립트
#
# 기능:
#   1. 7개 컨테이너 상태 및 Docker Healthcheck 점검
#   2. Nginx TLS(/healthz), Backend(/api/transfers), Frontend(/healthz, /login),
#      Mock Card(/actuator/health), Mock Bank(/actuator/health) 응답 검증
#   3. 호스트 디스크 사용률, .env 파일 권한(600) 및 기본 비밀번호 잔존 점검
#   4. 장애 감지 시 실패 서비스의 최근 로그(--log-tail) 자동 출력
#   5. exit code 0(정상) / 1(장애) 반환 -> CD 워크플로·cron 모니터링 연동 가능
#
# 사용 예시:
#   ./infra/scripts/healthcheck-diagnose.sh
#   ./infra/scripts/healthcheck-diagnose.sh --log-tail 50 --verbose
# ==============================================================================
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/../.." && pwd)"

LOG_TAIL="${LOG_TAIL:-30}"
VERBOSE="false"
DISK_WARN_PCT="${DISK_WARN_PCT:-85}"
COMPOSE_ARGS=()
FAILED_SERVICES=()
WARNINGS=0

SERVICES=("oracle-db" "postgres-db" "mock-card" "mock-bank" "mock-erp" "backend" "frontend" "nginx")

ok()   { printf '[OK]   %s\n' "$*"; }
warn() { WARNINGS=$((WARNINGS + 1)); printf '[WARN] %s\n' "$*" >&2; }
fail() { printf '[FAIL] %s\n' "$*" >&2; }

usage() {
  cat <<'EOF'
Usage: ./infra/scripts/healthcheck-diagnose.sh [OPTIONS]

Options:
  --log-tail <lines>   장애 서비스 로그 출력 줄 수 (기본값: 30)
  --verbose            정상 상태에서도 컨테이너 요약(docker compose ps) 출력
  --help               도움말 출력
EOF
}

parse_args() {
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --log-tail)
        [[ $# -ge 2 ]] || { fail "--log-tail 값이 필요합니다."; exit 1; }
        LOG_TAIL="$2"; shift 2 ;;
      --verbose)
        VERBOSE="true"; shift ;;
      --help|-h)
        usage; exit 0 ;;
      *)
        fail "알 수 없는 옵션입니다: $1"; usage; exit 1 ;;
    esac
  done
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

mark_failed() {
  local svc="$1"
  for existing in "${FAILED_SERVICES[@]+"${FAILED_SERVICES[@]}"}"; do
    [[ "${existing}" == "${svc}" ]] && return 0
  done
  FAILED_SERVICES+=("${svc}")
}

check_containers() {
  local svc cid state health
  for svc in "${SERVICES[@]}"; do
    cid="$(docker compose "${COMPOSE_ARGS[@]}" ps -q "${svc}" 2>/dev/null || true)"
    if [[ -z "${cid}" ]]; then
      fail "${svc}: 컨테이너가 실행 중이지 않습니다."
      mark_failed "${svc}"
      continue
    fi
    state="$(docker inspect --format '{{.State.Status}}' "${cid}" 2>/dev/null || echo "unknown")"
    health="$(docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}none{{end}}' "${cid}" 2>/dev/null || echo "unknown")"
    if [[ "${state}" != "running" ]] || [[ "${health}" != "healthy" && "${health}" != "none" ]]; then
      fail "${svc}: status=${state}, health=${health}"
      mark_failed "${svc}"
    else
      ok "${svc}: status=${state}, health=${health}"
    fi
  done
}

check_endpoints() {
  if ! docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c '
    nginx -t >/dev/null 2>&1 &&
    resp="$(printf "GET /healthz HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n" | openssl s_client -quiet -connect 127.0.0.1:443 2>/dev/null || true)" &&
    printf "%s" "${resp}" | grep -q "HTTP/1.1 200" &&
    printf "%s" "${resp}" | grep -q "OK"
  ' >/dev/null 2>&1; then
    fail "nginx: TLS /healthz 또는 nginx -t 실패"
    mark_failed "nginx"
  else
    ok "nginx: nginx -t & HTTPS /healthz 200 OK"
  fi

  if ! docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c \
    'wget -qO- -T 3 "http://mock-card:8081/actuator/health" 2>/dev/null | grep -q "\"UP\""' >/dev/null 2>&1; then
    fail "mock-card: /actuator/health UP 응답 실패"
    mark_failed "mock-card"
  else
    ok "mock-card: /actuator/health UP"
  fi

  if ! docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c \
    'wget -qO- -T 3 "http://mock-bank:8082/actuator/health" 2>/dev/null | grep -q "\"UP\""' >/dev/null 2>&1; then
    fail "mock-bank: /actuator/health UP 응답 실패"
    mark_failed "mock-bank"
  else
    ok "mock-bank: /actuator/health UP"
  fi

  if ! docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c \
    'wget -qO- -T 3 "http://mock-erp:8083/actuator/health" 2>/dev/null | grep -q "\"UP\""' >/dev/null 2>&1; then
    fail "mock-erp: /actuator/health UP 응답 실패"
    mark_failed "mock-erp"
  else
    ok "mock-erp: /actuator/health UP"
  fi

  if ! docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c \
    'wget -qS -T 3 --spider "http://backend:8080/api/transfers" 2>&1 | grep -qE "HTTP/1\.[01] (200|400|401)"' >/dev/null 2>&1; then
    fail "backend: /api/transfers 정상 제어 응답(200/400/401) 실패"
    mark_failed "backend"
  else
    ok "backend: /api/transfers 응답 정상 (404/5xx 없음)"
  fi

  if ! docker compose "${COMPOSE_ARGS[@]}" exec -T nginx sh -c \
    'wget -qO- -T 3 "http://frontend:80/healthz" 2>/dev/null | grep -q "OK" && wget -qS -T 3 --spider "http://frontend:80/login" 2>&1 | grep -qE "HTTP/1\.[01] 200"' >/dev/null 2>&1; then
    fail "frontend: /healthz 또는 SPA /login 200 실패"
    mark_failed "frontend"
  else
    ok "frontend: /healthz OK & SPA /login 200"
  fi
}

check_host_hygiene() {
  local disk_pct
  disk_pct="$(df -P "${REPO_ROOT}" | awk 'NR==2 {gsub(/%/, "", $5); print $5}')"
  if [[ -n "${disk_pct}" && "${disk_pct}" -ge "${DISK_WARN_PCT}" ]]; then
    warn "디스크 사용률 높음: ${disk_pct}% (임계치 ${DISK_WARN_PCT}%)"
  else
    ok "디스크 사용률: ${disk_pct:-unknown}%"
  fi

  if [[ -f "${REPO_ROOT}/.env" ]]; then
    local perms
    perms="$(stat -c '%a' "${REPO_ROOT}/.env" 2>/dev/null || stat -f '%Lp' "${REPO_ROOT}/.env" 2>/dev/null || echo "unknown")"
    if [[ "${perms}" != "600" ]]; then
      warn ".env 권한이 600이 아닙니다 (현재: ${perms}). chmod 600 .env 권장"
    else
      ok ".env 파일 권한: 600"
    fi
    if grep -qE 'change_me_' "${REPO_ROOT}/.env"; then
      warn ".env에 change_me_* 기본 비밀번호가 남아 있습니다."
    fi
  else
    warn ".env 파일이 없습니다."
  fi
}

print_diagnostics() {
  printf '\n=== 컨테이너 상태 요약 ===\n'
  docker compose "${COMPOSE_ARGS[@]}" ps || true

  if [[ ${#FAILED_SERVICES[@]} -gt 0 ]]; then
    printf '\n=== 장애 서비스 최근 로그 (tail=%s) ===\n' "${LOG_TAIL}"
    for svc in "${FAILED_SERVICES[@]}"; do
      printf '\n--- logs: %s ---\n' "${svc}"
      docker compose "${COMPOSE_ARGS[@]}" logs --tail="${LOG_TAIL}" "${svc}" || true
    done
  fi
}

main() {
  parse_args "$@"
  build_compose_args

  check_containers
  check_endpoints
  check_host_hygiene

  if [[ ${#FAILED_SERVICES[@]} -gt 0 ]]; then
    print_diagnostics
    fail "헬스체크 실패 서비스: ${FAILED_SERVICES[*]} (경고 ${WARNINGS}건)"
    exit 1
  fi

  if [[ "${VERBOSE}" == "true" ]]; then
    print_diagnostics
  fi
  ok "전체 8개 서비스 헬스체크 통과 (경고 ${WARNINGS}건)"
}

main "$@"
