# FitNote 后台管理系统 · 性能优化与 UI 重构方案（待审核）

目标：后台管理系统操作响应与渲染达到「秒开 + 滚动/切换不掉帧」，整体体感提升约两个数量级。
范围：`admin-web/`（Vue3 + Vite + Element Plus）与 `server/`（Spring Boot 3.5 + MyBatis-Plus + MySQL）。
原则：**不改业务逻辑、不改接口契约、不删功能**，只改实现方式与样式层；所有改动可回滚。

---

## 一、现状诊断（已实测代码定位）

### A. 后端：慢在「全表加载 + 磁盘解析大 JSON + 每次请求都重算」

| # | 位置 | 问题 | 影响 |
|---|---|---|---|
| A1 | `DashboardServiceImpl.stats()` L47 | `userMapper.selectList(null)` 把**整张 sys_user 表**读进 JVM，只为求一个 `SUM(total_volume_kg)` | 首页首屏随用户量线性变慢，内存峰值高 |
| A2 | `DashboardServiceImpl` L57-60 | 首次访问首页会异步触发 `refreshAllTrainStatsFromLatestBackup()` | 该任务遍历**所有用户**，每人读一次备份 JSON 文件并全量解析写库 → 长时间占满 CPU/磁盘 IO，期间所有后台请求一起变慢 |
| A3 | `newUsers7Days()/activeUsers7Days()` | 拉全量实体再在 Java 里 `groupingBy` 计数 | 应改为 SQL `GROUP BY DATE(...)` |
| A4 | `UserServiceImpl.buildBodyPartDistribution()` L319-390 | 用户画像页每次请求都 `Files.readAllBytes()` 读整个备份文件 + 全量 Jackson 解析 | 画像页是后台最慢的页面，文件越大越慢 |
| A5 | `BackupServiceImpl.getBackupPreview()/getBackupTemplates()` | 同样整文件读入 + 全量解析，且把全部天/动作/模板一次性返回 | 备份预览弹窗卡顿、响应体巨大 |
| A6 | `BackupServiceImpl.page()` L79-94 | 列表分页时对每条记录做 `File.exists()` 磁盘 stat；发现缺失还会**二次重查** | 列表页固定开销，且存在「查询中顺手删数据」的副作用 |
| A7 | `schema.sql` | `sys_user.register_time` / `last_active_time` **无索引**；各表 `create_time` 无索引，而所有分页都是 `ORDER BY create_time DESC` | 每次列表/统计都是全表扫描 + filesort |
| A8 | `application.yml` | `log-impl: StdOutImpl` + `com.fitnote.mapper: debug` → **每条 SQL 及参数同步打印到控制台**；`filters: stat,wall` + web-stat-filter 全量请求统计 | 日志文件已 5~6MB/个，IO 拖慢每个请求 |
| A9 | 全局 | 无任何缓存层（无 Caffeine/Redis），菜单树、权限、统计每次重查 | 重复查询浪费 |
| A10 | 全局 | 未开启 HTTP 压缩（gzip），未配置静态资源缓存头 | 传输体积大 |

### B. 前端：掉帧主要来自「毛玻璃」和「全量包」

| # | 位置 | 问题 | 影响 |
|---|---|---|---|
| B1 | `liquid-glass.css` L520-548 | 表格**固定列的每一个单元格**都带 `backdrop-filter: blur(12px)`（含 hover 态） | 滚动时每帧都要对背景做模糊合成 → **这就是掉帧的主因** |
| B2 | `liquid-glass.css` L69-77 | `body::before` 全屏 `filter: blur(16px)` 背景图 | 全屏滤镜层持续占用合成开销 |
| B3 | `liquid-glass.css` L563-568 | `.el-card:has(.el-table)` 关系选择器 | `:has()` 使样式失效判定成本上升，DOM 变动时重算范围变大 |
| B4 | `main.js` L6,16-18 | `import * as Icons` 把**整套图标组件全局注册** | 主包体积暴涨、启动解析慢 |
| B5 | `main.js` L5 + `vite.config.js` | Element Plus 全量引入、echarts 全量引入（`import * as echarts`）、无 `manualChunks`、无 gzip | 产物 `index.js` 1.28MB + 1.03MB，CSS 388KB |
| B6 | `UserDetail.vue` L649-660 | 画像页 5~6 个接口**串行 await**（瀑布流） | 首屏时间 = 各接口耗时之和 |
| B7 | 全局 | 列表页无请求防抖/去重、无骨架屏、`v-loading` 全屏遮罩 | 交互有「卡一下」的顿挫感 |

---

## 二、优化方案（分 4 个阶段，可逐段验收）

### 阶段 1：后端「止血」——干掉全表扫描与重复 IO（预计接口提速 10~100 倍）

1. **首页统计改 SQL 聚合**：`totalVolume` 用 `SELECT SUM(total_volume_kg)`；两个 7 日趋势改为 `GROUP BY DATE(register_time)` 的自定义 Mapper 方法。删除 `selectList(null)`。
2. **下线 A2 的全量重算触发**：改为「管理端显式按钮触发」或「启动时低优先级单线程 + 限速（每 200ms 一条）」，默认不再在首页自动触发。
3. **画像页 / 备份预览加缓存**：引入 `spring-boot-starter-cache` + **Caffeine**（本地内存，无需 Redis）。
   - 备份文件解析结果按 `backupId + 文件 mtime + size` 做 key 缓存，命中直接返回；
   - `bodyPartDist`、备份预览结果同样缓存，TTL 10 分钟；
   - 备份新增/删除时按 userId / backupId 精确失效。
4. **备份列表去掉副作用**：`File.exists()` 校验从分页查询中移除，改为独立的「文件体检」接口 + 定时任务，列表查询保持纯 SQL。
5. **数据库索引**（新增 `db/migration-perf-index.sql`，只增不改）：
   - `sys_user(register_time)`、`sys_user(last_active_time)`、`sys_user(create_time)`
   - `backup_record(user_id, create_time)` 复合索引、`backup_record(create_time)`
   - `shared_template(status, create_time)`、`feedback_issue(status, create_time)`、`announcement(create_time)`
6. **关掉调试日志**：`log-impl` 改为 `NoLoggingImpl`（或 `Slf4jImpl` + INFO），`com.fitnote.mapper` 降为 `warn`；Druid 保留 `stat`（用于慢 SQL 观测）、关闭 `wall` 与 web-stat-filter 的逐请求统计。
7. **开启 gzip**：`server.compression.enabled=true`，压缩 JSON/JS/CSS。

### 阶段 2：前端「去卡顿」——零成本消掉合成瓶颈（预计滚动/切换稳定 60fps）

1. **移除所有 `backdrop-filter`**：固定列改用不透明实色背景（`#0e1424`）+ 左侧分隔阴影，视觉几乎等价但合成成本接近 0。
2. **背景图预模糊**：把 `bg.jpg` 用工具离线模糊后存为静态图，CSS 里去掉 `filter: blur(16px)`（不再有运行时滤镜层）。
3. **去掉 `:has()`**：改用显式 class（表格卡片加 `has-table` 类）。
4. **动画只动 `transform/opacity`**：全局 hover/过渡不再用 `transition: all`。
5. 表格开启 `virtualized`（Element Plus 虚拟化表格）用于备份列表等可能上百行的场景；其余保持分页。

### 阶段 3：前端「瘦身」——包体积与启动速度

1. **图标按需引入**：删除全局 `app.component` 循环，改为页面内 `import { Search } from '@element-plus/icons-vue'`（多数页面已是这样）。
2. **Element Plus 按需自动引入**：接入 `unplugin-vue-components` + `unplugin-auto-import`（或保留全量但做分包）。
3. **echarts 按需引入**：`echarts/core` + 需要的 chart/component/renderer。
4. **Vite 构建优化**：`manualChunks` 拆分 vendor（vue / element-plus / echarts），开启 `cssCodeSplit`、gzip 预压缩产物。
5. 预期主包从 ~2.3MB 降到 **600KB 以内**。

### 阶段 4：交互体验与 UI 重构（用户已授权重设计）

统一设计语言：**「深色实底 + 细描边 + 单一强调色」**，彻底放弃毛玻璃，保留现有深蓝配色与品牌感。

1. **全局骨架屏**替换 `v-loading` 全屏遮罩：列表加载时表格显示骨架行，不阻塞滚动与点击。
2. **请求层增强**：`request.js` 增加同 URL 并发去重、GET 结果短缓存（可配置 TTL）、关键词搜索 300ms 防抖、请求取消（切换页面时 abort）。
3. **画像页并行化**：`Promise.all` 同时拉取详情/统计/备份/模板/反馈，首屏耗时取最大值而非总和。
4. **列表页体验**：表头吸顶、行 hover 用 `transform` 高亮、页码切换保留滚动位置、操作后局部更新而非整表重查。
5. **视觉规范**：8px 栅格、统一卡片圆角 12px、阴影仅 2 级、字号 4 级（12/13/14/18）、状态色固定 4 色；侧边栏菜单当前项用实色高亮条而非渐变。
6. **登录页**：保留现有动效，去掉运行时 `filter: blur`，改用预模糊背景图。

---

## 三、风险与回滚

- 索引脚本**只新增不修改**既有表结构；执行前自动 `CREATE TABLE ... _bak` 不做，仅建议先 `mysqldump` 备份。
- 缓存层全部带 TTL 与精确失效，最坏情况是「数据延迟 10 分钟」，可通过配置 `fitnote.cache.enabled=false` 一键关闭。
- 每个阶段独立提交（git 分支 `perf/admin-speedup`），任一阶段出问题可单独 revert。
- 不改任何接口路径与返回结构，前端业务代码（除 UI 样式层）基本不动。

## 四、验收标准

| 指标 | 现状（估算） | 目标 |
|---|---|---|
| 首页统计接口 | 全表扫描，随用户量增长 | < 50ms |
| 用户画像页首屏 | 串行 + 读大文件，秒级 | < 300ms |
| 备份预览弹窗 | 整文件解析 | < 200ms（二次打开 < 20ms） |
| 表格滚动 | 固定列毛玻璃，明显掉帧 | 稳定 60fps（Chrome Performance 无长帧） |
| 首屏 JS 体积 | ~2.3MB | < 600KB |

## 五、执行顺序建议

先做 **阶段 1 + 阶段 2**（改动小、收益最大、风险最低），跑通验收后再做阶段 3，最后做阶段 4 的 UI 重构。
