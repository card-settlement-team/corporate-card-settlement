#!/bin/sh
# 실행(+x) 또는 source(. — Windows 바인드 마운트 등) 어느 방식이든
# 부모 docker-entrypoint.sh 셸 옵션을 오염시키지 않도록 서브셸에서 실행한다.
(
  set -eu

  create_mock_db() {
    db_name="$1"
    db_user="$2"
    db_password="$3"

    if [ -z "$db_name" ] || [ -z "$db_user" ] || [ -z "$db_password" ]; then
      echo "[init] ERROR: DB name, user, and password must not be empty." >&2
      exit 1
    fi

    echo "[init] Creating role '${db_user}' and database '${db_name}'..."

    psql -v ON_ERROR_STOP=1 \
      --username "$POSTGRES_USER" \
      --dbname "postgres" \
      -v db_name="$db_name" \
      -v db_user="$db_user" \
      -v db_password="$db_password" <<'EOSQL'
CREATE ROLE :"db_user" LOGIN PASSWORD :'db_password' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE DATABASE :"db_name" OWNER :"db_user";
REVOKE ALL ON DATABASE :"db_name" FROM PUBLIC;
GRANT ALL PRIVILEGES ON DATABASE :"db_name" TO :"db_user";
EOSQL

    psql -v ON_ERROR_STOP=1 \
      --username "$POSTGRES_USER" \
      --dbname "$db_name" \
      -v db_user="$db_user" <<'EOSQL'
REVOKE ALL ON SCHEMA public FROM PUBLIC;
ALTER SCHEMA public OWNER TO :"db_user";
GRANT ALL ON SCHEMA public TO :"db_user";
EOSQL
  }

  # 기본 postgres DB에 대한 일반 계정 접속 차단
  psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "postgres" <<'EOSQL'
REVOKE ALL ON DATABASE postgres FROM PUBLIC;
EOSQL

  create_mock_db "${MOCK_CARD_DB:?}" "${MOCK_CARD_DB_USER:?}" "${MOCK_CARD_DB_PASSWORD:?}"
  create_mock_db "${MOCK_BANK_DB:?}" "${MOCK_BANK_DB_USER:?}" "${MOCK_BANK_DB_PASSWORD:?}"
  create_mock_db "${MOCK_ERP_DB:?}" "${MOCK_ERP_DB_USER:?}" "${MOCK_ERP_DB_PASSWORD:?}"

  echo "[init] Completed mock PostgreSQL database and role initialization."
)
