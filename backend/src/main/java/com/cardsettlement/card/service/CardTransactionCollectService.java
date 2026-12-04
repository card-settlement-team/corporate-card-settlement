package com.cardsettlement.card.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.card.domain.CardTransaction;
import com.cardsettlement.card.dto.CardTransactionItem;
import com.cardsettlement.card.dto.CardTransactionPage;
import com.cardsettlement.card.dto.CollectResult;
import com.cardsettlement.card.mapper.CardTransactionMapper;
import com.cardsettlement.common.config.ClockConfig;
import com.cardsettlement.common.external.ExternalCallClient;
import com.cardsettlement.common.external.ExternalSystem;
import com.cardsettlement.ledger.service.JournalReversalService;

/**
 * 모의 카드사에서 승인·취소 내역을 받아 저장하고, 원 전표가 있는 취소는 반대 분개를 만듦.
 * 5분 주기 수신과 관리자 즉시 수신이 같이 씀. 같은 내역은 (카드사, 승인번호, 구분) UNIQUE로 1건만 남김.
 */
@Service
public class CardTransactionCollectService {

    private static final Logger log = LoggerFactory.getLogger(CardTransactionCollectService.class);

    static final Duration OVERLAP = Duration.ofMinutes(5);
    static final Duration MAX_RANGE = Duration.ofDays(7);
    static final int PAGE_SIZE = 1000;

    private static final Set<String> TRANSACTION_TYPES = Set.of("APPROVAL", "CANCEL");
    private static final Comparator<CardTransactionItem> BUSINESS_KEY_ORDER = Comparator
            .comparing(CardTransactionItem::cardCompanyCode)
            .thenComparing(CardTransactionItem::approvalNo)
            .thenComparing(CardTransactionItem::transactionType);

    private final ExternalCallClient externalCallClient;
    private final CardTransactionMapper cardTransactionMapper;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;
    private final JournalReversalService journalReversalService;

    public CardTransactionCollectService(ExternalCallClient externalCallClient, CardTransactionMapper cardTransactionMapper,
                                         Clock clock, PlatformTransactionManager transactionManager,
                                         JournalReversalService journalReversalService) {
        this.externalCallClient = externalCallClient;
        this.cardTransactionMapper = cardTransactionMapper;
        this.clock = clock;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.journalReversalService = journalReversalService;
    }

    /**
     * 조회 구간은 저장된 카드사 등록 일시 최댓값 − 5분부터 현재까지. 겹친 내역은 UNIQUE로 걸러짐.
     * 카드사 호출이 실패하면 그 구간은 하나도 저장하지 않고 예외를 던짐 → 다음 주기에 같은 구간을 다시 받음.
     */
    public CollectResult collect(String requestedBy) {
        OffsetDateTime to = OffsetDateTime.now(clock);
        OffsetDateTime from = collectFrom(to);
        CollectResult result = new CollectResult(from, to, 0, 0, 0);

        // 카드사 조회 기간은 최대 7일. 오래 멈췄다면 앞 구간부터 저장해야 다음 시작점이 뒤 구간을 건너뛰지 않음
        for (OffsetDateTime rangeFrom = from; rangeFrom.isBefore(to); rangeFrom = rangeFrom.plus(MAX_RANGE)) {
            OffsetDateTime rangeTo = rangeFrom.plus(MAX_RANGE).isBefore(to) ? rangeFrom.plus(MAX_RANGE) : to;
            // 카드사 호출은 트랜잭션 밖에서 다 받은 뒤, 저장만 한 트랜잭션으로
            List<CardTransactionItem> items = fetchAll(rangeFrom, rangeTo);
            CollectResult before = result;
            result = transactionTemplate.execute(status -> saveAll(items, requestedBy, before));
        }
        // 저장이 커밋된 뒤에 찾아야 이번에 받은 취소도 대상이 됨. 마감 중이라 미룬 취소도 여기서 다시 찾음
        journalReversalService.reversePendingCancels(requestedBy);
        return result;
    }

    private OffsetDateTime collectFrom(OffsetDateTime to) {
        LocalDateTime maxRegisteredAt = cardTransactionMapper.selectMaxRegisteredAt();
        if (maxRegisteredAt == null) {
            // 처음 수신. 카드사가 허용하는 최대 기간만큼
            return to.minus(MAX_RANGE);
        }
        return maxRegisteredAt.atZone(ClockConfig.ZONE).toOffsetDateTime().minus(OVERLAP);
    }

    private List<CardTransactionItem> fetchAll(OffsetDateTime from, OffsetDateTime to) {
        List<CardTransactionItem> items = new ArrayList<>();
        for (int page = 1; ; page++) {
            CardTransactionPage response = externalCallClient.get(ExternalSystem.CARD,
                    "/transactions?from={from}&to={to}&page={page}&size={size}", CardTransactionPage.class,
                    from.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME), to.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                    page, PAGE_SIZE);
            items.addAll(response.items());
            if (response.items().isEmpty() || (long) page * PAGE_SIZE >= response.totalCount()) {
                return items;
            }
        }
    }

    private CollectResult saveAll(List<CardTransactionItem> items, String requestedBy, CollectResult result) {
        LocalDateTime receivedAt = LocalDateTime.now(clock);
        int saved = 0;
        int duplicate = 0;
        // 동시 수신끼리 같은 순서로 INSERT. 순서가 다르면 서로의 미커밋 행을 기다리다 교착
        for (CardTransactionItem item : items.stream().sorted(BUSINESS_KEY_ORDER).toList()) {
            Long cardId = cardTransactionMapper.selectCardId(item.cardCompanyCode(), item.cardRefNo());
            String rejectReason = cardId == null ? "카드 기준 데이터에 없는 카드" : invalidReason(item);
            if (rejectReason != null) {
                log.error("저장하지 않은 카드 내역 사유={} 카드사={} 승인번호={} 구분={} 카드관리번호={}",
                        rejectReason, item.cardCompanyCode(), item.approvalNo(), item.transactionType(), item.cardRefNo());
                continue;
            }
            try {
                cardTransactionMapper.insert(CardTransaction.of(item, cardId, receivedAt, requestedBy));
                saved++;
            } catch (DuplicateKeyException e) {
                // 이미 받은 내역(겹쳐 조회, 카드사 중복 전송, 동시 수신). Oracle은 실패한 문장만 되돌려 앞서 넣은 행은 유지
                duplicate++;
            }
        }
        return result.add(items.size(), saved, duplicate);
    }

    // DB CHECK에 걸리면 구간 전체가 롤백돼 매 주기 같은 오류가 반복되므로 미리 걸러 냄
    private static String invalidReason(CardTransactionItem item) {
        if (!TRANSACTION_TYPES.contains(item.transactionType())) {
            return "알 수 없는 승인·취소 구분";
        }
        BigDecimal total = item.totalAmount();
        BigDecimal supply = item.supplyAmount();
        BigDecimal vat = item.vatAmount();
        if (total == null || supply == null || vat == null) {
            return "금액 없음";
        }
        // NUMBER(15)는 소수를 반올림해 저장하므로 원 미만이 오면 금액이 조용히 바뀜
        if (!isWholeWon(total) || !isWholeWon(supply) || !isWholeWon(vat)) {
            return "원 미만 금액";
        }
        if (total.signum() <= 0 || supply.signum() < 0 || vat.signum() < 0) {
            return "금액 범위 오류";
        }
        if (total.compareTo(supply.add(vat)) != 0) {
            return "거래 금액 ≠ 공급가 + 부가세";
        }
        return null;
    }

    private static boolean isWholeWon(BigDecimal amount) {
        return amount.stripTrailingZeros().scale() <= 0;
    }
}
