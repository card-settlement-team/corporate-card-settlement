package com.cardsettlement.transfer.service;

import java.time.YearMonth;
import java.time.format.DateTimeFormatter;

import org.springframework.stereotype.Component;

import com.cardsettlement.common.external.ExternalCallClient;
import com.cardsettlement.common.external.ExternalCallException;
import com.cardsettlement.common.external.ExternalSystem;
import com.cardsettlement.transfer.domain.BankResult;
import com.cardsettlement.transfer.domain.BankResult.Kind;
import com.cardsettlement.transfer.domain.PaymentTransfer;
import com.cardsettlement.transfer.dto.BankTransferRequest;
import com.cardsettlement.transfer.dto.BankTransferResponse;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 모의 은행 이체 요청·상태 조회. 응답을 확정·사람 확인·은행에 없음·모름으로 나눔. DB 트랜잭션 밖에서만 부름.
 */
@Component
public class BankTransferClient {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyyMM");
    // 이력·결과 컬럼이 VARCHAR2 바이트 길이라 한글 3바이트 기준으로 자름. 넘치면 상태 반영 자체가 실패함
    private static final int DETAIL_MAX_LENGTH = 150;
    private static final int MESSAGE_MAX_LENGTH = 60;
    private static final int CODE_MAX_LENGTH = 20;

    private final ExternalCallClient externalCallClient;
    private final ObjectMapper objectMapper;

    public BankTransferClient(ExternalCallClient externalCallClient, ObjectMapper objectMapper) {
        this.externalCallClient = externalCallClient;
        this.objectMapper = objectMapper;
    }

    /**
     * 이체 요청. 재전송도 이 메서드로 하며 언제나 같은 이체번호를 멱등키로 보내 은행에서 한 번만 처리됨.
     */
    public BankResult request(PaymentTransfer transfer) {
        try {
            BankTransferResponse response = externalCallClient.post(ExternalSystem.BANK, "/transfers",
                    transfer.transferNo(), body(transfer), BankTransferResponse.class);
            return ofRequestResponse(transfer, response);
        } catch (ExternalCallException e) {
            return ofRequestFailure(e);
        }
    }

    /**
     * 이체번호로 상태 조회. 404는 은행이 요청을 받지 못한 것이라 재전송 대상.
     */
    public BankResult inquire(PaymentTransfer transfer) {
        try {
            BankTransferResponse response = externalCallClient.get(ExternalSystem.BANK, "/transfers/{transferNo}",
                    BankTransferResponse.class, transfer.transferNo());
            return ofInquiryResponse(transfer, response);
        } catch (ExternalCallException e) {
            if (Integer.valueOf(404).equals(e.getHttpStatus())) {
                return new BankResult(Kind.NOT_FOUND, 404, null, null, null, describe(e, "은행에 이체 내역 없음"));
            }
            return unknown(e);
        }
    }

    static BankResult ofRequestResponse(PaymentTransfer transfer, BankTransferResponse response) {
        if (response == null || !transfer.transferNo().equals(response.transferNo())) {
            return new BankResult(Kind.UNKNOWN, 200, null, null, null, "응답 형식 오류");
        }
        return confirmed(response, 200);
    }

    /**
     * 은행이 처리하지 않았다고 알 수 있는 건 400뿐. 409는 같은 번호로 다른 내용이 처리된 것이라 사람이 확인.
     * 그 밖의 응답·무응답은 처리 여부를 모름.
     */
    BankResult ofRequestFailure(ExternalCallException e) {
        if (e.isNoResponse()) {
            return unknown(e);
        }
        int status = e.getHttpStatus();
        if (status == 400) {
            return new BankResult(Kind.FAILED, status, null, null, null, describe(e, "은행이 요청을 거절함"));
        }
        if (status == 409) {
            return new BankResult(Kind.MANUAL_CHECK, status, null, null, null, describe(e, "같은 이체번호로 다른 요청이 처리됨"));
        }
        return new BankResult(Kind.UNKNOWN, status, null, null, null, describe(e, "처리 여부 모름"));
    }

    /**
     * 은행이 DONE이라고 해도 처리 금액이 우리 이체 금액과 다르면 확정하지 않고 사람이 확인.
     */
    static BankResult ofInquiryResponse(PaymentTransfer transfer, BankTransferResponse response) {
        if (response == null || !transfer.transferNo().equals(response.transferNo())) {
            return new BankResult(Kind.UNKNOWN, 200, null, null, null, "응답 형식 오류");
        }
        if (response.amount() == null || response.amount().compareTo(transfer.transferAmount()) != 0) {
            return new BankResult(Kind.MANUAL_CHECK, 200, limit(response.bankTransactionNo(), 30),
                    limit(response.resultCode(), CODE_MAX_LENGTH), limit(response.resultMessage(), MESSAGE_MAX_LENGTH),
                    "은행 처리 금액 " + response.amount() + " ≠ 이체 금액 " + transfer.transferAmount());
        }
        return confirmed(response, 200);
    }

    private static BankResult confirmed(BankTransferResponse response, int httpStatus) {
        String code = limit(response.resultCode(), CODE_MAX_LENGTH);
        String message = limit(response.resultMessage(), MESSAGE_MAX_LENGTH);
        if (PaymentTransfer.DONE.equals(response.status())) {
            return new BankResult(Kind.DONE, httpStatus, limit(response.bankTransactionNo(), 30), code, message, null);
        }
        if (PaymentTransfer.FAILED.equals(response.status())) {
            return new BankResult(Kind.FAILED, httpStatus, null, code, message, null);
        }
        return new BankResult(Kind.UNKNOWN, httpStatus, null, code, message,
                limit("알 수 없는 상태 " + response.status(), DETAIL_MAX_LENGTH));
    }

    private static BankTransferRequest body(PaymentTransfer transfer) {
        String memo = "법인카드 " + YearMonth.parse(transfer.billingMonth(), MONTH);
        return new BankTransferRequest(transfer.transferNo(), transfer.withdrawBankCode(), transfer.withdrawAccountNo(),
                transfer.depositBankCode(), transfer.depositAccountNo(), transfer.depositHolderName(),
                transfer.transferAmount(), memo);
    }

    private BankResult unknown(ExternalCallException e) {
        String detail = e.isNoResponse() ? limit(String.valueOf(rootCause(e))) : describe(e, "처리 여부 모름");
        return new BankResult(Kind.UNKNOWN, e.getHttpStatus(), null, null, null, detail);
    }

    // 오류 응답의 code는 은행 결과 코드(4자리) 칸이 아니라 이력 상세에 남김
    private String describe(ExternalCallException e, String text) {
        String code = errorCode(e);
        return limit(code == null ? text : code + ": " + text);
    }

    private String errorCode(ExternalCallException e) {
        if (e.getResponseBody() == null || e.getResponseBody().isBlank()) {
            return null;
        }
        try {
            JsonNode code = objectMapper.readTree(e.getResponseBody()).get("code");
            return code == null ? null : limit(code.asText(), 40);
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
        return limit(value, DETAIL_MAX_LENGTH);
    }

    private static String limit(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
