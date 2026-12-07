package com.cardsettlement.budget.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.budget.dto.BudgetListResponse.Item;

@Mapper
public interface BudgetMapper {

    List<Item> selectBudgetsByMonth(@Param("budgetMonth") String budgetMonth);
}
