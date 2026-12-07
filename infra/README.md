# 인프라 개발 환경 가이드 (Oracle 메인 DB + PostgreSQL 모의 서버 DB)

메인 백엔드가 사용할 **Oracle Free(23ai)**와 모의 카드사(`mock-card`), 모의 은행(`mock-bank`), 모의 ERP(`mock-erp`) 서버가 사용할 **PostgreSQL(16)** 로컬 개발 환경입니다.

## 구성 요약

### 1. Oracle 메인 DB (`oracle-db`)
- **이미지**: `gvenzl/oracle-free:23-slim-faststart` (`card-settlement-oracle`, `linux/amd64`·`linux/arm64` 지원)
- **포트 바인딩**: `127.0.0.1:${ORACLE_PORT:-1521}:1521` (로컬호스트 전용)
- **PDB**: `FREEPDB1` (`jdbc:oracle:thin:@//localhost:1521/FREEPDB1`)
- **데이터 영속성**: Docker Named Volume (`oracle_data`)
- **계정 분리** (기존 백엔드 `create-accounts.sql` 및 `application.yml` 규약 준수):
  - `CCS_OWNER` (`DB_OWNER_USER`): 스키마 소유자, Flyway 마이그레이션 전용 (`CREATE SESSION`, `CREATE TABLE`, `CREATE SEQUENCE`, `CREATE VIEW`, `QUOTA UNLIMITED ON USERS`)
  - `CCS_APP` (`DB_APP_USER`): 앱 런타임 전용 (`CREATE SESSION`만 초기 부여; 테이블·시퀀스별 최소 권한은 백엔드 Flyway `V2__grant_app_account.sql`에서 부여)

### 2. PostgreSQL 모의 서버 DB (`postgres-db`)
- **이미지**: `postgres:16-alpine` (단일 컨테이너 `card-settlement-mock-postgres`)
- **포트 바인딩**: `127.0.0.1:${POSTGRES_PORT:-5432}:5432` (로컬호스트 전용)
- **데이터 영속성**: Docker Named Volume (`mock_postgres_data`)
- **DB / 계정 분리**:
  - `mock_card` DB ↔ `mock_card` 계정
  - `mock_bank` DB ↔ `mock_bank` 계정
  - `mock_erp` DB ↔ `mock_erp` 계정
- **권한 격리**: `PUBLIC`의 DB 접속 및 `public` 스키마 권한을 회수하여 각 계정은 본인 소유 DB에만 접속·작업할 수 있습니다.

## 사전 준비

루트 디렉터리에서 `.env.example`을 복사해 `.env` 파일을 생성하고 로컬 개발용 비밀번호를 설정합니다.
(`.env`는 `.gitignore`에 등록되어 Git에 커밋되지 않습니다.)

```bash
cp .env.example .env
```

## 실행 및 검증 명령어

### 1. Compose 설정 문법 검증
```bash
docker compose config
```

### 2. 전체 DB 컨테이너 기동 및 상태 확인
```bash
docker compose up -d --wait
docker compose ps
```

### 3. Oracle 검증 (`FREEPDB1`, `CCS_OWNER`, `CCS_APP`)
```bash
# 계정 및 시스템 권한 확인
docker compose exec oracle-db sh -c \
  'sqlplus -L -s / as sysdba <<EOF
ALTER SESSION SET CONTAINER = FREEPDB1;
SELECT username, account_status FROM dba_users WHERE username IN ('"'"'CCS_OWNER'"'"', '"'"'CCS_APP'"'"');
SELECT grantee, privilege FROM dba_sys_privs WHERE grantee IN ('"'"'CCS_OWNER'"'"', '"'"'CCS_APP'"'"') ORDER BY grantee, privilege;
EXIT;
EOF'

# CCS_OWNER 접속 확인
docker compose exec oracle-db sh -c \
  'echo "SELECT USER, SYS_CONTEXT('\''USERENV'\'','\''CON_NAME'\'') FROM DUAL;" | sqlplus -L -s "${DB_OWNER_USER}/${DB_OWNER_PASSWORD}@//localhost:1521/FREEPDB1"'

# CCS_APP 접속 확인
docker compose exec oracle-db sh -c \
  'echo "SELECT USER, SYS_CONTEXT('\''USERENV'\'','\''CON_NAME'\'') FROM DUAL;" | sqlplus -L -s "${DB_APP_USER}/${DB_APP_PASSWORD}@//localhost:1521/FREEPDB1"'
```

### 4. PostgreSQL 검증 (`mock_card`, `mock_bank`, `mock_erp`)
```bash
# DB 및 계정 목록 확인
docker compose exec postgres-db sh -c 'psql -U "$POSTGRES_USER" -d postgres -c "\l" -c "\du"'

# 본인 DB 접속 성공 예시 (mock_card -> mock_card, TCP 비밀번호 인증 검증)
docker compose exec postgres-db sh -c \
  'PGPASSWORD="$MOCK_CARD_DB_PASSWORD" psql -h 127.0.0.1 -U "$MOCK_CARD_DB_USER" -d "$MOCK_CARD_DB" -c "SELECT current_database(), current_user;"'

# 타 기관 DB 접속 차단 예시 (mock_card -> mock_bank, 실패해야 정상)
docker compose exec postgres-db sh -c \
  'PGPASSWORD="$MOCK_CARD_DB_PASSWORD" psql -h 127.0.0.1 -U "$MOCK_CARD_DB_USER" -d "$MOCK_BANK_DB" -c "SELECT 1;"'
```

### 5. 컨테이너 중지 및 재시작 (데이터 유지)
```bash
docker compose restart oracle-db postgres-db
# 또는 컨테이너만 내리기 (볼륨 유지)
docker compose down
```

## 초기화 실패 시 대응 방법

최초 기동 중 `.env` 누락, 비밀번호 형식 오류(Oracle 비밀번호에 `"` 포함 불가), 스크립트 오류 등으로 초기화가 중단되면 데이터 디렉터리가 불완전한 상태로 볼륨에 남을 수 있습니다.

1. 먼저 로그로 원인을 확인합니다:
   ```bash
   docker compose logs oracle-db
   docker compose logs postgres-db
   ```
2. `.env` 또는 초기화 스크립트의 원인을 수정합니다.
3. 로컬 개발 환경에서 **데이터가 아직 없는 초기 상태**라면, 문제가 발생한 서비스의 컨테이너만 내리고 해당 볼륨(`corporate-card-settlement_oracle_data` 또는 `corporate-card-settlement_mock_postgres_data`)만 확인 후 재생성하세요.
   > 이미 필요한 데이터가 들어 있는 볼륨은 삭제하지 말고, 관리자 계정으로 접속해 수동 보정하세요.

## 포트 노출 정책 및 배포 구성

| 환경 | 실행 명령어 | 노출 포트 |
|---|---|---|
| 로컬 개발 | `docker compose up -d` | 모든 서비스 `127.0.0.1` 전용 바인딩 (Oracle `1521`, PostgreSQL `5432`, `backend` `8080`, `mock-card` `8081`, `mock-bank` `8082`, Nginx `18080`/`18443`) |
| 배포 환경 | `docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d` | **Nginx `80`/`443`만 외부 노출** (DB, 백엔드, 모의 서버 포트는 내부 네트워크 전용, 호스트 미노출) |

## Nginx 리버스 프록시 & 보안

- **HTTP → HTTPS**: `80` 포트로 들어오는 모든 요청을 `301` HTTPS로 영구 리다이렉트합니다. (로컬은 `NGINX_HTTPS_PORT` 포트 포함, 배포 `443`은 기본 포트 생략)
- **`/sim/**` Basic Auth 보호**:
  - `/sim/card/**` → `mock-card:8081/sim/**` (Basic Auth 필수)
  - `/sim/bank/**` → `mock-bank:8082/sim/**` (Basic Auth 필수)
  - `/sim/erp/**` → Basic Auth 적용 (`ERP_NOT_ENABLED` `503` 응답, 미구현 시에도 Nginx 정상 기동)
- **내부 API 및 Actuator 외부 차단**: `/actuator/**`, `/mock-card/**`, `/mock-bank/**`, `/transactions`, `/bills`, `/transfers`는 Nginx에서 `403` 차단하며, 백엔드가 Docker 내부 DNS(`http://mock-card:8081`, `http://mock-bank:8082`)로만 호출합니다.
- **프록시 라우팅**: `/api/**` → `http://backend:8080`
- **TLS 인증서**: 운영 환경에서는 `/etc/nginx/certs/server.crt`, `server.key`를 볼륨 마운트하며, 미마운트 시 로컬 개발용 자체 서명 인증서가 자동 생성됩니다.

## 주의사항

- 초기화 스크립트(`infra/oracle/init/01-init-accounts.sh`, `infra/postgres/init/01-init-mock-dbs.sh`)는 각 Named Volume이 **비어 있는 최초 기동 시에만 1회 실행**됩니다.
- 로컬 PC에서 `1521` 또는 `5432` 포트를 이미 사용 중이면 `.env`의 `ORACLE_PORT` 또는 `POSTGRES_PORT` 값을 비어 있는 포트로 변경해 실행하세요.
- 기존 데이터 보호를 위해 `docker compose down -v` 등 볼륨 삭제 명령은 의도적으로 초기화가 필요한 경우가 아니면 실행하지 마세요.
- 실제 비밀번호가 들어 있는 `.env` 파일은 절대 Git에 커밋하지 마세요.
