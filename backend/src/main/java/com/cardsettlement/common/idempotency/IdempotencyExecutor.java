package com.cardsettlement.common.idempotency;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Idempotency-Key 요청의 처음 응답을 저장해 같은 키 재요청에 그대로 돌려줌. 결의 생성·상신, 이체 등록·승인이 씀.
 */
@Component
public class IdempotencyExecutor {

    static final Duration TAKE_OVER_AFTER = Duration.ofSeconds(30);
    private static final String HEADER = "Idempotency-Key";

    private final IdempotencyMapper idempotencyMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final TransactionTemplate newTransaction;
    private final TransactionTemplate businessTransaction;

    public IdempotencyExecutor(IdempotencyMapper idempotencyMapper, ObjectMapper objectMapper, Clock clock,
                               PlatformTransactionManager transactionManager) {
        this.idempotencyMapper = idempotencyMapper;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.newTransaction = new TransactionTemplate(transactionManager);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.businessTransaction = new TransactionTemplate(transactionManager);
    }

    /**
     * 같은 키·같은 요청은 처음 2xx 응답을 그대로, 같은 키·다른 요청은 409 IDEMPOTENCY_KEY_REUSED,
     * 처리 중이면 409 REQUEST_IN_PROGRESS. 4xx·5xx로 끝나면 기록을 지워 같은 키로 다시 보낼 수 있음.
     */
    public ResponseEntity<?> execute(IdempotencyRequest request, Supplier<ResponseEntity<?>> action) {
        validateKey(request.idempotencyKey());
        IdempotencyRecord record = occupy(request, hash(request.body()));
        if (record.isCompleted()) {
            return replay(record);
        }

        LocalDateTime startedAt = record.getProcessingStartedAt();
        try {
            // 업무 쓰기와 완료 기록을 한 트랜잭션으로. 5xx면 둘 다 커밋되지 않으므로 같은 키 재시도가 안전
            return businessTransaction.execute(status -> {
                ResponseEntity<?> response = action.get();
                if (!response.getStatusCode().is2xxSuccessful()) {
                    throw new IllegalStateException("멱등 API의 오류는 응답이 아니라 예외로 던져야 함");
                }
                int updated = idempotencyMapper.updateCompleted(record.getIdempotencyRecordId(), startedAt,
                        response.getStatusCode().value(), toJson(response.getBody()), now(), request.loginId());
                if (updated == 0) {
                    // 30초를 넘겨 다른 요청이 넘겨받음 → 이 요청의 업무 쓰기는 롤백
                    throw new BusinessException(ErrorCode.REQUEST_IN_PROGRESS);
                }
                return response;
            });
        } catch (RuntimeException e) {
            // 내 시작 시각일 때만 지움. 넘겨받은 요청의 기록은 건드리지 않음
            newTransaction.executeWithoutResult(status ->
                    idempotencyMapper.deleteInProgress(record.getIdempotencyRecordId(), startedAt));
            throw e;
        }
    }

    private IdempotencyRecord occupy(IdempotencyRequest request, String requestHash) {
        LocalDateTime now = now();
        IdempotencyRecord created = IdempotencyRecord.inProgress(request, requestHash, now);
        try {
            // 처리 중 기록은 업무 트랜잭션과 따로 먼저 커밋. (사용자, 키) UNIQUE로 동시 요청 중 하나만 통과
            newTransaction.executeWithoutResult(status -> idempotencyMapper.insertInProgress(created));
            return created;
        } catch (DuplicateKeyException e) {
            // 같은 키 기록이 이미 있음 → 아래에서 판단
        }

        IdempotencyRecord existing = idempotencyMapper.selectByKey(request.memberId(), request.idempotencyKey());
        if (existing == null) {
            // 그 사이 앞 요청이 4xx·5xx로 끝나 기록이 지워짐. 화면은 1~2초 뒤 같은 키로 다시 보냄
            throw new BusinessException(ErrorCode.REQUEST_IN_PROGRESS);
        }
        if (!existing.isSameRequest(request, requestHash)) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_REUSED);
        }
        if (existing.isCompleted()) {
            return existing;
        }
        if (existing.getProcessingStartedAt().plus(TAKE_OVER_AFTER).isAfter(now)) {
            throw new BusinessException(ErrorCode.REQUEST_IN_PROGRESS);
        }

        // 처리하던 서버가 죽어 30초 넘게 남은 기록. 시작 시각을 바꾼 요청 하나만 넘겨받음
        Integer updated = newTransaction.execute(status -> idempotencyMapper.updateTakeOver(
                existing.getIdempotencyRecordId(), existing.getProcessingStartedAt(), now, request.loginId()));
        if (updated == null || updated == 0) {
            throw new BusinessException(ErrorCode.REQUEST_IN_PROGRESS);
        }
        existing.setProcessingStartedAt(now);
        return existing;
    }

    private ResponseEntity<?> replay(IdempotencyRecord record) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(record.getResponseStatus());
        if (record.getResponseBody() == null) {
            return builder.build();
        }
        try {
            return builder.contentType(MediaType.APPLICATION_JSON)
                    .body(objectMapper.readTree(record.getResponseBody()));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("저장된 멱등 응답을 읽지 못함 id=" + record.getIdempotencyRecordId(), e);
        }
    }

    private void validateKey(String key) {
        try {
            UUID.fromString(key);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError(HEADER, "UUID 형식이어야 합니다.")));
        }
    }

    private String hash(Object body) {
        try {
            byte[] json = body == null ? new byte[0] : objectMapper.writeValueAsBytes(body);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("요청 해시 계산 실패", e);
        }
    }

    private String toJson(Object body) {
        if (body == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(body);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("응답 직렬화 실패", e);
        }
    }

    // DB TIMESTAMP와 정확히 같은 값으로 비교해야 해서 밀리초로 자름
    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
