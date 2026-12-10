package com.cardsettlement.card.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import com.cardsettlement.card.dto.CardTransactionItem;
import com.cardsettlement.card.dto.CollectResult;
import com.cardsettlement.support.MockServerTestSupport;

/**
 * 카드 내역 중복 수신을 실제 모의 카드사(mock-card 컨테이너)의 DUPLICATE 모드로 증명.
 * 카드사가 정말 두 번 보내는지 먼저 직접 확인한 뒤 우리 저장 건수를 봄.
 */
class CardTransactionCollectMockCardTest extends MockServerTestSupport {

    private static final SingleConnectionDataSource OWNER_DATA_SOURCE =
            new SingleConnectionDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD, true);
    private static final JdbcTemplate OWNER_JDBC = new JdbcTemplate(OWNER_DATA_SOURCE);
    private static final String CREATED_BY = "TEST-MC-COLLECT";
    private static final String CREATED_BY_NO_UNIQUE = "TEST-MC-NOUK";
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    @Autowired
    CardTransactionCollectService collectService;

    @BeforeEach
    void setUp() {
        cardMode("NORMAL", null, null);
    }

    @AfterAll
    static void deleteCreatedData() {
        try {
            OWNER_JDBC.update("DELETE FROM card_transaction WHERE created_by IN (?, ?)", CREATED_BY, CREATED_BY_NO_UNIQUE);
        } finally {
            OWNER_DATA_SOURCE.destroy();
        }
    }

    @Test
    @DisplayName("[11장 실제 모의 카드사] DUPLICATE 모드로 같은 내역이 응답에 두 번 와도 내역마다 1건만 저장된다")
    void duplicateModeSavesOnce() {
        List<String> approvalNos = threeTransactions("MCD");
        cardMode("DUPLICATE", null, null);
        assertSentTwice(approvalNos);

        collectNow(collectService, CREATED_BY);

        assertThat(rowCounts(approvalNos)).containsExactly(1, 1, 1);
    }

    @Test
    @DisplayName("[11장 실제 모의 카드사] DUPLICATE 모드에서 10곳이 동시에 수신해도 내역마다 1건만 저장된다")
    void concurrentCollectWithDuplicateModeSavesOnce() throws Exception {
        List<String> approvalNos = threeTransactions("MCC");
        cardMode("DUPLICATE", null, null);
        assertSentTwice(approvalNos);

        alignClockToNow();
        List<Object> results = collectConcurrently(10);

        assertThat(results).allSatisfy(r -> assertThat(r).isInstanceOf(CollectResult.class));
        assertThat(rowCounts(approvalNos)).containsExactly(1, 1, 1);
    }

    @Test
    @DisplayName("(카드사, 승인번호, 구분) UNIQUE를 빼면 DUPLICATE 모드 응답이 내역마다 2건씩 저장된다 (보호 장치를 뺀 경우)")
    void withoutUniqueConstraintDuplicateModeSavesTwice() {
        List<String> approvalNos = threeTransactions("MCU");
        cardMode("DUPLICATE", null, null);
        OWNER_JDBC.execute("ALTER TABLE card_transaction DROP CONSTRAINT uk_card_transaction");
        try {
            collectNow(collectService, CREATED_BY_NO_UNIQUE);

            assertThat(rowCounts(approvalNos)).containsExactly(2, 2, 2);
        } finally {
            // UNIQUE 없이 들어간 행은 이 표시로만 들어감. 지워야 제약을 다시 걸 수 있음
            OWNER_JDBC.update("DELETE FROM card_transaction WHERE created_by = ?", CREATED_BY_NO_UNIQUE);
            OWNER_JDBC.execute("ALTER TABLE card_transaction ADD CONSTRAINT uk_card_transaction "
                    + "UNIQUE (card_company_code, approval_no, transaction_type)");
        }
    }

    // 승인 2건(C01, C02)과 그중 1건의 취소. 반환은 승인번호, 승인번호, 취소의 승인번호 순
    private static List<String> threeTransactions(String prefix) {
        OffsetDateTime transactedAt = OffsetDateTime.now(KST).minusMinutes(10);
        String c01 = cardApproval("C01-0000000007", newApprovalNo(prefix), 33_000L, transactedAt).approvalNo();
        String c02 = cardApproval("C02-0000000001", newApprovalNo(prefix), 11_000L, transactedAt).approvalNo();
        cardCancel("C01-0000000007", c01, transactedAt.plusMinutes(5));
        return List.of(c01 + "|APPROVAL", c02 + "|APPROVAL", c01 + "|CANCEL");
    }

    // 메인 서버를 거치지 않고 모의 카드사 응답을 직접 받아, 실제로 두 번씩 보내는지 먼저 확인
    private static void assertSentTwice(List<String> keys) {
        OffsetDateTime now = OffsetDateTime.now(KST);
        List<CardTransactionItem> sent = cardTransactions(now.minusHours(1), now.plusMinutes(1));
        for (String key : keys) {
            assertThat(sent).filteredOn(item -> key.equals(item.approvalNo() + "|" + item.transactionType())).hasSize(2);
        }
    }

    private static List<Integer> rowCounts(List<String> keys) {
        List<Integer> counts = new ArrayList<>();
        for (String key : keys) {
            String[] parts = key.split("\\|");
            counts.add(OWNER_JDBC.queryForObject("SELECT COUNT(*) FROM card_transaction WHERE approval_no = ? "
                    + "AND transaction_type = ?", Integer.class, parts[0], parts[1]));
        }
        return counts;
    }

    private List<Object> collectConcurrently(int threads) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        return collectService.collect(CREATED_BY);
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
