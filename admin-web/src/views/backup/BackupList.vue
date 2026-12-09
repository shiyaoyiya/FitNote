<!--
 * ============================================================
 * 页面：备份管理 - 备份列表（BackupList）
 * 路由：/backup/list（侧边栏"备份管理"目录下的"备份列表"菜单，
 *       权限标识 backup:list；删除按钮另需 backup:delete）
 * 职责：分页查看全平台用户的训练备份记录（文件名/大小/类型/统计概览），
 *       支持按用户ID、文件名模糊搜索；可在线预览备份完整内容，
 *       可下载原始备份 JSON 文件或逻辑删除备份。
 * 数据流：GET /admin/backup/list（分页列表，api/backup.js）；
 *       预览与下载由共用组件 components/BackupPreviewDialog.vue 负责
 *       （GET /admin/backup/{id}/preview、GET /admin/backup/{id}/download）；
 *       删除 DELETE /admin/backup/{id}。
 * ============================================================
 -->
<template>
  <div class="page-wrap">
    <!-- 工具条：用户ID 精确 + 文件名模糊 + 重置（吸顶，不是卡片） -->
    <div class="toolbar">
      <el-input
        v-model.number="query.userId"
        type="number"
        placeholder="用户 ID"
        clearable
        class="uid-input"
        @keyup.enter="handleSearch"
      />
      <el-input
        v-model="query.keyword"
        placeholder="搜索文件名"
        clearable
        class="search-input"
        :prefix-icon="Search"
        @input="debouncedSearch"
        @keyup.enter="handleSearch"
      />
      <span class="spacer"></span>
      <el-button :icon="Refresh" @click="handleReset">重置</el-button>
    </div>

    <!-- 列表：14 列宽表改为两行式列表行，统计概览收进第二行小字，操作收进「⋯」菜单 -->
    <el-card shadow="never" class="list-card">
      <div class="list-head">
        <div>备份文件</div>
        <div>类型</div>
        <div class="right">大小</div>
        <div class="right">训练天数</div>
        <div class="right">容量</div>
        <div>创建时间</div>
        <div></div>
      </div>

      <div v-loading="loading" class="list-body">
        <div v-if="!tableData.length && !loading" class="empty">没有匹配的备份</div>

        <div
          v-for="row in tableData"
          :key="row.id"
          class="row clickable"
          @click="handlePreviewBackup(row)"
        >
          <div class="who-text">
            <div class="t1">{{ row.fileName || '—' }}</div>
            <div class="t2">
              {{ row.userName || '用户#' + row.userId }} · v{{ row.version || '-' }} ·
              {{ row.totalTemplates || 0 }} 模板 · {{ row.totalActions || 0 }} 动作
              <template v-if="row.remark"> · {{ row.remark }}</template>
            </div>
          </div>

          <div>
            <span class="dot" :class="row.backupType === 1 ? 'ok' : ''">
              <i></i>{{ backupTypeText(row.backupType) }}
            </span>
          </div>

          <div class="right num meta">{{ formatSize(row.fileSize) }}</div>
          <div class="right num meta">{{ row.totalDays ?? 0 }}</div>
          <div class="right num meta">{{ formatVolume(row.totalVolumeKg) }} kg</div>
          <div class="meta num">{{ formatTime(row.createTime) }}</div>

          <div class="right" @click.stop>
            <el-dropdown trigger="click" @command="cmd => handleCommand(cmd, row)">
              <button class="more" type="button">⋯</button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item command="preview" :icon="View">预览备份</el-dropdown-item>
                  <el-dropdown-item command="download" :icon="Download">下载备份</el-dropdown-item>
                  <el-dropdown-item
                    command="delete"
                    divided
                    v-hasPerm="'backup:delete'"
                  >删除</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </div>
        </div>
      </div>

      <!-- 分页：页容量变化时重置回第1页（handleSearch）；翻页只拉数据不重置筛选（fetchList） -->
      <div class="pager">
        <el-pagination
          v-model:current-page="query.page"
          v-model:page-size="query.size"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next, jumper"
          @size-change="handleSearch"
          @current-change="fetchList"
        />
      </div>
    </el-card>

    <!-- 备份预览弹窗（与「用户画像 → 备份历史」共用同一个组件） -->
    <BackupPreviewDialog
      v-model="previewDialogVisible"
      :backup-id="previewBackupId"
      :file-name="previewFileName"
    />
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { debounce } from '@/utils/debounce'
import { Search, Refresh, View, Download } from '@element-plus/icons-vue'
import { getBackupList, deleteBackup, downloadBackup } from '@/api/backup'
import BackupPreviewDialog from '@/components/BackupPreviewDialog.vue'
// 接口汇总（api/backup.js 封装，baseURL 由 utils/request 拦截器统一拼接）：
//   GET    /admin/backup/list            分页查询备份列表
//   GET    /admin/backup/{id}/preview    备份完整预览数据（组件内调用）
//   GET    /admin/backup/{id}/download   下载原始备份 JSON（responseType=blob）
//   DELETE /admin/backup/{id}            删除一份备份

// ===== 列表页状态 =====
const loading = ref(false)            // 表格加载遮罩
const tableData = ref([])             // 当前页备份记录，来自 list 接口的 records
const total = ref(0)                  // 总条数，分页器使用

// 筛选 + 分页参数：userId 精确筛选某用户，keyword 文件名模糊；page/size 服务端分页
const query = reactive({
  userId: undefined,
  keyword: '',
  page: 1,
  size: 10
})

// ===== 备份预览弹窗 =====
const previewDialogVisible = ref(false)
const previewBackupId = ref(null)
const previewFileName = ref('')

/** 后端时间字符串（如 2026-10-21T08:30:00）截取到分钟展示 */
function formatTime(t) {
  return t?.replace('T', ' ').slice(0, 16) || '-'
}

/** 训练容量数字格式化：整数千分位，小数保留1位 */
function formatVolume(v) {
  if (v == null) return '0'
  const n = Number(v)
  if (isNaN(n)) return '0'
  if (Number.isInteger(n)) return n.toLocaleString()
  return n.toFixed(1)
}

/** 文件大小格式化：字节 -> KB / MB */
function formatSize(b) {
  const n = Number(b)
  if (!n || isNaN(n)) return '-'
  const kb = n / 1024
  if (kb > 1024) return (kb / 1024).toFixed(2) + ' MB'
  return kb.toFixed(2) + ' KB'
}

/** 备份类型文案兼容：后端可能传数字 1/2 或字符串 full/incremental/template_export */
function backupTypeText(type) {
  if (type === 'full' || type === 1) return '全量'
  if (type === 'incremental' || type === 2) return '增量'
  if (type === 'template_export') return '模板导出'
  return type || '-'
}

/** 拉取备份分页列表：GET /admin/backup/list，结果写入 tableData/total；错误提示由 request 拦截器统一弹 */
async function fetchList() {
  loading.value = true
  try {
    // 把当前筛选+分页参数整体透传，后端返回 IPage{ records, total }
    const res = await getBackupList({ ...query })
    tableData.value = res?.records || []
    total.value = res?.total || 0
  } catch (e) {
    // 错误已在 request 拦截器中提示
  } finally {
    loading.value = false
  }
}

/** 搜索/重置后触发：回到第 1 页再查（避免停留在超出范围的页码） */
function handleSearch() {
  query.page = 1
  fetchList()
}

/** 输入即搜：300ms 防抖，避免每敲一个字符就打一次接口 */
const debouncedSearch = debounce(handleSearch, 300)

/** 操作菜单分发：把「⋯」下拉里的命令映射到原来的处理函数 */
function handleCommand(cmd, row) {
  if (cmd === 'preview') handlePreviewBackup(row)
  else if (cmd === 'download') handleDownloadBackup(row)
  else if (cmd === 'delete') handleDelete(row)
}

/** 清空用户ID与文件名条件，恢复默认每页10条后重新查询 */
function handleReset() {
  query.userId = undefined
  query.keyword = ''
  query.page = 1
  query.size = 10
  fetchList()
}

/** 删除备份：先弹确认框（不可恢复），确认后 DELETE /admin/backup/{id}，成功刷新列表 */
async function handleDelete(row) {
  try {
    await ElMessageBox.confirm(`确定删除备份「${row.fileName || row.id}」吗？此操作不可恢复。`, '提示', {
      type: 'warning'
    })
    await deleteBackup(row.id)
    ElMessage.success('已删除')
    fetchList()
  } catch (e) {
    // 用户点取消（'cancel'）直接静默返回，不报错
    if (e === 'cancel' || e?.toString?.().includes('cancel')) return
  }
}

/** 预览备份：把 id/文件名交给共用弹窗组件，由组件自己拉取并重置状态 */
function handlePreviewBackup(row) {
  previewBackupId.value = row.id
  previewFileName.value = row.fileName || ''
  previewDialogVisible.value = true
}

/** 下载完整备份（列表行菜单）：GET /admin/backup/{id}/download 返回二进制流，转成本地文件保存 */
async function handleDownloadBackup(row) {
  if (!row?.id) return
  try {
    const blob = await downloadBackup(row.id)
    downloadBlob(blob, row.fileName || `backup_${row.id}.json`)
    ElMessage.success('备份下载成功')
  } catch (e) {
    // 错误已在 request 拦截器中提示
  }
}

/** 浏览器端保存 blob：创建临时 <a download> 点击触发，用完即回收 ObjectURL 防内存泄漏 */
function downloadBlob(blob, filename) {
  const url = window.URL.createObjectURL(new Blob([blob]))
  const link = document.createElement('a')
  link.href = url
  link.setAttribute('download', filename)
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  window.URL.revokeObjectURL(url)
}

// 页面首次挂载即加载第一页备份列表
onMounted(fetchList)
</script>

<style scoped>
/* ---------- 工具条 ---------- */
.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  position: sticky;
  top: 0;
  z-index: 5;
  padding: 2px 0 12px;
}

.uid-input { width: 130px; }
.search-input { flex: 1; max-width: 360px; }
.spacer { flex: 1; }

/* ---------- 列表 ---------- */
.list-card { overflow: hidden; }
.list-card :deep(.el-card__body) { padding: 0; }

.list-head,
.row {
  display: grid;
  grid-template-columns: minmax(260px, 2.6fr) 100px 110px 100px 130px 170px 48px;
  align-items: center;
  gap: 16px;
  padding: 0 18px;
}

.list-head {
  height: 38px;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: .3px;
  color: var(--text-3);
  border-bottom: 1px solid var(--line-solid);
}

.row {
  min-height: 62px;
  padding-top: 10px;
  padding-bottom: 10px;
  border-bottom: 1px solid rgba(16, 24, 40, .05);
}

.row:last-child { border-bottom: none; }
.row.clickable { cursor: pointer; }
.row:hover { background: var(--accent-soft); }

.who-text { min-width: 0; }
.t1, .t2 { white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.t1 { font-weight: 600; color: var(--text); }
.t2 { font-size: 12.5px; color: var(--text-3); }

.meta {
  font-size: 13px;
  color: var(--text-2);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.num { font-variant-numeric: tabular-nums; }
.right { text-align: right; }

.dot { display: inline-flex; align-items: center; gap: 7px; font-size: 13px; color: var(--text-2); }
.dot i { width: 6px; height: 6px; border-radius: 50%; background: var(--text-3); flex: none; }
.dot.ok i { background: var(--accent); }

.more {
  width: 28px;
  height: 28px;
  border: none;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--text-3);
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
}

.more:hover { background: var(--surface-2); color: var(--text); }

.empty {
  padding: 48px 0;
  text-align: center;
  color: var(--text-3);
  font-size: 13px;
}

.pager {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  padding: 12px 18px;
  border-top: 1px solid var(--line-solid);
}

@media (max-width: 1100px) {
  .list-head, .row {
    grid-template-columns: minmax(200px, 2fr) 110px 150px 48px;
  }
  .list-head > :nth-child(2),
  .row > :nth-child(2),
  .list-head > :nth-child(3),
  .row > :nth-child(3),
  .list-head > :nth-child(4),
  .row > :nth-child(4) {
    display: none;
  }
}
</style>
