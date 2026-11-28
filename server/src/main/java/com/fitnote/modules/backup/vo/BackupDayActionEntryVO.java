package com.fitnote.modules.backup.vo;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 备份中动作单组记录 VO
 */
@Data
public class BackupDayActionEntryVO {
    /** 输入内容，如 "12*58" 或 "10×30" */
    private String input;
    /** 容量 */
    private BigDecimal total;
    /** 重量（从 input 解析） */
    private BigDecimal weight;
    /** 次数（从 input 解析） */
    private Integer reps;
    /** 组类型：normal / composite / decreasing / paused；旧数据可能为 null */
    private String type;
    /** 自重模式：bodyweight / assisted / weighted；非自重动作可能为 null */
    private String bwMode;
    /** 分段数组（复合组/暂停组/递减组含多段；旧格式可能为 null） */
    private List<BackupDayActionStageVO> stages;
}
