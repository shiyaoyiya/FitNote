package com.fitnote.modules.backup.support;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 备份 JSON 统计提取工具。
 *
 * <p>核心职责：从 {@code {version, data:{fitness_daydata:{date: {entries:{...}}}}}}
 * 结构中提取 totalDays、totalVolumeKg、totalTemplates、totalActions。</p>
 *
 * <p>兼容性设计（前端 daydata 已产生过 3 种 entry 格式，必须全部兼容）：</p>
 * <ul>
 *   <li>旧极简：entries[动作名] = [ {input:"10×50", total:500} ]
 *       → 用 entry.total，没有就从 input 解析 weight×reps</li>
 *   <li>单阶段：entries[动作名] = [ {stages:[{weight,reps,total,volumeLoad}]} ]
 *       → 每个 stage 优先 volumeLoad，退化 weight*reps，退化 total</li>
 *   <li>多阶段：同上数组多段</li>
 *   <li>未知格式：贡献 0，不抛异常</li>
 * </ul>
 *
 * <p>所有数值支持 Number / String / Null；null、空字符串视为 0。
 * 数值解析失败不抛错，视为 0。</p>
 */
public final class BackupStatsExtractor {

    private BackupStatsExtractor() {}

    /** 模板没给某个动作配组数时的默认组数，与小程序 day.vue 的 defaultSetCount 保持一致 */
    private static final int DEFAULT_SET_COUNT = 4;

    public static BackupStatsExtractResult extract(JsonNode root) {
        int totalDays = 0;
        BigDecimal totalVolumeKg = BigDecimal.ZERO;
        int totalTemplates = 0;
        int totalActions = 0;
        // 备份类型：JSON 中 backupType 为 "full"/"incremental" 字符串；映射为 1=全量 2=增量；解析失败默认 1=全量
        int backupType = 1;

        if (root == null || root.isNull() || root.isMissingNode()) {
            return result(totalDays, totalVolumeKg, totalTemplates, totalActions, backupType);
        }

        // 优先解析 backupType 字段（用户侧 utils/backup.js 写入）
        JsonNode btNode = root.get("backupType");
        if (btNode != null && !btNode.isNull() && btNode.isTextual()) {
            String bt = btNode.asText().trim().toLowerCase();
            if ("incremental".equals(bt) || "2".equals(bt)) {
                backupType = 2;
            } else if ("full".equals(bt) || "1".equals(bt)) {
                backupType = 1;
            }
        }

        JsonNode data = root.get("data");
        if (data == null || !data.isObject()) {
            return result(totalDays, totalVolumeKg, totalTemplates, totalActions, backupType);
        }

        JsonNode templates = data.get("fitness_templates");
        if (templates != null && templates.isArray()) totalTemplates = templates.size();
        JsonNode actions = data.get("fitness_actions");
        if (actions != null && actions.isArray()) totalActions = actions.size();

        JsonNode daydata = data.get("fitness_daydata");
        if (daydata == null || !daydata.isObject()) {
            return result(totalDays, BigDecimal.ZERO, totalTemplates, totalActions, backupType);
        }

        Iterator<Map.Entry<String, JsonNode>> it = daydata.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode dayNode = e.getValue();
            if (dayNode == null || dayNode.isNull() || !dayNode.isObject()) {
                // 空天（例如 null / 字符串）跳过
                continue;
            }
            totalDays++;
            BigDecimal dayVol = sumDayVolume(dayNode);
            totalVolumeKg = totalVolumeKg.add(dayVol);
        }

        return result(totalDays, totalVolumeKg, totalTemplates, totalActions, backupType);
    }

    // --- 内部辅助 ---

    /**
     * 按训练日拆分的容量（date → 当天训练容量，按日期升序）。
     *
     * <p>用途：管理端「近 30 天累计容量趋势」。备份文件里存的是完整历史，
     * 用它做累加才能得到一条真正逐日递增的曲线；只拿备份的创建时间当锚点，
     * 会把「一次性导入两年数据」画成导入当天从 0 跳到总量。</p>
     *
     * <p>日期无法解析（非 yyyy-MM-dd）的天直接跳过；空节点/非对象天跳过，
     * 与 {@link #extract(JsonNode)} 的口径保持一致。</p>
     */
    public static Map<LocalDate, BigDecimal> extractDailyVolumes(JsonNode root) {
        Map<LocalDate, BigDecimal> out = new TreeMap<>();
        if (root == null || root.isNull() || root.isMissingNode()) return out;

        JsonNode data = root.get("data");
        if (data == null || !data.isObject()) return out;

        JsonNode daydata = data.get("fitness_daydata");
        if (daydata == null || !daydata.isObject()) return out;

        Iterator<Map.Entry<String, JsonNode>> it = daydata.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode dayNode = e.getValue();
            if (dayNode == null || dayNode.isNull() || !dayNode.isObject()) continue;
            LocalDate date;
            try {
                date = LocalDate.parse(e.getKey());
            } catch (Exception ex) {
                continue;
            }
            out.merge(date, sumDayVolume(dayNode).setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
        }
        return out;
    }

    /**
     * 逐日训练明细（date → 当天训练情况），用于管理端「训练日历」。
     *
     * <p>与 {@link #extractDailyVolumes(JsonNode)} 的区别：这里不只算容量，还带上
     * 当天训练的动作数 / 组数 / 模板名 / 有氧分钟 / 休息日标记，
     * 让日历能展示"练了什么、练了多少"，而不只是一个容量数字。</p>
     *
     * <p>口径与小程序首页保持一致：休息日不算训练；没有容量但有氧分钟 / 心率记录 /
     * 卡路里的日子也算训练日（有氧训练本来就不产生容量）。</p>
     */
    public static Map<LocalDate, DayTraining> extractDailyTraining(JsonNode root) {
        Map<LocalDate, DayTraining> out = new TreeMap<>();
        if (root == null || root.isNull() || root.isMissingNode()) return out;

        JsonNode data = root.get("data");
        if (data == null || !data.isObject()) return out;

        JsonNode daydata = data.get("fitness_daydata");
        if (daydata == null || !daydata.isObject()) return out;

        Iterator<Map.Entry<String, JsonNode>> it = daydata.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            JsonNode dayNode = e.getValue();
            if (dayNode == null || dayNode.isNull() || !dayNode.isObject()) continue;
            LocalDate date;
            try {
                date = LocalDate.parse(e.getKey());
            } catch (Exception ex) {
                continue;
            }
            out.put(date, parseDayTraining(dayNode));
        }
        return out;
    }

    /** 单个训练日的明细解析；任何字段缺失都退化为 0/空，不抛异常 */
    private static DayTraining parseDayTraining(JsonNode dayNode) {
        DayTraining dt = new DayTraining();
        dt.restDay = dayNode.path("isRestDay").asBoolean(false);

        // 1) 容量 / 动作数 / 组数：占位记录（total=0）不计入
        JsonNode entriesNode = dayNode.get("entries");
        if (entriesNode != null && entriesNode.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = entriesNode.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                JsonNode arr = e.getValue();
                if (arr == null || !arr.isArray()) continue;
                BigDecimal actionVol = BigDecimal.ZERO;
                int actionSets = 0;
                for (JsonNode entry : arr) {
                    if (entry == null || entry.isNull()) continue;
                    BigDecimal v = sumEntryVolume(entry);
                    if (v.compareTo(BigDecimal.ZERO) > 0) {
                        actionVol = actionVol.add(v);
                        actionSets++;
                    }
                }
                if (actionSets > 0) {
                    dt.actionCount++;
                    dt.setCount += actionSets;
                }
                dt.volumeKg = dt.volumeKg.add(actionVol);
            }
        }
        dt.volumeKg = dt.volumeKg.setScale(2, RoundingMode.HALF_UP);

        // 2) 模板名 + 有氧分钟：actionWeights 为空、但 totalWeight 有值 → totalWeight 是分钟数
        JsonNode templates = dayNode.get("templates");
        if (templates != null && templates.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = templates.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                JsonNode tpl = e.getValue();
                dt.templates.add(e.getKey());
                if (dt.restDay || tpl == null || !tpl.isObject()) continue;
                if (!hasWeightedAction(tpl.get("actionWeights"))) {
                    dt.minutes += (int) Math.round(toBigDecimal(tpl.get("totalWeight")).doubleValue());
                }
            }
        }

        // 3) 休息日：templates 的第一个 key 就是用户填的休息理由
        if (dt.restDay && !dt.templates.isEmpty()) {
            dt.restReason = dt.templates.get(0);
        }

        // 4) 是否算"当天有训练"（休息日永远不算）
        JsonNode hrSamples = dayNode.get("hrSamples");
        dt.trained = !dt.restDay && (
                dt.volumeKg.compareTo(BigDecimal.ZERO) > 0
                        || dt.minutes > 0
                        || dayNode.path("durationSec").asInt(0) > 60
                        || toBigDecimal(dayNode.get("caloriesTotal")).compareTo(BigDecimal.ZERO) > 0
                        || (hrSamples != null && hrSamples.isArray() && hrSamples.size() >= 10));
        return dt;
    }

    /** actionWeights 里是否存在大于 0 的重量：有 → 力量模板；没有 → 有氧模板 */
    private static boolean hasWeightedAction(JsonNode actionWeights) {
        if (actionWeights == null || !actionWeights.isObject()) return false;
        Iterator<Map.Entry<String, JsonNode>> it = actionWeights.fields();
        while (it.hasNext()) {
            if (toBigDecimal(it.next().getValue()).compareTo(BigDecimal.ZERO) > 0) return true;
        }
        return false;
    }

    /**
     * 模板使用情况：模板库里的元信息（名称/颜色/动作数/计划组数）
     * + 从训练日数据里统计出来的「练过多少天、练出多少容量、最近哪天练的」。
     *
     * <p>历史模板被删掉后只存在于 daydata 的 templates 里，这类模板同样会返回，
     * 只是 id / 颜色为空 —— 否则用户会看到"练过但列表里没有"的幽灵数据。</p>
     */
    public static List<TemplateUsage> extractTemplateUsage(JsonNode root) {
        Map<String, TemplateUsage> out = new TreeMap<>();
        JsonNode data = dataNode(root);
        if (data == null) return new ArrayList<>();

        // 动作名 → 部位：模板动作清单里也要能看出部位，否则只有一串陌生动作名
        Map<String, String> actionCategory = new HashMap<>();
        JsonNode actionLib = data.get("fitness_actions");
        if (actionLib != null && actionLib.isArray()) {
            for (JsonNode a : actionLib) {
                if (a == null || !a.isObject()) continue;
                String n = a.path("name").asText("").trim();
                if (!n.isEmpty()) actionCategory.put(n, a.path("categoryName").asText(""));
            }
        }

        // 1) 模板库元信息 + 模板自带的动作清单（顺序 = actions 数组顺序，和小程序里一致）
        JsonNode templates = data.get("fitness_templates");
        if (templates != null && templates.isArray()) {
            for (JsonNode t : templates) {
                if (t == null || !t.isObject()) continue;
                String name = t.path("name").asText("").trim();
                if (name.isEmpty()) continue;
                TemplateUsage u = out.computeIfAbsent(name, TemplateUsage::new);
                u.id = t.path("id").asText("");
                u.color = t.path("color").asText("");

                // actionSets：动作名 → 目标组数（保持文件里的顺序，供 actions 缺失时兜底）
                Map<String, Integer> setMap = new LinkedHashMap<>();
                JsonNode sets = t.get("actionSets");
                if (sets != null && sets.isObject()) {
                    Iterator<Map.Entry<String, JsonNode>> sit = sets.fields();
                    while (sit.hasNext()) {
                        Map.Entry<String, JsonNode> se = sit.next();
                        setMap.put(se.getKey(), se.getValue().asInt(0));
                    }
                }

                // 动作清单：优先 actions 顺序；老数据没有 actions 时退回 actionSets 的键顺序
                List<String> order = new ArrayList<>();
                JsonNode acts = t.get("actions");
                if (acts != null && acts.isArray()) {
                    for (JsonNode a : acts) {
                        String n = a == null ? "" : a.asText("").trim();
                        if (!n.isEmpty()) order.add(n);
                    }
                }
                if (order.isEmpty()) order.addAll(setMap.keySet());

                int idx = 1;
                for (String actionName : order) {
                    TemplateAction ta = new TemplateAction(actionName);
                    ta.order = idx++;
                    ta.sets = setMap.getOrDefault(actionName, DEFAULT_SET_COUNT);
                    ta.categoryName = actionCategory.getOrDefault(actionName, "");
                    u.actions.add(ta);
                }
                u.actionCount = u.actions.size();
                // 计划组数按"模板里真实存在的动作"累加，才和动作清单对得上
                // （actionSets 里常有已从模板移除的动作残留，不能直接拿来求和）
                int totalSets = 0;
                for (TemplateAction ta : u.actions) totalSets += ta.sets;
                u.targetSets = totalSets;
            }
        }

        // 2) 逐日使用统计（休息日不算）
        //    只统计模板库里还存在的模板：卡片上的「模板总数」数的是模板库，
        //    历史删掉的模板不该让弹窗里多出一堆幽灵行；老备份没有模板库时退回全量。
        boolean libraryEmpty = out.isEmpty();
        JsonNode daydata = data.get("fitness_daydata");
        if (daydata != null && daydata.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = daydata.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                JsonNode dayNode = e.getValue();
                if (dayNode == null || !dayNode.isObject()) continue;
                if (dayNode.path("isRestDay").asBoolean(false)) continue;
                LocalDate date;
                try {
                    date = LocalDate.parse(e.getKey());
                } catch (Exception ex) {
                    continue;
                }
                JsonNode tpls = dayNode.get("templates");
                if (tpls == null || !tpls.isObject()) continue;
                Iterator<Map.Entry<String, JsonNode>> tit = tpls.fields();
                while (tit.hasNext()) {
                    Map.Entry<String, JsonNode> te = tit.next();
                    String name = te.getKey();
                    if (name == null || name.isEmpty()) continue;
                    TemplateUsage u = libraryEmpty
                            ? out.computeIfAbsent(name, TemplateUsage::new)
                            : out.get(name);
                    if (u == null) continue;
                    u.trainedDays++;
                    u.totalVolumeKg = u.totalVolumeKg.add(toBigDecimal(te.getValue().get("totalWeight")));
                    if (u.lastTrainedDate == null || date.isAfter(u.lastTrainedDate)) u.lastTrainedDate = date;
                }
            }
        }

        List<TemplateUsage> list = new ArrayList<>(out.values());
        for (TemplateUsage u : list) u.totalVolumeKg = u.totalVolumeKg.setScale(2, RoundingMode.HALF_UP);
        // 练得最多的排前面；同天数按容量
        list.sort((a, b) -> {
            if (a.trainedDays != b.trainedDays) return b.trainedDays - a.trainedDays;
            return b.totalVolumeKg.compareTo(a.totalVolumeKg);
        });
        return list;
    }

    /**
     * 动作使用情况：动作库的 80 个动作全部返回（没用过的也在，容量/组数为 0），
     * 再叠加 daydata 里逐日的容量、组数、使用天数与最近使用日期。
     */
    public static List<ActionUsage> extractActionUsage(JsonNode root) {
        Map<String, ActionUsage> out = new TreeMap<>();
        JsonNode data = dataNode(root);
        if (data == null) return new ArrayList<>();

        // 1) 动作库：名称 + 部位
        JsonNode actions = data.get("fitness_actions");
        if (actions != null && actions.isArray()) {
            for (JsonNode a : actions) {
                if (a == null || !a.isObject()) continue;
                String name = a.path("name").asText("").trim();
                if (name.isEmpty()) continue;
                ActionUsage u = out.computeIfAbsent(name, ActionUsage::new);
                u.categoryName = a.path("categoryName").asText("");
            }
        }

        // 2) 逐日统计
        //    只统计动作库里还存在的动作（卡片「动作总数」= 动作库大小），
        //    历史已删动作不额外冒出来；老备份没有动作库时退回全量。
        boolean libraryEmpty = out.isEmpty();
        JsonNode daydata = data.get("fitness_daydata");
        if (daydata != null && daydata.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> it = daydata.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                JsonNode dayNode = e.getValue();
                if (dayNode == null || !dayNode.isObject()) continue;
                LocalDate date;
                try {
                    date = LocalDate.parse(e.getKey());
                } catch (Exception ex) {
                    continue;
                }
                JsonNode entriesNode = dayNode.get("entries");
                if (entriesNode == null || !entriesNode.isObject()) continue;
                Iterator<Map.Entry<String, JsonNode>> eit = entriesNode.fields();
                while (eit.hasNext()) {
                    Map.Entry<String, JsonNode> ee = eit.next();
                    JsonNode arr = ee.getValue();
                    if (arr == null || !arr.isArray()) continue;
                    BigDecimal vol = BigDecimal.ZERO;
                    int sets = 0;
                    for (JsonNode entry : arr) {
                        if (entry == null || entry.isNull()) continue;
                        BigDecimal v = sumEntryVolume(entry);
                        if (v.compareTo(BigDecimal.ZERO) > 0) {
                            vol = vol.add(v);
                            sets++;
                        }
                    }
                    // 全是占位记录（total=0）的动作不算练过
                    if (sets == 0) continue;
                    ActionUsage u = libraryEmpty
                            ? out.computeIfAbsent(ee.getKey(), ActionUsage::new)
                            : out.get(ee.getKey());
                    if (u == null) continue;
                    u.totalVolumeKg = u.totalVolumeKg.add(vol);
                    u.setCount += sets;
                    u.usageDays++;
                    if (u.lastUsedDate == null || date.isAfter(u.lastUsedDate)) u.lastUsedDate = date;
                }
            }
        }

        List<ActionUsage> list = new ArrayList<>(out.values());
        for (ActionUsage u : list) u.totalVolumeKg = u.totalVolumeKg.setScale(2, RoundingMode.HALF_UP);
        // 容量高的排前面；没用过的沉底，按名字排
        list.sort((a, b) -> {
            int cmp = b.totalVolumeKg.compareTo(a.totalVolumeKg);
            if (cmp != 0) return cmp;
            if (a.usageDays != b.usageDays) return b.usageDays - a.usageDays;
            return a.name.compareTo(b.name);
        });
        return list;
    }

    private static JsonNode dataNode(JsonNode root) {
        if (root == null || root.isNull() || root.isMissingNode()) return null;
        JsonNode data = root.get("data");
        return data != null && data.isObject() ? data : null;
    }

    private static BigDecimal sumDayVolume(JsonNode dayNode) {
        BigDecimal sum = BigDecimal.ZERO;
        JsonNode entriesNode = dayNode.get("entries");
        if (entriesNode == null || !entriesNode.isObject()) return sum;

        Iterator<Map.Entry<String, JsonNode>> it = entriesNode.fields();
        while (it.hasNext()) {
            JsonNode arr = it.next().getValue();
            if (arr == null || !arr.isArray()) continue;
            for (JsonNode entry : arr) {
                if (entry == null || entry.isNull()) continue;
                sum = sum.add(sumEntryVolume(entry));
            }
        }
        return sum;
    }

    /**
     * 单个 entry（可能极简或含 stages 数组）的容量合计。
     */
    private static BigDecimal sumEntryVolume(JsonNode entry) {
        // 存在 stages 数组优先走 stages（新版格式）
        JsonNode stages = entry.get("stages");
        if (stages != null && stages.isArray() && stages.size() > 0) {
            BigDecimal s = BigDecimal.ZERO;
            for (JsonNode stage : stages) {
                s = s.add(sumStageVolume(stage));
            }
            if (s.compareTo(BigDecimal.ZERO) != 0) return s;
        }

        // 否则尝试 entry 自身的 total / input 字段（旧极简格式）
        BigDecimal entryTotal = toBigDecimal(entry.get("total"));
        if (entryTotal.compareTo(BigDecimal.ZERO) != 0) return entryTotal;

        JsonNode inputN = entry.get("input");
        if (inputN != null && !inputN.isNull() && inputN.isTextual()) {
            BigDecimal fromInput = parseInputMultiplication(inputN.asText());
            if (fromInput.compareTo(BigDecimal.ZERO) != 0) return fromInput;
        }

        return BigDecimal.ZERO;
    }

    /**
     * 单个 stage 的容量：volumeLoad 优先 > total > weight*reps。
     *
     * <p>total 排在 weight*reps 之前：小程序端 createStage() 的 total 已按
     * 「单侧动作 ×2」计算（{@code reps × weight × (isUnilateral ? 2 : 1)}），
     * 用 weight*reps 重算会让哑铃/单侧动作的容量凭空少一半。</p>
     */
    private static BigDecimal sumStageVolume(JsonNode stage) {
        if (stage == null || stage.isNull()) return BigDecimal.ZERO;
        BigDecimal vl = toBigDecimal(stage.get("volumeLoad"));
        if (vl.compareTo(BigDecimal.ZERO) != 0) return vl;
        BigDecimal total = toBigDecimal(stage.get("total"));
        if (total.compareTo(BigDecimal.ZERO) != 0) return total;
        BigDecimal w = toBigDecimal(stage.get("weight"));
        BigDecimal r = toBigDecimal(stage.get("reps"));
        return w.multiply(r);
    }

    /** "10×50" / "10*50" / "10 x 50" → 500；解析失败 → 0 */
    private static BigDecimal parseInputMultiplication(String text) {
        if (text == null) return BigDecimal.ZERO;
        String t = text.trim();
        if (t.isEmpty()) return BigDecimal.ZERO;
        try {
            String[] parts = t.split("\\s*[×xX*]\\s*");
            if (parts.length != 2) return BigDecimal.ZERO;
            BigDecimal a = new BigDecimal(parts[0].trim());
            BigDecimal b = new BigDecimal(parts[1].trim());
            return a.multiply(b);
        } catch (Exception e) {
            return BigDecimal.ZERO;
        }
    }

    /** JsonNode → BigDecimal，Number / String / Null / 空 全部兼容；非法 → 0 */
    private static BigDecimal toBigDecimal(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) return BigDecimal.ZERO;
        if (n.isNumber()) {
            try {
                return new BigDecimal(n.asText()).setScale(2, RoundingMode.HALF_UP);
            } catch (Exception e) {
                return BigDecimal.ZERO;
            }
        }
        if (n.isTextual()) {
            String s = n.asText().trim();
            if (s.isEmpty()) return BigDecimal.ZERO;
            try {
                return new BigDecimal(s).setScale(2, RoundingMode.HALF_UP);
            } catch (Exception e) {
                return BigDecimal.ZERO;
            }
        }
        return BigDecimal.ZERO;
    }

    private static BackupStatsExtractResult result(int days, BigDecimal vol, int tpl, int acts) {
        return result(days, vol, tpl, acts, 1);
    }

    private static BackupStatsExtractResult result(int days, BigDecimal vol, int tpl, int acts, int backupType) {
        BigDecimal v = vol == null ? BigDecimal.ZERO : vol.setScale(2, RoundingMode.HALF_UP);
        return new BackupStatsExtractResult(days, v, tpl, acts, backupType);
    }

    /** 单个训练日的解析结果（训练日历用；只做数据承载，不带业务逻辑） */
    public static final class DayTraining {
        public BigDecimal volumeKg = BigDecimal.ZERO;
        public int actionCount;
        public int setCount;
        public int minutes;
        public boolean restDay;
        public String restReason;
        public final List<String> templates = new ArrayList<>();
        public boolean trained;
    }

    /** 模板使用统计的中间载体（由 extractTemplateUsage 产出） */
    public static final class TemplateUsage {
        public final String name;
        public String id = "";
        public String color = "";
        public int actionCount;
        public int targetSets;
        public int trainedDays;
        public BigDecimal totalVolumeKg = BigDecimal.ZERO;
        public LocalDate lastTrainedDate;
        /** 模板自带的动作清单（顺序与小程序一致） */
        public final List<TemplateAction> actions = new ArrayList<>();

        public TemplateUsage(String name) {
            this.name = name;
        }
    }

    /** 模板里的单个动作：顺序 / 名称 / 目标组数 / 部位 */
    public static final class TemplateAction {
        public final String name;
        public int order;
        public int sets;
        public String categoryName = "";

        public TemplateAction(String name) {
            this.name = name;
        }
    }

    /** 动作使用统计的中间载体（由 extractActionUsage 产出） */
    public static final class ActionUsage {
        public final String name;
        public String categoryName = "";
        public BigDecimal totalVolumeKg = BigDecimal.ZERO;
        public int setCount;
        public int usageDays;
        public LocalDate lastUsedDate;

        public ActionUsage(String name) {
            this.name = name;
        }
    }
}
