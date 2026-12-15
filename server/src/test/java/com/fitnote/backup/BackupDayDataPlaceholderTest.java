package com.fitnote.backup;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fitnote.modules.backup.BackupServiceImpl;
import com.fitnote.modules.backup.vo.BackupDayVO;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 备份预览「组数」解析测试。
 *
 * <p>回归点：模板设定 3 组，实际只练了 2 组，第 3 组是占位符
 * （{@code {"isPlaceholder":true,"input":"","total":0,"stages":[]}}）。
 * 小程序端用 getFilledEntryCount 显示「2 组」，后台预览若把占位组也算进去就会显示「3 组」。
 * 因此 extractDayDataFromBackup 必须把占位组排除在组数（actionEntries.size）之外。</p>
 */
class BackupDayDataPlaceholderTest {

    private final ObjectMapper om = new ObjectMapper();

    /** 反射调用私有方法 extractDayDataFromBackup(JsonNode data) */
    @SuppressWarnings("unchecked")
    private List<BackupDayVO> extract(String exportDataJson) throws Exception {
        JsonNode data = om.readTree("{\"data\":" + exportDataJson + "}").get("data");
        BackupServiceImpl service = new BackupServiceImpl(null, null, null);
        Method method = BackupServiceImpl.class
                .getDeclaredMethod("extractDayDataFromBackup", JsonNode.class);
        method.setAccessible(true);
        return (List<BackupDayVO>) method.invoke(service, data);
    }

    @Test
    void mixedRealAndPlaceholder_onlyRealSetsCounted() throws Exception {
        List<BackupDayVO> days = extract(
                "{\"fitness_daydata\":{\"2026-05-09\":{\"entries\":{"
                        + "\"单臂绳索下拉\":["
                        + "  {\"input\":\"9×46.25\",\"total\":832.5,\"type\":\"normal\","
                        + "   \"stages\":[{\"reps\":9,\"weight\":46.25,\"total\":832.5}]},"
                        + "  {\"input\":\"10×43.75\",\"total\":875,\"type\":\"normal\","
                        + "   \"stages\":[{\"reps\":10,\"weight\":43.75,\"total\":875}]},"
                        + "  {\"isPlaceholder\":true,\"type\":\"normal\",\"input\":\"\",\"total\":0,\"stages\":[]}"
                        + "],"
                        + "\"全占位动作\":[{\"isPlaceholder\":true,\"input\":\"\",\"total\":0,\"stages\":[]}]"
                        + "}}}}"
        );

        assertEquals(1, days.size(), "应只产出 1 个训练日");
        BackupDayVO day = days.get(0);

        // 全占位动作整条跳过 → 当天只有 1 个动作
        assertEquals(1, day.getActionCount());
        assertEquals(1, day.getActionNames().size());
        assertEquals("单臂绳索下拉", day.getActionNames().get(0));

        // 关键断言：设定 3 组、实练 2 组 → 只应展示 2 组
        assertEquals(2, day.getActionEntries().get("单臂绳索下拉").size());
        assertNull(day.getActionEntries().get("全占位动作"), "全占位动作不应出现在明细里");

        // 容量以 stage.total 为准（832.5 + 875）：total 已含单侧动作 ×2，
        // 不能再用 weight×reps 重算（那样只有 416.25 + 437.5）。占位组 total=0 不贡献容量
        assertEquals(0, new BigDecimal("1707.5").compareTo(day.getTotalVolumeKg()));
    }

    @Test
    void allPlaceholderDay_skippedEntirely() throws Exception {
        List<BackupDayVO> days = extract(
                "{\"fitness_daydata\":{\"2026-06-01\":{\"entries\":{"
                        + "\"卧推\":[{\"isPlaceholder\":true,\"input\":\"\",\"total\":0,\"stages\":[]},"
                        + "        {\"isPlaceholder\":true,\"input\":\"\",\"total\":0,\"stages\":[]}]"
                        + "}}}}"
        );
        assertTrue(days.isEmpty(), "整天空占位不应算作训练日");
    }

    @Test
    void legacyFormatWithoutPlaceholderFlag_keptAsIs() throws Exception {
        List<BackupDayVO> days = extract(
                "{\"fitness_daydata\":{\"2026-01-01\":{\"entries\":{"
                        + "\"深蹲\":[{\"input\":\"5×100\",\"total\":500},{\"input\":\"5×100\",\"total\":500}]"
                        + "}}}}"
        );
        assertEquals(1, days.size());
        assertEquals(2, days.get(0).getActionEntries().get("深蹲").size());
        assertEquals(0, new BigDecimal("1000").compareTo(days.get(0).getTotalVolumeKg()));
    }
}
