package com.cardsettlement.mock.card.sim.service;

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

import com.cardsettlement.mock.card.common.error.CardApiException;
import com.cardsettlement.mock.card.sim.domain.CardSimMode;
import com.cardsettlement.mock.card.sim.domain.CardSimModeRecord;
import com.cardsettlement.mock.card.sim.dto.CardSimModeRequest;
import com.cardsettlement.mock.card.sim.dto.CardSimModeResponse;
import com.cardsettlement.mock.card.sim.mapper.CardSimModeMapper;

@Service
public class CardSimModeService {

    public static final String SERVER_NAME = "CARD";
    public static final BigDecimal DEFAULT_WRONG_BILL_DIFF = new BigDecimal("1000");
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final CardSimModeMapper mapper;

    public CardSimModeService(CardSimModeMapper mapper) {
        this.mapper = mapper;
    }

    /**
     * IF-SIM-001 처리 규칙: 모의 서버 재시작 시 NORMAL로 초기화.
     */
    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void resetToNormalOnStartup() {
        mapper.updateCurrent(CardSimMode.NORMAL.name(), BigDecimal.ZERO, null, null,
                OffsetDateTime.now(KST).truncatedTo(ChronoUnit.MICROS));
    }

    @Transactional(readOnly = true)
    public CardSimModeRecord currentRecord() {
        return mapper.findCurrent();
    }

    @Transactional(readOnly = true)
    public CardSimModeResponse getMode() {
        CardSimModeRecord r = mapper.findCurrent();
        return new CardSimModeResponse(SERVER_NAME, r.mode(), null, r.updatedAt().withOffsetSameInstant(KST));
    }

    @Transactional
    public CardSimModeResponse updateMode(CardSimModeRequest request) {
        CardSimMode mode = parseMode(request.mode());
        OffsetDateTime now = OffsetDateTime.now(KST).truncatedTo(ChronoUnit.MICROS);

        if (mode == CardSimMode.NORMAL || mode == CardSimMode.DUPLICATE) {
            mapper.updateCurrent(mode.name(), BigDecimal.ZERO, null, null, now);
            return new CardSimModeResponse(SERVER_NAME, mode.name(), null, now);
        }

        BigDecimal diff = request.diffAmount() != null ? request.diffAmount() : DEFAULT_WRONG_BILL_DIFF;
        if (diff.signum() == 0) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "WRONG_BILL 모드의 diffAmount는 0이 아니어야 합니다.");
        }
        String targetCompany = normalizeBlank(request.cardCompanyCode());

        mapper.updateCurrent(mode.name(), diff, targetCompany, null, now);
        return new CardSimModeResponse(SERVER_NAME, mode.name(), null, now);
    }

    private CardSimMode parseMode(String raw) {
        try {
            return CardSimMode.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_MODE",
                    "지원하지 않는 모드입니다. (NORMAL, WRONG_BILL, DUPLICATE)");
        }
    }

    private String normalizeBlank(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }
}
