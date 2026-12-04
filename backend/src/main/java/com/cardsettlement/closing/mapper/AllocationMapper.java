package com.cardsettlement.closing.mapper;

import java.util.Collection;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.closing.domain.AllocationRatio;
import com.cardsettlement.closing.domain.AllocationResult;
import com.cardsettlement.closing.domain.AllocationTarget;

@Mapper
public interface AllocationMapper {

    List<AllocationTarget> selectTargets(@Param("closingMonth") String closingMonth,
                                         @Param("afterEntryId") Long afterEntryId, @Param("limit") int limit);

    List<AllocationRatio> selectRatios(@Param("claimIds") Collection<Long> claimIds);

    int insertResult(AllocationResult result);
}
