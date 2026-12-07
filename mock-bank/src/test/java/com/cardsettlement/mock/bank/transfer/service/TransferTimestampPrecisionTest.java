package com.cardsettlement.mock.bank.transfer.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.cardsettlement.mock.bank.support.PostgresTestSupport;
import com.cardsettlement.mock.bank.transfer.domain.TransferOutcome;
import com.cardsettlement.mock.bank.transfer.dto.BankTransferRequest;
import com.cardsettlement.mock.bank.transfer.mapper.BankTransferMapper;

class TransferTimestampPrecisionTest extends PostgresTestSupport {

    @Autowired
    private BankTransferMapper mapper;

    @Test
    void nanosecondClockProducesIdenticalTimestampOnInitialAndIdempotentReplay() {
        // GitHub Actions Linux 환경과 동일한 나노초 9자리 시각 재현
        Clock nanoClock = Clock.fixed(Instant.parse("2026-12-07T02:07:06.751476218Z"), ZoneOffset.ofHours(9));
        TransferPersistenceService service = new TransferPersistenceService(mapper, nanoClock);

        BankTransferRequest request = new BankTransferRequest(
                "TRF-NANO-PRECISION-001",
                "088",
                "110-123-456789",
                "999",
                "110-200-300001",
                "모의카드사A",
                new BigDecimal("100000"),
                "나노초 정밀도 회귀 테스트");

        TransferOutcome first = service.executeAndCommit(request.transferNo(), request);
        TransferOutcome replay = service.executeAndCommit(request.transferNo(), request);

        assertThat(first.replayed()).isFalse();
        assertThat(replay.replayed()).isTrue();
        assertThat(first.record().processedAt().getNano() % 1000).isZero();
        assertThat(replay.record().processedAt().toInstant())
                .isEqualTo(first.record().processedAt().toInstant());
        assertThat(replay.record().processedAt().withOffsetSameInstant(ZoneOffset.ofHours(9)))
                .isEqualTo(first.record().processedAt());
    }
}
