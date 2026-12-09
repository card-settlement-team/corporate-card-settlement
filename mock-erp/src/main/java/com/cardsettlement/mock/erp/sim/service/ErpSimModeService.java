package com.cardsettlement.mock.erp.sim.service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.mock.erp.common.error.ErpApiException;
import com.cardsettlement.mock.erp.sim.domain.ErpSimMode;
import com.cardsettlement.mock.erp.sim.domain.ErpSimModeRecord;
import com.cardsettlement.mock.erp.sim.dto.ErpSimModeRequest;
import com.cardsettlement.mock.erp.sim.dto.ErpSimModeResponse;
import com.cardsettlement.mock.erp.sim.mapper.ErpSimModeMapper;

@Service
public class ErpSimModeService {

    private static final Logger log = LoggerFactory.getLogger(ErpSimModeService.class);
    private static final String SERVER_NAME = "ERP";
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final ErpSimModeMapper simModeMapper;

    public ErpSimModeService(ErpSimModeMapper simModeMapper) {
        this.simModeMapper = simModeMapper;
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void resetToNormalOnStartup() {
        OffsetDateTime now = OffsetDateTime.now(KST).truncatedTo(ChronoUnit.MICROS);
        simModeMapper.updateCurrent(ErpSimMode.NORMAL.name(), now);
        log.info("mock-erp simulation mode initialized to NORMAL on startup");
    }

    @Transactional(readOnly = true)
    public ErpSimModeRecord getCurrentRecord() {
        ErpSimModeRecord record = simModeMapper.findCurrent();
        if (record == null) {
            return new ErpSimModeRecord(ErpSimMode.NORMAL.name(), OffsetDateTime.now(KST).truncatedTo(ChronoUnit.MICROS));
        }
        return record;
    }

    @Transactional(readOnly = true)
    public ErpSimModeResponse getCurrentMode() {
        ErpSimModeRecord record = getCurrentRecord();
        return new ErpSimModeResponse(
                SERVER_NAME,
                record.mode(),
                null,
                record.updatedAt().withOffsetSameInstant(KST));
    }

    @Transactional
    public ErpSimModeResponse updateMode(ErpSimModeRequest request) {
        ErpSimMode targetMode = parseMode(request.mode());
        OffsetDateTime now = OffsetDateTime.now(KST).truncatedTo(ChronoUnit.MICROS);
        simModeMapper.updateCurrent(targetMode.name(), now);
        return new ErpSimModeResponse(SERVER_NAME, targetMode.name(), null, now);
    }

    private ErpSimMode parseMode(String raw) {
        try {
            return ErpSimMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ErpApiException(HttpStatus.BAD_REQUEST, "INVALID_MODE",
                    "지원하지 않는 모드입니다. (NORMAL, FAILURE)");
        }
    }
}
