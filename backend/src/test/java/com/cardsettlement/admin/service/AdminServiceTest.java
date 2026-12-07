package com.cardsettlement.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import com.cardsettlement.admin.domain.AdminMemberRoleRow;
import com.cardsettlement.admin.domain.AdminMemberRow;
import com.cardsettlement.admin.domain.AdminTargetMember;
import com.cardsettlement.admin.dto.AdminMemberListResponse;
import com.cardsettlement.admin.dto.UpdateManagerResponse;
import com.cardsettlement.admin.dto.UpdateRolesResponse;
import com.cardsettlement.admin.mapper.AdminMapper;
import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class AdminServiceTest {

    private static final LocalDateTime FIXED_KST_NOW = LocalDateTime.of(2026, 12, 7, 15, 0);

    @Mock
    AdminMapper adminMapper;

    private AdminService adminService;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-07T06:00:00Z"), ClockConfig.ZONE);
        adminService = new AdminService(adminMapper, fixedClock);
    }

    @Test
    @DisplayName("ADM-001 (DEC-20): 부서장은 저장된 권한에 APPROVER를 더해 반환한다")
    void listMembersComputesApproverRoleForManager() {
        when(adminMapper.countMembers("D110")).thenReturn(1L);
        when(adminMapper.selectMembers("D110", 0, 20)).thenReturn(List.of(
                new AdminMemberRow(3L, "kim.manager", "김팀장", "D110", "팀장", true)));
        when(adminMapper.selectRolesByMemberIds(List.of(3L))).thenReturn(List.of(
                new AdminMemberRoleRow(3L, "EMPLOYEE")));

        AdminMemberListResponse result = adminService.listMembers("D110", 1, 20);

        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).roles()).containsExactly("EMPLOYEE", "APPROVER");
        assertThat(result.items().get(0).manager()).isTrue();
    }

    @Test
    @DisplayName("ADM-002 (DEC-26): 본인 권한 변경 시 403 SELF_ROLE_CHANGE_NOT_ALLOWED")
    void updateRolesRejectsSelfChange() {
        assertThatThrownBy(() -> adminService.updateMemberRoles(1L, List.of("EMPLOYEE", "ADMIN"), 1L, "admin"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.SELF_ROLE_CHANGE_NOT_ALLOWED);
    }

    @Test
    @DisplayName("ADM-002 (DEC-20): 요청에 APPROVER가 포함되면 400 INVALID_REQUEST(field: roles)")
    void updateRolesRejectsApproverInRequest() {
        assertThatThrownBy(() -> adminService.updateMemberRoles(20L, List.of("EMPLOYEE", "APPROVER"), 1L, "admin"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                    assertThat(be.getFieldErrors()).extracting("field").contains("roles");
                });
    }

    @Test
    @DisplayName("ADM-002: 대상 사용자가 없으면 404 NOT_FOUND")
    void updateRolesNotFoundWhenMemberMissing() {
        when(adminMapper.selectTargetMember(999L)).thenReturn(null);

        assertThatThrownBy(() -> adminService.updateMemberRoles(999L, List.of("EMPLOYEE", "FINANCE"), 1L, "admin"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("ADM-002 (DEC-26): 권한 교체 성공 시 저장 후 전·후 권한과 변경자를 INFO 로그로 남긴다")
    void updateRolesReplacesRolesAndLogsAudit(CapturedOutput output) {
        when(adminMapper.selectTargetMember(20L)).thenReturn(new AdminTargetMember(20L, "D110", "Y", true));
        when(adminMapper.selectStoredRoles(20L)).thenReturn(List.of("EMPLOYEE"));

        UpdateRolesResponse response = adminService.updateMemberRoles(20L, List.of("EMPLOYEE", "FINANCE"), 1L, "admin");

        verify(adminMapper).deleteMemberRoles(20L);
        verify(adminMapper).insertMemberRole(20L, "EMPLOYEE", FIXED_KST_NOW, "admin");
        verify(adminMapper).insertMemberRole(20L, "FINANCE", FIXED_KST_NOW, "admin");
        assertThat(response.roles()).containsExactly("EMPLOYEE", "APPROVER", "FINANCE");
        assertThat(output).contains("권한 변경", "targetMemberId=20", "actorLoginId=admin");
    }

    @Test
    @DisplayName("ADM-003: 존재하지 않는 부서면 404 NOT_FOUND")
    void updateManagerNotFoundWhenDepartmentMissing() {
        when(adminMapper.existsActiveDepartment("D999")).thenReturn(false);

        assertThatThrownBy(() -> adminService.updateDepartmentManager("D999", 3L, "admin"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("ADM-003: 다른 부서 소속 사용자면 400 INVALID_REQUEST(field: memberId)")
    void updateManagerRejectsDifferentDepartmentMember() {
        when(adminMapper.existsActiveDepartment("D110")).thenReturn(true);
        when(adminMapper.selectTargetMember(5L)).thenReturn(new AdminTargetMember(5L, "D120", "Y", false));

        assertThatThrownBy(() -> adminService.updateDepartmentManager("D110", 5L, "admin"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                    assertThat(be.getFieldErrors()).extracting("field").contains("memberId");
                });
    }

    @Test
    @DisplayName("ADM-003: 같은 부서의 활성 사용자를 부서장으로 지정한다")
    void updateManagerSuccess() {
        when(adminMapper.existsActiveDepartment("D110")).thenReturn(true);
        when(adminMapper.selectTargetMember(3L)).thenReturn(new AdminTargetMember(3L, "D110", "Y", false));

        UpdateManagerResponse response = adminService.updateDepartmentManager("D110", 3L, "admin");

        verify(adminMapper).updateDepartmentManager("D110", 3L, FIXED_KST_NOW, "admin");
        assertThat(response.departmentCode()).isEqualTo("D110");
        assertThat(response.managerMemberId()).isEqualTo(3L);
    }
}
