package com.cardsettlement.budget.mapper;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.budget.domain.DepartmentBudget;

@Mapper
public interface BudgetTransferMapper {

    DepartmentBudget selectForUpdate(@Param("departmentCode") String departmentCode,
                                     @Param("budgetMonth") String budgetMonth);

    int addBalance(@Param("departmentCode") String departmentCode,
                   @Param("budgetMonth") String budgetMonth,
                   @Param("delta") BigDecimal delta,
                   @Param("updatedBy") String updatedBy);

    long nextBudgetTransferId();

    void insertBudgetTransfer(@Param("budgetTransferId") long budgetTransferId,
                              @Param("budgetMonth") String budgetMonth,
                              @Param("fromDepartmentCode") String fromDepartmentCode,
                              @Param("toDepartmentCode") String toDepartmentCode,
                              @Param("transferAmount") BigDecimal transferAmount,
                              @Param("transferredAt") LocalDateTime transferredAt,
                              @Param("createdBy") String createdBy);
}
