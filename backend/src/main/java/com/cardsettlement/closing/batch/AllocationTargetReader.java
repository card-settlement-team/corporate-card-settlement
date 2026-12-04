package com.cardsettlement.closing.batch;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import org.springframework.batch.item.ExecutionContext;
import org.springframework.batch.item.ItemStreamReader;

import com.cardsettlement.closing.domain.AllocationTarget;
import com.cardsettlement.closing.domain.ClosingRun;
import com.cardsettlement.closing.mapper.AllocationMapper;
import com.cardsettlement.closing.mapper.ClosingRunMapper;

/**
 * 마감월 전표를 전표 ID 순으로 한 페이지씩 읽음. 시작 위치는 closing_run의 마지막 처리 전표 ID.
 */
public class AllocationTargetReader implements ItemStreamReader<AllocationTarget> {

    private final AllocationMapper allocationMapper;
    private final ClosingRunMapper closingRunMapper;
    private final long closingRunId;
    private final int pageSize;

    private final Deque<AllocationTarget> page = new ArrayDeque<>();
    private String closingMonth;
    private Long lastReadEntryId;

    public AllocationTargetReader(AllocationMapper allocationMapper, ClosingRunMapper closingRunMapper,
                                  long closingRunId, int pageSize) {
        this.allocationMapper = allocationMapper;
        this.closingRunMapper = closingRunMapper;
        this.closingRunId = closingRunId;
        this.pageSize = pageSize;
    }

    @Override
    public void open(ExecutionContext executionContext) {
        ClosingRun run = closingRunMapper.selectRun(closingRunId);
        closingMonth = run.closingMonth();
        // 재시작이면 커밋된 마지막 청크 다음 전표부터. 앞 청크를 다시 읽지도, 건너뛰지도 않음
        lastReadEntryId = run.lastProcessedEntryId();
        page.clear();
    }

    @Override
    public AllocationTarget read() {
        if (page.isEmpty()) {
            List<AllocationTarget> next = allocationMapper.selectTargets(closingMonth, lastReadEntryId, pageSize);
            if (next.isEmpty()) {
                return null;
            }
            page.addAll(next);
            lastReadEntryId = next.get(next.size() - 1).journalEntryId();
        }
        return page.poll();
    }
}
