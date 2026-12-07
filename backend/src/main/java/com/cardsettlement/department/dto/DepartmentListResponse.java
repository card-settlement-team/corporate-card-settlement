package com.cardsettlement.department.dto;

import java.util.List;

public record DepartmentListResponse(List<DepartmentItem> items) {

    public record DepartmentItem(
            String departmentCode,
            String departmentName,
            String parentDepartmentCode) {
    }
}
