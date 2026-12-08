package com.cardsettlement.transfer.mapper;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import com.cardsettlement.transfer.domain.PaymentTransfer;
import com.cardsettlement.transfer.domain.TransferHistory;
import com.cardsettlement.transfer.domain.TransferTarget;
import com.cardsettlement.transfer.domain.TransferUpdate;

@Mapper
public interface PaymentTransferMapper {

    Long selectConfirmedRunId(@Param("closingMonth") String closingMonth);

    List<TransferTarget> selectTargets(@Param("closingRunId") long closingRunId,
                                       @Param("billingMonth") String billingMonth);

    long nextPaymentTransferId();

    int insertTransfer(@Param("paymentTransferId") long paymentTransferId, @Param("transferNo") String transferNo,
                       @Param("target") TransferTarget target, @Param("billingMonth") String billingMonth,
                       @Param("withdrawBankCode") String withdrawBankCode,
                       @Param("withdrawAccountNo") String withdrawAccountNo, @Param("createdBy") String createdBy);

    int updateState(TransferUpdate update);

    int updateApproved(@Param("paymentTransferId") long paymentTransferId, @Param("approvedBy") String approvedBy,
                       @Param("approvedAt") LocalDateTime approvedAt);

    int insertHistory(TransferHistory history);

    PaymentTransfer selectById(@Param("paymentTransferId") long paymentTransferId);

    PaymentTransfer selectByTransferNo(@Param("transferNo") String transferNo);

    PaymentTransfer selectForApproval(@Param("transferNo") String transferNo);

    List<PaymentTransfer> selectByMonth(@Param("billingMonth") String billingMonth);

    List<Long> selectDueInquiries(@Param("now") LocalDateTime now, @Param("limit") int limit);

    List<Long> selectRequestedIds(@Param("requestedBefore") LocalDateTime requestedBefore);

    List<TransferHistory> selectHistories(@Param("paymentTransferId") long paymentTransferId);
}
