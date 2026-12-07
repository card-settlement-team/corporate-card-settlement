package com.cardsettlement.mock.bank.sim.mapper;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.mock.bank.sim.domain.SimModeRecord;

@Mapper
public interface SimModeMapper {

    SimModeRecord findCurrent();

    int updateCurrent(@Param("mode") String mode,
                      @Param("delayMs") int delayMs,
                      @Param("diffAmount") BigDecimal diffAmount,
                      @Param("targetTransferNo") String targetTransferNo,
                      @Param("updatedAt") OffsetDateTime updatedAt);
}
