package com.cardsettlement.common.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.support.OracleTestSupport;
import com.cardsettlement.support.TestClock;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 업무 쓰기 대신 테스트 전용 테이블 idem_probe에 INSERT해서 업무가 몇 번 실행·커밋됐는지 셈.
 */
class IdempotencyExecutorTest extends OracleTestSupport {

    private static final long MEMBER_ID = 900001L;
    private static final String LOGIN_ID = "idem.tester";
    private static final String PATH = "/api/claims/15/submit";

    @Autowired
    IdempotencyExecutor executor;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    TestClock clock;

    @Autowired
    ObjectMapper objectMapper;

    @BeforeEach
    void createProbeTableAndMember() {
        // 마이그레이션(OracleTestSupport 초기화) 뒤에 만들어야 함. 먼저 만들면 Flyway가 빈 스키마가 아니라고 멈춤
        JdbcTemplate owner = ownerJdbc();
        if (owner.queryForObject("SELECT COUNT(*) FROM user_tables WHERE table_name = 'IDEM_PROBE'", Integer.class) == 0) {
            owner.execute("CREATE TABLE idem_probe (probe_id NUMBER(19), note VARCHAR2(50))");
            owner.execute("GRANT SELECT, INSERT ON idem_probe TO CCS_APP");
        }
        if (owner.queryForObject("SELECT COUNT(*) FROM member WHERE member_id = ?", Integer.class, MEMBER_ID) == 0) {
            owner.update("INSERT INTO department (department_code, department_name, created_by, updated_by) "
                    + "VALUES ('T900', '테스트부서', 'TEST', 'TEST')");
            owner.update("INSERT INTO member (member_id, login_id, password_hash, member_name, department_code, "
                    + "position_name, created_by, updated_by) VALUES (?, ?, 'x', '테스터', 'T900', '사원', 'TEST', 'TEST')",
                    MEMBER_ID, LOGIN_ID);
        }
        owner.update("DELETE FROM idem_probe");
        owner.update("DELETE FROM idempotency_record WHERE member_id = ?", MEMBER_ID);
    }

    @Test
    @DisplayName("같은 키 요청 10개가 동시에 와도 업무는 한 번만 실행되고, 나머지는 처리 중 또는 처음 응답을 받는다")
    void concurrentSameKeyRunsOnce() throws Exception {
        String key = newKey();
        AtomicInteger executions = new AtomicInteger();

        List<Object> results = runConcurrently(10, () -> executor.execute(request(key, Map.of("claimId", 15)), () -> {
            executions.incrementAndGet();
            insertProbe("submit");
            sleep(300);
            return ResponseEntity.ok(Map.of("claimId", 15, "status", "SUBMITTED"));
        }));

        assertThat(executions).hasValue(1);
        assertThat(probeCount()).isEqualTo(1);
        for (Object result : results) {
            if (result instanceof BusinessException e) {
                assertThat(e.getErrorCode()).isEqualTo(ErrorCode.REQUEST_IN_PROGRESS);
            } else {
                assertThat(bodyJson(result).get("status").asText()).isEqualTo("SUBMITTED");
            }
        }
    }

    @Test
    @DisplayName("(사용자, 멱등키) UNIQUE를 빼면 같은 키 동시 요청 10개가 업무를 10번 실행한다 (보호 장치를 뺀 경우)")
    void withoutUniqueConstraintRunsManyTimes() throws Exception {
        JdbcTemplate owner = ownerJdbc();
        owner.execute("ALTER TABLE idempotency_record DROP CONSTRAINT uk_idempotency_record");
        try {
            String key = newKey();
            AtomicInteger executions = new AtomicInteger();

            runConcurrently(10, () -> executor.execute(request(key, Map.of("claimId", 15)), () -> {
                executions.incrementAndGet();
                insertProbe("submit");
                sleep(300);
                return ResponseEntity.ok(Map.of("claimId", 15));
            }));

            assertThat(executions).hasValue(10);
            assertThat(probeCount()).isEqualTo(10);
        } finally {
            owner.update("DELETE FROM idempotency_record WHERE member_id = ?", MEMBER_ID);
            owner.execute("ALTER TABLE idempotency_record ADD CONSTRAINT uk_idempotency_record UNIQUE (member_id, idempotency_key)");
        }
    }

    @Test
    @DisplayName("완료된 키로 다시 보내면 업무를 다시 하지 않고 처음 상태 코드와 본문을 돌려준다")
    void completedKeyReplaysFirstResponse() {
        String key = newKey();
        AtomicInteger executions = new AtomicInteger();

        ResponseEntity<?> first = executor.execute(request(key, Map.of("cardTransactionIds", List.of(1, 2))), () -> {
            executions.incrementAndGet();
            insertProbe("create");
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("claimId", 15, "claimStatus", "DRAFT"));
        });
        ResponseEntity<?> second = executor.execute(request(key, Map.of("cardTransactionIds", List.of(1, 2))), () -> {
            executions.incrementAndGet();
            return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("claimId", 99));
        });

        assertThat(executions).hasValue(1);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(bodyJson(second)).isEqualTo(bodyJson(first));
        assertThat(probeCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 키에 다른 요청 본문이면 409 IDEMPOTENCY_KEY_REUSED")
    void sameKeyDifferentBodyIsRejected() {
        String key = newKey();
        executor.execute(request(key, Map.of("billingMonth", "2026-11")), () -> ResponseEntity.accepted().build());

        assertThatThrownBy(() -> executor.execute(request(key, Map.of("billingMonth", "2026-10")),
                () -> ResponseEntity.accepted().build()))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    @DisplayName("업무가 4xx로 끝나면 기록을 지워 같은 키로 다시 처리할 수 있다")
    void businessErrorReleasesKey() {
        String key = newKey();

        assertThatThrownBy(() -> executor.execute(request(key, Map.of("claimId", 15)), () -> {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        })).isInstanceOf(BusinessException.class);
        assertThat(recordCount(key)).isZero();

        ResponseEntity<?> retried = executor.execute(request(key, Map.of("claimId", 15)),
                () -> ResponseEntity.ok(Map.of("claimId", 15)));
        assertThat(retried.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("업무가 5xx로 끝나면 업무 쓰기도 롤백되고 기록도 지워진다")
    void serverErrorRollsBackBusinessWriteAndReleasesKey() {
        String key = newKey();

        assertThatThrownBy(() -> executor.execute(request(key, Map.of("claimId", 15)), () -> {
            insertProbe("before-failure");
            throw new IllegalStateException("업무 중 예상하지 못한 오류");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(probeCount()).isZero();
        assertThat(recordCount(key)).isZero();
    }

    @Test
    @DisplayName("처리 중 기록이 30초가 안 됐으면 같은 키 요청은 409 REQUEST_IN_PROGRESS")
    void inProgressWithin30SecondsIsRejected() {
        String key = newKey();
        insertInProgressRecord(key, Map.of("claimId", 15), Duration.ofSeconds(29));

        assertThatThrownBy(() -> executor.execute(request(key, Map.of("claimId", 15)),
                () -> ResponseEntity.ok(Map.of("claimId", 15))))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.REQUEST_IN_PROGRESS);
    }

    @Test
    @DisplayName("서버가 죽어 30초 넘게 남은 처리 중 기록은 같은 키 재요청이 넘겨받아 처리한다")
    void staleInProgressIsTakenOver() {
        String key = newKey();
        insertInProgressRecord(key, Map.of("claimId", 15), Duration.ofSeconds(31));

        ResponseEntity<?> response = executor.execute(request(key, Map.of("claimId", 15)), () -> {
            insertProbe("take-over");
            return ResponseEntity.ok(Map.of("claimId", 15));
        });

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(probeCount()).isEqualTo(1);
        assertThat(appJdbc.queryForObject("SELECT process_status FROM idempotency_record WHERE member_id = ? AND idempotency_key = ?",
                String.class, MEMBER_ID, key)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("느린 요청이 30초를 넘겨 다른 요청이 처리를 넘겨받으면, 느린 요청의 업무 쓰기는 롤백되고 업무는 한 번만 반영된다")
    void slowRequestLosesAfterTakeOver() throws Exception {
        String key = newKey();
        CountDownLatch slowEntered = new CountDownLatch(1);
        CountDownLatch releaseSlow = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();

        Future<?> slow = pool.submit(() -> executor.execute(request(key, Map.of("claimId", 15)), () -> {
            insertProbe("slow");
            slowEntered.countDown();
            await(releaseSlow);
            return ResponseEntity.ok(Map.of("claimId", 15, "by", "slow"));
        }));
        assertThat(slowEntered.await(10, TimeUnit.SECONDS)).isTrue();

        clock.advance(Duration.ofSeconds(31));
        ResponseEntity<?> fast = executor.execute(request(key, Map.of("claimId", 15)), () -> {
            insertProbe("take-over");
            return ResponseEntity.ok(Map.of("claimId", 15, "by", "take-over"));
        });
        releaseSlow.countDown();

        assertThatThrownBy(slow::get).hasCauseInstanceOf(BusinessException.class);
        pool.shutdown();
        assertThat(bodyJson(fast).get("by").asText()).isEqualTo("take-over");
        assertThat(appJdbc.queryForList("SELECT note FROM idem_probe", String.class)).containsExactly("take-over");

        ResponseEntity<?> replay = executor.execute(request(key, Map.of("claimId", 15)), () -> {
            throw new AssertionError("완료된 키는 다시 실행하지 않음");
        });
        assertThat(bodyJson(replay).get("by").asText()).isEqualTo("take-over");
    }

    @Test
    @DisplayName("Idempotency-Key가 UUID가 아니면 400 INVALID_REQUEST")
    void invalidKeyIsRejected() {
        assertThatThrownBy(() -> executor.execute(request("not-a-uuid", null), () -> ResponseEntity.ok().build()))
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.INVALID_REQUEST);
    }

    private IdempotencyRequest request(String key, Object body) {
        return new IdempotencyRequest(MEMBER_ID, LOGIN_ID, key, "POST", PATH, body);
    }

    private void insertInProgressRecord(String key, Object body, Duration age) {
        // 처리하던 서버가 죽은 상황: 처리 중 기록만 커밋되고 완료되지 않음
        LocalDateTime startedAt = LocalDateTime.now(clock).minus(age).truncatedTo(ChronoUnit.MILLIS);
        ownerJdbc().update("INSERT INTO idempotency_record (idempotency_record_id, member_id, idempotency_key, request_method, "
                        + "request_path, request_hash, process_status, processing_started_at, created_by, updated_by) "
                        + "VALUES (seq_idempotency_record.NEXTVAL, ?, ?, 'POST', ?, ?, 'IN_PROGRESS', ?, ?, ?)",
                MEMBER_ID, key, PATH, sha256(body), Timestamp.valueOf(startedAt), LOGIN_ID, LOGIN_ID);
    }

    private String sha256(Object body) {
        try {
            byte[] json = objectMapper.writeValueAsBytes(body);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<Object> runConcurrently(int threads, Callable<Object> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Object>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await();
                try {
                    return task.call();
                } catch (BusinessException e) {
                    return e;
                }
            }));
        }
        ready.await();
        start.countDown();
        List<Object> results = new ArrayList<>();
        for (Future<Object> future : futures) {
            results.add(future.get(30, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return results;
    }

    private void insertProbe(String note) {
        appJdbc.update("INSERT INTO idem_probe (probe_id, note) VALUES (?, ?)", System.nanoTime(), note);
    }

    private int probeCount() {
        return ownerJdbc().queryForObject("SELECT COUNT(*) FROM idem_probe", Integer.class);
    }

    private int recordCount(String key) {
        return ownerJdbc().queryForObject("SELECT COUNT(*) FROM idempotency_record WHERE member_id = ? AND idempotency_key = ?",
                Integer.class, MEMBER_ID, key);
    }

    private JsonNode bodyJson(Object response) {
        return objectMapper.valueToTree(((ResponseEntity<?>) response).getBody());
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
