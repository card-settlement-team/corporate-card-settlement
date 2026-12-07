package com.cardsettlement.support;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.cardsettlement.auth.security.JwtTokenProvider;

/**
 * 이체 테스트 공통. 모의 은행(FakeBankServer)을 네트워크 너머에 두고 메인 서버가 실제 HTTP로 부름.
 * 이체 테스트 클래스들이 같은 Spring 컨텍스트를 쓰도록 설정을 여기에만 둠.
 */
@AutoConfigureMockMvc
public abstract class TransferTestSupport extends OracleTestSupport {

    protected static final FakeBankServer BANK = FakeBankServer.start();
    protected static final Instant BASE_TIME = Instant.parse("2026-12-08T01:00:00Z");

    @Autowired
    protected TestClock clock;

    @Autowired
    protected JdbcTemplate appJdbc;

    @Autowired
    protected JwtTokenProvider jwtTokenProvider;

    protected String financeBearer() {
        Long financeId = appJdbc.queryForObject("SELECT member_id FROM member WHERE login_id = 'finance.lee'", Long.class);
        return "Bearer " + jwtTokenProvider.createToken(financeId);
    }

    @DynamicPropertySource
    static void bankUrl(DynamicPropertyRegistry registry) {
        registry.add("external.bank-base-url", BANK::baseUrl);
    }

    protected String transferStatus(String transferNo) {
        return appJdbc.queryForObject("SELECT transfer_status FROM payment_transfer WHERE transfer_no = ?",
                String.class, transferNo);
    }

    /**
     * 은행 요청은 커밋 뒤 다른 스레드에서 돎. 그 상태가 될 때까지 기다림(무응답이면 응답 제한 3초 뒤).
     */
    protected String awaitStatus(String transferNo, String expected) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        String current = transferStatus(transferNo);
        while (!expected.equals(current) && System.nanoTime() < deadline) {
            Thread.sleep(50);
            current = transferStatus(transferNo);
        }
        return current;
    }

    protected int inquiryCount(String transferNo) {
        return appJdbc.queryForObject("SELECT inquiry_count FROM payment_transfer WHERE transfer_no = ?",
                Integer.class, transferNo);
    }

    /**
     * 이력을 발생 순으로 "사건 이전→이후 차수 HTTP 결과코드".
     */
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
