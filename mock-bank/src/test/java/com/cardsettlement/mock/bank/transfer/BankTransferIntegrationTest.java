package com.cardsettlement.mock.bank.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import com.cardsettlement.mock.bank.common.trace.TraceIdFilter;
import com.cardsettlement.mock.bank.sim.dto.SimModeRequest;
import com.cardsettlement.mock.bank.sim.dto.SimModeResponse;
import com.cardsettlement.mock.bank.support.PostgresTestSupport;
import com.cardsettlement.mock.bank.transfer.dto.BankTransferRequest;
import com.cardsettlement.mock.bank.transfer.dto.BankTransferResponse;
import com.cardsettlement.mock.bank.transfer.mapper.BankTransferMapper;

class BankTransferIntegrationTest extends PostgresTestSupport {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private BankTransferMapper transferMapper;

    @AfterEach
    void resetSimMode() {
        restTemplate.postForEntity("/sim/mode", new SimModeRequest("NORMAL", 0), SimModeResponse.class);
    }

    @Test
    void executesTransferAndInquiresStatus() {
        BankTransferRequest request = sampleRequest("TRF-202612-C01-001", new BigDecimal("4520000"));

        ResponseEntity<BankTransferResponse> postResp = postTransfer(request.transferNo(), request, "trace-bank-exec-1");

        assertThat(postResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(postResp.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(postResp.getHeaders().getFirst(TraceIdFilter.HEADER)).isEqualTo("trace-bank-exec-1");
        BankTransferResponse body = postResp.getBody();
        assertThat(body).isNotNull();
        assertThat(body.transferNo()).isEqualTo("TRF-202612-C01-001");
        assertThat(body.status()).isEqualTo("DONE");
        assertThat(body.amount()).isNull();
        assertThat(body.bankTransactionNo()).matches("B\\d{8}");
        assertThat(body.resultCode()).isEqualTo("0000");
        assertThat(body.processedAt()).isNotNull();

        HttpHeaders inquiryHeaders = new HttpHeaders();
        inquiryHeaders.set(TraceIdFilter.HEADER, "trace-bank-inq-1");
        ResponseEntity<BankTransferResponse> getResp = restTemplate.exchange(
                "/transfers/{transferNo}", HttpMethod.GET, new HttpEntity<>(inquiryHeaders),
                BankTransferResponse.class, "TRF-202612-C01-001");

        assertThat(getResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(getResp.getHeaders().getFirst(TraceIdFilter.HEADER)).isEqualTo("trace-bank-inq-1");
        assertThat(getResp.getBody()).isNotNull();
        assertThat(getResp.getBody().status()).isEqualTo("DONE");
        assertThat(getResp.getBody().amount()).isEqualByComparingTo(new BigDecimal("4520000"));
        assertThat(getResp.getBody().bankTransactionNo()).isEqualTo(body.bankTransactionNo());
    }

    @Test
    void replaysIdenticalRequestWithoutCreatingDuplicateRow() {
        BankTransferRequest request = sampleRequest("TRF-202612-IDEM-001", new BigDecimal("980000"));

        ResponseEntity<BankTransferResponse> first = postTransfer(request.transferNo(), request, null);
        ResponseEntity<BankTransferResponse> second = postTransfer(request.transferNo(), request, null);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getHeaders().getFirst("Idempotent-Replayed")).isNull();

        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(second.getBody()).isNotNull();
        assertThat(second.getBody().bankTransactionNo()).isEqualTo(first.getBody().bankTransactionNo());
        assertThat(second.getBody().processedAt()).isEqualTo(first.getBody().processedAt());
        assertThat(transferMapper.countByTransferNo("TRF-202612-IDEM-001")).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsReusedIdempotencyKeyWithDifferentPayload() {
        BankTransferRequest first = sampleRequest("TRF-202612-CONFLICT-001", new BigDecimal("100000"));
        BankTransferRequest tampered = sampleRequest("TRF-202612-CONFLICT-001", new BigDecimal("200000"));

        ResponseEntity<BankTransferResponse> okResp = postTransfer(first.transferNo(), first, null);
        assertThat(okResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", first.transferNo());
        ResponseEntity<Map> conflictResp = restTemplate.exchange(
                "/transfers", HttpMethod.POST, new HttpEntity<>(tampered, headers), Map.class);

        assertThat(conflictResp.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflictResp.getBody()).isNotNull();
        assertThat(conflictResp.getBody().get("code")).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(transferMapper.countByTransferNo("TRF-202612-CONFLICT-001")).isEqualTo(1);
    }

    @Test
    void concurrentIdenticalRequestsCreateExactlyOneDatabaseRecord() throws Exception {
        int threads = 10;
        String transferNo = "TRF-202612-CONC-001";
        BankTransferRequest request = sampleRequest(transferNo, new BigDecimal("3500000"));

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ResponseEntity<BankTransferResponse>>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                return postTransfer(transferNo, request, null);
            }));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        start.countDown();

        Set<String> txNos = new HashSet<>();
        int replayedCount = 0;
        for (Future<ResponseEntity<BankTransferResponse>> f : futures) {
            ResponseEntity<BankTransferResponse> resp = f.get(10, TimeUnit.SECONDS);
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(resp.getBody()).isNotNull();
            txNos.add(resp.getBody().bankTransactionNo());
            if ("true".equals(resp.getHeaders().getFirst("Idempotent-Replayed"))) {
                replayedCount++;
            }
        }
        pool.shutdownNow();

        assertThat(txNos).hasSize(1);
        assertThat(replayedCount).isEqualTo(threads - 1);
        assertThat(transferMapper.countByTransferNo(transferNo)).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsNotFoundForUnknownTransferNo() {
        ResponseEntity<Map> resp = restTemplate.getForEntity("/transfers/TRF-UNKNOWN-999", Map.class);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(resp.getBody()).isNotNull();
        assertThat(resp.getBody().get("code")).isEqualTo("TRANSFER_NOT_FOUND");
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsInvalidRequestsWithBadRequest() {
        BankTransferRequest invalidAmount = sampleRequest("TRF-INVALID-001", BigDecimal.ZERO);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", "TRF-INVALID-001");

        ResponseEntity<Map> zeroResp = restTemplate.exchange(
                "/transfers", HttpMethod.POST, new HttpEntity<>(invalidAmount, headers), Map.class);
        assertThat(zeroResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(zeroResp.getBody().get("code")).isEqualTo("INVALID_REQUEST");

        // Fractional KRW amount (non-integer)
        BankTransferRequest fractional = sampleRequest("TRF-INVALID-003", new BigDecimal("1000.5"));
        ResponseEntity<Map> fractionalResp = restTemplate.exchange(
                "/transfers", HttpMethod.POST, new HttpEntity<>(fractional, headers), Map.class);
        assertThat(fractionalResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(fractionalResp.getBody().get("code")).isEqualTo("INVALID_REQUEST");

        // Missing Idempotency-Key header
        BankTransferRequest validBody = sampleRequest("TRF-INVALID-002", new BigDecimal("10000"));
        ResponseEntity<Map> missingKeyResp = restTemplate.postForEntity("/transfers", validBody, Map.class);
        assertThat(missingKeyResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(missingKeyResp.getBody().get("code")).isEqualTo("INVALID_REQUEST");
    }

    @Test
    void delayModeCommitsAndDelaysBeforeResponding() {
        ResponseEntity<SimModeResponse> modeResp = restTemplate.postForEntity(
                "/sim/mode", new SimModeRequest("DELAY", 400), SimModeResponse.class);
        assertThat(modeResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(modeResp.getBody().server()).isEqualTo("BANK");
        assertThat(modeResp.getBody().mode()).isEqualTo("DELAY");
        assertThat(modeResp.getBody().delayMillis()).isEqualTo(400);
        assertThat(modeResp.getBody().changedAt()).isNotNull();

        BankTransferRequest request = sampleRequest("TRF-202612-DELAY-001", new BigDecimal("770000"));
        long startNanos = System.nanoTime();
        ResponseEntity<BankTransferResponse> resp = postTransfer(request.transferNo(), request, null);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody().status()).isEqualTo("DONE");
        assertThat(elapsedMs).isGreaterThanOrEqualTo(350);
        assertThat(transferMapper.countByTransferNo("TRF-202612-DELAY-001")).isEqualTo(1);
    }

    @Test
    void noResponseModeCommitsBeforeTimeoutAndAllowsImmediateInquiry() {
        // NO_RESPONSE 모드를 2500ms로 설정하고, 클라이언트는 700ms 읽기 타임아웃으로 호출
        ResponseEntity<SimModeResponse> modeResp = restTemplate.postForEntity(
                "/sim/mode", new SimModeRequest("NO_RESPONSE", 2500), SimModeResponse.class);
        assertThat(modeResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(modeResp.getBody().mode()).isEqualTo("NO_RESPONSE");

        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(2))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(700));
        RestClient shortTimeoutClient = RestClient.builder()
                .baseUrl("http://127.0.0.1:" + port)
                .requestFactory(factory)
                .build();

        String transferNo = "TRF-202612-NORES-001";
        BankTransferRequest request = sampleRequest(transferNo, new BigDecimal("1250000"));

        // 1. POST /transfers는 타임아웃 발생 (응답 불명)
        assertThatThrownBy(() -> shortTimeoutClient.post()
                .uri("/transfers")
                .header("Idempotency-Key", transferNo)
                .body(request)
                .retrieve()
                .body(BankTransferResponse.class))
                .isInstanceOf(ResourceAccessException.class);

        // 2. 타임아웃 직후에도 DB에 이미 커밋되어 있으므로 GET /transfers/{transferNo}로 DONE 조회 가능
        ResponseEntity<BankTransferResponse> inquiry = restTemplate.getForEntity(
                "/transfers/{transferNo}", BankTransferResponse.class, transferNo);

        assertThat(inquiry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(inquiry.getBody()).isNotNull();
        assertThat(inquiry.getBody().transferNo()).isEqualTo(transferNo);
        assertThat(inquiry.getBody().status()).isEqualTo("DONE");
        assertThat(inquiry.getBody().amount()).isEqualByComparingTo(new BigDecimal("1250000"));
        assertThat(inquiry.getBody().resultCode()).isEqualTo("0000");
        assertThat(transferMapper.countByTransferNo(transferNo)).isEqualTo(1);

        // 3. NORMAL 복구 후 동일 Idempotency-Key로 재요청해도 중복 이체 없이 기존 결과 재사용
        restTemplate.postForEntity("/sim/mode", new SimModeRequest("NORMAL", 0), SimModeResponse.class);
        ResponseEntity<BankTransferResponse> retry = postTransfer(transferNo, request, "trace-retry-after-timeout");
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(retry.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(retry.getBody()).isNotNull();
        assertThat(retry.getBody().bankTransactionNo()).isEqualTo(inquiry.getBody().bankTransactionNo());
        assertThat(transferMapper.countByTransferNo(transferNo)).isEqualTo(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void simModeGetAndInvalidModeRejection() {
        ResponseEntity<SimModeResponse> current = restTemplate.getForEntity("/sim/mode", SimModeResponse.class);
        assertThat(current.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(current.getBody().mode()).isEqualTo("NORMAL");

        ResponseEntity<Map> invalid = restTemplate.postForEntity(
                "/sim/mode", new SimModeRequest("UNKNOWN_MODE", 0), Map.class);
        assertThat(invalid.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(invalid.getBody().get("code")).isEqualTo("INVALID_MODE");
    }

    @Test
    @SuppressWarnings("unchecked")
    void dailyTransfersAndBankRecordDiffModeKeepDbCleanAndConsistent() {
        String t1 = "TRF-DAILY-001";
        String t2 = "TRF-DAILY-002";
        postTransfer(t1, sampleRequest(t1, new BigDecimal("500000")), null);
        postTransfer(t2, sampleRequest(t2, new BigDecimal("300000")), null);

        String todayKst = java.time.LocalDate.now(java.time.ZoneOffset.ofHours(9)).toString();
        com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse page = restTemplate.getForObject(
                "/transfers?date={date}&withdrawAccountNo={acct}",
                com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse.class,
                todayKst, "110-123-456789");
        assertThat(page.date()).isEqualTo(todayKst);
        assertThat(page.items().stream().map(com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse.Item::transferNo))
                .contains(t1, t2);
        assertThat(page.items().get(0).depositAccountNo()).isEqualTo("110-200-300001");

        // 잘못된 날짜 형식 400
        ResponseEntity<Map> badDate = restTemplate.getForEntity(
                "/transfers?date=20261207&withdrawAccountNo=110-123-456789", Map.class);
        assertThat(badDate.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        // BANK_RECORD_DIFF 모드 (v0.0.7: 기본 diffAmount=1원, transferNo 지정)
        restTemplate.postForEntity("/sim/mode",
                new SimModeRequest("BANK_RECORD_DIFF", null, null, null, t1),
                SimModeResponse.class);

        for (int i = 0; i < 2; i++) {
            BankTransferResponse inq1 = restTemplate.getForObject("/transfers/{no}", BankTransferResponse.class, t1);
            BankTransferResponse inq2 = restTemplate.getForObject("/transfers/{no}", BankTransferResponse.class, t2);
            assertThat(inq1.amount()).isEqualByComparingTo("500001");
            assertThat(inq2.amount()).isEqualByComparingTo("300000");
        }

        com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse diffPage = restTemplate.getForObject(
                "/transfers?date={date}&withdrawAccountNo={acct}",
                com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse.class,
                todayKst, "110-123-456789");
        com.cardsettlement.mock.bank.transfer.dto.BankTransferPageResponse.Item t1FromList = diffPage.items().stream()
                .filter(item -> t1.equals(item.transferNo())).findFirst().orElseThrow();
        assertThat(t1FromList.amount()).isEqualByComparingTo("500001");

        // NORMAL 복귀 시 원본 금액(500,000) 즉시 복원
        restTemplate.postForEntity("/sim/mode", new SimModeRequest("NORMAL", 0), SimModeResponse.class);
        BankTransferResponse restored = restTemplate.getForObject("/transfers/{no}", BankTransferResponse.class, t1);
        assertThat(restored.amount()).isEqualByComparingTo("500000");
    }

    private ResponseEntity<BankTransferResponse> postTransfer(String idempotencyKey,
                                                              BankTransferRequest request,
                                                              String traceId) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotency-Key", idempotencyKey);
        if (traceId != null) {
            headers.set(TraceIdFilter.HEADER, traceId);
        }
        return restTemplate.exchange(
                "/transfers", HttpMethod.POST, new HttpEntity<>(request, headers), BankTransferResponse.class);
    }

    private BankTransferRequest sampleRequest(String transferNo, BigDecimal amount) {
        return new BankTransferRequest(
                transferNo,
                "088",
                "110-123-456789",
                "999",
                "110-200-300001",
                "모의카드사A",
                amount,
                "법인카드 2026-12");
    }
}
