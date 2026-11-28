package com.fitnote.modules.backup.vo;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 备份中动作单组内的一段（stage）记录 VO。
 * 复合组 / 暂停组 / 递减组包含多段；旧格式数据可能只有一段。
 */
@Data
public class BackupDayActionStageVO {
    /** 次数 */
    private Integer reps;
    /** 重量 kg（自重动作可能为 0 或 null） */
    private BigDecimal weight;
    /** 本段容量 kg */
    private BigDecimal total;
}
