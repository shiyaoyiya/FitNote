package com.fitnote.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 保证已有数据库也包含备份列表依赖的训练总容量列。
 *
 * <p>新建数据库由 schema.sql 直接建出该列；CREATE TABLE IF NOT EXISTS
 * 不会修改存量表，因此在应用启动时按 information_schema 检查并补齐。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Order(Ordered.HIGHEST_PRECEDENCE)
public class BackupRecordSchemaEnsurer implements ApplicationRunner {
    private static final String COLUMN_CHECK_SQL =
            "SELECT COUNT(*) FROM information_schema.COLUMNS " +
                    "WHERE TABLE_SCHEMA = DATABASE() " +
                    "AND TABLE_NAME = 'backup_record' " +
                    "AND COLUMN_NAME = 'total_volume_kg'";
    private static final String ADD_COLUMN_SQL =
            "ALTER TABLE backup_record " +
                    "ADD COLUMN total_volume_kg DECIMAL(14,2) NULL " +
                    "COMMENT '训练总容量 kg' AFTER total_actions";

    private final JdbcTemplate jdbc;

    @Override
    public void run(ApplicationArguments args) {
        Integer count = jdbc.queryForObject(COLUMN_CHECK_SQL, Integer.class);
        if (count != null && count > 0) {
            return;
        }
        jdbc.execute(ADD_COLUMN_SQL);
        log.info("[Schema] 已补齐 backup_record.total_volume_kg");
    }
}
