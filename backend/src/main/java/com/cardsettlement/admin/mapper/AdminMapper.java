package com.cardsettlement.admin.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.admin.domain.AdminDepartmentRow;
import com.cardsettlement.admin.domain.AdminMemberRoleRow;
import com.cardsettlement.admin.domain.AdminMemberRow;
import com.cardsettlement.admin.domain.AdminTargetMember;
import com.cardsettlement.admin.domain.MemberAuditHistoryRow;

@Mapper
public interface AdminMapper {

    long countMembers(@Param("departmentCode") String departmentCode);

    List<AdminMemberRow> selectMembers(@Param("departmentCode") String departmentCode,
                                       @Param("offset") int offset,
                                       @Param("size") int size);

    List<AdminMemberRoleRow> selectRolesByMemberIds(@Param("memberIds") List<Long> memberIds);

    AdminTargetMember selectTargetMember(@Param("memberId") long memberId);

    AdminTargetMember selectTargetMemberForUpdate(@Param("memberId") long memberId);

    boolean isActiveDepartmentManager(@Param("memberId") long memberId);

    List<String> selectStoredRoles(@Param("memberId") long memberId);

    int deleteMemberRoles(@Param("memberId") long memberId);

    int insertMemberRole(@Param("memberId") long memberId,
                         @Param("roleCode") String roleCode,
                         @Param("createdAt") LocalDateTime createdAt,
                         @Param("createdBy") String createdBy);

    AdminDepartmentRow selectActiveDepartmentForUpdate(@Param("departmentCode") String departmentCode);

    int updateDepartmentManager(@Param("departmentCode") String departmentCode,
                                @Param("managerMemberId") long managerMemberId,
                                @Param("updatedAt") LocalDateTime updatedAt,
                                @Param("updatedBy") String updatedBy);

    int unlockMember(@Param("memberId") long memberId,
                     @Param("updatedAt") LocalDateTime updatedAt,
                     @Param("updatedBy") String updatedBy);

    int insertAuditHistory(@Param("eventType") String eventType,
                           @Param("targetMemberId") long targetMemberId,
                           @Param("departmentCode") String departmentCode,
                           @Param("beforeValue") String beforeValue,
                           @Param("afterValue") String afterValue,
                           @Param("occurredAt") LocalDateTime occurredAt,
                           @Param("actorLoginId") String actorLoginId);

    long countAuditHistories(@Param("memberId") Long memberId, @Param("eventType") String eventType);

    List<MemberAuditHistoryRow> selectAuditHistories(@Param("memberId") Long memberId,
                                                     @Param("eventType") String eventType,
                                                     @Param("offset") int offset,
                                                     @Param("size") int size);
}
