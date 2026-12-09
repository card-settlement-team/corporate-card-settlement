package com.cardsettlement.budget.mapper;

import java.math.BigDecimal;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.budget.domain.BudgetUsage;

@Mapper
public interface BudgetUsageMapper {

    BigDecimal selectExpenseAmount(@Param("journalEntryId") long journalEntryId);

    List<BudgetUsage> selectUses(@Param("journalEntryId") long journalEntryId);

    List<BudgetUsage> selectRestoredSums(@Param("originalEntryId") long originalEntryId);

    int addUsedAmount(@Param("departmentCode") String departmentCode,
                      @Param("budgetMonth") String budgetMonth,
                      @Param("delta") BigDecimal delta,
                      @Param("updatedBy") String updatedBy);

    void insertUsage(@Param("journalEntryId") long journalEntryId,
                     @Param("claimId") long claimId,
                     @Param("departmentCode") String departmentCode,
                     @Param("budgetMonth") String budgetMonth,
                     @Param("usageType") String usageType,
                     @Param("usageAmount") BigDecimal usageAmount,
                     @Param("createdBy") String createdBy);
}
