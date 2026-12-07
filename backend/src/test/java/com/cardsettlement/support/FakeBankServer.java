package com.cardsettlement.support;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 테스트용 모의 은행 POST /transfers, GET /transfers/{transferNo}, GET /transfers?date=. 한승희 님 모의 은행이 붙기 전까지 대신함.
 * 이체번호(멱등키)마다 처음 처리 결과를 저장해 같은 키 재요청에는 처리하지 않고 처음 결과를 돌려줌. 메인 서버와는 실제 HTTP.
 */
public class FakeBankServer {

    // 메인 서버 응답 제한 3초보다 길게 붙잡음
    private static final long HOLD_MILLIS = 4000;
    private static final ObjectMapper JSON = new ObjectMapper();

    public enum RequestMode {
        // 처리하고 응답
        NORMAL,
        // 처리하고 응답하지 않음(기획서 9장 무응답 모드)
        NO_RESPONSE,
        // 처리하지 않고 연결을 끊음. 요청이 은행에 닿지 않은 경우
        LOSE,
        // 처리하고 500
        PROCESS_THEN_500,
        // 처리하지 않고 400
        REJECT_400,
        // 처리하지 않고 409 IDEMPOTENCY_KEY_REUSED
        REJECT_409
    }

    public enum InquiryMode {
        NORMAL,
        FAIL_500,
        NO_RESPONSE
    }

    public enum ListMode {
        NORMAL,
        FAIL_500,
        // 요청과 다른 날짜로 응답
        WRONG_DATE
    }

    private record Processed(JsonNode request, String status, String bankTransactionNo, String resultCode,
                             String resultMessage, OffsetDateTime processedAt) {
    }

    private final HttpServer server;
    private final Map<String, Processed> processed = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> processCounts = new ConcurrentHashMap<>();
    private final Map<String, Long> amountDiffs = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> postCounts = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> getCounts = new ConcurrentHashMap<>();
    private final AtomicInteger sequence = new AtomicInteger();
    private final List<JsonNode> receivedBodies = new CopyOnWriteArrayList<>();
    private final List<String> receivedTraceIds = new CopyOnWriteArrayList<>();
    private volatile RequestMode requestMode = RequestMode.NORMAL;
    private volatile InquiryMode inquiryMode = InquiryMode.NORMAL;
    private volatile ListMode listMode = ListMode.NORMAL;
    private volatile Clock clock = Clock.systemUTC();
    private volatile long requestDelayMillis;
    private volatile boolean failNewTransfers;
    private volatile CountDownLatch inquiryBarrier;
    private volatile CountDownLatch requestArrived;

    private FakeBankServer(HttpServer server) {
        this.server = server;
    }

    public static FakeBankServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            FakeBankServer fake = new FakeBankServer(server);
            server.createContext("/transfers", fake::handle);
            server.start();
            return fake;
        } catch (IOException e) {
            throw new IllegalStateException("모의 은행 시작 실패", e);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void requestMode(RequestMode mode) {
        requestMode = mode;
    }

    public void inquiryMode(InquiryMode mode) {
        inquiryMode = mode;
    }

    public void listMode(ListMode mode) {
        listMode = mode;
    }

    /**
     * 은행 처리 일시를 메인 서버와 같은 시계로 찍음. 일자별 이체 내역의 날짜를 테스트가 정함.
     */
    public void clock(Clock clock) {
        this.clock = clock;
    }

    /**
     * 메인 서버가 보낸 적 없는 이체를 은행 기록에만 넣음.
     */
    public void addExternalTransfer(String transferNo, String withdrawAccountNo, long amount) {
        addExternalTransfer(transferNo, withdrawAccountNo, BigDecimal.valueOf(amount));
    }

    /**
     * 금액을 그대로 내보냄. 원 미만 같은 형식 오류 금액을 넣을 때 씀.
     */
    public void addExternalTransfer(String transferNo, String withdrawAccountNo, BigDecimal amount) {
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("transferNo", transferNo);
        request.put("withdrawAccountNo", withdrawAccountNo);
        request.put("depositAccountNo", "999-999-999999");
        request.put("amount", amount);
        processed.put(transferNo, process(transferNo, JSON.valueToTree(request)));
    }

    /**
     * 이체 요청을 처리하기 전에 기다림. 같은 키 동시 요청이 겹치는 구간을 넓힘.
     */
    public void requestDelay(long millis) {
        requestDelayMillis = millis;
    }

    /**
     * 이후 처음 받는 이체를 잔액 부족(1001)으로 FAILED 처리.
     */
    public void failNewTransfers() {
        failNewTransfers = true;
    }

    /**
     * 상태 조회 응답의 금액을 diff만큼 바꿔 보냄(BANK_RECORD_DIFF).
     */
    public void amountDiff(String transferNo, long diff) {
        amountDiffs.put(transferNo, diff);
    }

    /**
     * 상태 조회가 n개 모일 때까지 응답을 붙잡음. 동시에 404를 받은 요청들이 함께 재전송하게 함.
     */
    public void holdInquiriesUntil(int n) {
        inquiryBarrier = new CountDownLatch(n);
    }

    /**
     * 다음 이체 요청이 도착하면 열리는 걸쇠. 은행 응답을 기다리는 동안의 상태를 볼 때 씀.
     */
    public CountDownLatch expectRequest() {
        requestArrived = new CountDownLatch(1);
        return requestArrived;
    }

    public int processCount(String transferNo) {
        AtomicInteger count = processCounts.get(transferNo);
        return count == null ? 0 : count.get();
    }

    public int totalProcessCount() {
        return processCounts.values().stream().mapToInt(AtomicInteger::get).sum();
    }

    /**
     * 그 이체번호로 받은 이체 요청 수(재전송 포함). 처리 횟수와 다름.
     */
    public int postCount(String transferNo) {
        AtomicInteger count = postCounts.get(transferNo);
        return count == null ? 0 : count.get();
    }

    public int totalPostCount() {
        return postCounts.values().stream().mapToInt(AtomicInteger::get).sum();
    }

    public int getCount(String transferNo) {
        AtomicInteger count = getCounts.get(transferNo);
        return count == null ? 0 : count.get();
    }

    public List<JsonNode> receivedBodies(String transferNo) {
        return receivedBodies.stream().filter(body -> transferNo.equals(body.get("transferNo").asText())).toList();
    }

    public List<String> receivedTraceIds() {
        return List.copyOf(receivedTraceIds);
    }

    public void reset() {
        processed.clear();
        processCounts.clear();
        failNewTransfers = false;
        amountDiffs.clear();
        postCounts.clear();
        getCounts.clear();
        receivedBodies.clear();
        receivedTraceIds.clear();
        requestMode = RequestMode.NORMAL;
        inquiryMode = InquiryMode.NORMAL;
        listMode = ListMode.NORMAL;
        clock = Clock.systemUTC();
        requestDelayMillis = 0;
        inquiryBarrier = null;
        requestArrived = null;
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            receivedTraceIds.add(exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("X-Trace-Id"));
            if ("POST".equals(exchange.getRequestMethod())) {
                handleRequest(exchange);
            } else if ("/transfers".equals(exchange.getRequestURI().getPath())) {
                handleList(exchange);
            } else {
                handleInquiry(exchange);
            }
        } finally {
            exchange.close();
        }
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        JsonNode body = JSON.readTree(exchange.getRequestBody());
        receivedBodies.add(body);
        postCounts.computeIfAbsent(body.get("transferNo").asText(), k -> new AtomicInteger()).incrementAndGet();
        CountDownLatch arrived = requestArrived;
        if (arrived != null) {
            arrived.countDown();
        }
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        RequestMode mode = requestMode;
        if (mode == RequestMode.LOSE) {
            return;
        }
        if (mode == RequestMode.REJECT_400) {
            send(exchange, 400, Map.of("code", "INVALID_REQUEST", "message", "필수값 누락"), false);
            return;
        }
        if (mode == RequestMode.REJECT_409) {
            send(exchange, 409, Map.of("code", "IDEMPOTENCY_KEY_REUSED", "message", "같은 키 다른 본문"), false);
            return;
        }
        sleep(requestDelayMillis);

        boolean[] firstTime = new boolean[1];
        // 이체번호 UNIQUE 대신. 같은 키 동시 요청 중 하나만 처리하고 나머지는 처음 결과
        Processed result = processed.computeIfAbsent(key, k -> {
            firstTime[0] = true;
            processCounts.computeIfAbsent(body.get("transferNo").asText(), c -> new AtomicInteger()).incrementAndGet();
            return process(k, body);
        });
        if (!result.request().equals(body)) {
            send(exchange, 409, Map.of("code", "IDEMPOTENCY_KEY_REUSED", "message", "같은 키 다른 본문"), false);
            return;
        }
        if (mode == RequestMode.NO_RESPONSE) {
            sleep(HOLD_MILLIS);
            return;
        }
        if (mode == RequestMode.PROCESS_THEN_500) {
            send(exchange, 500, Map.of("code", "INTERNAL_ERROR", "message", "은행 오류"), false);
            return;
        }
        send(exchange, 200, response(key, result, null), !firstTime[0]);
    }

    private void handleInquiry(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String transferNo = path.substring(path.lastIndexOf('/') + 1);
        getCounts.computeIfAbsent(transferNo, k -> new AtomicInteger()).incrementAndGet();
        Processed result = processed.get(transferNo);
        CountDownLatch barrier = inquiryBarrier;
        if (barrier != null) {
            barrier.countDown();
            await(barrier);
        }
        InquiryMode mode = inquiryMode;
        if (mode == InquiryMode.NO_RESPONSE) {
            sleep(HOLD_MILLIS);
            return;
        }
        if (mode == InquiryMode.FAIL_500) {
            send(exchange, 500, Map.of("code", "INTERNAL_ERROR", "message", "은행 오류"), false);
            return;
        }
        if (result == null) {
            send(exchange, 404, Map.of("code", "TRANSFER_NOT_FOUND", "message", "이체 내역 없음"), false);
            return;
        }
        BigDecimal amount = result.request().get("amount").decimalValue()
                .add(BigDecimal.valueOf(amountDiffs.getOrDefault(transferNo, 0L)));
        send(exchange, 200, response(transferNo, result, amount), false);
    }

    /**
     * 처리일이 date이고 출금 계좌가 같은 이체. DONE, FAILED 모두. 금액은 BANK_RECORD_DIFF를 반영.
     */
    private void handleList(HttpExchange exchange) throws IOException {
        Map<String, String> query = query(exchange.getRequestURI().getRawQuery());
        String date = query.get("date");
        if (listMode == ListMode.FAIL_500) {
            send(exchange, 500, Map.of("code", "INTERNAL_ERROR", "message", "은행 오류"), false);
            return;
        }
        List<Map<String, Object>> items = new ArrayList<>();
        processed.forEach((transferNo, result) -> {
            if (result.processedAt().toLocalDate().toString().equals(date)
                    && result.request().path("withdrawAccountNo").asText().equals(query.get("withdrawAccountNo"))) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("transferNo", transferNo);
                item.put("amount", result.request().get("amount").decimalValue()
                        .add(BigDecimal.valueOf(amountDiffs.getOrDefault(transferNo, 0L))));
                item.put("status", result.status());
                item.put("depositAccountNo", result.request().path("depositAccountNo").asText());
                item.put("bankTransactionNo", result.bankTransactionNo());
                item.put("processedAt", result.processedAt().toString());
                items.add(item);
            }
        });
        String responseDate = listMode == ListMode.WRONG_DATE ? "1999-01-01" : date;
        send(exchange, 200, Map.of("date", responseDate, "items", items), false);
    }

    private static Map<String, String> query(String rawQuery) {
        Map<String, String> params = new HashMap<>();
        if (rawQuery == null) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int at = pair.indexOf('=');
            if (at > 0) {
                params.put(pair.substring(0, at), URLDecoder.decode(pair.substring(at + 1), StandardCharsets.UTF_8));
            }
        }
        return params;
    }

    private Processed process(String transferNo, JsonNode body) {
        OffsetDateTime now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.ofHours(9));
        if (failNewTransfers) {
            return new Processed(body, "FAILED", null, "1001", "잔액 부족", now);
        }
        String bankTransactionNo = "B" + String.format("%08d", sequence.incrementAndGet());
        return new Processed(body, "DONE", bankTransactionNo, "0000", "정상 처리", now);
    }

    private static Map<String, Object> response(String transferNo, Processed result, BigDecimal amount) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("transferNo", transferNo);
        body.put("status", result.status());
        if (amount != null) {
            body.put("amount", amount);
        }
        body.put("bankTransactionNo", result.bankTransactionNo());
        body.put("resultCode", result.resultCode());
        body.put("resultMessage", result.resultMessage());
        body.put("processedAt", result.processedAt().toString());
        return body;
    }

    private static void send(HttpExchange exchange, int status, Object body, boolean replayed) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        if (replayed) {
            exchange.getResponseHeaders().set("Idempotent-Replayed", "true");
        }
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static void sleep(long millis) {
        if (millis <= 0) {
            return;
        }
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
