package com.cardsettlement.approval.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.approval.domain.ClaimItem;
import com.cardsettlement.approval.domain.ExpenseClaim;

@Mapper
public interface ClaimApprovalMapper {

    ExpenseClaim selectForUpdate(@Param("claimId") long claimId);

    List<ClaimItem> selectItems(@Param("claimId") long claimId);

    int updateDecision(@Param("claimId") long claimId,
                       @Param("claimStatus") String claimStatus,
                       @Param("decidedAt") LocalDateTime decidedAt,
                       @Param("loginId") String loginId);

    int insertHistory(@Param("claimId") long claimId,
                      @Param("actionType") String actionType,
                      @Param("actorMemberId") long actorMemberId,
                      @Param("reason") String reason,
                      @Param("actedAt") LocalDateTime actedAt,
                      @Param("loginId") String loginId);
}
