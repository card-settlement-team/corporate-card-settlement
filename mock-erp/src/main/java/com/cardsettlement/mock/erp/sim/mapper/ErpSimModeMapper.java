package com.cardsettlement.mock.erp.sim.mapper;

import java.time.OffsetDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.mock.erp.sim.domain.ErpSimModeRecord;

@Mapper
public interface ErpSimModeMapper {

    ErpSimModeRecord findCurrent();

    int updateCurrent(@Param("mode") String mode, @Param("updatedAt") OffsetDateTime updatedAt);
}
