# 모의 외부 서버 Testcontainers 통합 테스트 가이드

이 문서는 백엔드(`backend`) 통합 테스트에서 실제 `mock-card`, `mock-bank`, `mock-erp` Docker 이미지를 Testcontainers로 띄워 외부 기관 연동과 장애 시나리오를 실증(proof)하는 방법과 실행 가능한 예제 코드를 제공합니다.

> 기준: `v0.0.14` 인터페이스·테이블 정의서, `mock-card` / `mock-bank` / `mock-erp` Dockerfile 및 `application.yml`, `backend/src/main/resources/application.yml`
>
> **CI 및 실제 테스트 반영 현황**: `.github/workflows/backend-ci.yml`은 테스트 실행 전 `card-settlement/mock-{card,bank,erp}:local` 이미지를 자동 빌드하며, `backend/src/test/java/com/cardsettlement/support/MockServerTestSupport.java` 기반 실모의서버 통합 테스트(`CardTransactionCollectMockCardTest`, `CardBillReconMockCardTest` 등)가 이 구성을 사용합니다.

---

## 1. 사전 준비: Docker 이미지 빌드 및 태그 규칙

### 이미지명 및 태그 규칙
| 서비스 | 로컬 통합 테스트 이미지명 | 기본 포트 | 용도 |
| --- | --- | :---: | --- |
| 모의 카드사 | `card-settlement/mock-card:local` | `8081` | 거래 승인·취소·조회, 월별 청구서, `DUPLICATE`/`WRONG_BILL` |
| 모의 은행 | `card-settlement/mock-bank:local` | `8082` | 이체 실행·단건/일자별 조회, `DELAY`/`NO_RESPONSE`/`BANK_RECORD_DIFF` |
| 모의 ERP | `card-settlement/mock-erp:local` | `8083` | 전표 수신(`POST /journals`)·조회(`GET /sim/journals`), `FAILURE` |

- **로컬 기본 태그**: `:local` (개발자 로컬 및 수동 검증용)
- **CI / 커밋 고정 태그 (선택)**: `card-settlement/mock-card:${GIT_SHA}` 형태로 오버라이드할 수 있도록 테스트 코드에서 시스템 프로퍼티(`-Dmock.card.image=...`)를 지원하는 것을 권장합니다.

### 이미지 빌드 명령어 (저장소 루트 기준)
```bash
docker build -t card-settlement/mock-card:local ./mock-card
docker build -t card-settlement/mock-bank:local ./mock-bank
docker build -t card-settlement/mock-erp:local ./mock-erp
```

### `backend/build.gradle` 테스트 의존성 확인
`backend/build.gradle`에는 이미 `spring-boot-testcontainers`, `junit-jupiter`, `oracle-free`가 포함되어 있습니다. `PostgreSQLContainer`를 사용하려면 아래 한 줄을 `testImplementation`에 추가하거나 `GenericContainer<>("postgres:16-alpine")`를 사용합니다.
```groovy
testImplementation 'org.testcontainers:postgresql'
```

---

## 2. 네트워크·DB 초기화 및 환경변수 명세

### 2.1 Testcontainers Network 및 Alias 구성
컨테이너 간 통신에서는 **`localhost`를 절대 사용하지 않고** 동일 `Network` 내 Alias(`postgres-db`)로 연결합니다.
- `postgres-db` (alias): PostgreSQL 16 (`postgres:16-alpine`, 내부 포트 `5432`)
- `mock-card` (alias): 내부 포트 `8081`, 호스트 매핑 포트는 `getMappedPort(8081)`로 동적 조회
- `mock-bank` (alias): 내부 포트 `8082`, 호스트 매핑 포트는 `getMappedPort(8082)`로 동적 조회
- `mock-erp` (alias): 내부 포트 `8083`, 호스트 매핑 포트는 `getMappedPort(8083)`로 동적 조회

### 2.2 PostgreSQL DB 및 전용 계정 초기화
운영/로컬과 동일한 초기화 스크립트 [`infra/postgres/init/01-init-mock-dbs.sh`](../infra/postgres/init/01-init-mock-dbs.sh)를 `/docker-entrypoint-initdb.d/01-init-mock-dbs.sh`로 마운트하면 `mock_card`, `mock_bank`, `mock_erp` DB와 전용 계정(권한 분리 포함)이 자동 생성됩니다.

`PostgreSQLContainer`에 반드시 전달해야 하는 환경변수:
| 환경변수 | 예시 값 | 설명 |
| --- | --- | --- |
| `MOCK_CARD_DB` / `MOCK_CARD_DB_USER` / `MOCK_CARD_DB_PASSWORD` | `mock_card` / `mock_card` / `test_card_pw` | `mock-card` 전용 DB·계정 |
| `MOCK_BANK_DB` / `MOCK_BANK_DB_USER` / `MOCK_BANK_DB_PASSWORD` | `mock_bank` / `mock_bank` / `test_bank_pw` | `mock-bank` 전용 DB·계정 |
| `MOCK_ERP_DB` / `MOCK_ERP_DB_USER` / `MOCK_ERP_DB_PASSWORD` | `mock_erp` / `mock_erp` / `test_erp_pw` | `mock-erp` 전용 DB·계정 |

> `01-init-mock-dbs.sh`는 세 DB 변수가 모두 비어 있지 않아야(`:?`) 성공하므로, `mock-erp`를 띄우지 않는 테스트에서도 `MOCK_ERP_*` 3개 값을 함께 전달합니다.

### 2.3 각 모의 서버 실제 환경변수 및 JDBC URL

`mock-card`, `mock-bank`, `mock-erp`의 `application.yml`은 모두 `MOCK_*_DB_URL`을 직접 받거나 `POSTGRES_HOST`/`POSTGRES_PORT`/`MOCK_*_DB` 조합으로 JDBC URL을 구성합니다.

| 서비스 | 필수 환경변수 | 선택 환경변수 (기본값) | 컨테이너 내부 JDBC URL |
| --- | --- | --- | --- |
| **mock-card** | `MOCK_CARD_DB_PASSWORD`<br>`MOCK_CARD_DB_URL` (또는 `POSTGRES_HOST`) | `MOCK_CARD_PORT` (`8081`)<br>`MOCK_CARD_DB_USER` (`mock_card`)<br>`ACTUATOR_HEALTH_SHOW_DETAILS` (`never`) | `jdbc:postgresql://postgres-db:5432/mock_card` |
| **mock-bank** | `MOCK_BANK_DB_PASSWORD`<br>`MOCK_BANK_DB_URL` (또는 `POSTGRES_HOST`) | `MOCK_BANK_PORT` (`8082`)<br>`MOCK_BANK_DB_USER` (`mock_bank`)<br>`ACTUATOR_HEALTH_SHOW_DETAILS` (`never`) | `jdbc:postgresql://postgres-db:5432/mock_bank` |
| **mock-erp** | `MOCK_ERP_DB_PASSWORD`<br>`MOCK_ERP_DB_URL` (또는 `POSTGRES_HOST`) | `MOCK_ERP_PORT` (`8083`)<br>`MOCK_ERP_DB_USER` (`mock_erp`)<br>`ACTUATOR_HEALTH_SHOW_DETAILS` (`never`) | `jdbc:postgresql://postgres-db:5432/mock_erp` |

### 2.4 컨테이너 기동 순서 및 헬스체크 대기
1. `postgres-db` 기동 완료 (`01-init-mock-dbs.sh` 실행 후 PostgreSQL ready)
2. `mock-card`, `mock-bank`, `mock-erp`는 `.dependsOn(POSTGRES)` 지정 후 병렬 기동
3. 각 모의 서버는 Flyway 마이그레이션 완료 후 `/actuator/health`가 `200 OK` 및 `{"status":"UP"}`을 반환할 때까지 대기:
   ```java
   Wait.forHttp("/actuator/health")
       .forPort(8081)
       .forStatusCode(200)
       .forResponsePredicate(body -> body.contains("\"UP\""))
       .withStartupTimeout(Duration.ofSeconds(90))
   ```

---

## 3. Spring Boot `@DynamicPropertySource` 연결

`backend/src/main/resources/application.yml`의 외부 서버 URL 프로퍼티에 Testcontainers가 할당한 동적 호스트·포트를 주입합니다.

```java
@DynamicPropertySource
static void registerExternalProperties(DynamicPropertyRegistry registry) {
    registry.add("external.card-base-url",
            () -> "http://" + MOCK_CARD.getHost() + ":" + MOCK_CARD.getMappedPort(8081));
    registry.add("external.bank-base-url",
            () -> "http://" + MOCK_BANK.getHost() + ":" + MOCK_BANK.getMappedPort(8082));
    registry.add("external.erp-base-url",
            () -> "http://" + MOCK_ERP.getHost() + ":" + MOCK_ERP.getMappedPort(8083));
}
```

---

## 4. 설계 예제 (실제 구현은 `MockServerTestSupport`)

아래 코드는 `mock-card`, `mock-bank`, `mock-erp` 컨테이너 구성과 6종 장애 모드(`DUPLICATE`, `WRONG_BILL`, `DELAY`, `NO_RESPONSE`, `BANK_RECORD_DIFF`, `FAILURE`) 흐름을 설명하기 위한 **참고용 설계 예제**입니다.

> **예제 클래스 및 의존성 한계 안내**:
> - 이 예제는 독립 설명용으로 `PostgreSQLContainer`를 사용하지만, 실제 `backend/build.gradle`에는 `org.testcontainers:postgresql` 의존성을 추가하지 않았습니다.
> - 저장소의 실제 통합 테스트 기반 클래스인 `backend/src/test/java/com/cardsettlement/support/MockServerTestSupport.java`는 별도 의존성 없이 `GenericContainer<>("postgres:16-alpine")`를 사용합니다. 실제 테스트를 추가할 때는 이 예제를 그대로 복사하지 말고 `MockServerTestSupport`를 상속·참조하세요.
> - 테스트 코드가 저장소 루트 하위의 `backend` 모듈에서 실행된다고 가정하여 `../infra/postgres/init/01-init-mock-dbs.sh` 경로를 참조합니다.

```java
package com.cardsettlement.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

@Testcontainers
class ExternalMockServersTestcontainersExample {

    private static final Network NETWORK = Network.newNetwork();

    private static final Path POSTGRES_INIT_SCRIPT = Path.of("../infra/postgres/init/01-init-mock-dbs.sh")
            .toAbsolutePath().normalize();

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:16-alpine"))
            .withNetwork(NETWORK)
            .withNetworkAliases("postgres-db")
            .withDatabaseName("postgres")
            .withUsername("postgres")
            .withPassword("test_pg_superuser")
            .withEnv("MOCK_CARD_DB", "mock_card")
            .withEnv("MOCK_CARD_DB_USER", "mock_card")
            .withEnv("MOCK_CARD_DB_PASSWORD", "test_card_pw")
            .withEnv("MOCK_BANK_DB", "mock_bank")
            .withEnv("MOCK_BANK_DB_USER", "mock_bank")
            .withEnv("MOCK_BANK_DB_PASSWORD", "test_bank_pw")
            .withEnv("MOCK_ERP_DB", "mock_erp")
            .withEnv("MOCK_ERP_DB_USER", "mock_erp")
            .withEnv("MOCK_ERP_DB_PASSWORD", "test_erp_pw")
            .withCopyFileToContainer(
                    MountableFile.forHostPath(POSTGRES_INIT_SCRIPT, 0755),
                    "/docker-entrypoint-initdb.d/01-init-mock-dbs.sh");

    @Container
    static final GenericContainer<?> MOCK_CARD = new GenericContainer<>(
            DockerImageName.parse(System.getProperty("mock.card.image", "card-settlement/mock-card:local")))
            .withNetwork(NETWORK)
            .withNetworkAliases("mock-card")
            .withExposedPorts(8081)
            .withEnv("MOCK_CARD_PORT", "8081")
            .withEnv("MOCK_CARD_DB_URL", "jdbc:postgresql://postgres-db:5432/mock_card")
            .withEnv("MOCK_CARD_DB_USER", "mock_card")
            .withEnv("MOCK_CARD_DB_PASSWORD", "test_card_pw")
            .dependsOn(POSTGRES)
            .waitingFor(Wait.forHttp("/actuator/health")
                    .forPort(8081)
                    .forStatusCode(200)
                    .forResponsePredicate(body -> body.contains("\"UP\""))
                    .withStartupTimeout(Duration.ofSeconds(90)));

    @Container
    static final GenericContainer<?> MOCK_BANK = new GenericContainer<>(
            DockerImageName.parse(System.getProperty("mock.bank.image", "card-settlement/mock-bank:local")))
            .withNetwork(NETWORK)
            .withNetworkAliases("mock-bank")
            .withExposedPorts(8082)
            .withEnv("MOCK_BANK_PORT", "8082")
            .withEnv("MOCK_BANK_DB_URL", "jdbc:postgresql://postgres-db:5432/mock_bank")
            .withEnv("MOCK_BANK_DB_USER", "mock_bank")
            .withEnv("MOCK_BANK_DB_PASSWORD", "test_bank_pw")
            .dependsOn(POSTGRES)
            .waitingFor(Wait.forHttp("/actuator/health")
                    .forPort(8082)
                    .forStatusCode(200)
                    .forResponsePredicate(body -> body.contains("\"UP\""))
                    .withStartupTimeout(Duration.ofSeconds(90)));

    @Container
    static final GenericContainer<?> MOCK_ERP = new GenericContainer<>(
            DockerImageName.parse(System.getProperty("mock.erp.image", "card-settlement/mock-erp:local")))
            .withNetwork(NETWORK)
            .withNetworkAliases("mock-erp")
            .withExposedPorts(8083)
            .withEnv("MOCK_ERP_PORT", "8083")
            .withEnv("MOCK_ERP_DB_URL", "jdbc:postgresql://postgres-db:5432/mock_erp")
            .withEnv("MOCK_ERP_DB_USER", "mock_erp")
            .withEnv("MOCK_ERP_DB_PASSWORD", "test_erp_pw")
            .dependsOn(POSTGRES)
            .waitingFor(Wait.forHttp("/actuator/health")
                    .forPort(8083)
                    .forStatusCode(200)
                    .forResponsePredicate(body -> body.contains("\"UP\""))
                    .withStartupTimeout(Duration.ofSeconds(90)));

    private final RestTemplate rest = new RestTemplate();

    @DynamicPropertySource
    static void registerExternalUrls(DynamicPropertyRegistry registry) {
        registry.add("external.card-base-url", ExternalMockServersTestcontainersExample::cardBaseUrl);
        registry.add("external.bank-base-url", ExternalMockServersTestcontainersExample::bankBaseUrl);
        registry.add("external.erp-base-url", ExternalMockServersTestcontainersExample::erpBaseUrl);
    }

    static String cardBaseUrl() {
        return "http://" + MOCK_CARD.getHost() + ":" + MOCK_CARD.getMappedPort(8081);
    }

    static String bankBaseUrl() {
        return "http://" + MOCK_BANK.getHost() + ":" + MOCK_BANK.getMappedPort(8082);
    }

    static String erpBaseUrl() {
        return "http://" + MOCK_ERP.getHost() + ":" + MOCK_ERP.getMappedPort(8083);
    }

    @AfterEach
    void resetAllSimModes() {
        rest.postForEntity(cardBaseUrl() + "/sim/mode", Map.of("mode", "NORMAL"), Map.class);
        rest.postForEntity(bankBaseUrl() + "/sim/mode", Map.of("mode", "NORMAL"), Map.class);
        rest.postForEntity(erpBaseUrl() + "/sim/mode", Map.of("mode", "NORMAL"), Map.class);
    }

    @AfterAll
    static void closeNetwork() {
        // @Container 컨테이너는 @Testcontainers가 자동 정지·삭제하며, 공유 Network는 명시적으로 닫는다.
        NETWORK.close();
    }

    @Test
    void cardNormalAndFaultModesWorkEndToEnd() {
        // 1) 거래 승인 발생 (IF-SIM-002)
        ResponseEntity<Map> created = rest.postForEntity(
                cardBaseUrl() + "/sim/transactions",
                Map.of(
                        "transactionType", "APPROVAL",
                        "cardRefNo", "C01-0000000007",
                        "merchantName", "테스트식당",
                        "totalAmount", 55000,
                        "transactedAt", "2026-11-15T12:00:00+09:00"
                ),
                Map.class);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 2) DUPLICATE 모드 전환 -> 거래 조회(registered_at 기준) 시 중복 포함 응답 확인
        rest.postForEntity(cardBaseUrl() + "/sim/mode", Map.of("mode", "DUPLICATE"), Map.class);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);
        Map dupResp = rest.getForObject(
                cardBaseUrl() + "/transactions?from=" + now.minusMinutes(5)
                        + "&to=" + now.plusMinutes(5) + "&page=1&size=20",
                Map.class);
        assertThat(((List<?>) dupResp.get("items")).size()).isGreaterThanOrEqualTo(2);

        // 3) WRONG_BILL 모드 전환 -> 청구서 금액 +10,000원 차이 확인
        rest.postForEntity(cardBaseUrl() + "/sim/mode",
                Map.of("mode", "WRONG_BILL", "diffAmount", 10000, "cardCompanyCode", "C01"),
                Map.class);
        Map billResp = rest.getForObject(cardBaseUrl() + "/bills?month=2026-11", Map.class);
        List<Map<String, Object>> billItems = (List<Map<String, Object>>) billResp.get("items");
        Map<String, Object> c01Bill = billItems.stream()
                .filter(item -> "C01".equals(item.get("cardCompanyCode")))
                .findFirst().orElseThrow();
        assertThat(((Number) c01Bill.get("billTotalAmount")).longValue()).isEqualTo(65000L);
    }

    @Test
    void bankNormalAndFaultModesWorkEndToEnd() {
        String transferNo = "TR20261209000001";
        Map<String, Object> body = Map.of(
                "transferNo", transferNo,
                "withdrawBankCode", "999",
                "withdrawAccountNo", "100-000-000001",
                "depositBankCode", "004",
                "depositAccountNo", "110-123-456789",
                "depositHolderName", "신한카드",
                "amount", 55000
        );

        // 1) DELAY 모드 (500ms 지연 후 정상 처리)
        rest.postForEntity(bankBaseUrl() + "/sim/mode",
                Map.of("mode", "DELAY", "delayMillis", 500), Map.class);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", transferNo);
        headers.set("X-Trace-Id", UUID.randomUUID().toString());
        ResponseEntity<Map> delayed = rest.postForEntity(
                bankBaseUrl() + "/transfers", new HttpEntity<>(body, headers), Map.class);
        assertThat(delayed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(delayed.getBody().get("status")).isEqualTo("DONE");

        // 2) NO_RESPONSE 모드 -> 짧은 readTimeout으로 타임아웃 재현 후 단건 재조회로 DONE 확인
        String unknownNo = "TR20261209000002";
        rest.postForEntity(bankBaseUrl() + "/sim/mode",
                Map.of("mode", "NO_RESPONSE", "delayMillis", 2000), Map.class);
        SimpleClientHttpRequestFactory shortFactory = new SimpleClientHttpRequestFactory();
        shortFactory.setConnectTimeout(1000);
        shortFactory.setReadTimeout(300);
        RestTemplate shortTimeoutRest = new RestTemplate(shortFactory);

        HttpHeaders h2 = new HttpHeaders();
        h2.setContentType(MediaType.APPLICATION_JSON);
        h2.set("Idempotency-Key", unknownNo);
        Map<String, Object> body2 = Map.of(
                "transferNo", unknownNo,
                "withdrawBankCode", "999",
                "withdrawAccountNo", "100-000-000001",
                "depositBankCode", "004",
                "depositAccountNo", "110-123-456789",
                "depositHolderName", "신한카드",
                "amount", 33000
        );
        try {
            shortTimeoutRest.postForEntity(
                    bankBaseUrl() + "/transfers", new HttpEntity<>(body2, h2), Map.class);
        } catch (ResourceAccessException expectedTimeout) {
            // 클라이언트는 타임아웃(UNKNOWN), 모의 은행 DB에는 이미 저장 완료
        }
        rest.postForEntity(bankBaseUrl() + "/sim/mode", Map.of("mode", "NORMAL"), Map.class);
        Map inquired = rest.getForObject(bankBaseUrl() + "/transfers/" + unknownNo, Map.class);
        assertThat(inquired.get("status")).isEqualTo("DONE");

        // 3) BANK_RECORD_DIFF 모드 -> 일자별 조회(IF-BANK-003)에서 +5,000원 불일치 확인
        rest.postForEntity(bankBaseUrl() + "/sim/mode",
                Map.of("mode", "BANK_RECORD_DIFF", "diffAmount", 5000, "transferNo", transferNo),
                Map.class);
        String today = LocalDate.now().toString();
        Map daily = rest.getForObject(
                bankBaseUrl() + "/transfers?date=" + today + "&withdrawAccountNo=100-000-000001",
                Map.class);
        List<Map<String, Object>> items = (List<Map<String, Object>>) daily.get("items");
        Map<String, Object> target = items.stream()
                .filter(item -> transferNo.equals(item.get("transferNo")))
                .findFirst().orElseThrow();
        assertThat(((Number) target.get("amount")).longValue()).isEqualTo(60000L);
    }

    @Test
    void erpFailureAndIdempotentReplayWorkEndToEnd() {
        String entryNo = "JE20261209000001";
        Map<String, Object> journal = Map.of(
                "entryNo", entryNo,
                "entryType", "NORMAL",
                "entryDate", "2026-12-09",
                "accountingMonth", "2026-12",
                "lines", List.of(
                        Map.of("lineNo", 1, "accountCode", "51100", "debitCredit", "D", "amount", 55000, "departmentCode", "D110"),
                        Map.of("lineNo", 2, "accountCode", "21100", "debitCredit", "C", "amount", 55000, "departmentCode", "D110")
                )
        );
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", entryNo);

        // 1) FAILURE 모드 -> 503 ERP_UNAVAILABLE
        rest.postForEntity(erpBaseUrl() + "/sim/mode", Map.of("mode", "FAILURE"), Map.class);
        try {
            rest.postForEntity(erpBaseUrl() + "/journals", new HttpEntity<>(journal, headers), Map.class);
            throw new AssertionError("503 예외가 발생해야 합니다.");
        } catch (HttpStatusCodeException ex) {
            assertThat(ex.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }

        // 2) NORMAL 복구 -> 최초 수신(200) 및 동일 전표 재전송(Idempotent-Replayed: true, requestCount=2)
        rest.postForEntity(erpBaseUrl() + "/sim/mode", Map.of("mode", "NORMAL"), Map.class);
        ResponseEntity<Map> first = rest.postForEntity(
                erpBaseUrl() + "/journals", new HttpEntity<>(journal, headers), Map.class);
        ResponseEntity<Map> replay = rest.postForEntity(
                erpBaseUrl() + "/journals", new HttpEntity<>(journal, headers), Map.class);
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(replay.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");

        Map listResp = rest.getForObject(erpBaseUrl() + "/sim/journals?entryNo=" + entryNo, Map.class);
        List<Map<String, Object>> items = (List<Map<String, Object>>) listResp.get("items");
        assertThat(items).hasSize(1);
        assertThat(((Number) items.get(0).get("requestCount")).intValue()).isEqualTo(2);
    }
}
```

---

## 5. 리소스 정리 및 주의사항
- **자동 정리**: `@Testcontainers` + `@Container`로 선언된 컨테이너는 테스트 클래스 종료 시 자동 정지·삭제되며, 비정상 종료 시에도 Testcontainers Ryuk 컨테이너가 잔존 컨테이너·네트워크를 회수합니다. 공유 `Network`는 `@AfterAll`에서 `NETWORK.close()`로 정리합니다.
- **기존 개발 DB 보호**: Testcontainers는 완전히 격리된 임시 컨테이너와 익명 볼륨을 사용하므로, `docker-compose.yml` 기준 로컬 개발용 `oracle-db`(`ORACLE_PORT`, 기본 `1521`) 및 `postgres-db`(`POSTGRES_PORT`, 기본 `5432`) 컨테이너·볼륨에 영향을 주지 않습니다.
- **인증 헤더 주의**: 컨테이너에 직접 HTTP 호출(`http://localhost:<mappedPort>`)할 때는 Nginx를 거치지 않으므로 `/sim/**`에 Basic Auth 헤더가 필요하지 않습니다. Nginx를 경유하는 E2E 테스트에서만 Basic Auth를 첨부합니다.
