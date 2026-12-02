# 인프라 개발 환경 가이드 (1단계: 모의 서버 PostgreSQL)

모의 카드사(`mock-card`), 모의 은행(`mock-bank`), 모의 ERP(`mock-erp`) 서버가 사용할 PostgreSQL 로컬 개발 환경입니다.

## 구성 요약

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

### 2. PostgreSQL 컨테이너 기동 및 상태 확인
```bash
docker compose up -d
docker compose ps
```

### 3. DB 및 계정 생성 확인
```bash
docker compose exec postgres-db sh -c 'psql -U "$POSTGRES_USER" -d postgres -c "\l" -c "\du"'
```

### 4. 계정별 접속 및 타 DB 접근 차단 확인
```bash
# 본인 DB 접속 성공 예시 (mock_card -> mock_card, TCP 비밀번호 인증 검증)
docker compose exec postgres-db sh -c \
  'PGPASSWORD="$MOCK_CARD_DB_PASSWORD" psql -h 127.0.0.1 -U "$MOCK_CARD_DB_USER" -d "$MOCK_CARD_DB" -c "SELECT current_database(), current_user;"'

# 타 기관 DB 접속 차단 예시 (mock_card -> mock_bank, 실패해야 정상)
docker compose exec postgres-db sh -c \
  'PGPASSWORD="$MOCK_CARD_DB_PASSWORD" psql -h 127.0.0.1 -U "$MOCK_CARD_DB_USER" -d "$MOCK_BANK_DB" -c "SELECT 1;"'
```

### 5. 컨테이너 중지 및 재시작 (데이터 유지)
```bash
docker compose restart postgres-db
# 또는 컨테이너만 내리기 (볼륨 유지)
docker compose down
```

## 초기화 실패 시 대응 방법

최초 기동 중 `.env` 누락, 비밀번호 오타, 스크립트 오류 등으로 초기화가 중단되면 데이터 디렉터리가 불완전한 상태로 볼륨에 남을 수 있습니다.

1. 먼저 로그로 원인을 확인합니다:
   ```bash
   docker compose logs postgres-db
   ```
2. `.env` 또는 초기화 스크립트의 원인을 수정합니다.
3. 로컬 개발 환경에서 **데이터가 아직 없는 초기 상태**라면, 이 프로젝트의 컨테이너만 내린 뒤(다른 프로젝트 볼륨에 영향 없음) `docker compose down -v`로 본 프로젝트 볼륨(`corporate-card-settlement_mock_postgres_data`)만 초기화하고 `docker compose up -d --wait`로 재기동합니다.
   > 이미 필요한 데이터가 들어 있는 볼륨은 삭제하지 말고, 슈퍼유저(`$POSTGRES_USER`)로 접속해 수동 보정하세요.

## 주의사항

- `/docker-entrypoint-initdb.d/` 초기화 스크립트(`infra/postgres/init/01-init-mock-dbs.sh`)는 `mock_postgres_data` 볼륨이 **비어 있는 최초 기동 시에만 1회 실행**됩니다.
- 로컬 PC에서 `5432` 포트를 이미 사용 중이면 `.env`의 `POSTGRES_PORT` 값을 비어 있는 포트(예: `5434`)로 변경해 실행하세요.
- 기존 데이터 보호를 위해 `docker compose down -v` 등 볼륨 삭제 명령은 의도적으로 초기화가 필요한 경우가 아니면 실행하지 마세요.
- 실제 비밀번호가 들어 있는 `.env` 파일은 절대 Git에 커밋하지 마세요.
