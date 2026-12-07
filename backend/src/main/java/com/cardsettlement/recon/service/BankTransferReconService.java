package com.cardsettlement.recon.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.common.error.BusinessException;
import com.cardsettlement.common.error.ErrorCode;
import com.cardsettlement.common.error.ErrorResponse;
import com.cardsettlement.common.external.ExternalCallClient;
import com.cardsettlement.common.external.ExternalSystem;
import com.cardsettlement.recon.domain.ReconResultRow;
import com.cardsettlement.recon.domain.TransferRecord;
import com.cardsettlement.recon.domain.TransferReconItem;
import com.cardsettlement.recon.dto.BankTransferListResponse;
import com.cardsettlement.recon.dto.ReconResultResponse;
import com.cardsettlement.recon.mapper.BankTransferReconMapper;
import com.cardsettlement.transfer.domain.PaymentTransfer;
import com.cardsettlement.transfer.service.TransferProperties;

/**
 * 은행 이체 대사. 이체일의 은행 일자별 이체 내역과 우리 이체 기록을 이체번호로 맞춰 새 회차로 남김.
 * 결과는 기록만 하고 이체 상태는 바꾸지 않음. 은행 호출은 DB 트랜잭션 밖.
 */
@Service
public class BankTransferReconService {

    private static final Logger log = LoggerFactory.getLogger(BankTransferReconService.class);
    private static final DateTimeFormatter BASE_KEY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final Set<String> BANK_STATUSES = Set.of(PaymentTransfer.DONE, PaymentTransfer.FAILED);
    // recon_result.transfer_no VARCHAR2(30), 금액 칸 NUMBER(15)
    private static final int TRANSFER_NO_MAX_LENGTH = 30;
    private static final int AMOUNT_MAX_DIGITS = 15;
    // Oracle IN 목록 최대 1,000개
    private static final int IN_LIST_LIMIT = 1000;

    private final BankTransferReconMapper reconMapper;
    private final ExternalCallClient externalCallClient;
    private final TransferProperties transferProperties;
    private final TransactionTemplate transactionTemplate;
    private final Clock clock;

    public BankTransferReconService(BankTransferReconMapper reconMapper, ExternalCallClient externalCallClient,
                                    TransferProperties transferProperties,
                                    PlatformTransactionManager transactionManager, Clock clock) {
        this.reconMapper = reconMapper;
        this.externalCallClient = externalCallClient;
        this.transferProperties = transferProperties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /**
     * 우리 쪽은 그날 처음 요청한 이체, 은행 쪽은 그날 처리한 이체. 은행 내역의 이체번호가 다른 날 요청한 우리 이체면
     * 그 이체와 맞춤. 은행 내역을 못 받거나 형식이 틀리면 502이고 아무것도 남기지 않음.
     */
    public ReconResultResponse reconcile(String date, String reconciledBy) {
        LocalDate transferDate = parseDate(date);
        String baseKey = transferDate.format(BASE_KEY);

        // 트랜잭션 밖에서 호출. 시간 초과, 5xx는 ExternalCallException → 502
        BankTransferListResponse response = externalCallClient.get(ExternalSystem.BANK,
                "/transfers?date={date}&withdrawAccountNo={account}", BankTransferListResponse.class,
                transferDate.toString(), transferProperties.withdrawAccountNo());
        List<TransferRecord> bank = validated(response, transferDate);

        List<TransferRecord> ours = transactionTemplate.execute(status -> ourTransfers(transferDate, bank));
        List<TransferReconItem> items = BankTransferMatcher.compare(ours, bank);
        if (items.isEmpty()) {
            return ReconResultResponse.empty(transferDate.toString(), now());
        }

        int runNo = save(baseKey, items, reconciledBy);
        long mismatches = items.stream().filter(item -> !item.matched()).count();
        log.info("이체 대사 종료 이체일={} 회차={} 건수={} 불일치={}", transferDate, runNo, items.size(), mismatches);
        return result(transferDate, runNo);
    }

    public ReconResultResponse result(String date, Integer runNo) {
        return result(parseDate(date), runNo);
    }

    private ReconResultResponse result(LocalDate transferDate, Integer runNo) {
        String baseKey = transferDate.format(BASE_KEY);
        Integer targetRunNo = runNo != null ? runNo : reconMapper.selectLatestRunNo(baseKey);
        List<ReconResultRow> rows = targetRunNo == null ? List.of() : reconMapper.selectResults(baseKey, targetRunNo);
        if (rows.isEmpty()) {
            throw new BusinessException(ErrorCode.RECON_RESULT_NOT_FOUND);
        }
        return ReconResultResponse.ofBankTransfer(transferDate.toString(), rows);
    }

    private List<TransferRecord> ourTransfers(LocalDate transferDate, List<TransferRecord> bank) {
        List<TransferRecord> ours = new ArrayList<>(reconMapper.selectRequestedBetween(
                transferDate.atStartOfDay(), transferDate.plusDays(1).atStartOfDay()));
        Set<String> known = new HashSet<>();
        ours.forEach(record -> known.add(record.transferNo()));
        List<String> otherDays = bank.stream().map(TransferRecord::transferNo).filter(no -> !known.contains(no)).toList();
        for (int from = 0; from < otherDays.size(); from += IN_LIST_LIMIT) {
            ours.addAll(reconMapper.selectByTransferNos(
                    otherDays.subList(from, Math.min(from + IN_LIST_LIMIT, otherDays.size()))));
        }
        return ours;
    }

    /**
     * 회차 = 그 이체일의 마지막 회차 + 1. 대사 결과 저장끼리는 한 줄로 세워 같은 회차를 두 번 쓰지 않음.
     */
    private int save(String baseKey, List<TransferReconItem> items, String reconciledBy) {
        return transactionTemplate.execute(status -> {
            // MAX + 1 채번 경합 방지. 먼저 잡은 대사가 커밋한 뒤 MAX를 읽어 두 대사가 한 회차로 섞이지 않음
            reconMapper.lockReconResult();
            Integer latest = reconMapper.selectLatestRunNo(baseKey);
            int runNo = latest == null ? 1 : latest + 1;
            LocalDateTime reconciledAt = now();
            items.forEach(item -> reconMapper.insertResult(item, baseKey, runNo, reconciledAt, reconciledBy));
            return runNo;
        });
    }

    /**
     * 은행 내역을 믿기 전에 검사. 날짜가 다르거나 값이 빠진 내역으로 대사하면 틀린 불일치가 기록으로 남음.
     */
    private static List<TransferRecord> validated(BankTransferListResponse response, LocalDate transferDate) {
        if (response == null || !transferDate.toString().equals(response.date()) || response.items() == null) {
            throw invalidBankResponse(transferDate, null, "날짜 또는 목록 없음");
        }
        Set<String> seen = new HashSet<>();
        List<TransferRecord> records = new ArrayList<>();
        for (BankTransferListResponse.Item item : response.items()) {
            String problem = problemOf(item, seen);
            if (problem != null) {
                // 계좌번호가 로그에 남지 않게 이체번호와 사유만
                throw invalidBankResponse(transferDate, item == null ? null : item.transferNo(), problem);
            }
            records.add(new TransferRecord(item.transferNo(), null, item.amount(), item.status()));
        }
        return records;
    }

    private static String problemOf(BankTransferListResponse.Item item, Set<String> seen) {
        if (item == null || item.transferNo() == null || item.transferNo().isBlank()) {
            return "이체번호 없음";
        }
        if (item.transferNo().length() > TRANSFER_NO_MAX_LENGTH) {
            return "이체번호 길이 초과";
        }
        if (!isWonAmount(item.amount())) {
            return "금액 오류";
        }
        if (!BANK_STATUSES.contains(item.status())) {
            return "상태 값 오류";
        }
        return seen.add(item.transferNo()) ? null : "이체번호 중복";
    }

    /**
     * 0보다 큰 원 단위 정수, 15자리 이하. 원 미만이 NUMBER(15)에 들어가면 반올림되어 은행이 보낸 값과 다른 금액이 남음.
     */
    static boolean isWonAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            return false;
        }
        BigDecimal stripped = amount.stripTrailingZeros();
        return stripped.scale() <= 0 && stripped.precision() - stripped.scale() <= AMOUNT_MAX_DIGITS;
    }

    private static BusinessException invalidBankResponse(LocalDate transferDate, String transferNo, String reason) {
        log.warn("은행 이체 내역 형식 오류 이체일={} 이체번호={} 사유={}", transferDate, transferNo, reason);
        return new BusinessException(ErrorCode.EXTERNAL_CALL_FAILED);
    }

    private static LocalDate parseDate(String date) {
        try {
            return LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            throw new BusinessException(ErrorCode.INVALID_REQUEST,
                    List.of(new ErrorResponse.FieldError("date", "YYYY-MM-DD 형식으로 입력해 주세요.")));
        }
    }

    // DB TIMESTAMP와 같은 값으로 비교하려고 밀리초로 자름
    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }
}
