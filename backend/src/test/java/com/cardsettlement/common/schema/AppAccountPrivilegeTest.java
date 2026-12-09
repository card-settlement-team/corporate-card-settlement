package com.cardsettlement.common.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.cardsettlement.support.OracleTestSupport;

class AppAccountPrivilegeTest extends OracleTestSupport {

    // Oracle 23ai는 객체 권한이 없으면 ORA-01031 대신 ORA-41900(missing ... privilege)을 돌려줌
    private static final int ORA_MISSING_PRIVILEGE = 41900;

    @Autowired
    JdbcTemplate appJdbc;

    @Autowired
    TransactionTemplate transactionTemplate;

    @ParameterizedTest
    @ValueSource(strings = {"card_transaction", "approval_history", "journal_entry", "journal_line",
            "allocation_result", "card_bill", "recon_result", "payment_transfer_history", "budget_usage"})
    @DisplayName("수정 불가 테이블은 앱 계정에 SELECT·INSERT만 있고 UPDATE·DELETE는 DB가 거부한다")
    void immutableTablesRejectUpdateAndDelete(String table) {
        List<String> privileges = appJdbc.queryForList(
                "SELECT privilege FROM all_tab_privs WHERE grantee = 'CCS_APP' AND table_name = UPPER(?)",
                String.class, table);
        assertThat(privileges).containsExactlyInAnyOrder("SELECT", "INSERT");

        assertThatThrownBy(() -> appJdbc.update("UPDATE " + table + " SET created_by = created_by WHERE 1 = 0"))
                .satisfies(e -> assertThat(oracleErrorCode(e)).isEqualTo(ORA_MISSING_PRIVILEGE))
                .hasMessageContaining("missing UPDATE privilege");
        assertThatThrownBy(() -> appJdbc.update("DELETE FROM " + table + " WHERE 1 = 0"))
                .satisfies(e -> assertThat(oracleErrorCode(e)).isEqualTo(ORA_MISSING_PRIVILEGE))
                .hasMessageContaining("missing DELETE privilege");
    }

    @Test
    @DisplayName("권한 제한이 없는 스키마 계정이면 같은 전표 UPDATE가 통과한다 (보호 장치를 뺀 경우)")
    void ownerAccountCanUpdateWithoutRestriction() {
        int updated = ownerJdbc().update("UPDATE journal_entry SET created_by = created_by WHERE 1 = 0");

        assertThat(updated).isZero();
    }

    @Test
    @DisplayName("앱 계정은 INSERT 권한만으로 journal_entry에 LOCK TABLE을 걸 수 있다 (승인·마감 시작 순서 규칙)")
    void appAccountCanLockJournalEntry() {
        transactionTemplate.executeWithoutResult(status -> {
            appJdbc.execute("LOCK TABLE journal_entry IN ROW EXCLUSIVE MODE");
            appJdbc.execute("LOCK TABLE journal_entry IN SHARE MODE");
        });
    }

    @Test
    @DisplayName("기준 정보는 Flyway가 넣고 앱 계정은 조회만 한다")
    void referenceDataIsReadOnly() {
        assertThat(appJdbc.queryForObject("SELECT COUNT(*) FROM account_code", Integer.class)).isEqualTo(8);
        assertThat(appJdbc.queryForObject("SELECT COUNT(*) FROM card_company", Integer.class)).isEqualTo(2);

        assertThatThrownBy(() -> appJdbc.update("UPDATE card_company SET card_company_name = card_company_name WHERE 1 = 0"))
                .satisfies(e -> assertThat(oracleErrorCode(e)).isEqualTo(ORA_MISSING_PRIVILEGE));
    }

    private static int oracleErrorCode(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                return sql.getErrorCode();
            }
        }
        return -1;
    }
}
