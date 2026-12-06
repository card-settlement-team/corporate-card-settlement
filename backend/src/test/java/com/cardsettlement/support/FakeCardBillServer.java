package com.cardsettlement.support;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.jdbc.core.JdbcTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 테스트용 모의 카드사 GET /bills, GET /bills/details(IF-CARD-002·003). 한승희 님 모의 카드사가 붙기 전까지 대신함.
 * 카드사 DB 대신 테스트 DB의 card_transaction(카드사가 보낸 내역)을 거래월로 모아 청구액을 만듦. 메인 서버와는 실제 HTTP.
 */
public class FakeCardBillServer {

    private static final ObjectMapper JSON = new ObjectMapper();

    private record Billed(String cardCompanyCode, String approvalNo, String transactionType, BigDecimal amount) {
    }

    private final HttpServer server;
    private final JdbcTemplate owner;
    private final Map<String, Long> wrongBills = new ConcurrentHashMap<>();
    private final Set<String> doubleBilled = ConcurrentHashMap.newKeySet();
    private final AtomicInteger billRequests = new AtomicInteger();
    private final AtomicInteger detailRequests = new AtomicInteger();
    private final List<String> receivedTraceIds = new CopyOnWriteArrayList<>();
    private volatile Object billsBody;
    private volatile int detailTotalCountOffset;
    private volatile int billsStatus = 200;
    private volatile int detailsStatus = 200;
    private volatile CountDownLatch billsGate;
    private volatile CountDownLatch billsArrived;

    private FakeCardBillServer(HttpServer server, JdbcTemplate owner) {
        this.server = server;
        this.owner = owner;
    }

    public static FakeCardBillServer start(JdbcTemplate owner) {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(Executors.newCachedThreadPool());
            FakeCardBillServer fake = new FakeCardBillServer(server, owner);
            server.createContext("/bills", fake::handle);
            server.start();
            return fake;
        } catch (IOException e) {
            throw new IllegalStateException("모의 카드사 시작 실패", e);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /**
     * WRONG_BILL 모드. 그 승인번호 거래의 청구 금액에 diffAmount를 더해 총액과 명세에 똑같이 반영.
     */
    public void wrongBill(String approvalNo, long diffAmount) {
        wrongBills.put(approvalNo, diffAmount);
    }

    /**
     * DOUBLE_BILL 모드. 그 승인번호 거래를 두 번 청구(총액·건수·명세 모두 두 줄).
     */
    public void doubleBill(String approvalNo) {
        doubleBilled.add(approvalNo);
    }

    /**
     * /bills 응답 본문을 그대로 바꿔 보냄. 수신 전문 검증 확인용.
     */
    public void billsBody(Object body) {
        billsBody = body;
    }

    /**
     * 명세 응답의 totalCount를 실제보다 offset만큼 틀리게 보냄.
     */
    public void detailTotalCountOffset(int offset) {
        detailTotalCountOffset = offset;
    }

    public void failBills(int httpStatus) {
        billsStatus = httpStatus;
    }

    public void failDetails(int httpStatus) {
        detailsStatus = httpStatus;
    }

    /**
     * 다음 /bills 요청을 release()까지 붙잡아 둠. 배부가 끝나고 대사가 시작된 시점에 테스트가 끼어들 때 씀.
     */
    public void holdBills() {
        billsArrived = new CountDownLatch(1);
        billsGate = new CountDownLatch(1);
    }

    public boolean awaitBillsRequest() throws InterruptedException {
        return billsArrived.await(30, TimeUnit.SECONDS);
    }

    public void release() {
        billsGate.countDown();
    }

    public int billRequestCount() {
        return billRequests.get();
    }

    public int detailRequestCount() {
        return detailRequests.get();
    }

    /**
     * 받은 요청의 X-Trace-Id 헤더(경로 순서대로 "경로 값").
     */
    public List<String> receivedTraceIds() {
        return List.copyOf(receivedTraceIds);
    }

    public void reset() {
        wrongBills.clear();
        doubleBilled.clear();
        billRequests.set(0);
        detailRequests.set(0);
        receivedTraceIds.clear();
        billsBody = null;
        detailTotalCountOffset = 0;
        billsStatus = 200;
        detailsStatus = 200;
        billsGate = null;
        billsArrived = null;
    }

    private void handle(HttpExchange exchange) throws IOException {
        Map<String, String> query = parseQuery(exchange.getRequestURI().getRawQuery());
        YearMonth month = YearMonth.parse(query.get("month"));
        String path = exchange.getRequestURI().getPath();
        receivedTraceIds.add(path + " " + exchange.getRequestHeaders().getFirst("X-Trace-Id"));
        try {
            if (path.equals("/bills/details")) {
                detailRequests.incrementAndGet();
                if (detailsStatus != 200) {
                    send(exchange, detailsStatus, Map.of("code", "INTERNAL_ERROR", "message", "모의 장애"));
                    return;
                }
                send(exchange, 200, details(month, query.get("cardCompanyCode"),
                        Integer.parseInt(query.getOrDefault("page", "1")),
                        Integer.parseInt(query.getOrDefault("size", "1000"))));
                return;
            }
            billRequests.incrementAndGet();
            holdIfRequested();
            if (billsStatus != 200) {
                send(exchange, billsStatus, Map.of("code", "INTERNAL_ERROR", "message", "모의 장애"));
                return;
            }
            Object body = billsBody;
            send(exchange, 200, body != null ? body : bills(month));
        } finally {
            exchange.close();
        }
    }

    private void holdIfRequested() {
        CountDownLatch gate = billsGate;
        if (gate == null) {
            return;
        }
        billsArrived.countDown();
        try {
            gate.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // 카드사 청구 총액 = 승인 합계 − 취소 합계, 건수 = 승인 건수 − 취소 건수
    private Map<String, Object> bills(YearMonth month) {
        Map<String, long[]> byCompany = new TreeMap<>();
        for (Billed billed : billedOf(month)) {
            long[] totals = byCompany.computeIfAbsent(billed.cardCompanyCode(), c -> new long[2]);
            int sign = "APPROVAL".equals(billed.transactionType()) ? 1 : -1;
            totals[0] += sign * billed.amount().longValueExact();
            totals[1] += sign;
        }
        List<Map<String, Object>> items = new ArrayList<>();
        byCompany.forEach((company, totals) -> items.add(Map.of(
                "cardCompanyCode", company, "billTotalAmount", totals[0], "billCount", totals[1])));
        return Map.of("month", month.toString(), "items", items);
    }

    private Map<String, Object> details(YearMonth month, String cardCompanyCode, int page, int size) {
        List<Billed> all = billedOf(month).stream().filter(b -> b.cardCompanyCode().equals(cardCompanyCode)).toList();
        List<Map<String, Object>> items = all.stream()
                .skip((long) (page - 1) * size)
                .limit(size)
                .map(b -> Map.<String, Object>of("approvalNo", b.approvalNo(), "transactionType", b.transactionType(),
                        "transactedAt", month.atDay(1) + "T00:00:00+09:00", "billedAmount", b.amount()))
                .toList();
        return Map.of("month", month.toString(), "cardCompanyCode", cardCompanyCode,
                "totalCount", all.size() + detailTotalCountOffset, "items", items);
    }

    private List<Billed> billedOf(YearMonth month) {
        List<Billed> billed = new ArrayList<>();
        for (Billed b : transactionsOf(month)) {
            billed.add(b);
            if (doubleBilled.contains(b.approvalNo())) {
                billed.add(b);
            }
        }
        return billed;
    }

    private List<Billed> transactionsOf(YearMonth month) {
        return owner.query("SELECT card_company_code, approval_no, transaction_type, total_amount FROM card_transaction "
                        + "WHERE transacted_at >= ? AND transacted_at < ? ORDER BY card_company_code, approval_no, transaction_type",
                (rs, i) -> {
                    String approvalNo = rs.getString(2);
                    BigDecimal amount = rs.getBigDecimal(4)
                            .add(BigDecimal.valueOf(wrongBills.getOrDefault(approvalNo, 0L)));
                    return new Billed(rs.getString(1), approvalNo, rs.getString(3), amount);
                },
                Timestamp.valueOf(month.atDay(1).atStartOfDay()),
                Timestamp.valueOf(month.plusMonths(1).atDay(1).atStartOfDay()));
    }

    private static void send(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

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
