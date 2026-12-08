package com.cardsettlement.admin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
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

import com.cardsettlement.admin.domain.AdminDepartmentRow;
import com.cardsettlement.admin.domain.AdminMemberRoleRow;
import com.cardsettlement.admin.domain.AdminMemberRow;
import com.cardsettlement.admin.domain.AdminTargetMember;
import com.cardsettlement.admin.domain.MemberAuditHistoryRow;
import com.cardsettlement.admin.dto.AdminMemberListResponse;
import com.cardsettlement.admin.dto.MemberAuditHistoryResponse;
import com.cardsettlement.admin.dto.UnlockMemberResponse;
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
    @DisplayName("ADM-001 (DEC-20, DEC-47): 부서장 APPROVER 계산과 잠금 상태·실패 횟수를 함께 반환한다")
    void listMembersComputesApproverRoleAndLockState() {
        when(adminMapper.countMembers("D110")).thenReturn(1L);
        when(adminMapper.selectMembers("D110", 0, 20)).thenReturn(List.of(
                new AdminMemberRow(3L, "kim.manager", "김팀장", "D110", "팀장", true, true, 5)));
        when(adminMapper.selectRolesByMemberIds(List.of(3L))).thenReturn(List.of(
                new AdminMemberRoleRow(3L, "EMPLOYEE")));

        AdminMemberListResponse result = adminService.listMembers("D110", 1, 20);

        assertThat(result.items()).hasSize(1);
        assertThat(result.items().get(0).roles()).containsExactly("EMPLOYEE", "APPROVER");
        assertThat(result.items().get(0).manager()).isTrue();
        assertThat(result.items().get(0).locked()).isTrue();
        assertThat(result.items().get(0).loginFailCount()).isEqualTo(5);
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
        when(adminMapper.selectTargetMemberForUpdate(999L)).thenReturn(null);

        assertThatThrownBy(() -> adminService.updateMemberRoles(999L, List.of("EMPLOYEE", "FINANCE"), 1L, "admin"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("ADM-002 (DEC-26, DEC-47): 권한 변경 시 ROLE_CHANGE 감사 이력과 INFO 로그를 남긴다")
    void updateRolesReplacesRolesAndInsertsAudit(CapturedOutput output) {
        when(adminMapper.selectTargetMemberForUpdate(20L)).thenReturn(new AdminTargetMember(20L, "D110", "Y", 0, null));
        when(adminMapper.isActiveDepartmentManager(20L)).thenReturn(true);
        when(adminMapper.selectStoredRoles(20L)).thenReturn(List.of("EMPLOYEE"));

        UpdateRolesResponse response = adminService.updateMemberRoles(20L, List.of("EMPLOYEE", "FINANCE"), 1L, "admin");

        verify(adminMapper).deleteMemberRoles(20L);
        verify(adminMapper).insertMemberRole(20L, "EMPLOYEE", FIXED_KST_NOW, "admin");
        verify(adminMapper).insertMemberRole(20L, "FINANCE", FIXED_KST_NOW, "admin");
        verify(adminMapper).insertAuditHistory("ROLE_CHANGE", 20L, null, "EMPLOYEE", "EMPLOYEE,FINANCE", FIXED_KST_NOW, "admin");
        assertThat(response.roles()).containsExactly("EMPLOYEE", "APPROVER", "FINANCE");
        assertThat(output).contains("권한 변경", "targetMemberId=20", "actorLoginId=admin");
    }

    @Test
    @DisplayName("ADM-002 (DEC-47): 권한이 바뀌지 않았으면 감사 이력을 남기지 않는다")
    void updateRolesSkipsAuditWhenUnchanged() {
        when(adminMapper.selectTargetMemberForUpdate(20L)).thenReturn(new AdminTargetMember(20L, "D110", "Y", 0, null));
        when(adminMapper.isActiveDepartmentManager(20L)).thenReturn(false);
        when(adminMapper.selectStoredRoles(20L)).thenReturn(List.of("EMPLOYEE", "FINANCE"));

        adminService.updateMemberRoles(20L, List.of("FINANCE", "EMPLOYEE"), 1L, "admin");

        verify(adminMapper, never()).deleteMemberRoles(anyLong());
        verify(adminMapper, never()).insertAuditHistory(any(), anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("ADM-003: 존재하지 않는 부서면 404 NOT_FOUND")
    void updateManagerNotFoundWhenDepartmentMissing() {
        when(adminMapper.selectActiveDepartmentForUpdate("D999")).thenReturn(null);

        assertThatThrownBy(() -> adminService.updateDepartmentManager("D999", 3L, "admin"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.NOT_FOUND);
    }

    @Test
    @DisplayName("ADM-003: 다른 부서 소속 사용자면 400 INVALID_REQUEST(field: memberId)")
    void updateManagerRejectsDifferentDepartmentMember() {
        when(adminMapper.selectActiveDepartmentForUpdate("D110")).thenReturn(new AdminDepartmentRow("D110", 3L));
        when(adminMapper.selectTargetMember(5L)).thenReturn(new AdminTargetMember(5L, "D120", "Y", 0, null));

        assertThatThrownBy(() -> adminService.updateDepartmentManager("D110", 5L, "admin"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                    assertThat(be.getFieldErrors()).extracting("field").contains("memberId");
                });
    }

    @Test
    @DisplayName("ADM-003 (DEC-47): 부서장이 바뀌면 MANAGER_CHANGE 감사 이력을 남긴다")
    void updateManagerSuccessAndInsertsAudit() {
        when(adminMapper.selectActiveDepartmentForUpdate("D110")).thenReturn(new AdminDepartmentRow("D110", 4L));
        when(adminMapper.selectTargetMember(3L)).thenReturn(new AdminTargetMember(3L, "D110", "Y", 0, null));

        UpdateManagerResponse response = adminService.updateDepartmentManager("D110", 3L, "admin");

        verify(adminMapper).updateDepartmentManager("D110", 3L, FIXED_KST_NOW, "admin");
        verify(adminMapper).insertAuditHistory("MANAGER_CHANGE", 3L, "D110", "4", "3", FIXED_KST_NOW, "admin");
        assertThat(response.departmentCode()).isEqualTo("D110");
        assertThat(response.managerMemberId()).isEqualTo(3L);
    }

    @Test
    @DisplayName("ADM-003 (DEC-47): 같은 사람이면 부서장 감사 이력을 남기지 않는다")
    void updateManagerSkipsAuditWhenSameManager() {
        when(adminMapper.selectActiveDepartmentForUpdate("D110")).thenReturn(new AdminDepartmentRow("D110", 3L));
        when(adminMapper.selectTargetMember(3L)).thenReturn(new AdminTargetMember(3L, "D110", "Y", 0, null));

        adminService.updateDepartmentManager("D110", 3L, "admin");

        verify(adminMapper, never()).updateDepartmentManager(any(), anyLong(), any(), any());
        verify(adminMapper, never()).insertAuditHistory(any(), anyLong(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("ADM-004 (DEC-47): 잠긴 계정을 해제하면 ACCOUNT_UNLOCK 감사 이력을 남긴다")
    void unlockMemberSuccess() {
        when(adminMapper.selectTargetMemberForUpdate(12L))
                .thenReturn(new AdminTargetMember(12L, "D110", "Y", 5, LocalDateTime.of(2026, 12, 7, 14, 0)));

        UnlockMemberResponse response = adminService.unlockMember(12L, "admin");

        verify(adminMapper).unlockMember(12L, FIXED_KST_NOW, "admin");
        verify(adminMapper).insertAuditHistory("ACCOUNT_UNLOCK", 12L, null, "LOCKED", "UNLOCKED", FIXED_KST_NOW, "admin");
        assertThat(response.locked()).isFalse();
        assertThat(response.loginFailCount()).isZero();
    }

    @Test
    @DisplayName("ADM-004 (DEC-47): 잠기지 않은 계정 해제 시 409 ACCOUNT_NOT_LOCKED")
    void unlockMemberRejectsUnlockedAccount() {
        when(adminMapper.selectTargetMemberForUpdate(12L))
                .thenReturn(new AdminTargetMember(12L, "D110", "Y", 2, null));

        assertThatThrownBy(() -> adminService.unlockMember(12L, "admin"))
                .isInstanceOf(BusinessException.class)
                .extracting(e -> ((BusinessException) e).getErrorCode())
                .isEqualTo(ErrorCode.ACCOUNT_NOT_LOCKED);
    }

    @Test
    @DisplayName("ADM-005 (DEC-47): 감사 이력 조회 시 KST OffsetDateTime으로 변환해 반환한다")
    void listAuditHistoriesSuccess() {
        when(adminMapper.countAuditHistories(12L, "ACCOUNT_LOCK")).thenReturn(1L);
        when(adminMapper.selectAuditHistories(12L, "ACCOUNT_LOCK", 0, 20)).thenReturn(List.of(
                new MemberAuditHistoryRow(6L, "ACCOUNT_LOCK", 12L, "kim.employee", "김직원", null,
                        "UNLOCKED", "LOCKED", "SYSTEM", LocalDateTime.of(2026, 12, 8, 9, 30, 12))));

        MemberAuditHistoryResponse result = adminService.listAuditHistories(12L, "ACCOUNT_LOCK", 1, 20);

        assertThat(result.totalCount()).isEqualTo(1L);
        assertThat(result.items().get(0).occurredAt().toString()).isEqualTo("2026-12-08T09:30:12+09:00");
        assertThat(result.items().get(0).actorLoginId()).isEqualTo("SYSTEM");
    }

    @Test
    @DisplayName("ADM-005 (DEC-47): 허용되지 않은 eventType이면 400 INVALID_REQUEST(field: eventType)")
    void listAuditHistoriesRejectsInvalidEventType() {
        assertThatThrownBy(() -> adminService.listAuditHistories(null, "UNKNOWN", 1, 20))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> {
                    BusinessException be = (BusinessException) ex;
                    assertThat(be.getErrorCode()).isEqualTo(ErrorCode.INVALID_REQUEST);
                    assertThat(be.getFieldErrors()).extracting("field").contains("eventType");
                });
    }
}
