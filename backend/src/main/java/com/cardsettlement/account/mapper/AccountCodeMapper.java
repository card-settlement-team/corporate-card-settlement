package com.cardsettlement.account.mapper;

import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.account.dto.AccountCodeListResponse.Item;

@Mapper
public interface AccountCodeMapper {

    List<Item> selectActiveAccountCodes(@Param("accountType") String accountType);
}
