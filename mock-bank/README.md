# mock-bank (모의 은행 서버)

법인카드 정산 시스템의 외부 은행 이체 연동을 대체하는 모의 은행 서버입니다.

## 기본 정보

- **기본 포트**: `8082` (`MOCK_BANK_PORT`로 변경 가능)
- **기술 스택**: Java 17, Spring Boot 3.5.16, Gradle 8.14.3, MyBatis 3.0.5, Flyway, PostgreSQL 16
- **전용 DB / 계정**: `mock_bank` / `mock_bank`

## 구현 API

| 인터페이스 ID | 메서드 / 경로 | 설명 |
|---|---|---|
| `IF-BANK-001` | `POST /transfers` | 이체 실행 (`Idempotency-Key` 멱등 보장, `transferNo` UNIQUE, 커밋 후 모드별 응답 제어) |
| `IF-BANK-002` | `GET /transfers/{transferNo}` | 이체 상태 및 처리 금액 조회 (미존재 시 `404 TRANSFER_NOT_FOUND`) |
| `IF-BANK-003` | `GET /transfers?date={YYYY-MM-DD}&withdrawAccountNo=&page=1&size=1000` | 일자별 이체 내역 조회 (`BANK_RECORD_DIFF` 모드 시 대상 이체 금액 차이 반환) |
| `IF-SIM-001` | `GET /sim/mode`, `POST /sim/mode` | 시뮬레이션 모드 조회·변경 (`NORMAL`, `DELAY`, `NO_RESPONSE`, `BANK_RECORD_DIFF`, 재시작 시 `NORMAL` 초기화) |
| Health | `GET /actuator/health` | 서버 및 DB 상태 확인 |

## 환경변수 (`.env.example` 기준)

| 변수명 | 기본값 | 설명 |
|---|---|---|
| `MOCK_BANK_PORT` | `8082` | 서버 포트 |
| `POSTGRES_HOST` | `localhost` | PostgreSQL 호스트 |
| `POSTGRES_PORT` | `5432` | PostgreSQL 포트 (로컬 충돌 시 변경) |
| `MOCK_BANK_DB` | `mock_bank` | 데이터베이스명 |
| `MOCK_BANK_DB_USER` | `mock_bank` | 전용 계정명 |
| `MOCK_BANK_DB_PASSWORD` | *(필수)* | 전용 계정 비밀번호 (코드 하드코딩 금지) |
| `MOCK_BANK_DB_URL` | *(선택)* | JDBC URL 전체를 직접 지정할 때 사용 |
| `ACTUATOR_HEALTH_SHOW_DETAILS` | `never` | Health 상세 노출 수준 (로컬 디버깅 시에만 `always` 사용) |

## Java 17 실행 환경

Gradle 8.14.3은 Java 17 환경에서 실행합니다. 기본 JDK가 다른 버전(예: Java 25)이라면 실행 시 `JAVA_HOME`을 Java 17로 지정하세요.

```bash
export JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
```

## 빌드 및 테스트

```bash
cd mock-bank
./gradlew clean build --console=plain
```

## Docker 이미지 빌드 및 실행 (백엔드 연동용)

기존 PostgreSQL 컨테이너(`card-settlement-mock-postgres`, 네트워크 `corporate-card-settlement_card-settlement-net`)와 함께 실행하는 예시입니다.

```bash
# 1. 이미지 빌드
docker build -t card-settlement/mock-bank:local ./mock-bank

# 2. 실행 (로컬 .env의 MOCK_BANK_DB_PASSWORD 사용)
set -a && source .env && set +a
docker run -d --rm \
  --name card-settlement-mock-bank \
  --network corporate-card-settlement_card-settlement-net \
  -p 127.0.0.1:8082:8082 \
  -e POSTGRES_HOST=card-settlement-mock-postgres \
  -e POSTGRES_PORT=5432 \
  -e MOCK_BANK_DB=mock_bank \
  -e MOCK_BANK_DB_USER=mock_bank \
  -e MOCK_BANK_DB_PASSWORD="$MOCK_BANK_DB_PASSWORD" \
  card-settlement/mock-bank:local
```

## API 호출 예시

```bash
# 1. 이체 요청 (IF-BANK-001)
curl -i -X POST http://localhost:8082/transfers \
  -H "Content-Type: application/json" \
  -H "Idempotency-Key: TRF-202612-C01-001" \
  -H "X-Trace-Id: trace-demo-001" \
  -d '{
    "transferNo": "TRF-202612-C01-001",
    "withdrawBankCode": "088",
    "withdrawAccountNo": "110-123-456789",
    "depositBankCode": "999",
    "depositAccountNo": "110-200-300001",
    "depositHolderName": "모의카드사A",
    "amount": 4520000,
    "memo": "법인카드 2026-12"
  }'

# 2. 이체 상태 조회 (IF-BANK-002)
curl -i http://localhost:8082/transfers/TRF-202612-C01-001

# 3. 무응답 모드 전환 (IF-SIM-001, 기본 5000ms > 백엔드 3초 타임아웃)
curl -i -X POST http://localhost:8082/sim/mode \
  -H "Content-Type: application/json" \
  -d '{"mode":"NO_RESPONSE","delayMillis":5000}'

# 4. 정상 모드 복구
curl -i -X POST http://localhost:8082/sim/mode \
  -H "Content-Type: application/json" \
  -d '{"mode":"NORMAL"}'
```
