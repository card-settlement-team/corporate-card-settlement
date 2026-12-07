#!/bin/sh
set -eu

: "${NGINX_SERVER_NAME:=localhost}"
: "${NGINX_HTTPS_PORT:=443}"
: "${BACKEND_UPSTREAM:=http://backend:8080}"
: "${FRONTEND_UPSTREAM:=http://frontend:80}"
: "${SIM_BASIC_AUTH_USER:?SIM_BASIC_AUTH_USER is required}"
: "${SIM_BASIC_AUTH_PASSWORD:?SIM_BASIC_AUTH_PASSWORD is required}"

if [ "$NGINX_HTTPS_PORT" = "443" ]; then
  NGINX_HTTPS_REDIRECT_HOST='$host'
else
  NGINX_HTTPS_REDIRECT_HOST="\$host:${NGINX_HTTPS_PORT}"
fi
export NGINX_HTTPS_REDIRECT_HOST

# Basic Auth 파일 생성 (비밀번호는 로그나 이미지에 남기지 않음)
htpasswd -bcB /etc/nginx/auth/.htpasswd "$SIM_BASIC_AUTH_USER" "$SIM_BASIC_AUTH_PASSWORD" >/dev/null 2>&1

# 운영 인증서가 마운트되지 않은 경우 로컬/개발용 자체 서명 TLS 인증서 자동 생성
if [ ! -f /etc/nginx/certs/server.crt ] || [ ! -f /etc/nginx/certs/server.key ]; then
  echo "[nginx] Generating self-signed TLS certificate for CN=${NGINX_SERVER_NAME}..."
  openssl req -x509 -nodes -days 365 -newkey rsa:2048 \
    -keyout /etc/nginx/certs/server.key \
    -out /etc/nginx/certs/server.crt \
    -subj "/CN=${NGINX_SERVER_NAME}" >/dev/null 2>&1
fi

envsubst '${NGINX_SERVER_NAME} ${NGINX_HTTPS_REDIRECT_HOST} ${BACKEND_UPSTREAM} ${FRONTEND_UPSTREAM}' \
  < /etc/nginx/templates/default.conf.template \
  > /etc/nginx/conf.d/default.conf

nginx -t
exec nginx -g 'daemon off;'
