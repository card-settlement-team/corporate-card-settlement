package com.cardsettlement.admin.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.admin.domain.AdminMemberRoleRow;
import com.cardsettlement.admin.domain.AdminMemberRow;
import com.cardsettlement.admin.domain.AdminTargetMember;

@Mapper
public interface AdminMapper {

    long countMembers(@Param("departmentCode") String departmentCode);

    List<AdminMemberRow> selectMembers(@Param("departmentCode") String departmentCode,
                                       @Param("offset") int offset,
                                       @Param("size") int size);

    List<AdminMemberRoleRow> selectRolesByMemberIds(@Param("memberIds") List<Long> memberIds);

    AdminTargetMember selectTargetMember(@Param("memberId") long memberId);

    List<String> selectStoredRoles(@Param("memberId") long memberId);

    int deleteMemberRoles(@Param("memberId") long memberId);

    int insertMemberRole(@Param("memberId") long memberId,
                         @Param("roleCode") String roleCode,
                         @Param("createdAt") LocalDateTime createdAt,
                         @Param("createdBy") String createdBy);

    boolean existsActiveDepartment(@Param("departmentCode") String departmentCode);

    int updateDepartmentManager(@Param("departmentCode") String departmentCode,
                                @Param("managerMemberId") long managerMemberId,
                                @Param("updatedAt") LocalDateTime updatedAt,
                                @Param("updatedBy") String updatedBy);
}
