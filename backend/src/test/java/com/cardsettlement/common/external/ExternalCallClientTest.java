package com.cardsettlement.common.external;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;

import com.cardsettlement.common.trace.TraceIdFilter;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 시간 제한·헤더 전달 단위 테스트. 모의 은행과의 연동 증명은 이체 기능에서 실제 모의 서버로 함.
 */
class ExternalCallClientTest {

    private HttpServer server;
    private final Map<String, String> receivedHeaders = new ConcurrentHashMap<>();
    private ExternalCallClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/ok", exchange -> {
            receivedHeaders.put("X-Trace-Id", String.valueOf(exchange.getRequestHeaders().getFirst("X-Trace-Id")));
            receivedHeaders.put("Idempotency-Key", String.valueOf(exchange.getRequestHeaders().getFirst("Idempotency-Key")));
            respond(exchange, 200, "{\"status\":\"DONE\"}");
        });
        server.createContext("/slow", exchange -> {
            sleep(5_000);
            respond(exchange, 200, "{\"status\":\"DONE\"}");
        });
        server.createContext("/not-found", exchange ->
                respond(exchange, 404, "{\"code\":\"TRANSFER_NOT_FOUND\",\"message\":\"없음\"}"));
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        client = new ExternalCallClient(RestClient.builder(), new ExternalCallProperties(baseUrl, baseUrl, baseUrl));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
        MDC.clear();
    }

    @Test
    @DisplayName("요청의 traceId와 업무 멱등키를 헤더로 전달한다")
    void forwardsTraceIdAndIdempotencyKey() {
        MDC.put(TraceIdFilter.MDC_KEY, "trace-123");

        Map<?, ?> body = client.post(ExternalSystem.BANK, "/ok", "PT20261208000001", Map.of("amount", 4520000), Map.class);

        assertThat(body.get("status")).isEqualTo("DONE");
        assertThat(receivedHeaders).containsEntry("X-Trace-Id", "trace-123")
                .containsEntry("Idempotency-Key", "PT20261208000001");
    }

    @Test
    @DisplayName("응답이 3초 안에 오지 않으면 응답 없음(처리 여부 모름)으로 끝난다")
    void readTimeoutIsNoResponse() {
        long started = System.nanoTime();

        assertThatThrownBy(() -> client.post(ExternalSystem.BANK, "/slow", "PT20261208000002", Map.of("amount", 1), Map.class))
                .isInstanceOfSatisfying(ExternalCallException.class, e -> {
                    assertThat(e.isNoResponse()).isTrue();
                    assertThat(e.getTarget()).isEqualTo(ExternalSystem.BANK);
                });

        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;
        assertThat(elapsedMillis).isBetween(2_900L, 4_500L);
    }

    @Test
    @DisplayName("연결이 안 되면 응답 없음으로 끝난다")
    void connectionFailureIsNoResponse() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        String baseUrl = "http://127.0.0.1:" + closedPort;
        ExternalCallClient closed = new ExternalCallClient(RestClient.builder(), new ExternalCallProperties(baseUrl, baseUrl, baseUrl));

        assertThatThrownBy(() -> closed.get(ExternalSystem.BANK, "/transfers/{no}", Map.class, "PT1"))
                .isInstanceOfSatisfying(ExternalCallException.class, e -> assertThat(e.isNoResponse()).isTrue());
    }

    @Test
    @DisplayName("오류 응답은 HTTP 상태와 본문을 그대로 넘긴다 (은행 404 = 받은 적 없는 이체번호)")
    void errorResponseKeepsStatusAndBody() {
        assertThatThrownBy(() -> client.get(ExternalSystem.BANK, "/not-found", Map.class))
                .isInstanceOfSatisfying(ExternalCallException.class, e -> {
                    assertThat(e.isNoResponse()).isFalse();
                    assertThat(e.getHttpStatus()).isEqualTo(404);
                    assertThat(e.getResponseBody()).contains("TRANSFER_NOT_FOUND");
                });
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
