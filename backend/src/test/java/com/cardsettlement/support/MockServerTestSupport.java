package com.cardsettlement.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestTemplate;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.MountableFile;

import com.github.dockerjava.api.exception.NotFoundException;

import com.cardsettlement.card.dto.CardTransactionItem;
import com.cardsettlement.card.dto.CardTransactionPage;
import com.cardsettlement.card.dto.CollectResult;
import com.cardsettlement.card.service.CardTransactionCollectService;
import com.cardsettlement.recon.dto.BankTransferListResponse;
import com.cardsettlement.recon.dto.CardBillResponse;

/**
 * 모의 카드사(mock-card), 모의 은행(mock-bank), 모의 ERP(mock-erp) 이미지를 PostgreSQL과 함께 컨테이너로 띄우고 메인 서버가 그 주소로 부름.
 * 이미지는 CI가 저장소의 모의 서버로 빌드한 card-settlement/mock-*:local. 이체 상태와 이력 조회는 TransferTestSupport와 같은 모양.
 */
@AutoConfigureMockMvc
public abstract class MockServerTestSupport extends OracleTestSupport {

    protected static final String WITHDRAW_ACCOUNT_NO = "100-000-000001";
    private static final String CARD_IMAGE = "card-settlement/mock-card:local";
    private static final String BANK_IMAGE = "card-settlement/mock-bank:local";
    private static final String ERP_IMAGE = "card-settlement/mock-erp:local";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    protected static final Instant BASE_TIME = Instant.parse("2026-12-08T01:00:00Z");

    private static final Network NETWORK = Network.newNetwork();
    private static final String CARD_DB_PASSWORD = "test_card_pw";
    private static final String BANK_DB_PASSWORD = "test_bank_pw";
    private static final String ERP_DB_PASSWORD = "test_erp_pw";

    // 운영과 같은 초기화 스크립트로 모의 서버별 DB와 계정을 만듦. 세 DB 값이 모두 있어야 스크립트가 끝까지 돎
    private static final GenericContainer<?> POSTGRES = new GenericContainer<>("postgres:16-alpine")
            .withNetwork(NETWORK)
            .withNetworkAliases("postgres-db")
            .withEnv("POSTGRES_PASSWORD", "test_pg_superuser")
            .withEnv("MOCK_CARD_DB", "mock_card")
            .withEnv("MOCK_CARD_DB_USER", "mock_card")
            .withEnv("MOCK_CARD_DB_PASSWORD", CARD_DB_PASSWORD)
            .withEnv("MOCK_BANK_DB", "mock_bank")
            .withEnv("MOCK_BANK_DB_USER", "mock_bank")
            .withEnv("MOCK_BANK_DB_PASSWORD", BANK_DB_PASSWORD)
            .withEnv("MOCK_ERP_DB", "mock_erp")
            .withEnv("MOCK_ERP_DB_USER", "mock_erp")
            .withEnv("MOCK_ERP_DB_PASSWORD", ERP_DB_PASSWORD)
            .withCopyFileToContainer(MountableFile.forHostPath(
                            Path.of("../infra/postgres/init/01-init-mock-dbs.sh").toAbsolutePath().normalize(), 0755),
                    "/docker-entrypoint-initdb.d/01-init-mock-dbs.sh")
            // 초기화 스크립트 뒤 재시작까지 끝나야 접속 가능. 준비 완료 로그가 두 번 찍힘
            .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2)
                    .withStartupTimeout(Duration.ofSeconds(120)));

    protected static final GenericContainer<?> MOCK_CARD = new GenericContainer<>(CARD_IMAGE)
            .withNetwork(NETWORK)
            .withNetworkAliases("mock-card")
            .withExposedPorts(8081)
            .withEnv("MOCK_CARD_DB_URL", "jdbc:postgresql://postgres-db:5432/mock_card")
            .withEnv("MOCK_CARD_DB_USER", "mock_card")
            .withEnv("MOCK_CARD_DB_PASSWORD", CARD_DB_PASSWORD)
            .withEnv("TZ", "Asia/Seoul")
            .dependsOn(POSTGRES)
            .waitingFor(Wait.forHttp("/actuator/health").forPort(8081).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(120)));

    protected static final GenericContainer<?> MOCK_BANK = new GenericContainer<>(BANK_IMAGE)
            .withNetwork(NETWORK)
            .withNetworkAliases("mock-bank")
            .withExposedPorts(8082)
            .withEnv("MOCK_BANK_DB_URL", "jdbc:postgresql://postgres-db:5432/mock_bank")
            .withEnv("MOCK_BANK_DB_USER", "mock_bank")
            .withEnv("MOCK_BANK_DB_PASSWORD", BANK_DB_PASSWORD)
            .withEnv("TZ", "Asia/Seoul")
            .dependsOn(POSTGRES)
            .waitingFor(Wait.forHttp("/actuator/health").forPort(8082).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(120)));

    protected static final GenericContainer<?> MOCK_ERP = new GenericContainer<>(ERP_IMAGE)
            .withNetwork(NETWORK)
            .withNetworkAliases("mock-erp")
            .withExposedPorts(8083)
            .withEnv("MOCK_ERP_DB_URL", "jdbc:postgresql://postgres-db:5432/mock_erp")
            .withEnv("MOCK_ERP_DB_USER", "mock_erp")
            .withEnv("MOCK_ERP_DB_PASSWORD", ERP_DB_PASSWORD)
            .withEnv("TZ", "Asia/Seoul")
            .dependsOn(POSTGRES)
            .waitingFor(Wait.forHttp("/actuator/health").forPort(8083).forStatusCode(200)
                    .withStartupTimeout(Duration.ofSeconds(120)));

    private static final RestTemplate REST = new RestTemplate();

    private static final AtomicInteger APPROVAL_SEQ = new AtomicInteger();

    static {
        requireLocalImage(CARD_IMAGE, "./mock-card");
        requireLocalImage(BANK_IMAGE, "./mock-bank");
        requireLocalImage(ERP_IMAGE, "./mock-erp");
        MOCK_CARD.start();
        MOCK_BANK.start();
        MOCK_ERP.start();
    }

    /**
     * 이미지가 없으면 Docker Hub에서 받으려다 엉뚱한 오류로 실패함. 건너뛰지 않고 빌드 명령을 알려 주며 실패시킴.
     * 건너뛰면 CI 이미지 빌드가 깨졌을 때도 통과로 보여 증명이 사라짐
     */
    private static void requireLocalImage(String image, String sourceDir) {
        try {
            DockerClientFactory.instance().client().inspectImageCmd(image).exec();
        } catch (NotFoundException e) {
            throw new IllegalStateException("모의 서버 이미지 " + image + " 없음. 저장소 루트에서 먼저 실행: docker build -t "
                    + image + " " + sourceDir, e);
        }
    }

    @Autowired
    protected TestClock clock;

    @Autowired
    protected JdbcTemplate appJdbc;

    @DynamicPropertySource
    static void mockServerUrls(DynamicPropertyRegistry registry) {
        registry.add("external.card-base-url", MockServerTestSupport::cardBaseUrl);
        registry.add("external.bank-base-url", MockServerTestSupport::bankBaseUrl);
        registry.add("external.erp-base-url", MockServerTestSupport::erpBaseUrl);
    }

    // 카드사 모드는 서버 전체에 걸려 다음 테스트의 수신과 청구에 남지 않게 되돌림
    @AfterEach
    void resetCardMode() {
        cardMode("NORMAL", null, null);
    }

    protected static String cardBaseUrl() {
        return "http://" + MOCK_CARD.getHost() + ":" + MOCK_CARD.getMappedPort(8081);
    }

    protected static String bankBaseUrl() {
        return "http://" + MOCK_BANK.getHost() + ":" + MOCK_BANK.getMappedPort(8082);
    }

    protected static String erpBaseUrl() {
        return "http://" + MOCK_ERP.getHost() + ":" + MOCK_ERP.getMappedPort(8083);
    }

    /**
     * 모의 카드사 장애 모드(IF-SIM-001). NORMAL, DUPLICATE(내역 응답에 같은 거래 두 번), WRONG_BILL(청구액에 차액)
     */
    protected static void cardMode(String mode, Long diffAmount, String cardCompanyCode) {
        Map<String, Object> body = new HashMap<>();
        body.put("mode", mode);
        body.put("diffAmount", diffAmount);
        body.put("cardCompanyCode", cardCompanyCode);
        REST.postForEntity(cardBaseUrl() + "/sim/mode", body, Map.class);
    }

    /**
     * 모의 카드사에 승인 거래를 발생시킴(IF-SIM-002). 카드사 등록 일시는 모의 카드사의 실제 현재 시각
     */
    protected static CardTransactionItem cardApproval(String cardRefNo, String approvalNo, long totalAmount,
                                                      OffsetDateTime transactedAt) {
        Map<String, Object> body = new HashMap<>();
        body.put("transactionType", "APPROVAL");
        body.put("cardRefNo", cardRefNo);
        body.put("approvalNo", approvalNo);
        body.put("totalAmount", BigDecimal.valueOf(totalAmount));
        body.put("merchantName", "모의카드사테스트가맹점");
        body.put("transactedAt", transactedAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        return REST.postForObject(cardBaseUrl() + "/sim/transactions", body, SimTransaction.class).item();
    }

    /**
     * 전액 취소. 취소 일시를 주지 않으면 모의 카드사의 현재 시각이 되어 청구월이 원 승인과 달라짐
     */
    protected static CardTransactionItem cardCancel(String cardRefNo, String approvalNo, OffsetDateTime transactedAt) {
        Map<String, Object> body = new HashMap<>();
        body.put("transactionType", "CANCEL");
        body.put("cardRefNo", cardRefNo);
        body.put("approvalNo", approvalNo);
        body.put("transactedAt", transactedAt.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        return REST.postForObject(cardBaseUrl() + "/sim/transactions", body, SimTransaction.class).item();
    }

    /**
     * 모의 카드사가 실제로 보내는 내역 응답(IF-CARD-001). 메인 서버를 거치지 않고 카드사 쪽 응답을 직접 확인
     */
    protected static List<CardTransactionItem> cardTransactions(OffsetDateTime from, OffsetDateTime to) {
        // RestTemplate은 '+09:00'의 '+'를 인코딩하지 않아 모의 카드사에서 공백이 됨. UTC(Z)로 보냄
        return REST.getForObject(cardBaseUrl() + "/transactions?from={from}&to={to}&page=1&size=1000",
                CardTransactionPage.class, from.withOffsetSameInstant(ZoneOffset.UTC).toString(),
                to.withOffsetSameInstant(ZoneOffset.UTC).toString()).items();
    }

    /**
     * 모의 카드사가 실제로 보내는 월 청구 총액(IF-CARD-002)
     */
    protected static CardBillResponse cardBills(String month) {
        return REST.getForObject(cardBaseUrl() + "/bills?month={month}", CardBillResponse.class, month);
    }

    /**
     * 테스트끼리 겹치지 않는 승인번호. 모의 카드사 DB는 테스트 실행 동안 하나라 앞 테스트의 거래가 남아 있음
     */
    protected static String newApprovalNo(String prefix) {
        return prefix + String.format("%06d%03d", System.currentTimeMillis() % 1_000_000, APPROVAL_SEQ.incrementAndGet());
    }

    /**
     * 모의 카드사는 실제 시각으로 등록 일시를 남기므로 수신 조회 끝(to)을 지금으로 맞춤.
     * 조회 시작은 우리가 저장한 등록 일시 최댓값 − 5분이라, 다른 테스트가 미래 일시를 남겼으면 방금 만든 거래를 못 받음
     */
    protected void alignClockToNow() {
        Instant now = Instant.now();
        LocalDateTime maxRegisteredAt = ownerJdbc().queryForObject(
                "SELECT MAX(registered_at) FROM card_transaction", LocalDateTime.class);
        if (maxRegisteredAt != null) {
            assertThat(maxRegisteredAt)
                    .as("card_transaction에 지금보다 늦은 등록 일시가 있어 수신 구간이 방금 만든 거래보다 뒤에서 시작함")
                    .isBeforeOrEqualTo(LocalDateTime.ofInstant(now, KST));
        }
        clock.setInstant(now);
    }

    protected CollectResult collectNow(CardTransactionCollectService collectService, String requestedBy) {
        alignClockToNow();
        return collectService.collect(requestedBy);
    }

    public record SimTransaction(CardTransactionItem item) {
    }

    /**
     * 모의 은행 장애 모드(IF-SIM-001). 서버 전체에 걸리므로 테스트가 끝나면 NORMAL로 되돌림.
     */
    protected static void bankMode(String mode, Integer delayMillis, Long diffAmount, String transferNo) {
        Map<String, Object> body = new HashMap<>();
        body.put("mode", mode);
        body.put("delayMillis", delayMillis);
        body.put("diffAmount", diffAmount);
        body.put("transferNo", transferNo);
        REST.postForEntity(bankBaseUrl() + "/sim/mode", body, Map.class);
    }

    protected static void bankNormal() {
        bankMode("NORMAL", null, null, null);
    }

    /**
     * 은행이 그 날 출금 계좌에서 실제로 처리한 이체 내역(IF-BANK-003). 출금이 몇 번 나갔는지 은행 쪽 기록으로 셈.
     */
    protected static List<BankTransferListResponse.Item> bankTransfersOn(LocalDate date) {
        BankTransferListResponse response = REST.getForObject(
                bankBaseUrl() + "/transfers?date={date}&withdrawAccountNo={account}",
                BankTransferListResponse.class, date.toString(), WITHDRAW_ACCOUNT_NO);
        return response.items();
    }

    /**
     * 이 이체번호의 은행 처리 내역. 자정을 사이에 두고 처리됐을 수 있어 어제와 오늘 내역을 함께 봄
     */
    protected static List<BankTransferListResponse.Item> bankRecords(String transferNo) {
        LocalDate today = bankToday();
        return Stream.of(today.minusDays(1), today)
                .flatMap(date -> bankTransfersOn(date).stream())
                .filter(item -> item.transferNo().equals(transferNo))
                .toList();
    }

    /**
     * 모의 ERP 장애 모드(IF-SIM-001). NORMAL, FAILURE(503)
     */
    protected static void erpMode(String mode) {
        REST.postForEntity(erpBaseUrl() + "/sim/mode", Map.of("mode", mode), Map.class);
    }

    /**
     * 모의 ERP가 저장한 전표(IF-SIM-005). requestCount는 같은 전표번호로 받은 요청 수
     */
    protected static List<ErpJournal> erpJournals(String entryNo) {
        ErpJournalList response = REST.getForObject(erpBaseUrl() + "/sim/journals?entryNo={entryNo}",
                ErpJournalList.class, entryNo);
        return response.items();
    }

    public record ErpJournal(String entryNo, String entryType, String receivedAt, Integer requestCount) {
    }

    public record ErpJournalList(List<ErpJournal> items) {
    }

    protected static BigDecimal bankAmount(String transferNo) {
        return bankRecords(transferNo).stream().map(BankTransferListResponse.Item::amount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * 모의 은행은 실제 시각으로 처리일을 남김. 은행 내역은 TestClock이 아니라 오늘 날짜로 조회
     */
    protected static LocalDate bankToday() {
        return LocalDate.now(KST);
    }

    /**
     * 우리 요청일과 은행 처리일이 같은 날이어야 하는 테스트용. 자정 30초 전부터는 자정이 지날 때까지 기다림
     */
    protected static void awaitAwayFromMidnight() throws InterruptedException {
        LocalTime now = LocalTime.now(KST);
        if (now.isAfter(LocalTime.of(23, 59, 30))) {
            Thread.sleep(Duration.between(now, LocalTime.MAX).toMillis() + 2_000);
        }
    }

    protected String transferStatus(String transferNo) {
        return appJdbc.queryForObject("SELECT transfer_status FROM payment_transfer WHERE transfer_no = ?",
                String.class, transferNo);
    }

    protected String awaitStatus(String transferNo, String expected) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        String current = transferStatus(transferNo);
        while (!expected.equals(current) && System.nanoTime() < deadline) {
            Thread.sleep(50);
            current = transferStatus(transferNo);
        }
        return current;
    }

    protected List<String> histories(String transferNo) {
        return appJdbc.query("SELECT h.event_type, h.from_status, h.to_status, h.inquiry_seq, h.http_status, "
                        + "h.bank_result_code FROM payment_transfer_history h JOIN payment_transfer t "
                        + "ON t.payment_transfer_id = h.payment_transfer_id WHERE t.transfer_no = ? "
                        + "ORDER BY h.occurred_at, h.transfer_history_id",
                (rs, i) -> rs.getString(1) + " " + rs.getString(2) + "→" + rs.getString(3) + " "
                        + rs.getObject(4) + " " + rs.getObject(5) + " " + rs.getString(6),
                transferNo);
    }

    public interface Call {
        Object run(int index) throws Exception;
    }

    /**
     * 실제 스레드 n개를 한꺼번에 출발시킴. 결과는 반환값 또는 던진 예외.
     */
    protected static List<Object> runConcurrently(int n, Call call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return call.run(index);
                    } catch (Exception e) {
                        return e;
                    }
                }));
            }
            ready.await(10, TimeUnit.SECONDS);
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
