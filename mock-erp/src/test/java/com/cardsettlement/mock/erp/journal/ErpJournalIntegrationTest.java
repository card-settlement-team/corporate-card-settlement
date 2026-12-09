package com.cardsettlement.mock.erp.journal;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import com.cardsettlement.mock.erp.common.error.ErpErrorResponse;
import com.cardsettlement.mock.erp.common.trace.TraceIdFilter;
import com.cardsettlement.mock.erp.journal.controller.ErpJournalController;
import com.cardsettlement.mock.erp.journal.dto.ErpJournalRequest;
import com.cardsettlement.mock.erp.journal.dto.ErpJournalResponse;
import com.cardsettlement.mock.erp.journal.dto.SimErpJournalListResponse;
import com.cardsettlement.mock.erp.sim.dto.ErpSimModeRequest;
import com.cardsettlement.mock.erp.sim.dto.ErpSimModeResponse;
import com.cardsettlement.mock.erp.support.PostgresTestSupport;

class ErpJournalIntegrationTest extends PostgresTestSupport {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void cleanState() {
        jdbcTemplate.update("DELETE FROM erp_journal");
        restTemplate.postForEntity("/sim/mode", new ErpSimModeRequest("NORMAL"), ErpSimModeResponse.class);
    }

    @AfterEach
    void resetMode() {
        restTemplate.postForEntity("/sim/mode", new ErpSimModeRequest("NORMAL"), ErpSimModeResponse.class);
    }

    private ErpJournalRequest sampleRequest(String entryNo, String entryType, String originalEntryNo, long amount) {
        return new ErpJournalRequest(
                entryNo,
                entryType,
                LocalDate.of(2026, 12, 9),
                "2026-12",
                originalEntryNo,
                List.of(
                        new ErpJournalRequest.LineRequest(1, "811", "D", BigDecimal.valueOf(amount), "D110"),
                        new ErpJournalRequest.LineRequest(2, "253", "C", BigDecimal.valueOf(amount), "D110")));
    }

    private HttpEntity<ErpJournalRequest> journalEntity(ErpJournalRequest req, String idempotencyKey, String traceId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (idempotencyKey != null) {
            headers.set(ErpJournalController.IDEMPOTENCY_KEY_HEADER, idempotencyKey);
        }
        if (traceId != null) {
            headers.set(TraceIdFilter.HEADER, traceId);
        }
        return new HttpEntity<>(req, headers);
    }

    @Test
    void receivesNormalJournalAndPropagatesTraceId() {
        ErpJournalRequest req = sampleRequest("JE20261209000001", "NORMAL", null, 55000);
        ResponseEntity<ErpJournalResponse> resp = restTemplate.postForEntity(
                "/journals", journalEntity(req, "JE20261209000001", "trace-erp-001"), ErpJournalResponse.class);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getHeaders().getFirst(ErpJournalController.IDEMPOTENT_REPLAYED_HEADER)).isNull();
        assertThat(resp.getHeaders().getFirst(TraceIdFilter.HEADER)).isEqualTo("trace-erp-001");
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().entryNo()).isEqualTo("JE20261209000001");
        assertThat(resp.getBody().receivedAt()).isNotNull();

        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM erp_journal WHERE entry_no = 'JE20261209000001'", Integer.class);
        assertThat(count).isEqualTo(1);
    }

    @Test
    void replaysIdenticalJournalAndIncrementsRequestCount() {
        ErpJournalRequest req = sampleRequest("JE20261209000002", "NORMAL", null, 33000);

        ResponseEntity<ErpJournalResponse> first = restTemplate.postForEntity(
                "/journals", journalEntity(req, "JE20261209000002", null), ErpJournalResponse.class);
        ResponseEntity<ErpJournalResponse> second = restTemplate.postForEntity(
                "/journals", journalEntity(req, "JE20261209000002", null), ErpJournalResponse.class);
        ResponseEntity<ErpJournalResponse> third = restTemplate.postForEntity(
                "/journals", journalEntity(req, "JE20261209000002", null), ErpJournalResponse.class);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getHeaders().getFirst(ErpJournalController.IDEMPOTENT_REPLAYED_HEADER)).isNull();

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getHeaders().getFirst(ErpJournalController.IDEMPOTENT_REPLAYED_HEADER)).isEqualTo("true");
        assertThat(second.getBody().receivedAt()).isEqualTo(first.getBody().receivedAt());

        assertThat(third.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(third.getHeaders().getFirst(ErpJournalController.IDEMPOTENT_REPLAYED_HEADER)).isEqualTo("true");

        SimErpJournalListResponse sim = restTemplate.getForObject("/sim/journals?entryNo=JE20261209000002", SimErpJournalListResponse.class);
        assertThat(sim.items()).hasSize(1);
        assertThat(sim.items().get(0).entryNo()).isEqualTo("JE20261209000002");
        assertThat(sim.items().get(0).entryType()).isEqualTo("NORMAL");
        assertThat(sim.items().get(0).requestCount()).isEqualTo(3);
        assertThat(sim.items().get(0).receivedAt()).isEqualTo(first.getBody().receivedAt());
    }

    @Test
    void handlesConcurrentDuplicateSubmissionsSavingSingleRow() throws Exception {
        int threads = 10;
        ErpJournalRequest req = sampleRequest("JE20261209000003", "NORMAL", null, 44000);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<ResponseEntity<ErpJournalResponse>>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            Callable<ResponseEntity<ErpJournalResponse>> task = () -> {
                ready.countDown();
                go.await();
                return restTemplate.postForEntity(
                        "/journals", journalEntity(req, "JE20261209000003", null), ErpJournalResponse.class);
            };
            futures.add(pool.submit(task));
        }

        ready.await();
        go.countDown();

        int freshCount = 0;
        int replayedCount = 0;
        for (Future<ResponseEntity<ErpJournalResponse>> f : futures) {
            ResponseEntity<ErpJournalResponse> resp = f.get();
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
            if ("true".equals(resp.getHeaders().getFirst(ErpJournalController.IDEMPOTENT_REPLAYED_HEADER))) {
                replayedCount++;
            } else {
                freshCount++;
            }
        }
        pool.shutdown();

        assertThat(freshCount).isEqualTo(1);
        assertThat(replayedCount).isEqualTo(threads - 1);

        Integer rowCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM erp_journal WHERE entry_no = 'JE20261209000003'", Integer.class);
        Integer reqCount = jdbcTemplate.queryForObject(
                "SELECT request_count FROM erp_journal WHERE entry_no = 'JE20261209000003'", Integer.class);
        assertThat(rowCount).isEqualTo(1);
        assertThat(reqCount).isEqualTo(threads);
    }

    @Test
    void rejectsDifferentPayloadForSameIdempotencyKeyWith409() {
        ErpJournalRequest first = sampleRequest("JE20261209000004", "NORMAL", null, 50000);
        ErpJournalRequest different = sampleRequest("JE20261209000004", "NORMAL", null, 60000);

        ResponseEntity<ErpJournalResponse> ok = restTemplate.postForEntity(
                "/journals", journalEntity(first, "JE20261209000004", null), ErpJournalResponse.class);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<ErpErrorResponse> conflict = restTemplate.postForEntity(
                "/journals", journalEntity(different, "JE20261209000004", null), ErpErrorResponse.class);
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody()).isNotNull();
        assertThat(conflict.getBody().code()).isEqualTo("IDEMPOTENCY_KEY_REUSED");

        Integer reqCount = jdbcTemplate.queryForObject(
                "SELECT request_count FROM erp_journal WHERE entry_no = 'JE20261209000004'", Integer.class);
        assertThat(reqCount).isEqualTo(1);
    }

    @Test
    void returns503InFailureModeAndSucceedsAfterRecoveringToNormal() {
        ResponseEntity<ErpSimModeResponse> failMode = restTemplate.postForEntity(
                "/sim/mode", new ErpSimModeRequest("FAILURE"), ErpSimModeResponse.class);
        assertThat(failMode.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(failMode.getBody().server()).isEqualTo("ERP");
        assertThat(failMode.getBody().mode()).isEqualTo("FAILURE");
        assertThat(failMode.getBody().delayMillis()).isNull();
        assertThat(failMode.getBody().changedAt()).isNotNull();

        ErpJournalRequest req = sampleRequest("JE20261209000005", "NORMAL", null, 77000);
        ResponseEntity<ErpErrorResponse> failedResp = restTemplate.postForEntity(
                "/journals", journalEntity(req, "JE20261209000005", null), ErpErrorResponse.class);
        assertThat(failedResp.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(failedResp.getBody().code()).isEqualTo("ERP_UNAVAILABLE");

        SimErpJournalListResponse emptyList = restTemplate.getForObject("/sim/journals", SimErpJournalListResponse.class);
        assertThat(emptyList.items()).isEmpty();

        restTemplate.postForEntity("/sim/mode", new ErpSimModeRequest("NORMAL"), ErpSimModeResponse.class);
        ResponseEntity<ErpJournalResponse> recovered = restTemplate.postForEntity(
                "/journals", journalEntity(req, "JE20261209000005", null), ErpJournalResponse.class);
        assertThat(recovered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(recovered.getHeaders().getFirst(ErpJournalController.IDEMPOTENT_REPLAYED_HEADER)).isNull();

        SimErpJournalListResponse after = restTemplate.getForObject("/sim/journals?entryNo=JE20261209000005", SimErpJournalListResponse.class);
        assertThat(after.items()).hasSize(1);
        assertThat(after.items().get(0).requestCount()).isEqualTo(1);
    }

    @Test
    void filtersSimJournalsByEntryNoAndSupportsReversal() {
        restTemplate.postForEntity("/journals",
                journalEntity(sampleRequest("JE20261209000010", "NORMAL", null, 20000), "JE20261209000010", null),
                ErpJournalResponse.class);
        restTemplate.postForEntity("/journals",
                journalEntity(sampleRequest("JE20261209000011", "REVERSAL", "JE20261209000010", 20000), "JE20261209000011", null),
                ErpJournalResponse.class);

        SimErpJournalListResponse all = restTemplate.getForObject("/sim/journals", SimErpJournalListResponse.class);
        assertThat(all.items()).hasSize(2);

        SimErpJournalListResponse filtered = restTemplate.getForObject("/sim/journals?entryNo=JE20261209000011", SimErpJournalListResponse.class);
        assertThat(filtered.items()).hasSize(1);
        assertThat(filtered.items().get(0).entryNo()).isEqualTo("JE20261209000011");
        assertThat(filtered.items().get(0).entryType()).isEqualTo("REVERSAL");
    }

    @Test
    void rejectsInvalidRequestsAndInvalidSimMode() {
        ErpJournalRequest req = sampleRequest("JE20261209000020", "NORMAL", null, 10000);

        // Missing Idempotency-Key
        ResponseEntity<ErpErrorResponse> noKey = restTemplate.postForEntity(
                "/journals", journalEntity(req, null, null), ErpErrorResponse.class);
        assertThat(noKey.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(noKey.getBody().code()).isEqualTo("INVALID_REQUEST");

        // Mismatched Idempotency-Key
        ResponseEntity<ErpErrorResponse> mismatchKey = restTemplate.postForEntity(
                "/journals", journalEntity(req, "OTHER-KEY", null), ErpErrorResponse.class);
        assertThat(mismatchKey.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(mismatchKey.getBody().code()).isEqualTo("INVALID_REQUEST");

        // Invalid mode
        ResponseEntity<ErpErrorResponse> badMode = restTemplate.postForEntity(
                "/sim/mode", new ErpSimModeRequest("DELAY"), ErpErrorResponse.class);
        assertThat(badMode.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badMode.getBody().code()).isEqualTo("INVALID_MODE");

        // GET /sim/mode returns NORMAL
        ResponseEntity<ErpSimModeResponse> current = restTemplate.exchange(
                "/sim/mode", HttpMethod.GET, HttpEntity.EMPTY, ErpSimModeResponse.class);
        assertThat(current.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(current.getBody().server()).isEqualTo("ERP");
        assertThat(current.getBody().mode()).isEqualTo("NORMAL");
    }
}
