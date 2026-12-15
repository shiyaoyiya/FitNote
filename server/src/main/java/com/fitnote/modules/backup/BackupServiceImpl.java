package com.fitnote.modules.backup;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fitnote.common.BusinessException;
import com.fitnote.common.PageVO;
import com.fitnote.common.ResultCode;
import com.fitnote.entity.BackupRecord;
import com.fitnote.entity.SysUser;
import com.fitnote.mapper.BackupRecordMapper;
import com.fitnote.mapper.SysUserMapper;
import com.fitnote.modules.backup.dto.BackupQueryDTO;
import com.fitnote.modules.backup.vo.BackupActionVO;
import com.fitnote.modules.backup.vo.BackupAnniversaryVO;
import com.fitnote.modules.backup.vo.BackupDayActionEntryVO;
import com.fitnote.modules.backup.vo.BackupDayActionStageVO;
import com.fitnote.modules.backup.vo.BackupDayVO;
import com.fitnote.modules.backup.vo.BackupListVO;
import com.fitnote.modules.backup.vo.BackupPreviewVO;
import com.fitnote.modules.backup.vo.BackupTemplateVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class BackupServiceImpl implements BackupService {

    private final BackupRecordMapper backupRecordMapper;
    private final SysUserMapper userMapper;
    private final com.fitnote.support.BackupJsonCache backupJsonCache;
    private static final ObjectMapper objectMapper = new ObjectMapper();

    /** 预览派生结果在 BackupJsonCache 中的命名空间（与部位分布等其它派生结果隔离） */
    private static final String CACHE_NS_PREVIEW = "backup-preview";

    @Override
    public PageVO<BackupListVO> page(BackupQueryDTO query) {
        int page = query.getPage() == null || query.getPage() < 1 ? 1 : query.getPage();
        int size = query.getSize() == null || query.getSize() < 1 ? 10 : query.getSize();

        LambdaQueryWrapper<BackupRecord> wrapper = new LambdaQueryWrapper<>();
        if (query.getUserId() != null) {
            wrapper.eq(BackupRecord::getUserId, query.getUserId());
        }
        if (StringUtils.hasText(query.getKeyword())) {
            wrapper.like(BackupRecord::getFileName, query.getKeyword());
        }
        wrapper.orderByDesc(BackupRecord::getCreateTime);

        Page<BackupRecord> p = new Page<>(page, size);
        Page<BackupRecord> result = backupRecordMapper.selectPage(p, wrapper);
        List<BackupRecord> records = result.getRecords();
        if (records.isEmpty()) {
            return new PageVO<>(result.getTotal(), Collections.emptyList());
        }

        // 注意：这里不再做「文件是否存在」的磁盘 stat 与自动逻辑删除。
        // 原实现会让列表查询对每条记录做一次 File.exists()，发现缺失还会二次重查并顺手删数据，
        // 既拖慢列表又带来「查询产生副作用」。文件体检改由 scanMissingFiles() 定时/手动执行。

        Set<Long> userIds = records.stream()
                .map(BackupRecord::getUserId)
                .filter(java.util.Objects::nonNull)
                .collect(Collectors.toSet());
        Map<Long, String> userNames = userIds.isEmpty()
                ? Collections.emptyMap()
                : userMapper.selectBatchIds(userIds).stream()
                .collect(Collectors.toMap(SysUser::getId,
                        SysUser::getUsername,
                        (a, b) -> a));

        List<BackupListVO> vos = records.stream()
                .map(r -> toVO(r, userNames))
                .collect(Collectors.toList());
        return new PageVO<>(result.getTotal(), vos);
    }

    @Override
    public void delete(Long id) {
        // @TableLogic 已开启逻辑删除，deleteById 会自动改为 update deleted=1
        BackupRecord existing = backupRecordMapper.selectById(id);
        if (existing == null) throw new BusinessException(ResultCode.NOT_FOUND, "备份记录不存在");
        backupRecordMapper.deleteById(id);
        // 记录已删，顺手清掉该文件的解析缓存（key 含 mtime/length，理论上已自然失效，这里兜底）
        backupJsonCache.invalidateAll();
    }

    /**
     * 文件体检：分批检查备份记录对应的物理文件是否仍存在，
     * 对缺失的记录做逻辑删除（清理悬空数据）。
     *
     * <p>从列表分页查询中剥离出来，避免「查询顺手做磁盘 IO + 删数据」。
     * 每批限制条数，避免一次性扫全表造成 IO 尖峰。</p>
     *
     * @param batchSize 单批扫描条数（1~2000）
     * @return 本次逻辑删除的记录数
     */
    @Override
    public int scanMissingFiles(int batchSize) {
        int limit = batchSize <= 0 ? 500 : Math.min(batchSize, 2000);
        List<BackupRecord> records = backupRecordMapper.selectList(
                new LambdaQueryWrapper<BackupRecord>()
                        .select(BackupRecord::getId, BackupRecord::getFilePath)
                        .orderByAsc(BackupRecord::getId)
                        .last("LIMIT " + limit));
        if (records == null || records.isEmpty()) return 0;

        List<Long> missingIds = new ArrayList<>();
        for (BackupRecord r : records) {
            File f = StringUtils.hasText(r.getFilePath()) ? new File(r.getFilePath()) : null;
            if (f == null || !f.exists() || !f.isFile()) {
                missingIds.add(r.getId());
            }
        }
        if (missingIds.isEmpty()) return 0;
        log.info("[Backup] 文件体检：{} 条备份文件缺失，逻辑删除 id={}", missingIds.size(), missingIds);
        backupRecordMapper.deleteBatchIds(missingIds);
        backupJsonCache.invalidateAll();
        return missingIds.size();
    }

    @Override
    public BackupListVO detail(Long id) {
        BackupRecord r = backupRecordMapper.selectById(id);
        if (r == null) throw new BusinessException(ResultCode.NOT_FOUND, "备份记录不存在");
        Map<Long, String> userNames = Collections.emptyMap();
        if (r.getUserId() != null) {
            SysUser u = userMapper.selectById(r.getUserId());
            if (u != null) {
                userNames = Collections.singletonMap(u.getId(), u.getUsername());
            }
        }
        return toVO(r, userNames);
    }

    @Override
    public BackupListVO saveMine(BackupRecord record) {
        backupRecordMapper.insert(record);
        // 查回后返回（含自动填充 createTime）
        BackupRecord r = backupRecordMapper.selectById(record.getId());
        Map<Long, String> userNames = Collections.emptyMap();
        if (r.getUserId() != null) {
            SysUser u = userMapper.selectById(r.getUserId());
            if (u != null) {
                userNames = Collections.singletonMap(u.getId(), u.getUsername());
            }
        }
        return toVO(r, userNames);
    }

    @Override
    public BackupRecord ensureOwned(Long id, Long userId) {
        BackupRecord r = backupRecordMapper.selectById(id);
        if (r == null) throw new BusinessException(ResultCode.NOT_FOUND, "备份记录不存在");
        if (userId == null || !userId.equals(r.getUserId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权操作该备份");
        }
        return r;
    }

    @Override
    public ResponseEntity<Resource> downloadBackupAsResponse(Long id) {
        BackupRecord r = backupRecordMapper.selectById(id);
        if (r == null) throw new BusinessException(ResultCode.NOT_FOUND, "备份记录不存在");
        File f = StringUtils.hasText(r.getFilePath()) ? new File(r.getFilePath()) : null;
        if (f == null || !f.exists() || !f.isFile()) {
            throw new BusinessException(ResultCode.NOT_FOUND, "备份文件不存在或已被清理");
        }
        Resource res = new FileSystemResource(f);
        String name = r.getFileName() == null || r.getFileName().isEmpty()
                ? ("backup_" + id + ".json") : r.getFileName();
        String encoded;
        try {
            encoded = URLEncoder.encode(name, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception ex) {
            encoded = "backup_" + id + ".json";
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/json;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + name + "\"; filename*=UTF-8''" + encoded)
                .contentLength(f.length())
                .body(res);
    }

    @Override
    public List<BackupTemplateVO> getBackupTemplates(Long id) {
        JsonNode root = readBackupJson(id);
        return extractTemplatesFromBackup(root);
    }

    @Override
    public BackupPreviewVO getBackupPreview(Long id) {
        BackupRecord r = backupRecordMapper.selectById(id);
        if (r == null) throw new BusinessException(ResultCode.NOT_FOUND, "备份记录不存在");
        // 预览结果按「备份ID + 文件mtime + 文件长度」缓存：同一份文件重复打开直接命中，文件变更自动失效。
        // namespace 必须与用户画像页的部位分布区分开，否则两者共用一个 key 会互相踩掉（预览全 0）。
        String signature = backupJsonCache.signature(r);
        return backupJsonCache.getDerived(CACHE_NS_PREVIEW, signature, BackupPreviewVO.class,
                () -> buildPreview(readBackupJson(id)));
    }

    private BackupPreviewVO buildPreview(JsonNode root) {
        BackupPreviewVO vo = new BackupPreviewVO();

        // 基本信息
        vo.setVersion(root.has("version") ? root.get("version").asText() : null);
        if (root.has("backupTime")) {
            JsonNode bt = root.get("backupTime");
            if (bt.isNumber()) {
                vo.setBackupTime(bt.asLong());
            } else if (bt.isTextual() && StringUtils.hasText(bt.asText())) {
                // 兼容 ISO 字符串时间（如 2026-10-25T05:54:21.953Z）
                try {
                    vo.setBackupTime(java.time.Instant.parse(bt.asText().trim()).toEpochMilli());
                } catch (Exception ignored) {
                    // 非标准格式保持 null，前端显示 "-"
                }
            }
        }
        vo.setBackupType(root.has("backupType") ? root.get("backupType").asText() : null);

        JsonNode data = root.has("data") ? root.get("data") : null;
        if (data == null || !data.isObject()) {
            vo.setTotalDays(0);
            vo.setTotalTemplates(0);
            vo.setTotalActions(0);
            vo.setTotalAnniversaries(0);
            return vo;
        }

        // 模板列表
        List<BackupTemplateVO> templates = extractTemplatesFromBackup(root);
        vo.setTemplates(templates);
        vo.setTotalTemplates(templates.size());

        // 动作列表
        List<BackupActionVO> actions = extractActionsFromBackup(data);
        vo.setActions(actions);
        vo.setTotalActions(actions.size());

        // 训练数据列表
        List<BackupDayVO> dayDataList = extractDayDataFromBackup(data);
        vo.setDayDataList(dayDataList);
        vo.setTotalDays(dayDataList.size());

        // 计算总容量
        java.math.BigDecimal totalVol = java.math.BigDecimal.ZERO;
        for (BackupDayVO day : dayDataList) {
            if (day.getTotalVolumeKg() != null) {
                totalVol = totalVol.add(day.getTotalVolumeKg());
            }
        }
        vo.setTotalVolumeKg(totalVol);

        // 纪念日列表
        List<BackupAnniversaryVO> anniversaries = extractAnniversariesFromBackup(data);
        vo.setAnniversaries(anniversaries);
        vo.setTotalAnniversaries(anniversaries.size());

        return vo;
    }

    @Override
    public ResponseEntity<Resource> exportTemplatesAsText(Long id) {
        BackupRecord r = backupRecordMapper.selectById(id);
        if (r == null) throw new BusinessException(ResultCode.NOT_FOUND, "备份记录不存在");

        JsonNode root = readBackupJson(id);
        String json = buildTemplateExportJson(root, r);

        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ByteArrayResource resource = new ByteArrayResource(bytes);

        String baseName = r.getFileName() == null || r.getFileName().isEmpty()
                ? ("backup_" + id) : r.getFileName().replaceAll("\\.json$", "");
        String fileName = baseName + "_templates.json";
        String encoded;
        try {
            encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Exception ex) {
            encoded = "backup_templates.json";
        }

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/json;charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"" + fileName + "\"; filename*=UTF-8''" + encoded)
                .contentLength(bytes.length)
                .body(resource);
    }

    // --- 内部辅助方法 ---

    /** 读取备份 JSON 文件并返回根节点（走解析结果缓存，避免每次请求都读盘 + 全量解析） */
    private JsonNode readBackupJson(Long id) {
        BackupRecord r = backupRecordMapper.selectById(id);
        if (r == null) throw new BusinessException(ResultCode.NOT_FOUND, "备份记录不存在");
        File f = StringUtils.hasText(r.getFilePath()) ? new File(r.getFilePath()) : null;
        if (f == null || !f.exists() || !f.isFile()) {
            throw new BusinessException(ResultCode.NOT_FOUND, "备份文件不存在或已被清理");
        }
        JsonNode root = backupJsonCache.load(r);
        if (root == null) {
            throw new BusinessException(ResultCode.INTERNAL, "备份文件解析失败");
        }
        return root;
    }

    /** 从备份 JSON 中提取模板列表 */
    private List<BackupTemplateVO> extractTemplatesFromBackup(JsonNode root) {
        List<BackupTemplateVO> result = new ArrayList<>();
        if (root == null || root.isNull() || root.isMissingNode()) return result;

        JsonNode data = root.get("data");
        if (data == null || !data.isObject()) return result;

        JsonNode templates = data.get("fitness_templates");
        if (templates == null || !templates.isArray()) return result;

        for (JsonNode tpl : templates) {
            BackupTemplateVO vo = new BackupTemplateVO();
            vo.setId(tpl.has("id") ? tpl.get("id").asText() : null);
            vo.setName(tpl.has("name") ? tpl.get("name").asText() : "未命名模板");
            vo.setColor(tpl.has("color") ? tpl.get("color").asText() : null);

            // 提取动作列表（优先用 actions 数组，其次用 actionOrder）
            List<String> actionList = new ArrayList<>();
            JsonNode actionsNode = tpl.get("actions");
            if (actionsNode != null && actionsNode.isArray() && actionsNode.size() > 0) {
                for (JsonNode a : actionsNode) {
                    if (a != null && !a.isNull()) {
                        actionList.add(a.asText());
                    }
                }
            } else {
                JsonNode orderNode = tpl.get("actionOrder");
                if (orderNode != null && orderNode.isArray()) {
                    for (JsonNode a : orderNode) {
                        if (a != null && !a.isNull()) {
                            actionList.add(a.asText());
                        }
                    }
                }
            }
            vo.setActions(actionList);
            vo.setActionCount(actionList.size());

            // 提取动作组数映射
            Map<String, Integer> actionSets = new HashMap<>();
            JsonNode setsNode = tpl.get("actionSets");
            if (setsNode != null && setsNode.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> it = setsNode.fields();
                while (it.hasNext()) {
                    Map.Entry<String, JsonNode> e = it.next();
                    JsonNode val = e.getValue();
                    if (val != null && val.isNumber()) {
                        actionSets.put(e.getKey(), val.asInt());
                    }
                }
            }
            vo.setActionSets(actionSets);

            result.add(vo);
        }
        return result;
    }

    /**
     * 构建模板导出 JSON（兼容备份导入格式）
     * 结构：{ version, backupTime, backupType: "full", data: { fitness_templates: [...] } }
     */
    private String buildTemplateExportJson(JsonNode root, BackupRecord record) {
        try {
            // 构建导出对象，保留原备份的模板完整数据
            Map<String, Object> exportData = new HashMap<>();

            // 版本信息
            String version = root.has("version") ? root.get("version").asText() : "1.0";
            exportData.put("version", version);

            // 备份时间
            if (root.has("backupTime")) {
                exportData.put("backupTime", root.get("backupTime").asLong());
            } else {
                exportData.put("backupTime", System.currentTimeMillis());
            }

            // 备份类型（标记为模板导出）
            exportData.put("backupType", "template_export");

            // data 部分：只包含模板数组
            Map<String, Object> data = new HashMap<>();
            JsonNode templatesNode = root.has("data") && root.get("data").has("fitness_templates")
                    ? root.get("data").get("fitness_templates")
                    : null;
            if (templatesNode != null && templatesNode.isArray()) {
                // 使用 objectMapper 转换 JsonNode 为 List 以保留完整结构
                List<Object> templates = objectMapper.convertValue(
                        templatesNode,
                        objectMapper.getTypeFactory().constructCollectionType(List.class, Object.class)
                );
                data.put("fitness_templates", templates);
            } else {
                data.put("fitness_templates", new ArrayList<>());
            }

            exportData.put("data", data);

            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(exportData);
        } catch (Exception e) {
            throw new BusinessException(ResultCode.INTERNAL, "模板导出失败");
        }
    }

    /** 从备份 data 节点中提取动作列表 */
    private List<BackupActionVO> extractActionsFromBackup(JsonNode data) {
        List<BackupActionVO> result = new ArrayList<>();
        JsonNode actions = data.get("fitness_actions");
        if (actions == null || !actions.isArray()) return result;

        for (JsonNode act : actions) {
            BackupActionVO vo = new BackupActionVO();
            vo.setId(act.has("id") ? act.get("id").asText() : null);
            vo.setName(act.has("name") ? act.get("name").asText() : "");
            vo.setCategoryName(act.has("categoryName") ? act.get("categoryName").asText() : null);

            List<String> cats = new ArrayList<>();
            JsonNode catsNode = act.get("categories");
            if (catsNode != null && catsNode.isArray()) {
                for (JsonNode c : catsNode) {
                    if (c != null && !c.isNull()) {
                        cats.add(c.asText());
                    }
                }
            }
            vo.setCategories(cats);
            result.add(vo);
        }
        return result;
    }

    /** 从备份 data 节点中提取训练日数据列表（按日期倒序） */
    private List<BackupDayVO> extractDayDataFromBackup(JsonNode data) {
        List<BackupDayVO> result = new ArrayList<>();
        JsonNode daydata = data.get("fitness_daydata");
        if (daydata == null || !daydata.isObject()) return result;

        Iterator<Map.Entry<String, JsonNode>> it = daydata.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> e = it.next();
            String date = e.getKey();
            JsonNode dayNode = e.getValue();
            if (dayNode == null || dayNode.isNull() || !dayNode.isObject()) continue;

            BackupDayVO vo = new BackupDayVO();
            vo.setDate(date);

            // 动作列表（先收集 entries 里的原始 key 顺序，最后再按模板 actionOrder 重排）
            List<String> actionNames = new ArrayList<>();
            Map<String, List<BackupDayActionEntryVO>> actionEntries = new HashMap<>();
            JsonNode entriesNode = dayNode.get("entries");
            java.math.BigDecimal dayVol = java.math.BigDecimal.ZERO;
            if (entriesNode != null && entriesNode.isObject()) {
                Iterator<Map.Entry<String, JsonNode>> entriesIt = entriesNode.fields();
                while (entriesIt.hasNext()) {
                    Map.Entry<String, JsonNode> entry = entriesIt.next();
                    String actionName = entry.getKey();
                    JsonNode arr = entry.getValue();
                    // 跳过空数组动作：用户从当天训练计划移除后残留 [] 的旧数据不应展示
                    if (arr == null || !arr.isArray() || arr.size() == 0) continue;

                    // 先筛出「真实记录组」：占位组（isPlaceholder / input 为空且 total=0 且
                    // stages 为空）只是模板预留的槽位，当天并没有练，不能计入组数。
                    // 小程序端 ActionCard 用 getFilledEntryCount 显示组数（已排除占位），
                    // 后台若不排除，就会把「设定 3 组、实练 2 组」显示成 3 组。
                    List<JsonNode> realEntries = new ArrayList<>();
                    for (JsonNode entryItem : arr) {
                        if (entryItem == null || entryItem.isNull()) continue;
                        if (!isRealEntryData(entryItem)) continue;
                        realEntries.add(entryItem);
                    }
                    // 全占位动作：所有组都是空槽位（动作在计划里但当天一组都没记录），整条不展示
                    if (realEntries.isEmpty()) continue;
                    actionNames.add(actionName);

                    List<BackupDayActionEntryVO> entryList = new ArrayList<>();
                    for (JsonNode entryItem : realEntries) {
                        dayVol = dayVol.add(sumEntryVolume(entryItem));

                        BackupDayActionEntryVO entryVO = new BackupDayActionEntryVO();
                        String input = entryItem.has("input") ? entryItem.get("input").asText() : null;
                        entryVO.setInput(input);
                        entryVO.setTotal(toBigDecimal(entryItem.get("total")));

                        // 组类型 / 自重模式（旧数据可能缺失）
                        if (entryItem.has("type") && entryItem.get("type").isTextual()) {
                            entryVO.setType(entryItem.get("type").asText());
                        }
                        if (entryItem.has("bwMode") && entryItem.get("bwMode").isTextual()) {
                            entryVO.setBwMode(entryItem.get("bwMode").asText());
                        }

                        // 分段数组（复合组/暂停组/递减组含多段；旧格式无 stages 时为 null）
                        JsonNode stagesNode = entryItem.get("stages");
                        if (stagesNode != null && stagesNode.isArray() && stagesNode.size() > 0) {
                            List<BackupDayActionStageVO> stages = new ArrayList<>();
                            for (JsonNode st : stagesNode) {
                                if (st == null || !st.isObject()) continue;
                                BackupDayActionStageVO svo = new BackupDayActionStageVO();
                                svo.setReps(st.has("reps") && st.get("reps").isNumber()
                                        ? st.get("reps").asInt() : null);
                                svo.setWeight(toBigDecimal(st.get("weight")));
                                svo.setTotal(toBigDecimal(st.get("total")));
                                stages.add(svo);
                            }
                            if (!stages.isEmpty()) {
                                entryVO.setStages(stages);
                            }
                        }

                        // 解析 input 为 weight 和 reps
                        if (input != null && !input.isEmpty()) {
                            String[] parts = input.trim().split("\\s*[×xX*]\\s*");
                            if (parts.length == 2) {
                                try {
                                    entryVO.setReps(Integer.parseInt(parts[0].trim()));
                                    entryVO.setWeight(new java.math.BigDecimal(parts[1].trim()));
                                } catch (Exception ex) {
                                    // 解析失败忽略
                                }
                            }
                        }
                        entryList.add(entryVO);
                        }
                    actionEntries.put(actionName, entryList);
                }
            }
            // 动作顺序以当天模板的 actionOrder 为准（与小程序训练页渲染顺序一致），
            // entries 的 key 顺序只代表「首次写入 storage 的先后」，新增动作后拖拽排序会与它脱节
            List<String> orderedActionNames = orderActionNamesByTemplate(dayNode, actionNames);
            vo.setActionNames(orderedActionNames);
            vo.setActionEntries(actionEntries);
            vo.setActionCount(orderedActionNames.size());
            vo.setTotalVolumeKg(dayVol);

            // 模板名列表
            List<String> templateNames = new ArrayList<>();
            JsonNode templatesNode = dayNode.get("templates");
            if (templatesNode != null && templatesNode.isObject()) {
                Iterator<String> tplIt = templatesNode.fieldNames();
                while (tplIt.hasNext()) {
                    templateNames.add(tplIt.next());
                }
            }
            vo.setTemplateNames(templateNames);

            // 跳过全空天：当天所有动作均为占位/无真实记录时不再展示
            if (actionNames.isEmpty()) continue;

            result.add(vo);
        }

        // 按日期倒序排列
        result.sort((a, b) -> b.getDate().compareTo(a.getDate()));
        return result;
    }

    /**
     * 按当天训练模板的 actionOrder 重排动作名，让预览顺序与小程序训练页一致。
     *
     * <p>小程序训练页（pages/index/day.vue）渲染的动作顺序来自
     * {@code dayData.templates[模板名].actionOrder}：用户新增动作会 push 到末尾，
     * 之后在「管理动作」里拖拽排序会把它改写为拖拽后的位置，而 entries 对象的 key
     * 顺序在那之后再也不会变。于是「新增动作 + 拖到中间」的日子里，
     * entries 的 key 顺序会把该动作排在最后，预览就与实际顺序不符。</p>
     *
     * <p>因此以 actionOrder 为唯一顺序来源；actionOrder 里没有的动作（历史残留、外部导入）
     * 再按 entries 原始顺序补在末尾，保证既不丢动作也不乱序。</p>
     */
    private List<String> orderActionNamesByTemplate(JsonNode dayNode, List<String> entryOrder) {
        List<String> ordered = new ArrayList<>();
        if (entryOrder == null || entryOrder.isEmpty()) return ordered;
        Set<String> present = new HashSet<>(entryOrder);
        Set<String> picked = new HashSet<>();

        JsonNode templatesNode = dayNode == null ? null : dayNode.get("templates");
        if (templatesNode != null && templatesNode.isObject()) {
            List<JsonNode> tplNodes = new ArrayList<>();
            for (JsonNode tpl : templatesNode) tplNodes.add(tpl);
            // 小程序训练页只认「最后一个模板」（Object.keys(templates) 的末位），
            // 因此倒序遍历模板，让主模板的顺序优先落地
            for (int i = tplNodes.size() - 1; i >= 0; i--) {
                JsonNode tpl = tplNodes.get(i);
                if (tpl == null || !tpl.isObject()) continue;
                JsonNode orderNode = tpl.get("actionOrder");
                if (orderNode == null || !orderNode.isArray()) continue;
                for (JsonNode n : orderNode) {
                    if (n == null || !n.isTextual()) continue;
                    String name = n.asText();
                    if (name.isEmpty() || !present.contains(name) || picked.contains(name)) continue;
                    picked.add(name);
                    ordered.add(name);
                }
            }
        }

        // 兜底：actionOrder 未覆盖到的动作保持 entries 原始顺序
        for (String name : entryOrder) {
            if (picked.add(name)) ordered.add(name);
        }
        return ordered;
    }

    /** 从备份 data 节点中提取纪念日列表 */
    private List<BackupAnniversaryVO> extractAnniversariesFromBackup(JsonNode data) {
        List<BackupAnniversaryVO> result = new ArrayList<>();
        JsonNode annivs = data.get("fitness_annivs");
        if (annivs == null || !annivs.isArray()) return result;

        for (JsonNode a : annivs) {
            BackupAnniversaryVO vo = new BackupAnniversaryVO();
            vo.setId(a.has("id") ? a.get("id").asText() : null);
            vo.setTitle(a.has("title") ? a.get("title").asText() : "");
            vo.setDate(a.has("date") ? a.get("date").asText() : null);
            vo.setType(a.has("type") ? a.get("type").asText() : null);
            vo.setEmoji(a.has("emoji") ? a.get("emoji").asText() : null);
            result.add(vo);
        }
        return result;
    }

    /** 判断单个 entry 是否包含真实训练数据（排除 isPlaceholder / 全空占位组） */
    private boolean isRealEntryData(JsonNode e) {
        // 显式占位符
        if (e.has("isPlaceholder") && e.get("isPlaceholder").asBoolean(false)) return false;
        // input 有内容（如 12x10kg）
        if (e.has("input") && e.get("input").isTextual()
                && org.springframework.util.StringUtils.hasText(e.get("input").asText())) return true;
        // total 容量 > 0
        if (e.has("total") && e.get("total").isNumber() && e.get("total").asDouble() > 0) return true;
        // stages 中存在有效段（reps 或 weight > 0）
        if (e.has("stages") && e.get("stages").isArray()) {
            for (JsonNode st : e.get("stages")) {
                if (st == null || !st.isObject()) continue;
                double w = st.has("weight") && st.get("weight").isNumber() ? st.get("weight").asDouble() : 0;
                int reps = st.has("reps") && st.get("reps").isNumber() ? st.get("reps").asInt() : 0;
                if (w > 0 || reps > 0) return true;
            }
        }
        // 顶层 reps / weight
        double w2 = e.has("weight") && e.get("weight").isNumber() ? e.get("weight").asDouble() : 0;
        int r2 = e.has("reps") && e.get("reps").isNumber() ? e.get("reps").asInt() : 0;
        return w2 > 0 || r2 > 0;
    }

    // --- 容量计算辅助方法 ---

    /** 单个 entry（可能极简或含 stages 数组）的容量合计。 */
    private java.math.BigDecimal sumEntryVolume(JsonNode entry) {
        if (entry == null || entry.isNull()) return java.math.BigDecimal.ZERO;
        // 存在 stages 数组优先走 stages（新版格式）
        JsonNode stages = entry.get("stages");
        if (stages != null && stages.isArray() && stages.size() > 0) {
            java.math.BigDecimal s = java.math.BigDecimal.ZERO;
            for (JsonNode stage : stages) {
                s = s.add(sumStageVolume(stage));
            }
            if (s.compareTo(java.math.BigDecimal.ZERO) != 0) return s;
        }
        // 否则尝试 entry 自身的 total / input 字段（旧极简格式）
        java.math.BigDecimal entryTotal = toBigDecimal(entry.get("total"));
        if (entryTotal.compareTo(java.math.BigDecimal.ZERO) != 0) return entryTotal;
        JsonNode inputN = entry.get("input");
        if (inputN != null && !inputN.isNull() && inputN.isTextual()) {
            java.math.BigDecimal fromInput = parseInputMultiplication(inputN.asText());
            if (fromInput.compareTo(java.math.BigDecimal.ZERO) != 0) return fromInput;
        }
        return java.math.BigDecimal.ZERO;
    }

    /**
     * 单个 stage 的容量：volumeLoad 优先 > total > weight*reps。
     *
     * <p>total 必须排在 weight*reps 之前：小程序端 createStage() 生成 total 时，
     * 单侧动作会乘 2（{@code reps × weight × (isUnilateral ? 2 : 1)}），自重/辅助组还会
     * 退化成「次数」或取负值。若后台用 weight*reps 重算，单侧（哑铃类）动作的容量会
     * 直接少一半，并且丢掉自重组按次数的口径。</p>
     */
    private java.math.BigDecimal sumStageVolume(JsonNode stage) {
        if (stage == null || stage.isNull()) return java.math.BigDecimal.ZERO;
        java.math.BigDecimal vl = toBigDecimal(stage.get("volumeLoad"));
        if (vl.compareTo(java.math.BigDecimal.ZERO) != 0) return vl;
        java.math.BigDecimal total = toBigDecimal(stage.get("total"));
        if (total.compareTo(java.math.BigDecimal.ZERO) != 0) return total;
        java.math.BigDecimal w = toBigDecimal(stage.get("weight"));
        java.math.BigDecimal r = toBigDecimal(stage.get("reps"));
        return w.multiply(r);
    }

    /** "10×50" / "10*50" / "10 x 50" → 500；解析失败 → 0 */
    private java.math.BigDecimal parseInputMultiplication(String text) {
        if (text == null) return java.math.BigDecimal.ZERO;
        String t = text.trim();
        if (t.isEmpty()) return java.math.BigDecimal.ZERO;
        try {
            String[] parts = t.split("\\s*[×xX*]\\s*");
            if (parts.length != 2) return java.math.BigDecimal.ZERO;
            java.math.BigDecimal a = new java.math.BigDecimal(parts[0].trim());
            java.math.BigDecimal b = new java.math.BigDecimal(parts[1].trim());
            return a.multiply(b);
        } catch (Exception e) {
            return java.math.BigDecimal.ZERO;
        }
    }

    /** JsonNode → BigDecimal，Number / String / Null / 空 全部兼容；非法 → 0 */
    private java.math.BigDecimal toBigDecimal(JsonNode n) {
        if (n == null || n.isNull() || n.isMissingNode()) return java.math.BigDecimal.ZERO;
        if (n.isNumber()) {
            try {
                return new java.math.BigDecimal(n.asText()).setScale(2, java.math.RoundingMode.HALF_UP);
            } catch (Exception e) {
                return java.math.BigDecimal.ZERO;
            }
        }
        if (n.isTextual()) {
            String s = n.asText().trim();
            if (s.isEmpty()) return java.math.BigDecimal.ZERO;
            try {
                return new java.math.BigDecimal(s).setScale(2, java.math.RoundingMode.HALF_UP);
            } catch (Exception e) {
                return java.math.BigDecimal.ZERO;
            }
        }
        return java.math.BigDecimal.ZERO;
    }

    private BackupListVO toVO(BackupRecord r, Map<Long, String> userNames) {
        BackupListVO vo = new BackupListVO();
        vo.setId(r.getId());
        vo.setUserId(r.getUserId());
        vo.setUserName(r.getUserId() == null ? null : userNames.get(r.getUserId()));
        vo.setFileName(r.getFileName());
        vo.setFileSize(r.getFileSize());
        vo.setBackupType(r.getBackupType());
        vo.setVersion(r.getVersion());
        vo.setTotalDays(r.getTotalDays());
        vo.setTotalTemplates(r.getTotalTemplates());
        vo.setTotalActions(r.getTotalActions());
        vo.setTotalVolumeKg(r.getTotalVolumeKg());
        vo.setRemark(r.getRemark());
        vo.setCreateTime(r.getCreateTime());
        return vo;
    }
}
