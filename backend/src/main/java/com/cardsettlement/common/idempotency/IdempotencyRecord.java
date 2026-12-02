package com.cardsettlement.common.idempotency;

import java.time.LocalDateTime;

public class IdempotencyRecord {

    public static final String IN_PROGRESS = "IN_PROGRESS";
    public static final String COMPLETED = "COMPLETED";

    private Long idempotencyRecordId;
    private Long memberId;
    private String idempotencyKey;
    private String requestMethod;
    private String requestPath;
    private String requestHash;
    private String processStatus;
    private Integer responseStatus;
    private String responseBody;
    private LocalDateTime processingStartedAt;
    private LocalDateTime completedAt;
    private String createdBy;

    static IdempotencyRecord inProgress(IdempotencyRequest request, String requestHash, LocalDateTime startedAt) {
        IdempotencyRecord record = new IdempotencyRecord();
        record.memberId = request.memberId();
        record.idempotencyKey = request.idempotencyKey();
        record.requestMethod = request.method();
        record.requestPath = request.path();
        record.requestHash = requestHash;
        record.processStatus = IN_PROGRESS;
        record.processingStartedAt = startedAt;
        record.createdBy = request.loginId();
        return record;
    }

    boolean isSameRequest(IdempotencyRequest request, String requestHash) {
        return requestMethod.equals(request.method())
                && requestPath.equals(request.path())
                && this.requestHash.equals(requestHash);
    }

    boolean isCompleted() {
        return COMPLETED.equals(processStatus);
    }

    public Long getIdempotencyRecordId() {
        return idempotencyRecordId;
    }

    public void setIdempotencyRecordId(Long idempotencyRecordId) {
        this.idempotencyRecordId = idempotencyRecordId;
    }

    public Long getMemberId() {
        return memberId;
    }

    public void setMemberId(Long memberId) {
        this.memberId = memberId;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public void setIdempotencyKey(String idempotencyKey) {
        this.idempotencyKey = idempotencyKey;
    }

    public String getRequestMethod() {
        return requestMethod;
    }

    public void setRequestMethod(String requestMethod) {
        this.requestMethod = requestMethod;
    }

    public String getRequestPath() {
        return requestPath;
    }

    public void setRequestPath(String requestPath) {
        this.requestPath = requestPath;
    }

    public String getRequestHash() {
        return requestHash;
    }

    public void setRequestHash(String requestHash) {
        this.requestHash = requestHash;
    }

    public String getProcessStatus() {
        return processStatus;
    }

    public void setProcessStatus(String processStatus) {
        this.processStatus = processStatus;
    }

    public Integer getResponseStatus() {
        return responseStatus;
    }

    public void setResponseStatus(Integer responseStatus) {
        this.responseStatus = responseStatus;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public void setResponseBody(String responseBody) {
        this.responseBody = responseBody;
    }

    public LocalDateTime getProcessingStartedAt() {
        return processingStartedAt;
    }

    public void setProcessingStartedAt(LocalDateTime processingStartedAt) {
        this.processingStartedAt = processingStartedAt;
    }

    public LocalDateTime getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(LocalDateTime completedAt) {
        this.completedAt = completedAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }
}
