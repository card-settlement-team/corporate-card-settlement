package com.cardsettlement.erp.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cardsettlement.erp.dto.ErpOutboxListResponse;
import com.cardsettlement.erp.service.ErpOutboxService;

@RestController
@RequestMapping("/api/erp-outbox")
public class ErpOutboxController {

    private final ErpOutboxService erpOutboxService;

    public ErpOutboxController(ErpOutboxService erpOutboxService) {
        this.erpOutboxService = erpOutboxService;
    }

    @GetMapping
    public ErpOutboxListResponse list(@RequestParam(required = false) String status,
                                      @RequestParam(defaultValue = "1") int page,
                                      @RequestParam(defaultValue = "20") int size) {
        return erpOutboxService.list(status, page, size);
    }
}
