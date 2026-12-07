package com.cardsettlement.mock.bank.sim.service;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;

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

    public static final int DEFAULT_DELAY_MS = 2000;
    public static final int DEFAULT_NO_RESPONSE_MS = 5000;
    public static final BigDecimal DEFAULT_DIFF_AMOUNT = new BigDecimal("10000");
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final SimModeMapper simModeMapper;

    public SimModeService(SimModeMapper simModeMapper) {
        this.simModeMapper = simModeMapper;
    }

    @Transactional(readOnly = true)
    public SimModeRecord currentRecord() {
        return simModeMapper.findCurrent();
    }

    @Transactional(readOnly = true)
    public SimModeResponse getMode() {
        SimModeRecord r = simModeMapper.findCurrent();
        return new SimModeResponse(r.mode(), r.delayMs(), r.diffAmount(), r.targetTransferNo(), r.updatedAt());
    }

    @Transactional
    public SimModeResponse updateMode(SimModeRequest request) {
        SimMode targetMode = parseMode(request.mode());
        int resolvedDelay = resolveDelayMs(targetMode, request.delayMs());
        BigDecimal resolvedDiff = BigDecimal.ZERO;
        String resolvedTarget = null;

        if (targetMode == SimMode.BANK_RECORD_DIFF) {
            resolvedDiff = request.diffAmount() != null ? request.diffAmount() : DEFAULT_DIFF_AMOUNT;
            if (resolvedDiff.signum() == 0) {
                throw new BankApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                        "BANK_RECORD_DIFF 모드의 diffAmount는 0이 아니어야 합니다.");
            }
            if (request.targetTransferNo() != null && !request.targetTransferNo().isBlank()) {
                resolvedTarget = request.targetTransferNo().trim();
            }
        }

        OffsetDateTime now = OffsetDateTime.now(KST);
        simModeMapper.updateCurrent(targetMode.name(), resolvedDelay, resolvedDiff, resolvedTarget, now);
        return new SimModeResponse(targetMode.name(), resolvedDelay, resolvedDiff, resolvedTarget, now);
    }

    private SimMode parseMode(String raw) {
        try {
            return SimMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BankApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "지원하지 않는 모드입니다. (NORMAL, DELAY, NO_RESPONSE, BANK_RECORD_DIFF)");
        }
    }

    private int resolveDelayMs(SimMode mode, Integer requested) {
        return switch (mode) {
            case NORMAL, BANK_RECORD_DIFF -> 0;
            case DELAY -> requested != null ? requested : DEFAULT_DELAY_MS;
            case NO_RESPONSE -> requested != null ? requested : DEFAULT_NO_RESPONSE_MS;
        };
    }
}
