#!/bin/sh
set -eu

: "${NGINX_SERVER_NAME:=localhost}"
: "${BACKEND_UPSTREAM:=http://host.docker.internal:8080}"
: "${SIM_BASIC_AUTH_USER:?SIM_BASIC_AUTH_USER is required}"
: "${SIM_BASIC_AUTH_PASSWORD:?SIM_BASIC_AUTH_PASSWORD is required}"

# Basic Auth 파일 생성 (컨테이너 시작 시 환경변수로 동적 생성, Git 커밋 금지)
htpasswd -bcB /etc/nginx/auth/.htpasswd "$SIM_BASIC_AUTH_USER" "$SIM_BASIC_AUTH_PASSWORD" >/dev/null 2>&1

# 운영 인증서가 마운트되지 않은 경우 로컬/개발용 자체 서명 TLS 인증서 자동 생성
if [ ! -f /etc/nginx/certs/server.crt ] || [ ! -f /etc/nginx/certs/server.key ]; then
  echo "[nginx] Generating self-signed TLS certificate for CN=${NGINX_SERVER_NAME}..."
  openssl req -x509 -nodes -days 365 -newkey rsa:2048 \
    -keyout /etc/nginx/certs/server.key \
    -out /etc/nginx/certs/server.crt \
    -subj "/CN=${NGINX_SERVER_NAME}" >/dev/null 2>&1
fi

envsubst '${NGINX_SERVER_NAME} ${BACKEND_UPSTREAM}' \
  < /etc/nginx/templates/default.conf.template \
  > /etc/nginx/conf.d/default.conf

nginx -t
exec nginx -g 'daemon off;'
