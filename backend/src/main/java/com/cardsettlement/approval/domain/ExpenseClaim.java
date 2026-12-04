package com.cardsettlement.approval.domain;

/**
 * 결재 판단에 필요한 expense_claim 컬럼만 담음.
 */
public record ExpenseClaim(
        long claimId,
        long writerMemberId,
        Long approverMemberId,
        String claimStatus) {

    public static final String SUBMITTED = "SUBMITTED";
    public static final String APPROVED = "APPROVED";
    public static final String REJECTED = "REJECTED";
}
