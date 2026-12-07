package com.cardsettlement.claim.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.claim.domain.ApproverRow;
import com.cardsettlement.claim.domain.CardTxValidationRow;
import com.cardsettlement.claim.domain.ClaimAllocationRow;
import com.cardsettlement.claim.domain.ClaimHeaderRow;
import com.cardsettlement.claim.domain.ClaimHistoryRow;
import com.cardsettlement.claim.domain.ClaimItemRow;
import com.cardsettlement.claim.domain.MyClaimSummaryRow;

@Mapper
public interface ClaimMapper {

    long nextClaimId();

    int insertClaim(@Param("claimId") long claimId,
                    @Param("writerMemberId") long writerMemberId,
                    @Param("idempotencyKey") String idempotencyKey,
                    @Param("now") LocalDateTime now,
                    @Param("loginId") String loginId);

    int insertClaimItem(@Param("claimId") long claimId,
                        @Param("cardTransactionId") long cardTransactionId,
                        @Param("accountCode") String accountCode,
                        @Param("purpose") String purpose,
                        @Param("now") LocalDateTime now,
                        @Param("loginId") String loginId);

    int insertClaimAllocation(@Param("claimId") long claimId,
                              @Param("departmentCode") String departmentCode,
                              @Param("allocationRate") int allocationRate,
                              @Param("now") LocalDateTime now,
                              @Param("loginId") String loginId);

    ClaimHeaderRow selectForUpdate(@Param("claimId") long claimId);

    boolean existsSubmitHistory(@Param("claimId") long claimId);

    ClaimHeaderRow selectClaimHeader(@Param("claimId") long claimId);

    List<ClaimItemRow> selectClaimItems(@Param("claimId") long claimId);

    List<ClaimAllocationRow> selectClaimAllocations(@Param("claimId") long claimId);

    List<ClaimHistoryRow> selectClaimHistory(@Param("claimId") long claimId);

    int deleteClaimItems(@Param("claimId") long claimId);

    int deleteClaimAllocations(@Param("claimId") long claimId);

    int deleteClaim(@Param("claimId") long claimId);

    int updateClaimToDraft(@Param("claimId") long claimId,
                           @Param("updatedAt") LocalDateTime updatedAt,
                           @Param("loginId") String loginId);

    int updateClaimToSubmitted(@Param("claimId") long claimId,
                               @Param("approverMemberId") long approverMemberId,
                               @Param("submittedAt") LocalDateTime submittedAt,
                               @Param("loginId") String loginId);

    int insertSubmitHistory(@Param("claimId") long claimId,
                            @Param("actorMemberId") long actorMemberId,
                            @Param("actedAt") LocalDateTime actedAt,
                            @Param("loginId") String loginId);

    List<CardTxValidationRow> selectCardTransactionsByIds(@Param("ids") List<Long> ids);

    List<String> selectValidExpenseAccountCodes(@Param("codes") List<String> codes);

    List<String> selectValidDepartmentCodes(@Param("codes") List<String> codes);

    ApproverRow selectExpectedApprover(@Param("writerMemberId") long writerMemberId);

    long countMyClaims(@Param("memberId") long memberId, @Param("status") String status);

    List<MyClaimSummaryRow> selectMyClaims(@Param("memberId") long memberId,
                                           @Param("status") String status,
                                           @Param("offset") int offset,
                                           @Param("size") int size);
}
