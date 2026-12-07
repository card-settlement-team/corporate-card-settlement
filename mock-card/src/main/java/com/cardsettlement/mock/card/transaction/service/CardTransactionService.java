package com.cardsettlement.mock.card.transaction.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.mock.card.common.error.CardApiException;
import com.cardsettlement.mock.card.sim.domain.CardSimMode;
import com.cardsettlement.mock.card.sim.domain.CardSimModeRecord;
import com.cardsettlement.mock.card.sim.service.CardSimModeService;
import com.cardsettlement.mock.card.transaction.domain.CardRecord;
import com.cardsettlement.mock.card.transaction.domain.CardTransactionRecord;
import com.cardsettlement.mock.card.transaction.dto.CardTransactionItem;
import com.cardsettlement.mock.card.transaction.dto.CardTransactionPage;
import com.cardsettlement.mock.card.transaction.dto.SimCardListResponse;
import com.cardsettlement.mock.card.transaction.dto.SimRecentTransactionResponse;
import com.cardsettlement.mock.card.transaction.dto.SimTransactionRequest;
import com.cardsettlement.mock.card.transaction.mapper.CardTransactionMapper;

@Service
public class CardTransactionService {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final Duration MAX_QUERY_RANGE = Duration.ofDays(7);
    private static final int MAX_PAGE_SIZE = 1000;
    private static final int MAX_RECENT_LIMIT = 100;
    private static final String TYPE_APPROVAL = "APPROVAL";
    private static final String TYPE_CANCEL = "CANCEL";
    private static final BigDecimal ELEVEN = new BigDecimal("11");

    private final CardTransactionMapper mapper;
    private final CardSimModeService simModeService;

    public CardTransactionService(CardTransactionMapper mapper, CardSimModeService simModeService) {
        this.mapper = mapper;
        this.simModeService = simModeService;
    }

    /**
     * IF-CARD-001: registeredAt 기준 거래 내역 조회 (시작 포함, 종료 제외, 최대 7일).
     * DUPLICATE 모드에서는 DB에 중복 저장하지 않고 응답 목록에서만 동일 거래를 중복 전달한다.
     */
    @Transactional(readOnly = true)
    public CardTransactionPage getTransactions(String fromRaw, String toRaw, int page, int size) {
        OffsetDateTime from = parseOffsetDateTime(fromRaw, "from");
        OffsetDateTime to = parseOffsetDateTime(toRaw, "to");
        if (!from.isBefore(to)) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "from 시각은 to 시각보다 이전이어야 합니다.");
        }
        if (Duration.between(from, to).compareTo(MAX_QUERY_RANGE) > 0) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "조회 기간은 최대 7일 이하여야 합니다.");
        }
        if (page < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "page는 1 이상, size는 1~1000 범위여야 합니다.");
        }

        List<CardTransactionRecord> raw = mapper.findByRegisteredAtRange(from, to);
        CardSimModeRecord modeRecord = simModeService.currentRecord();

        List<CardTransactionItem> allItems = new ArrayList<>();
        for (CardTransactionRecord record : raw) {
            CardTransactionItem item = toItem(record);
            allItems.add(item);
            if (modeRecord.simMode() == CardSimMode.DUPLICATE) {
                allItems.add(item);
            }
        }

        int fromIndex = (page - 1) * size;
        List<CardTransactionItem> pageItems;
        if (fromIndex >= allItems.size()) {
            pageItems = List.of();
        } else {
            int toIndex = Math.min(fromIndex + size, allItems.size());
            pageItems = allItems.subList(fromIndex, toIndex);
        }

        return new CardTransactionPage(page, size, allItems.size(), pageItems);
    }

    /**
     * IF-SIM-002: 카드 승인 또는 전액 취소 거래 생성.
     */
    @Transactional
    public CardTransactionItem createTransaction(SimTransactionRequest request) {
        String type = request.transactionType().trim().toUpperCase(Locale.ROOT);
        if (TYPE_APPROVAL.equals(type)) {
            return createApproval(request);
        }
        if (TYPE_CANCEL.equals(type)) {
            return createCancel(request);
        }
        throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                "transactionType은 APPROVAL 또는 CANCEL이어야 합니다.");
    }

    /**
     * IF-SIM-003: 제어판용 카드 목록 조회 (v0.0.7).
     */
    @Transactional(readOnly = true)
    public SimCardListResponse getCards(String cardCompanyCode) {
        String filter = (cardCompanyCode == null || cardCompanyCode.isBlank()) ? null : cardCompanyCode.trim();
        List<SimCardListResponse.Item> items = mapper.findCards(filter).stream()
                .map(c -> new SimCardListResponse.Item(
                        c.cardRefNo(),
                        c.cardCompanyCode(),
                        c.cardNoLast4(),
                        c.holderName()))
                .toList();
        return new SimCardListResponse(items);
    }

    /**
     * IF-SIM-004: 제어판용 최근 미취소 승인 거래 조회 (거래 일시 최근 순, IF-CARD-001 items[] 동일 형식).
     */
    @Transactional(readOnly = true)
    public SimRecentTransactionResponse getRecentUncanceledApprovals(String cardCompanyCode, String cardRefNo, int limit) {
        if (limit < 1 || limit > MAX_RECENT_LIMIT) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "limit은 1~100 범위여야 합니다.");
        }
        String companyFilter = (cardCompanyCode == null || cardCompanyCode.isBlank()) ? null : cardCompanyCode.trim();
        String cardRefFilter = (cardRefNo == null || cardRefNo.isBlank()) ? null : cardRefNo.trim();
        List<CardTransactionItem> items =
                mapper.findRecentUncanceledApprovals(companyFilter, cardRefFilter, limit).stream()
                        .map(this::toItem)
                        .toList();
        return new SimRecentTransactionResponse(items);
    }

    private CardTransactionItem createApproval(SimTransactionRequest request) {
        if (request.totalAmount() == null) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "승인 금액(totalAmount)이 필요합니다.");
        }

        CardRecord card = resolveCard(request.cardCompanyCode(), request.cardRefNo());
        if (card == null) {
            throw new CardApiException(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND", "등록된 카드를 찾을 수 없습니다.");
        }

        BigDecimal total = request.totalAmount();
        BigDecimal supply;
        BigDecimal vat;
        if (request.supplyAmount() == null && request.vatAmount() == null) {
            // IF-SIM-002 v0.0.7: 부가세 = 총액의 1/11 절사, 공급가 = 총액 - 부가세
            vat = total.divide(ELEVEN, 0, RoundingMode.DOWN);
            supply = total.subtract(vat);
        } else if (request.supplyAmount() == null) {
            vat = request.vatAmount();
            supply = total.subtract(vat);
            if (supply.signum() < 0) {
                throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                        "vatAmount는 totalAmount를 초과할 수 없습니다.");
            }
        } else if (request.vatAmount() != null) {
            supply = request.supplyAmount();
            vat = request.vatAmount();
            if (total.compareTo(supply.add(vat)) != 0) {
                throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                        "totalAmount는 supplyAmount + vatAmount와 일치해야 합니다.");
            }
        } else {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "supplyAmount를 지정할 때는 vatAmount도 함께 지정해야 합니다.");
        }

        OffsetDateTime registeredAt = OffsetDateTime.now(KST).truncatedTo(ChronoUnit.MICROS);
        OffsetDateTime transactedAt = (request.transactedAt() != null
                ? request.transactedAt().withOffsetSameInstant(KST)
                : registeredAt).truncatedTo(ChronoUnit.MICROS);
        String approvalNo = (request.approvalNo() != null && !request.approvalNo().isBlank())
                ? request.approvalNo().trim()
                : String.format("APP%08d", mapper.nextApprovalSeq());
        String merchantName = (request.merchantName() != null && !request.merchantName().isBlank())
                ? request.merchantName().trim()
                : "모의가맹점";

        CardTransactionRecord record = new CardTransactionRecord(
                null,
                card.cardCompanyCode(),
                approvalNo,
                TYPE_APPROVAL,
                card.cardRefNo(),
                card.cardNoLast4(),
                transactedAt,
                total,
                supply,
                vat,
                merchantName,
                request.merchantBusinessNo(),
                registeredAt);

        int inserted = mapper.insertIgnoreConflict(record);
        if (inserted != 1) {
            throw new CardApiException(HttpStatus.CONFLICT, "DUPLICATE_TRANSACTION",
                    "이미 존재하는 승인 거래입니다.");
        }
        return toItem(record);
    }

    private CardTransactionItem createCancel(SimTransactionRequest request) {
        if (request.approvalNo() == null || request.approvalNo().isBlank()) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "취소할 원 승인번호(approvalNo)가 필요합니다.");
        }

        CardRecord card = resolveCard(request.cardCompanyCode(), request.cardRefNo());
        if (card == null) {
            throw new CardApiException(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND", "등록된 카드를 찾을 수 없습니다.");
        }

        String companyCode = card.cardCompanyCode();
        String approvalNo = request.approvalNo().trim();
        CardTransactionRecord original = mapper.findByKey(companyCode, approvalNo, TYPE_APPROVAL);
        if (original == null) {
            throw new CardApiException(HttpStatus.NOT_FOUND, "APPROVAL_NOT_FOUND",
                    "원 승인 거래를 찾을 수 없습니다.");
        }
        if (!original.cardRefNo().equals(card.cardRefNo())) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "원 승인 거래의 카드 정보와 일치하지 않습니다.");
        }
        if (request.totalAmount() != null && request.totalAmount().compareTo(original.totalAmount()) != 0) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    "전액 취소만 가능합니다.");
        }

        OffsetDateTime registeredAt = OffsetDateTime.now(KST).truncatedTo(ChronoUnit.MICROS);
        OffsetDateTime transactedAt = (request.transactedAt() != null
                ? request.transactedAt().withOffsetSameInstant(KST)
                : registeredAt).truncatedTo(ChronoUnit.MICROS);

        CardTransactionRecord cancelRecord = new CardTransactionRecord(
                null,
                original.cardCompanyCode(),
                original.approvalNo(),
                TYPE_CANCEL,
                original.cardRefNo(),
                original.cardNoLast4(),
                transactedAt,
                original.totalAmount(),
                original.supplyAmount(),
                original.vatAmount(),
                original.merchantName(),
                original.merchantBusinessNo(),
                registeredAt);

        int inserted = mapper.insertIgnoreConflict(cancelRecord);
        if (inserted != 1) {
            throw new CardApiException(HttpStatus.CONFLICT, "ALREADY_CANCELED",
                    "이미 취소된 승인 거래입니다.");
        }
        return toItem(cancelRecord);
    }

    private CardRecord resolveCard(String cardCompanyCode, String cardRefNo) {
        String trimmedRef = cardRefNo.trim();
        if (cardCompanyCode != null && !cardCompanyCode.isBlank()) {
            return mapper.findActiveCard(cardCompanyCode.trim(), trimmedRef);
        }
        return mapper.findActiveCardByRefNo(trimmedRef);
    }

    private OffsetDateTime parseOffsetDateTime(String raw, String field) {
        if (raw == null || raw.isBlank()) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    field + " 일시가 필요합니다.");
        }
        try {
            return OffsetDateTime.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw new CardApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                    field + "는 ISO-8601 오프셋 일시 형식이어야 합니다.");
        }
    }

    private CardTransactionItem toItem(CardTransactionRecord r) {
        return new CardTransactionItem(
                r.cardCompanyCode(),
                r.approvalNo(),
                r.transactionType(),
                r.cardRefNo(),
                r.cardNoLast4(),
                r.transactedAt().withOffsetSameInstant(KST),
                r.totalAmount(),
                r.supplyAmount(),
                r.vatAmount(),
                r.merchantName(),
                r.merchantBusinessNo(),
                r.registeredAt().withOffsetSameInstant(KST));
    }
}
