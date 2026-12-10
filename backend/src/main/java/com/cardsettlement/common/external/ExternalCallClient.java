package com.cardsettlement.common.external;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * 모의 카드사·은행·ERP 호출 공통. 시간 제한, traceId 전달, 실패 구분을 한 곳에서 처리.
 * DB 트랜잭션 안에서 부르지 않음(요청 기록을 먼저 커밋한 뒤 호출).
 */
@Component
public class ExternalCallClient {

    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    static final Duration READ_TIMEOUT = Duration.ofSeconds(3);

    private final Map<ExternalSystem, RestClient> clients = new EnumMap<>(ExternalSystem.class);

    public ExternalCallClient(RestClient.Builder builder, ExternalCallProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(READ_TIMEOUT);

        ClientHttpRequestInterceptor traceIdInterceptor = (request, body, execution) -> {
            String traceId = TraceIdFilter.currentTraceId();
            if (traceId != null) {
                request.getHeaders().set(TraceIdFilter.HEADER, traceId);
            }
            return execution.execute(request, body);
        };

        for (ExternalSystem target : ExternalSystem.values()) {
            clients.put(target, builder.clone()
                    .baseUrl(properties.baseUrl(target))
                    .requestFactory(requestFactory)
                    .requestInterceptor(traceIdInterceptor)
                    .build());
        }
    }

    public <T> T get(ExternalSystem target, String uri, Class<T> responseType, Object... uriVariables) {
        try {
            return clients.get(target).get()
                    .uri(uri, uriVariables)
                    .retrieve()
                    .body(responseType);
        } catch (RestClientException e) {
            throw translate(target, e);
        }
    }

    /**
     * 상태를 바꾸는 요청. idempotencyKey는 업무 번호(이체번호, 전표번호)로, 상대가 같은 키를 한 번만 처리함.
     */
    public <T> T post(ExternalSystem target, String uri, String idempotencyKey, Object body, Class<T> responseType) {
        try {
            return clients.get(target).post()
                    .uri(uri)
                    .header("Idempotency-Key", idempotencyKey)
                    // String 본문(ERP 아웃박스 payload)도 text/plain이 아닌 JSON으로 그대로 보냄
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(responseType);
        } catch (RestClientException e) {
            throw translate(target, e);
        }
    }

    private ExternalCallException translate(ExternalSystem target, RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            return new ExternalCallException(target, response.getStatusCode().value(),
                    response.getResponseBodyAsString(), e);
        }
        // 시간 초과·연결 끊김·응답 해석 실패는 모두 응답 없음으로. 상대는 이미 처리했을 수 있음
        return new ExternalCallException(target, null, null, e);
    }
}
