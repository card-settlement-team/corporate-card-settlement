package com.cardsettlement.auth.mapper;

import java.util.List;
import java.util.Optional;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.auth.domain.MemberAuthRow;

@Mapper
public interface AuthMapper {

    Optional<MemberAuthRow> findByLoginId(@Param("loginId") String loginId);

    Optional<MemberAuthRow> findByMemberId(@Param("memberId") Long memberId);

    List<String> findRolesByMemberId(@Param("memberId") Long memberId);
}
