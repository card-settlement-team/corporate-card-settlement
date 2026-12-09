package com.cardsettlement.common.error;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "입력값을 확인해 주세요."),
    ALLOCATION_RATE_SUM_INVALID(HttpStatus.BAD_REQUEST, "부서 배부 비율의 합계는 100이어야 합니다."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다."),
    LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "아이디 또는 비밀번호가 올바르지 않습니다."),
    ACCOUNT_LOCKED(HttpStatus.UNAUTHORIZED, "로그인 5회 실패로 잠긴 계정입니다. 관리자에게 잠금 해제를 요청해 주세요."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "이 기능을 사용할 권한이 없습니다."),
    NOT_CARD_OWNER(HttpStatus.FORBIDDEN, "본인 카드 내역만 결의할 수 있습니다."),
    NOT_CLAIM_WRITER(HttpStatus.FORBIDDEN, "본인이 작성한 결의만 수정할 수 있습니다."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 정보를 찾을 수 없습니다."),
    NOT_CLAIM_APPROVER(HttpStatus.FORBIDDEN, "이 결의의 결재자가 아닙니다."),
    SELF_APPROVAL_NOT_ALLOWED(HttpStatus.FORBIDDEN, "본인이 작성한 결의는 승인할 수 없습니다."),
    SELF_TRANSFER_APPROVAL_NOT_ALLOWED(HttpStatus.FORBIDDEN, "본인이 등록한 이체는 승인할 수 없습니다. 다른 재무 담당자가 승인해야 합니다."),
    SELF_ROLE_CHANGE_NOT_ALLOWED(HttpStatus.FORBIDDEN, "본인 권한은 변경할 수 없습니다."),
    CLAIM_NOT_FOUND(HttpStatus.NOT_FOUND, "결의를 찾을 수 없습니다."),
    BUDGET_NOT_FOUND(HttpStatus.NOT_FOUND, "부서 예산을 찾을 수 없습니다."),
    RECON_RESULT_NOT_FOUND(HttpStatus.NOT_FOUND, "대사 결과가 없습니다."),
    TRANSFER_NOT_FOUND(HttpStatus.NOT_FOUND, "이체를 찾을 수 없습니다."),
    JOURNAL_ENTRY_NOT_FOUND(HttpStatus.NOT_FOUND, "전표를 찾을 수 없습니다."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "지원하지 않는 요청 방식입니다."),
    CLAIM_NOT_SUBMITTED(HttpStatus.CONFLICT, "이미 승인 또는 반려된 결의입니다."),
    CARD_TRANSACTION_ALREADY_CLAIMED(HttpStatus.CONFLICT, "이미 다른 결의에 담긴 카드 내역입니다."),
    CLAIM_NOT_EDITABLE(HttpStatus.CONFLICT, "상신했거나 승인된 결의는 수정할 수 없습니다."),
    CLAIM_NOT_SUBMITTABLE(HttpStatus.CONFLICT, "작성 중인 결의만 상신할 수 있습니다."),
    APPROVER_NOT_FOUND(HttpStatus.CONFLICT, "결재할 부서장이 지정되어 있지 않습니다. 관리자에게 문의해 주세요."),
    CLAIM_NOT_DELETABLE(HttpStatus.CONFLICT, "상신한 적이 있는 결의는 삭제할 수 없습니다."),
    CLAIM_HAS_CANCELED_TRANSACTION(HttpStatus.CONFLICT, "취소된 카드 내역이 담겨 있습니다. 반려 후 수정해 주세요."),
    CLAIM_SPANS_MONTHS(HttpStatus.CONFLICT, "서로 다른 달의 카드 내역이 담겨 있습니다. 반려 후 달별로 나눠 주세요."),
    CLOSING_IN_PROGRESS(HttpStatus.CONFLICT, "해당 월이 마감 중입니다. 마감이 끝난 뒤 다시 시도해 주세요."),
    CLOSING_ALREADY_CONFIRMED(HttpStatus.CONFLICT, "이미 확정된 월입니다."),
    CLOSING_NOT_CONFIRMED(HttpStatus.CONFLICT, "마감이 확정된 월만 이체할 수 있습니다."),
    TRANSFER_ALREADY_EXISTS(HttpStatus.CONFLICT, "해당 월의 카드 대금 이체가 이미 있습니다."),
    TRANSFER_NOT_APPROVABLE(HttpStatus.CONFLICT, "승인 대기 중인 이체만 승인할 수 있습니다."),
    TRANSFER_NOT_INQUIRABLE(HttpStatus.CONFLICT, "처리 중이거나 수동 확인이 필요한 이체만 다시 조회할 수 있습니다."),
    ACCOUNT_NOT_LOCKED(HttpStatus.CONFLICT, "잠긴 계정이 아닙니다."),
    BUDGET_INSUFFICIENT(HttpStatus.CONFLICT, "예산 잔액이 부족합니다."),
    BUDGET_NOT_ALLOCATED(HttpStatus.CONFLICT, "해당 월 부서 예산이 배정되지 않았습니다. 재무팀에 문의해 주세요."),
    LOCK_TIMEOUT(HttpStatus.CONFLICT, "다른 처리와 겹쳤습니다. 잠시 후 다시 시도해 주세요."),
    INVALID_CLOSING_MONTH(HttpStatus.BAD_REQUEST, "아직 끝나지 않은 월은 마감할 수 없습니다."),
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT, "이미 다른 내용으로 처리된 요청입니다. 화면을 새로 열어 다시 시도해 주세요."),
    REQUEST_IN_PROGRESS(HttpStatus.CONFLICT, "같은 요청을 처리하고 있습니다. 잠시 후 다시 확인해 주세요."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "처리 중 오류가 발생했습니다. 오류 번호(traceId)를 관리자에게 알려 주세요."),
    JOURNAL_NOT_BALANCED(HttpStatus.INTERNAL_SERVER_ERROR, "전표의 차변과 대변 합계가 다릅니다. 관리자에게 문의해 주세요."),
    EXTERNAL_CALL_FAILED(HttpStatus.BAD_GATEWAY, "외부 기관과 통신하지 못했습니다. 잠시 후 다시 시도해 주세요.");

    private final HttpStatus status;
    private final String message;

    ErrorCode(HttpStatus status, String message) {
        this.status = status;
        this.message = message;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getMessage() {
        return message;
    }
}
