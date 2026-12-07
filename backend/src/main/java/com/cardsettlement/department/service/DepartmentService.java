package com.cardsettlement.department.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.department.dto.DepartmentListResponse;
import com.cardsettlement.department.mapper.DepartmentMapper;

@Service
public class DepartmentService {

    private final DepartmentMapper departmentMapper;

    public DepartmentService(DepartmentMapper departmentMapper) {
        this.departmentMapper = departmentMapper;
    }

    @Transactional(readOnly = true)
    public DepartmentListResponse listActiveDepartments() {
        return new DepartmentListResponse(departmentMapper.selectActiveDepartments());
    }
}
