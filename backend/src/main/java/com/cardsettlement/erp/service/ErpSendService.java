package com.cardsettlement.erp.service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.erp.domain.DueOutboxMessage;
import com.cardsettlement.erp.dto.ErpSendResult;
import com.cardsettlement.erp.mapper.OutboxMessageMapper;

/**
 * ERP 전표 전송. 대기와 재시도 시각이 지난 아웃박스를 선점해 전표 ID 순으로 보내고 결과를 반영.
 * 선점은 짧은 트랜잭션, ERP 호출은 트랜잭션 밖. 실패는 응답 종류와 관계없이 재시도 대기로 두고 횟수 제한 없이 같은 전표번호로 다시 보냄.
 */
@Service
public class ErpSendService {

    private static final Logger log = LoggerFactory.getLogger(ErpSendService.class);
    private static final String BATCH = "BATCH";
    // 선점 기한은 한 주기 최대 처리 시간보다 길어야 함. 20건 × (연결 2초 + 응답 3초) = 100초 < 2분
    static final int CLAIM_LIMIT = 20;
    static final Duration LEASE = Duration.ofMinutes(2);
    static final Duration FIRST_RETRY_DELAY = Duration.ofSeconds(30);
    static final Duration MAX_RETRY_DELAY = Duration.ofMinutes(10);
    // retry_count NUMBER(3). 넘기면 ORA-01438로 상태 반영이 실패해 매 주기 같은 전표를 다시 보냄
    static final int MAX_RETRY_COUNT = 999;
    // 30초 + 1분 + 2분 + 4분 + 8분, 약 15분 동안 연속 실패한 시점. 이후는 10분 간격
    static final int LONG_FAILURE_RETRY_COUNT = 6;

    private final OutboxMessageMapper outboxMessageMapper;
    private final ErpJournalClient erpJournalClient;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public ErpSendService(OutboxMessageMapper outboxMessageMapper, ErpJournalClient erpJournalClient,
                          PlatformTransactionManager transactionManager, Clock clock) {
        this.outboxMessageMapper = outboxMessageMapper;
        this.erpJournalClient = erpJournalClient;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * 한 건이 실패해도 나머지는 계속 보냄. 단, 응답이 없으면 이번 주기를 멈추고 남은 건은 다음 주기로 미룸.
     * 반대 분개는 원 전표가 SENT 될 때까지 대상에서 빠짐.
     */
    public ErpSendResult sendDue() {
        LocalDateTime leaseUntil = now().plus(LEASE);
        List<DueOutboxMessage> claimed = claimDue(leaseUntil);
        int sent = 0;
        int retryWait = 0;
        int processed = 0;
        for (DueOutboxMessage message : claimed) {
            processed++;
            ErpJournalClient.Result result = erpJournalClient.send(message);
            try {
                if (apply(message, result)) {
                    sent++;
                } else {
                    retryWait++;
                }
            } catch (RuntimeException e) {
                // 선점 기한이 지나면 다시 대상이 됨. ERP가 이미 받았어도 같은 전표번호라 1건
                log.warn("ERP 전송 결과 반영 실패 entryNo={}. 선점 기한 뒤 다시", message.entryNo(), e);
            }
            if (result.noResponse()) {
                // 이체 재조회, 카드 수신과 스케줄러 스레드 1개를 같이 씀. 무응답이 이어지면 건마다 5초씩 붙잡혀 이체 재조회가 밀림
                break;
            }
        }
        List<DueOutboxMessage> deferred = claimed.subList(processed, claimed.size());
        // 보내지 않은 건은 선점을 풀어 다음 주기에 바로 대상이 되게 함
        deferred.forEach(message -> outboxMessageMapper.release(message.outboxMessageId(), leaseUntil, now(), BATCH));
        if (!claimed.isEmpty()) {
            log.info("ERP 전송 선점={} 전송={} 재시도 대기={} 다음 주기로={}", claimed.size(), sent, retryWait,
                    deferred.size());
        }
        return new ErpSendResult(sent, retryWait, deferred.size());
    }

    /**
     * 보낼 행을 잠그고 next_retry_at을 선점 기한으로 미룬 뒤 바로 커밋. 다른 서버의 전송 작업은 이 행을 건너뜀.
     * 호출 도중 서버가 멈추면 선점 기한이 지난 뒤 다른 서버가 이어서 보냄.
     */
    List<DueOutboxMessage> claimDue(LocalDateTime leaseUntil) {
        LocalDateTime now = now();
        return transactionTemplate.execute(status -> {
            List<Long> ids = outboxMessageMapper.selectDueIds(now, CLAIM_LIMIT);
            if (ids.isEmpty()) {
                return List.of();
            }
            List<DueOutboxMessage> claimed = new ArrayList<>();
            for (DueOutboxMessage message : outboxMessageMapper.lockByIds(ids)) {
                if (outboxMessageMapper.lease(message.outboxMessageId(), leaseUntil, now, BATCH) == 1) {
                    claimed.add(message);
                }
            }
            return claimed;
        });
    }

    private boolean apply(DueOutboxMessage message, ErpJournalClient.Result result) {
        LocalDateTime now = now();
        if (result.accepted()) {
            outboxMessageMapper.markSent(message.outboxMessageId(), now, BATCH);
            return true;
        }
        // 시간 초과여도 ERP는 저장했을 수 있음. 같은 전표번호로 다시 보내면 ERP가 처음 결과를 돌려줌
        int retryCount = Math.min(message.retryCount() + 1, MAX_RETRY_COUNT);
        outboxMessageMapper.markRetryWait(message.outboxMessageId(), retryCount, now.plus(retryDelay(retryCount)),
                result.errorMessage(), BATCH);
        if (retryCount == LONG_FAILURE_RETRY_COUNT) {
            // 횟수 제한 없이 재시도하므로 사람이 알아챌 지점이 필요함. 모니터링은 이 문구로 알림
            log.error("ERP 전송 장기 실패 entryNo={} 재시도 횟수={} 오류={}", message.entryNo(), retryCount,
                    result.errorMessage());
        } else {
            log.warn("ERP 전송 실패 entryNo={} 재시도 횟수={} 오류={}", message.entryNo(), retryCount,
                    result.errorMessage());
        }
        return false;
    }

    /**
     * 재시도 간격은 30초에서 두 배씩 늘려 10분에서 멈춤. 1회 30초, 2회 1분, 3회 2분, 4회 4분, 5회 8분, 6회부터 10분.
     */
    static Duration retryDelay(int retryCount) {
        Duration delay = FIRST_RETRY_DELAY.multipliedBy(1L << Math.min(retryCount - 1, 5));
        return delay.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : delay;
    }

    // DB TIMESTAMP와 같은 값으로 비교하려고 밀리초로 자름
    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
