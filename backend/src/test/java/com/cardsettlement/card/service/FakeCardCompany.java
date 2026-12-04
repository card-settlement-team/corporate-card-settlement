package com.cardsettlement.card.service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.function.IntFunction;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 테스트용 모의 카드사 GET /transactions. 한승희 님 모의 카드사의 IF-CARD-001이 생기기 전까지
 * 인터페이스 정의서 예시 응답 형식으로 대신함. 메인 서버와는 실제 HTTP로 통신.
 */
class FakeCardCompany {

    record Reply(int status, String body) {
    }

    private final HttpServer server;
    private final List<Map<String, String>> requests = Collections.synchronizedList(new ArrayList<>());
    private volatile IntFunction<Reply> replyByPage = page -> new Reply(200, "{\"page\":1,\"size\":1000,\"totalCount\":0,\"items\":[]}");

    private FakeCardCompany(HttpServer server) {
        this.server = server;
    }

    static FakeCardCompany start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            FakeCardCompany fake = new FakeCardCompany(server);
            server.createContext("/transactions", fake::handle);
            server.start();
            return fake;
        } catch (IOException e) {
            throw new IllegalStateException("모의 카드사 시작 실패", e);
        }
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    void reply(IntFunction<Reply> replyByPage) {
        this.replyByPage = replyByPage;
    }

    List<Map<String, String>> requests() {
        return List.copyOf(requests);
    }

    void reset() {
        requests.clear();
        replyByPage = page -> new Reply(200, "{\"page\":1,\"size\":1000,\"totalCount\":0,\"items\":[]}");
    }

    private void handle(HttpExchange exchange) throws IOException {
        Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
        requests.add(query);
        Reply reply = replyByPage.apply(Integer.parseInt(query.getOrDefault("page", "1")));
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(reply.status(), bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    // 실제 서버처럼 디코딩. '+'를 인코딩하지 않고 보내면 여기서 공백이 돼 일시를 읽지 못함
    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> query = new LinkedHashMap<>();
        if (rawQuery == null) {
            return query;
        }
        for (String pair : rawQuery.split("&")) {
            String[] keyValue = pair.split("=", 2);
            query.put(URLDecoder.decode(keyValue[0], StandardCharsets.UTF_8),
                    keyValue.length > 1 ? URLDecoder.decode(keyValue[1], StandardCharsets.UTF_8) : "");
        }
        return query;
    }
}
