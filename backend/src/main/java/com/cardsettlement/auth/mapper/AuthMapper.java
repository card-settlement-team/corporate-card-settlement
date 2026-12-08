package com.cardsettlement.auth.mapper;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.auth.domain.MemberAuthRow;
import com.cardsettlement.auth.domain.MemberLockState;

@Mapper
public interface AuthMapper {

    Optional<MemberAuthRow> findByLoginId(@Param("loginId") String loginId);

    Optional<MemberAuthRow> findByMemberId(@Param("memberId") Long memberId);

    List<String> findRolesByMemberId(@Param("memberId") Long memberId);

    MemberLockState selectLockStateForUpdate(@Param("memberId") long memberId);

    int updateLoginFailure(@Param("memberId") long memberId,
                           @Param("loginFailCount") int loginFailCount,
                           @Param("lockedAt") LocalDateTime lockedAt,
                           @Param("updatedAt") LocalDateTime updatedAt,
                           @Param("updatedBy") String updatedBy);

    int resetLoginFailCount(@Param("memberId") long memberId,
                            @Param("updatedAt") LocalDateTime updatedAt,
                            @Param("updatedBy") String updatedBy);

    int insertAccountLockAudit(@Param("targetMemberId") long targetMemberId,
                               @Param("occurredAt") LocalDateTime occurredAt);
}
