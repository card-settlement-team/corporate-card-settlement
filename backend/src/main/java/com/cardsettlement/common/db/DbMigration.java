package com.cardsettlement.common.db;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;

/**
 * 배포 단계에서 스키마 계정으로 Flyway 마이그레이션만 실행하고 끝나는 진입점.
 * 앱은 기동 때 마이그레이션하지 않으므로 앱 컨테이너에 스키마 계정 비밀번호가 없음
 */
public final class DbMigration {

    private DbMigration() {
    }

    public static void main(String[] args) {
        MigrateResult result = migrate(requiredEnv("DB_URL"), requiredEnv("DB_OWNER_USER"), requiredEnv("DB_OWNER_PASSWORD"));
        System.out.println("마이그레이션 완료: 시작 버전 " + result.initialSchemaVersion + ", 적용 " + result.migrationsExecuted + "건");
    }

    public static MigrateResult migrate(String url, String ownerUser, String ownerPassword) {
        return Flyway.configure()
                .dataSource(url, ownerUser, ownerPassword)
                .locations("classpath:db/migration")
                .load()
                .migrate();
    }

    private static String requiredEnv(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(name + " 환경변수 없음");
        }
        return value;
    }
}
