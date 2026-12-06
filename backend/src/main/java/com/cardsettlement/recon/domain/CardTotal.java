package com.cardsettlement.recon.domain;

import java.math.BigDecimal;

/**
 * 카드사 하나의 월 순액·순건수. 우리 쪽은 미지급금 대변 − 차변, 카드사 쪽은 청구 총액(승인 − 취소).
 */
public record CardTotal(String cardCompanyCode, BigDecimal amount, int count) {
}
