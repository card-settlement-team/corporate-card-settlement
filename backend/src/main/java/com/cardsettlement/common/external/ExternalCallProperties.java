package com.cardsettlement.common.external;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "external")
public record ExternalCallProperties(String cardBaseUrl, String bankBaseUrl, String erpBaseUrl) {

    String baseUrl(ExternalSystem target) {
        return switch (target) {
            case CARD -> cardBaseUrl;
            case BANK -> bankBaseUrl;
            case ERP -> erpBaseUrl;
        };
    }
}
