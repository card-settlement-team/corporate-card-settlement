package com.cardsettlement.common.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.cardsettlement.support.OracleTestSupport;

class DbMigrationTest extends OracleTestSupport {

    @Autowired
    ApplicationContext context;

    @Autowired
    JdbcTemplate appJdbc;

    @Test
    @DisplayName("앱은 기동 때 마이그레이션하지 않는다 (Flyway 빈 없음)")
    void applicationDoesNotMigrateOnStartup() {
        assertThat(context.getBeanProvider(Flyway.class).getIfAvailable()).isNull();
    }

    @Test
    @DisplayName("배포 때마다 다시 실행해도 이미 적용된 버전은 건너뛴다")
    void rerunAppliesNothing() {
        Integer applied = ownerJdbc().queryForObject(
                "SELECT COUNT(*) FROM \"flyway_schema_history\" WHERE \"success\" = 1", Integer.class);

        MigrateResult result = DbMigration.migrate(ORACLE.getJdbcUrl(), OWNER_USER, OWNER_PASSWORD);

        assertThat(result.migrationsExecuted).isZero();
        assertThat(ownerJdbc().queryForObject(
                "SELECT COUNT(*) FROM \"flyway_schema_history\" WHERE \"success\" = 1", Integer.class)).isEqualTo(applied);
    }

    @Test
    @DisplayName("앱 계정으로는 DDL이 거부된다")
    void appAccountCannotRunDdl() {
        assertThatThrownBy(() -> appJdbc.execute("CREATE TABLE ddl_probe (probe_id NUMBER(19))"))
                .isInstanceOf(DataAccessException.class);
    }
}
