package com.cardsettlement.admin.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.admin.domain.AdminMemberRoleRow;
import com.cardsettlement.admin.domain.AdminMemberRow;
import com.cardsettlement.admin.domain.AdminTargetMember;
import com.cardsettlement.admin.dto.AdminMemberListResponse;
import com.cardsettlement.admin.dto.UpdateManagerResponse;
import com.cardsettlement.admin.dto.UpdateRolesResponse;
import com.cardsettlement.admin.mapper.AdminMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.cardsettlement.common.trace.TraceIdFilter;

/**
 * 관리자 사용자 목록·권한 변경·부서장 지정 (ADM-001 ~ ADM-003).
 */
@Service
public class AdminService {

    private static final Logger log = LoggerFactory.getLogger(AdminService.class);

    private static final String ROLE_EMPLOYEE = "EMPLOYEE";
    private static final String ROLE_APPROVER = "APPROVER";
    private static final Set<String> STORABLE_ROLES = Set.of("EMPLOYEE", "FINANCE", "ADMIN");
    private static final List<String> ROLE_DISPLAY_ORDER = List.of("EMPLOYEE", "APPROVER", "FINANCE", "ADMIN");
    private static final int MAX_SIZE = 100;

    private final AdminMapper adminMapper;
    private final Clock clock;

    public AdminService(AdminMapper adminMapper, Clock clock) {
        this.adminMapper = adminMapper;
        this.clock = clock;
    }

    /**
     * ADM-001: 조직도·권한 관리용 사용자 목록.
     */
    @Transactional(readOnly = true)
    public AdminMemberListResponse listMembers(String departmentCode, int page, int size) {
        List<ErrorResponse.FieldError> errors = new ArrayList<>();
        if (page < 1) {
            errors.add(new ErrorResponse.FieldError("page", "1 이상이어야 합니다."));
        }
        if (size < 1 || size > MAX_SIZE) {
            errors.add(new ErrorResponse.FieldError("size", "1~100 범위여야 합니다."));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, errors);
        }

        String normalizedDept = normalizeBlank(departmentCode);
        long totalCount = adminMapper.countMembers(normalizedDept);
        if (totalCount == 0) {
            return new AdminMemberListResponse(page, size, 0, List.of());
        }

        int offset = (page - 1) * size;
        List<AdminMemberRow> members = adminMapper.selectMembers(normalizedDept, offset, size);
        if (members.isEmpty()) {
            return new AdminMemberListResponse(page, size, totalCount, List.of());
        }

        List<Long> memberIds = members.stream().map(AdminMemberRow::memberId).toList();
        Map<Long, List<String>> rolesByMember = new HashMap<>();
        for (AdminMemberRoleRow row : adminMapper.selectRolesByMemberIds(memberIds)) {
            rolesByMember.computeIfAbsent(row.memberId(), k -> new ArrayList<>()).add(row.roleCode());
        }

        List<AdminMemberListResponse.Item> items = members.stream()
                .map(m -> new AdminMemberListResponse.Item(
                        m.memberId(),
                        m.loginId(),
                        m.memberName(),
                        m.departmentCode(),
                        m.positionName(),
                        computeEffectiveRoles(rolesByMember.getOrDefault(m.memberId(), List.of()), m.manager()),
                        m.manager()))
                .toList();
        return new AdminMemberListResponse(page, size, totalCount, items);
    }

    /**
     * ADM-002: 사용자 권한 목록 통째로 교체(DEC-20, DEC-26).
     */
    @Transactional
    public UpdateRolesResponse updateMemberRoles(long targetMemberId, List<String> requestedRoles,
                                                 long actorMemberId, String actorLoginId) {
        if (targetMemberId == actorMemberId) {
            throw new BusinessException(ErrorCode.SELF_ROLE_CHANGE_NOT_ALLOWED);
        }

        List<String> validatedRoles = validateRequestedRoles(requestedRoles);

        AdminTargetMember target = adminMapper.selectTargetMember(targetMemberId);
        if (target == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }

        List<String> beforeEffective = computeEffectiveRoles(
                adminMapper.selectStoredRoles(targetMemberId), target.manager());

        LocalDateTime now = now();
        adminMapper.deleteMemberRoles(targetMemberId);
        for (String role : validatedRoles) {
            adminMapper.insertMemberRole(targetMemberId, role, now, actorLoginId);
        }

        List<String> afterEffective = computeEffectiveRoles(validatedRoles, target.manager());
        log.info("권한 변경 targetMemberId={} beforeRoles={} afterRoles={} actorLoginId={} traceId={}",
                targetMemberId, beforeEffective, afterEffective, actorLoginId, TraceIdFilter.currentTraceId());

        return new UpdateRolesResponse(targetMemberId, afterEffective);
    }

    /**
     * ADM-003: 부서장 지정. 해당 부서 소속 활성 사용자만 가능.
     */
    @Transactional
    public UpdateManagerResponse updateDepartmentManager(String departmentCode, long managerMemberId,
                                                         String actorLoginId) {
        if (!adminMapper.existsActiveDepartment(departmentCode)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }

        AdminTargetMember target = adminMapper.selectTargetMember(managerMemberId);
        if (target == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }

        if (!departmentCode.equals(target.departmentCode())) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("memberId", "해당 부서 소속 사용자가 아닙니다.")));
        }
        if (!"Y".equals(target.useYn())) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("memberId", "사용 중인 사용자만 부서장으로 지정할 수 있습니다.")));
        }

        adminMapper.updateDepartmentManager(departmentCode, managerMemberId, now(), actorLoginId);
        return new UpdateManagerResponse(departmentCode, managerMemberId);
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    private List<String> validateRequestedRoles(List<String> requestedRoles) {
        if (requestedRoles == null || requestedRoles.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("roles", "필수입니다.")));
        }

        Set<String> unique = new LinkedHashSet<>();
        for (String raw : requestedRoles) {
            String role = normalizeBlank(raw);
            if (ROLE_APPROVER.equals(role)) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST,
                        List.of(new ErrorResponse.FieldError("roles", "APPROVER 권한은 부서장 지정으로 자동 부여됩니다.")));
            }
            if (role == null || !STORABLE_ROLES.contains(role)) {
                throw new BusinessException(ErrorCode.INVALID_REQUEST,
                        List.of(new ErrorResponse.FieldError("roles", "올바른 권한 코드가 아닙니다.")));
            }
            unique.add(role);
        }

        if (!unique.contains(ROLE_EMPLOYEE)) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("roles", "EMPLOYEE 권한은 필수입니다.")));
        }

        return ROLE_DISPLAY_ORDER.stream()
                .filter(unique::contains)
                .toList();
    }

    private List<String> computeEffectiveRoles(List<String> storedRoles, boolean manager) {
        Set<String> merged = new LinkedHashSet<>(storedRoles);
        if (manager) {
            merged.add(ROLE_APPROVER);
        }
        return ROLE_DISPLAY_ORDER.stream()
                .filter(merged::contains)
                .toList();
    }

    private static String normalizeBlank(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
