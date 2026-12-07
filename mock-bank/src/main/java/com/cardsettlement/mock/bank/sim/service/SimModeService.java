package com.cardsettlement.mock.bank.sim.service;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.mock.bank.common.error.BankApiException;
import com.cardsettlement.mock.bank.sim.domain.SimMode;
import com.cardsettlement.mock.bank.sim.domain.SimModeRecord;
import com.cardsettlement.mock.bank.sim.dto.SimModeRequest;
import com.cardsettlement.mock.bank.sim.dto.SimModeResponse;
import com.cardsettlement.mock.bank.sim.mapper.SimModeMapper;

@Service
public class SimModeService {

    public static final String SERVER_NAME = "BANK";
    public static final int DEFAULT_DELAY_MILLIS = 5000;
    public static final int DEFAULT_NO_RESPONSE_MILLIS = 60000;
    public static final BigDecimal DEFAULT_DIFF_AMOUNT = BigDecimal.ONE;
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final SimModeMapper simModeMapper;

    public SimModeService(SimModeMapper simModeMapper) {
        this.simModeMapper = simModeMapper;
    }

    /**
     * IF-SIM-001 처리 규칙: 모의 서버 재시작 시 NORMAL로 초기화.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void resetToNormalOnStartup() {
        simModeMapper.updateCurrent(SimMode.NORMAL.name(), 0, BigDecimal.ZERO, null,
                OffsetDateTime.now(KST).truncatedTo(ChronoUnit.MICROS));
    }

    @Transactional(readOnly = true)
    public SimModeRecord currentRecord() {
        return simModeMapper.findCurrent();
    }

    @Transactional(readOnly = true)
    public SimModeResponse getMode() {
        SimModeRecord r = simModeMapper.findCurrent();
        Integer exposedDelay = r.simMode() == SimMode.DELAY ? r.delayMs() : null;
        return new SimModeResponse(SERVER_NAME, r.mode(), exposedDelay, r.updatedAt().withOffsetSameInstant(KST));
    }

    @Transactional
    public SimModeResponse updateMode(SimModeRequest request) {
        SimMode targetMode = parseMode(request.mode());
        int resolvedDelay = resolveDelayMillis(targetMode, request.delayMillis());
        BigDecimal resolvedDiff = BigDecimal.ZERO;
        String resolvedTarget = null;

        if (targetMode == SimMode.BANK_RECORD_DIFF) {
            resolvedDiff = request.diffAmount() != null ? request.diffAmount() : DEFAULT_DIFF_AMOUNT;
            if (resolvedDiff.signum() == 0) {
                throw new BankApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                        "BANK_RECORD_DIFF 모드의 diffAmount는 0이 아니어야 합니다.");
            }
            if (request.transferNo() != null && !request.transferNo().isBlank()) {
                resolvedTarget = request.transferNo().trim();
            }
        }

        OffsetDateTime now = OffsetDateTime.now(KST).truncatedTo(ChronoUnit.MICROS);
        simModeMapper.updateCurrent(targetMode.name(), resolvedDelay, resolvedDiff, resolvedTarget, now);
        Integer exposedDelay = targetMode == SimMode.DELAY ? resolvedDelay : null;
        return new SimModeResponse(SERVER_NAME, targetMode.name(), exposedDelay, now);
    }

    private SimMode parseMode(String raw) {
        try {
            return SimMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BankApiException(HttpStatus.BAD_REQUEST, "INVALID_MODE",
                    "지원하지 않는 모드입니다. (NORMAL, DELAY, NO_RESPONSE, BANK_RECORD_DIFF)");
        }
    }

    private int resolveDelayMillis(SimMode mode, Integer requested) {
        return switch (mode) {
            case NORMAL, BANK_RECORD_DIFF -> 0;
            case DELAY -> requested != null ? requested : DEFAULT_DELAY_MILLIS;
            case NO_RESPONSE -> requested != null ? requested : DEFAULT_NO_RESPONSE_MILLIS;
        };
    }
}
