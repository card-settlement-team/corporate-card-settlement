# mock-card (모의 카드사 서버)

법인카드 정산 시스템의 외부 카드사 연동을 대체하는 모의 카드사 서버입니다.

## 기본 정보

- **기본 포트**: `8081` (`MOCK_CARD_PORT`로 변경 가능)
- **기술 스택**: Java 17, Spring Boot 3.5.16, Gradle 8.14.3, MyBatis 3.0.5, Flyway, PostgreSQL 16
- **전용 DB / 계정**: `mock_card` / `mock_card`

## 구현 API

| 인터페이스 ID | 메서드 / 경로 | 설명 |
|---|---|---|
| `IF-CARD-001` | `GET /transactions?from=&to=&page=1&size=1000` | `registeredAt` 기준 승인·취소 거래 조회 (시작 포함·종료 제외, 최대 7일, `DUPLICATE` 시 응답 중복) |
| `IF-CARD-002` | `GET /bills?month={YYYY-MM}` | 월별 카드사 청구 총액·건수 조회 (승인 합계 − 취소 합계) |
| `IF-CARD-003` | `GET /bills/details?month={YYYY-MM}&cardCompanyCode={code}&page=1&size=1000` | 월별·카드사별 청구 상세 조회 (취소도 양수 `billedAmount`, 총액과 일관성 보장) |
| `IF-SIM-001` | `GET /sim/mode`, `POST /sim/mode` | 카드사 모드 조회·변경 (`NORMAL`, `WRONG_BILL`, `DUPLICATE`, 재시작 시 `NORMAL` 초기화) |
| `IF-SIM-002` | `POST /sim/transactions` | 카드 승인(`APPROVAL`) 및 전액 취소(`CANCEL`) 거래 발생 |
| `IF-SIM-003` | `GET /sim/cards?cardCompanyCode=` | 제어판용 카드 목록 조회 (카드사별 필터 지원) |
| `IF-SIM-004` | `GET /sim/transactions?cardCompanyCode=&cardRefNo=&limit=20` | 제어판용 최근 미취소 승인 거래 조회 |
| Health | `GET /actuator/health` | 서버 및 DB 상태 확인 |

## Docker 이미지 빌드 및 실행

```bash
docker build -t card-settlement/mock-card:local ./mock-card

set -a && source .env && set +a
docker run -d --rm \
  --name card-settlement-mock-card \
  --network corporate-card-settlement_card-settlement-net \
  -p 127.0.0.1:8081:8081 \
  -e POSTGRES_HOST=card-settlement-mock-postgres \
  -e POSTGRES_PORT=5432 \
  -e MOCK_CARD_DB=mock_card \
  -e MOCK_CARD_DB_USER=mock_card \
  -e MOCK_CARD_DB_PASSWORD="$MOCK_CARD_DB_PASSWORD" \
  card-settlement/mock-card:local
```

## 환경변수 (`.env.example` 기준)

| 변수명 | 기본값 | 설명 |
|---|---|---|
| `MOCK_CARD_PORT` | `8081` | 서버 포트 |
| `POSTGRES_HOST` | `localhost` | PostgreSQL 호스트 |
| `POSTGRES_PORT` | `5432` | PostgreSQL 포트 (로컬 충돌 시 변경) |
| `MOCK_CARD_DB` | `mock_card` | 데이터베이스명 |
| `MOCK_CARD_DB_USER` | `mock_card` | 전용 계정명 |
| `MOCK_CARD_DB_PASSWORD` | *(필수)* | 전용 계정 비밀번호 (코드 하드코딩 금지) |
| `MOCK_CARD_DB_URL` | *(선택)* | JDBC URL 전체를 직접 지정할 때 사용 |
| `ACTUATOR_HEALTH_SHOW_DETAILS` | `never` | Health 상세 노출 수준 (로컬 디버깅 시에만 `always` 사용) |

## Java 17 실행 환경

Gradle 8.14.3은 Java 17 환경에서 실행합니다. 기본 JDK가 다른 버전(예: Java 25)이라면 실행 시 `JAVA_HOME`을 Java 17로 지정하세요.

```bash
# macOS (Homebrew openjdk@17 예시)
export JAVA_HOME="/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
# 또는 시스템 등록 JDK 17이 있는 경우
# export JAVA_HOME=$(/usr/libexec/java_home -v 17)
```

## 빌드 및 테스트

```bash
cd mock-card
./gradlew build
```

## 로컬 실행

루트 디렉터리의 `.env`를 로드한 뒤 실행합니다:

```bash
set -a && source .env && set +a
cd mock-card
./gradlew bootRun
```

## 기본 동작 확인

```bash
# Actuator Healthcheck (PostgreSQL 연결 포함)
curl -i http://localhost:8081/actuator/health

# X-Trace-Id 전달 확인
curl -i -H "X-Trace-Id: demo-card-001" http://localhost:8081/actuator/health
```
