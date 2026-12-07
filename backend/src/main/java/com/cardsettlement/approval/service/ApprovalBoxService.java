package com.cardsettlement.approval.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cardsettlement.approval.domain.ApprovalBoxRow;
import com.cardsettlement.approval.dto.ApprovalBoxResponse;
import com.cardsettlement.approval.mapper.ApprovalBoxMapper;
import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;

@Service
public class ApprovalBoxService {

    private static final int MAX_SIZE = 100;
    private static final Set<String> VALID_BOXES = Set.of("PENDING", "DONE");

    private final ApprovalBoxMapper approvalBoxMapper;

    public ApprovalBoxService(ApprovalBoxMapper approvalBoxMapper) {
        this.approvalBoxMapper = approvalBoxMapper;
    }

    @Transactional(readOnly = true)
    public ApprovalBoxResponse list(long memberId, String box, int page, int size) {
        validateQuery(box, page, size);

        int offset = (page - 1) * size;
        long totalCount = approvalBoxMapper.countApprovalBox(memberId, box);
        List<ApprovalBoxRow> rows = totalCount == 0
                ? List.of()
                : approvalBoxMapper.selectApprovalBox(memberId, box, offset, size);
        return ApprovalBoxResponse.of(page, size, totalCount, rows, memberId);
    }

    private void validateQuery(String box, int page, int size) {
        List<ErrorResponse.FieldError> errors = new ArrayList<>();
        if (box == null || !VALID_BOXES.contains(box)) {
            errors.add(new ErrorResponse.FieldError("box", "PENDING 또는 DONE이어야 합니다."));
        }
        if (page < 1) {
            errors.add(new ErrorResponse.FieldError("page", "1 이상이어야 합니다."));
        }
        if (size < 1 || size > MAX_SIZE) {
            errors.add(new ErrorResponse.FieldError("size", "1~100 범위여야 합니다."));
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST, errors);
        }
    }
}
