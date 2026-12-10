package com.cardsettlement.support;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 테스트용 모의 ERP POST /journals. 한승희 님 모의 ERP(mock-erp)와 같은 규칙으로 동작:
 * 멱등키와 entryNo가 다르면 400, FAILURE 모드면 503, 같은 전표번호는 1건만 저장하고 같은 본문 재요청에는 처음 결과,
 * 다른 본문이면 409 IDEMPOTENCY_KEY_REUSED. 메인 서버와는 실제 HTTP.
 */
public class FakeErpServer {

    // 메인 서버 응답 제한 3초보다 길게 붙잡음
    private static final long HOLD_MILLIS = 4000;
    private static final ObjectMapper JSON = new ObjectMapper();

    public enum Mode {
        NORMAL,
        // 저장하지 않고 503 ERP_UNAVAILABLE(모의 ERP FAILURE 모드)
        FAILURE,
        // 저장하고 응답하지 않음. 시간 초과지만 ERP에는 이미 들어간 경우
        NO_RESPONSE,
        // 저장하지 않고 400
        REJECT_400,
        // 저장하지 않고 409
        REJECT_409
    }

    private record Stored(JsonNode body, OffsetDateTime receivedAt) {
    }

    private final HttpServer server;
    private final Map<String, Stored> stored = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> requestCounts = new ConcurrentHashMap<>();
    private final List<String> receivedEntryNos = new CopyOnWriteArrayList<>();
    private final List<String> receivedContentTypes = new CopyOnWriteArrayList<>();
    private final Map<String, String> receivedBodies = new ConcurrentHashMap<>();
    private volatile Mode mode = Mode.NORMAL;
    private volatile long requestDelayMillis;

    private FakeErpServer(HttpServer server) {
        this.server = server;
    }

    public static FakeErpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            FakeErpServer fake = new FakeErpServer(server);
            server.createContext("/journals", fake::handle);
            server.start();
            return fake;
        } catch (IOException e) {
            throw new IllegalStateException("모의 ERP 시작 실패", e);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void mode(Mode mode) {
        this.mode = mode;
    }

    /**
     * 요청을 처리하기 전에 기다림. 같은 전표번호 동시 요청이 겹치는 구간을 넓힘.
     */
    public void requestDelay(long millis) {
        requestDelayMillis = millis;
    }

    /**
     * 그 전표번호로 저장된 건수(0 또는 1). 모의 ERP의 entry_no UNIQUE.
     */
    public int storedCount(String entryNo) {
        return stored.containsKey(entryNo) ? 1 : 0;
    }

    /**
     * 그 전표번호로 받은 요청 수(재전송, 실패 포함). 모의 ERP의 requestCount와 같은 뜻.
     */
    public int requestCount(String entryNo) {
        AtomicInteger count = requestCounts.get(entryNo);
        return count == null ? 0 : count.get();
    }

    public List<String> receivedEntryNos() {
        return List.copyOf(receivedEntryNos);
    }

    public List<String> receivedContentTypes() {
        return List.copyOf(receivedContentTypes);
    }

    /**
     * 그 전표번호로 마지막에 받은 요청 본문 원문.
     */
    public String receivedBody(String entryNo) {
        return receivedBodies.get(entryNo);
    }

    public void reset() {
        stored.clear();
        requestCounts.clear();
        receivedEntryNos.clear();
        receivedContentTypes.clear();
        receivedBodies.clear();
        mode = Mode.NORMAL;
        requestDelayMillis = 0;
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonNode body = JSON.readTree(raw);
            String entryNo = body.path("entryNo").asText();
            receivedEntryNos.add(entryNo);
            receivedContentTypes.add(String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type")));
            receivedBodies.put(entryNo, raw);
            requestCounts.computeIfAbsent(entryNo, k -> new AtomicInteger()).incrementAndGet();

            String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
            if (key == null || !key.equals(entryNo)) {
                send(exchange, 400, Map.of("code", "INVALID_REQUEST", "message", "Idempotency-Key와 entryNo 불일치"), false);
                return;
            }
            Mode current = mode;
            if (current == Mode.FAILURE) {
                send(exchange, 503, Map.of("code", "ERP_UNAVAILABLE", "message", "일시 장애"), false);
                return;
            }
            if (current == Mode.REJECT_400) {
                send(exchange, 400, Map.of("code", "INVALID_REQUEST", "message", "필수값 누락"), false);
                return;
            }
            if (current == Mode.REJECT_409) {
                send(exchange, 409, Map.of("code", "IDEMPOTENCY_KEY_REUSED", "message", "같은 키 다른 본문"), false);
                return;
            }
            sleep(requestDelayMillis);

            boolean[] firstTime = new boolean[1];
            // entry_no UNIQUE 대신. 같은 전표번호 동시 요청 중 하나만 저장하고 나머지는 처음 결과
            Stored result = stored.computeIfAbsent(entryNo, k -> {
                firstTime[0] = true;
                return new Stored(body, OffsetDateTime.now(ZoneOffset.ofHours(9)));
            });
            if (!result.body().equals(body)) {
                send(exchange, 409, Map.of("code", "IDEMPOTENCY_KEY_REUSED", "message", "같은 키 다른 본문"), false);
                return;
            }
            if (current == Mode.NO_RESPONSE) {
                sleep(HOLD_MILLIS);
                return;
            }
            send(exchange, 200, Map.of("entryNo", entryNo, "receivedAt", result.receivedAt().toString()), !firstTime[0]);
        } finally {
            exchange.close();
        }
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
}
