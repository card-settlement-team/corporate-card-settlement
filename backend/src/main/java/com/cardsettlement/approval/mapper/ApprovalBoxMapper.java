package com.cardsettlement.approval.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.approval.domain.ApprovalBoxRow;

@Mapper
public interface ApprovalBoxMapper {

    long countApprovalBox(@Param("memberId") long memberId, @Param("box") String box);

    List<ApprovalBoxRow> selectApprovalBox(@Param("memberId") long memberId,
                                           @Param("box") String box,
                                           @Param("offset") int offset,
                                           @Param("size") int size);
}
