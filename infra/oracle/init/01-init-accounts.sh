#!/bin/sh
# 실행(+x) 또는 source(. — Windows 바인드 마운트 등) 어느 방식이든
# 부모 엔트리포인트 셸 옵션을 오염시키지 않도록 서브셸에서 실행한다.
(
  set -eu

  owner_user="${DB_OWNER_USER:?DB_OWNER_USER is required}"
  owner_password="${DB_OWNER_PASSWORD:?DB_OWNER_PASSWORD is required}"
  app_user="${DB_APP_USER:?DB_APP_USER is required}"
  app_password="${DB_APP_PASSWORD:?DB_APP_PASSWORD is required}"

  validate_identifier() {
    case "$1" in
      [A-Za-z]*) ;;
      *)
        echo "[init] ERROR: Oracle identifier must start with a letter: '$1'" >&2
        exit 1
        ;;
    esac
    case "$1" in
      *[!A-Za-z0-9_]*)
        echo "[init] ERROR: Invalid Oracle identifier: '$1'" >&2
        exit 1
        ;;
    esac
  }

  validate_password() {
    nl=$(printf '\n_')
    nl=${nl%_}
    cr=$(printf '\r')
    case "$1" in
      ''|*\"*|*"$nl"*|*"$cr"*)
        echo "[init] ERROR: Password must not be empty or contain double quotes or newlines." >&2
        exit 1
        ;;
    esac
  }

  validate_identifier "$owner_user"
  validate_identifier "$app_user"
  validate_password "$owner_password"
  validate_password "$app_password"

  echo "[init] Creating Oracle accounts '${owner_user}' and '${app_user}' in FREEPDB1..."

  sqlplus -L -s / as sysdba <<EOSQL
WHENEVER SQLERROR EXIT SQL.SQLCODE
WHENEVER OSERROR EXIT FAILURE
SET DEFINE OFF
SET VERIFY OFF
ALTER SESSION SET CONTAINER = FREEPDB1;
CREATE USER ${owner_user} IDENTIFIED BY "${owner_password}" QUOTA UNLIMITED ON USERS;
GRANT CREATE SESSION, CREATE TABLE, CREATE SEQUENCE, CREATE VIEW TO ${owner_user};
CREATE USER ${app_user} IDENTIFIED BY "${app_password}";
GRANT CREATE SESSION TO ${app_user};
EXIT;
EOSQL

  echo "[init] Completed Oracle account initialization in FREEPDB1."
)
