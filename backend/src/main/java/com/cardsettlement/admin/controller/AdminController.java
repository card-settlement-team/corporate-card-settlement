package com.cardsettlement.admin.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.admin.dto.AdminMemberListResponse;
import com.cardsettlement.admin.dto.MemberAuditHistoryResponse;
import com.cardsettlement.admin.dto.UnlockMemberResponse;
import com.cardsettlement.admin.dto.UpdateManagerRequest;
import com.cardsettlement.admin.dto.UpdateManagerResponse;
import com.cardsettlement.admin.dto.UpdateRolesRequest;
import com.cardsettlement.admin.dto.UpdateRolesResponse;
import com.cardsettlement.admin.service.AdminService;
import com.cardsettlement.auth.domain.LoginMember;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/members")
    public AdminMemberListResponse listMembers(
            @RequestParam(required = false) String departmentCode,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return adminService.listMembers(departmentCode, page, size);
    }

    @PutMapping("/members/{memberId}/roles")
    public UpdateRolesResponse updateRoles(
            @AuthenticationPrincipal LoginMember loginMember,
            @PathVariable long memberId,
            @Valid @RequestBody UpdateRolesRequest request) {
        return adminService.updateMemberRoles(memberId, request.roles(), loginMember.memberId(), loginMember.loginId());
    }

    @PutMapping("/departments/{departmentCode}/manager")
    public UpdateManagerResponse updateManager(
            @AuthenticationPrincipal LoginMember loginMember,
            @PathVariable String departmentCode,
            @Valid @RequestBody UpdateManagerRequest request) {
        return adminService.updateDepartmentManager(departmentCode, request.memberId(), loginMember.loginId());
    }

    @PutMapping("/members/{memberId}/unlock")
    public UnlockMemberResponse unlockMember(
            @AuthenticationPrincipal LoginMember loginMember,
            @PathVariable long memberId) {
        return adminService.unlockMember(memberId, loginMember.loginId());
    }

    @GetMapping("/member-audit-histories")
    public MemberAuditHistoryResponse listAuditHistories(
            @RequestParam(required = false) Long memberId,
            @RequestParam(required = false) String eventType,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        return adminService.listAuditHistories(memberId, eventType, page, size);
    }
}
