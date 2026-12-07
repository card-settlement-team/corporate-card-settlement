package com.cardsettlement.mock.card.bill.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.mock.card.bill.dto.CardBillDetailResponse;
import com.cardsettlement.mock.card.bill.dto.CardBillResponse;
import com.cardsettlement.mock.card.bill.service.CardBillService;

@RestController
@RequestMapping("/bills")
public class CardBillController {

    private final CardBillService billService;

    public CardBillController(CardBillService billService) {
        this.billService = billService;
    }

    @GetMapping
    public CardBillResponse getBills(@RequestParam String month) {
        return billService.getBills(month);
    }

    @GetMapping("/details")
    public CardBillDetailResponse getBillDetails(
            @RequestParam String month,
            @RequestParam String cardCompanyCode,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "1000") int size) {
        return billService.getBillDetails(month, cardCompanyCode, page, size);
    }
}
