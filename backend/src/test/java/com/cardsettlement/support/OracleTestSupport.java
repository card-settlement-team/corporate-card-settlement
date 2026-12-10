package com.cardsettlement.support;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;

import javax.sql.DataSource;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.oracle.OracleContainer;

import com.cardsettlement.common.config.ClockConfig;

/**
 * Oracle Free 컨테이너를 테스트 전체에서 하나 띄우고, 앱은 CCS_APP, Flyway는 CCS_OWNER로 붙임.
 * 테스트 메서드에 @Transactional을 붙이지 않음. 실제 커밋·락·UNIQUE로 검증
 */
@SpringBootTest
@Import(OracleTestSupport.TestClockConfig.class)
public abstract class OracleTestSupport {

    protected static final String OWNER_USER = "CCS_OWNER";
    protected static final String OWNER_PASSWORD = "ccs_owner_test";
    protected static final String APP_USER = "CCS_APP";
    protected static final String APP_PASSWORD = "ccs_app_test";

    protected static final OracleContainer ORACLE = new OracleContainer("gvenzl/oracle-free:23-slim-faststart")
            .withSharedMemorySize(1024L * 1024L * 1024L)
            // 업무 시각(Clock)과 같은 KST. 없으면 SYSTIMESTAMP가 UTC라 updated_at이 9시간 어긋남
            .withEnv("TZ", "Asia/Seoul")
            .withStartupTimeout(Duration.ofSeconds(360))
            .waitingFor(Wait.forLogMessage(".*DATABASE IS READY TO USE!.*\\s", 1)
                    .withStartupTimeout(Duration.ofSeconds(360)));

    static {
        ORACLE.start();
        createAccounts();
    }

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", ORACLE::getJdbcUrl);
        registry.add("spring.datasource.username", () -> APP_USER);
        registry.add("spring.datasource.password", () -> APP_PASSWORD);
        registry.add("spring.flyway.url", ORACLE::getJdbcUrl);
        registry.add("spring.flyway.user", () -> OWNER_USER);
        registry.add("spring.flyway.password", () -> OWNER_PASSWORD);
        // 캐시된 테스트 컨텍스트마다 풀이 10개씩 채워 두면 Oracle processes(200)가 차서 ORA-12516
        registry.add("spring.datasource.hikari.minimum-idle", () -> "1");
        registry.add("spring.datasource.hikari.idle-timeout", () -> "10000");
        // 5분 주기 수신이 테스트 중에 끼어들면 card_transaction 건수가 흔들림
        registry.add("card.collect.schedule-enabled", () -> "false");
        // 다른 테스트가 넣어 둔 CLOSING 행을 기동 때 재시작하면 그 테스트 데이터가 바뀜
        registry.add("closing.resume-on-startup", () -> "false");
        // 마감 테스트가 적은 전표로도 청크 여러 개와 청크 사이 중단을 거치게 함
        registry.add("closing.chunk-size", () -> "2");
        // 이체 재조회는 테스트가 시각을 옮겨 직접 부름. 주기 작업·기동 복구가 끼어들면 재조회 횟수가 흔들림
        registry.add("transfer.inquiry.schedule-enabled", () -> "false");
        registry.add("transfer.recover-on-startup", () -> "false");
        registry.add("jwt.secret", () -> "test-only-jwt-secret-key-at-least-32-bytes-long");
        // 매일 09시 이체 대사가 테스트 중에 돌면 대사 회차가 흔들림
        registry.add("recon.bank-transfer.schedule-enabled", () -> "false");
        // ERP 전송은 테스트가 시각을 옮겨 직접 부름. 10초 주기가 끼어들면 재시도 횟수와 전송 순서가 흔들림
        registry.add("erp.outbox.schedule-enabled", () -> "false");
    }

    protected static JdbcTemplate ownerJdbc() {
        DataSource dataSource = new DriverManagerDataSource(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD);
        return new JdbcTemplate(dataSource);
    }

    private static void createAccounts() {
        try (Connection connection = DriverManager.getConnection(ORACLE.getJdbcUrl(), "system", ORACLE.getPassword());
             Statement statement = connection.createStatement()) {
            String script = new ClassPathResource("db/create-accounts.sql").getContentAsString(StandardCharsets.UTF_8);
            for (String sql : script.split(";")) {
                String body = sql.lines().filter(line -> !line.startsWith("--")).reduce("", (a, b) -> a + "\n" + b).trim();
                if (!body.isEmpty()) {
                    statement.execute(body);
                }
            }
        } catch (SQLException | java.io.IOException e) {
            throw new IllegalStateException("테스트 DB 계정 생성 실패", e);
        }
    }

    @TestConfiguration
    public static class TestClockConfig {

        @Bean
        @Primary
        public TestClock testClock() {
            return new TestClock(Instant.parse("2026-12-08T01:00:00Z"), ClockConfig.ZONE);
        }
    }
}
