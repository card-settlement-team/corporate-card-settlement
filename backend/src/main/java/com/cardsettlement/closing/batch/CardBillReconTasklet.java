package com.cardsettlement.closing.batch;

import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;

import com.cardsettlement.recon.service.CardBillReconService;

/**
 * 배부가 끝난 마감 실행을 카드사 청구액과 대사해 확정 또는 불일치로 끝냄.
 */
public class CardBillReconTasklet implements Tasklet {

    private final CardBillReconService cardBillReconService;
    private final long closingRunId;

    public CardBillReconTasklet(CardBillReconService cardBillReconService, long closingRunId) {
        this.cardBillReconService = cardBillReconService;
        this.closingRunId = closingRunId;
    }

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        String result = cardBillReconService.reconcile(closingRunId);
        contribution.setExitStatus(contribution.getExitStatus().addExitDescription(result));
        return RepeatStatus.FINISHED;
    }
}
