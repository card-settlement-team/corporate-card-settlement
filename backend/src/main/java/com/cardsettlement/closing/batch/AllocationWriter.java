package com.cardsettlement.closing.batch;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.batch.item.Chunk;
import org.springframework.batch.item.ItemWriter;
import org.springframework.dao.DuplicateKeyException;

import com.cardsettlement.closing.domain.AllocationRatio;
import com.cardsettlement.closing.domain.AllocationResult;
import com.cardsettlement.closing.domain.AllocationTarget;
import com.cardsettlement.closing.domain.DepartmentAllocation;
import com.cardsettlement.closing.mapper.AllocationMapper;
import com.cardsettlement.closing.mapper.ClosingRunMapper;
import com.cardsettlement.closing.service.DepartmentAllocator;

/**
 * 청크의 전표를 부서별로 배부해 저장하고, 같은 트랜잭션에서 처리 위치·건수·배부 합계를 남김.
 */
public class AllocationWriter implements ItemWriter<AllocationTarget> {

    private static final String BATCH = "BATCH";

    private final AllocationMapper allocationMapper;
    private final ClosingRunMapper closingRunMapper;
    private final long closingRunId;

    public AllocationWriter(AllocationMapper allocationMapper, ClosingRunMapper closingRunMapper, long closingRunId) {
        this.allocationMapper = allocationMapper;
        this.closingRunMapper = closingRunMapper;
        this.closingRunId = closingRunId;
    }

    @Override
    public void write(Chunk<? extends AllocationTarget> chunk) {
        List<? extends AllocationTarget> targets = chunk.getItems();
        String closingMonth = closingRunMapper.selectRun(closingRunId).closingMonth();
        Map<Long, List<AllocationRatio>> ratiosByClaim = allocationMapper.selectRatios(
                        targets.stream().map(AllocationTarget::sourceClaimId).distinct().toList())
                .stream()
                .collect(Collectors.groupingBy(AllocationRatio::claimId));

        BigDecimal allocatedAmount = BigDecimal.ZERO;
        for (AllocationTarget target : targets) {
            List<AllocationRatio> ratios = ratiosByClaim.getOrDefault(target.sourceClaimId(), List.of());
            if (ratios.isEmpty()) {
                // 결의는 상신 때 배부 비율을 저장함(없으면 카드 부서 100%). 없으면 마감을 멈추고 데이터 확인
                throw new IllegalStateException("배부 비율 없음 전표=" + target.journalEntryId()
                        + " 결의=" + target.sourceClaimId());
            }
            for (DepartmentAllocation allocation : DepartmentAllocator.allocate(target.baseAmount(), ratios)) {
                insertOnce(AllocationResult.of(closingMonth, closingRunId, target, allocation, BATCH));
                allocatedAmount = allocatedAmount.add(allocation.amount());
            }
        }

        long lastEntryId = targets.get(targets.size() - 1).journalEntryId();
        int updated = closingRunMapper.updateProgress(closingRunId, lastEntryId, targets.size(), allocatedAmount, BATCH);
        if (updated != 1) {
            // 실행이 CLOSING이 아니면 이 청크를 롤백. 확정·불일치로 끝난 실행에 배부가 더해지지 않게 함
            throw new IllegalStateException("마감 중인 실행이 아님 closingRunId=" + closingRunId);
        }
    }

    private void insertOnce(AllocationResult result) {
        try {
            allocationMapper.insertResult(result);
        } catch (DuplicateKeyException e) {
            // 앞 회차가 이미 넣은 (마감월, 전표, 부서). 두 번 반영하지 않고 처음 행을 그대로 둠
        }
    }
}
