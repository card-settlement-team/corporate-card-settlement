package com.cardsettlement.mock.card;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import com.cardsettlement.mock.card.common.trace.TraceIdFilter;
import com.cardsettlement.mock.card.support.PostgresTestSupport;

class MockCardApplicationTests extends PostgresTestSupport {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void healthEndpointReportsUpWithoutExposingInternalDetails() {
        ResponseEntity<Map> response = restTemplate.getForEntity("/actuator/health", Map.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("status")).isEqualTo("UP");
        assertThat(response.getBody()).doesNotContainKey("components");
    }

    @Test
    void connectsToIsolatedPostgresDatabase() {
        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT current_database() AS db, current_user AS usr");

        assertThat(row.get("db")).isEqualTo("mock_card");
        assertThat(row.get("usr")).isEqualTo("mock_card");
    }

    @Test
    void propagatesIncomingTraceIdHeader() {
        HttpHeaders headers = new HttpHeaders();
        headers.set(TraceIdFilter.HEADER, "trace-card-12345");

        ResponseEntity<String> response = restTemplate.exchange(
                "/actuator/health", HttpMethod.GET, new HttpEntity<>(headers), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst(TraceIdFilter.HEADER)).isEqualTo("trace-card-12345");
    }

    @Test
    void generatesTraceIdWhenHeaderMissing() {
        ResponseEntity<String> response = restTemplate.getForEntity("/actuator/health", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String traceId = response.getHeaders().getFirst(TraceIdFilter.HEADER);
        assertThat(traceId).isNotBlank().matches("[a-f0-9]{32}");
    }

    @Test
    void replacesInvalidOrOverlongTraceId() {
        HttpHeaders invalidHeaders = new HttpHeaders();
        invalidHeaders.set(TraceIdFilter.HEADER, "bad trace;inject");

        ResponseEntity<String> invalidResp = restTemplate.exchange(
                "/actuator/health", HttpMethod.GET, new HttpEntity<>(invalidHeaders), String.class);
        String replaced = invalidResp.getHeaders().getFirst(TraceIdFilter.HEADER);
        assertThat(replaced).isNotEqualTo("bad trace;inject").matches("[a-f0-9]{32}");

        HttpHeaders overlongHeaders = new HttpHeaders();
        overlongHeaders.set(TraceIdFilter.HEADER, "a".repeat(65));

        ResponseEntity<String> overlongResp = restTemplate.exchange(
                "/actuator/health", HttpMethod.GET, new HttpEntity<>(overlongHeaders), String.class);
        assertThat(overlongResp.getHeaders().getFirst(TraceIdFilter.HEADER)).matches("[a-f0-9]{32}");
    }
}
