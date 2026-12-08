package com.cardsettlement.common.idempotency;

/**
 * Idempotency-Key 헤더를 받는 API(결의 생성·상신, 이체 등록·승인)의 요청 정보.
 * body는 요청 본문 객체. 본문이 없는 API는 null
 */
public record IdempotencyRequest(
        long memberId,
        String loginId,
        String idempotencyKey,
        String method,
        String path,
        Object body) {
}
