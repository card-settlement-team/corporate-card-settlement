package com.cardsettlement.erp.service;

import org.springframework.stereotype.Component;

import com.cardsettlement.common.external.ExternalCallClient;
import com.cardsettlement.common.external.ExternalCallException;
import com.cardsettlement.common.external.ExternalSystem;
import com.cardsettlement.erp.domain.DueOutboxMessage;
import com.cardsettlement.erp.dto.ErpJournalResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 모의 ERP 전표 전송. 200이고 같은 전표번호를 돌려받았을 때만 받음으로 봄. DB 트랜잭션 밖에서만 부름.
 */
@Component
public class ErpJournalClient {

    // last_error_message VARCHAR2(500) 바이트. 한글 3바이트 기준으로 잘라야 상태 반영이 실패하지 않음
    private static final int ERROR_MAX_LENGTH = 150;

    /**
     * noResponse는 시간 초과, 연결 실패처럼 응답을 받지 못한 경우. ERP가 저장했는지 모름.
     */
    public record Result(boolean accepted, boolean noResponse, String errorMessage) {
    }

    private final ExternalCallClient externalCallClient;
    private final ObjectMapper objectMapper;

    public ErpJournalClient(ExternalCallClient externalCallClient, ObjectMapper objectMapper) {
        this.externalCallClient = externalCallClient;
        this.objectMapper = objectMapper;
    }

    /**
     * 저장해 둔 payload를 그대로, 전표번호를 멱등키로 보냄. 재전송도 같은 키라 ERP에는 1건만 저장됨.
     */
    public Result send(DueOutboxMessage message) {
        try {
            ErpJournalResponse response = externalCallClient.post(ExternalSystem.ERP, "/journals",
                    message.entryNo(), message.payload(), ErpJournalResponse.class);
            if (response == null || !message.entryNo().equals(response.entryNo())) {
                return new Result(false, false, "200 응답 전표번호 불일치");
            }
            return new Result(true, false, null);
        } catch (ExternalCallException e) {
            return new Result(false, e.isNoResponse(), describe(e));
        }
    }

    private String describe(ExternalCallException e) {
        if (e.isNoResponse()) {
            return limit("응답 없음 " + rootCause(e));
        }
        String code = errorCode(e.getResponseBody());
        return limit(code == null ? String.valueOf(e.getHttpStatus()) : e.getHttpStatus() + " " + code);
    }

    private String errorCode(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            return null;
        }
        try {
            JsonNode code = objectMapper.readTree(responseBody).get("code");
            return code == null ? null : code.asText();
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Throwable rootCause(Throwable e) {
        Throwable cause = e;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }

    private static String limit(String value) {
        return value.length() <= ERROR_MAX_LENGTH ? value : value.substring(0, ERROR_MAX_LENGTH);
    }
}
