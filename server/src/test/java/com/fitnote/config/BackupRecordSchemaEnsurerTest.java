package com.fitnote.config;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BackupRecordSchemaEnsurerTest {
    @Test
    void addsMissingVolumeColumnForExistingDatabases() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(0);

        new BackupRecordSchemaEnsurer(jdbc).run(null);

        verify(jdbc).execute("ALTER TABLE backup_record " +
                "ADD COLUMN total_volume_kg DECIMAL(14,2) NULL " +
                "COMMENT '训练总容量 kg' AFTER total_actions");
    }

    @Test
    void leavesDatabasesThatAlreadyHaveTheColumnUntouched() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class))).thenReturn(1);

        new BackupRecordSchemaEnsurer(jdbc).run(null);

        verify(jdbc, never()).execute(anyString());
    }

    @Test
    void freshDatabaseSchemaDeclaresTheVolumeColumn() throws Exception {
        try (var stream = getClass().getResourceAsStream("/db/schema.sql")) {
            String schema = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(schema.contains(
                    "total_volume_kg DECIMAL(14,2) NULL COMMENT '训练总容量 kg'"));
        }
    }
}
