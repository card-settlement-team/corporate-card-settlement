package com.cardsettlement.common.config;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");

    // 현재 시각은 이 Clock으로만 얻음. 마감월 판단·30초 재조회를 테스트에서 시각을 옮겨 검증
    @Bean
    public Clock clock() {
        return Clock.system(ZONE);
    }
}
