package com.cardsettlement.department.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;

import com.cardsettlement.department.dto.DepartmentListResponse.DepartmentItem;

@Mapper
public interface DepartmentMapper {

    List<DepartmentItem> selectActiveDepartments();
}
