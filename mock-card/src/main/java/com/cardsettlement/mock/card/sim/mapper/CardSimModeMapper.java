package com.cardsettlement.mock.card.sim.mapper;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.mock.card.sim.domain.CardSimModeRecord;

@Mapper
public interface CardSimModeMapper {

    CardSimModeRecord findCurrent();

    int updateCurrent(@Param("mode") String mode,
                      @Param("diffAmount") BigDecimal diffAmount,
                      @Param("targetCardCompanyCode") String targetCardCompanyCode,
                      @Param("targetApprovalNo") String targetApprovalNo,
                      @Param("updatedAt") OffsetDateTime updatedAt);
}
