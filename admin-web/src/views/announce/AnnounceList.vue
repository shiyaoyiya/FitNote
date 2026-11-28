<!--
 * ============================================================
 * 页面：公告列表（公告管理）
 * 路由：/announce/list（后端菜单表下发，侧边栏"公告管理 → 公告列表"）
 * 职责：分页查询站内公告；支持按标题关键词、状态(草稿/已发布/已撤回)、类型筛选；
 *       新增/编辑公告（抽屉表单），可"保存草稿"或"立即发布"；
 *       列表行内支持发布、撤回、删除操作。
 * 数据流：
 *   GET  /admin/announce/page                 分页查询（含 keyword/status/type）
 *   POST /admin/announce                      新增/编辑，body.action=1 立即发布 / =0 存草稿
 *   PUT  /admin/announce/{id}/publish         单独发布
 *   PUT  /admin/announce/{id}/withdraw        撤回（小程序端用户不再可见）
 *   DELETE /admin/announce/{id}               删除（不可恢复）
 *   按钮显隐受 v-hasPerm="'announce:publish'" 控制。
 * ============================================================
 -->
<template>
  <div class="page-wrap">
    <el-page-header @back="$router.back()" :title="$route.meta.title || '公告列表'" class="glass-page-header" />
    <el-divider class="glass-divider" />

    <!-- 搜索栏：标题模糊 + 状态 + 类型；新增公告按钮需 announce:publish 权限 -->
    <el-card shadow="never" class="search-bar glass-card">
      <el-form :inline="true" :model="query" @submit.prevent>
        <el-form-item label="关键词">
          <el-input v-model="query.keyword" placeholder="标题模糊" clearable style="width:200px" class="glass-input" @keyup.enter="handleSearch" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" clearable placeholder="全部" style="width:120px" class="glass-select">
            <el-option label="草稿" :value="0" />
            <el-option label="已发布" :value="1" />
            <el-option label="已撤回" :value="2" />
          </el-select>
        </el-form-item>
        <el-form-item label="类型">
          <el-select v-model="query.type" clearable placeholder="全部" style="width:120px" class="glass-select">
            <el-option label="系统公告" :value="1" />
            <el-option label="活动通知" :value="2" />
            <el-option label="版本更新" :value="3" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :icon="Search" class="glass-btn-primary" @click="handleSearch">搜索</el-button>
          <el-button :icon="Refresh" class="glass-btn" @click="handleReset">重置</el-button>
          <el-button type="success" :icon="Plus" v-hasPerm="'announce:publish'" class="glass-btn-success" @click="openEdit()">新增公告</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 公告表格：状态机 0草稿/1已发布/2已撤回；操作列按当前状态显隐"发布/撤回" -->
    <el-card shadow="never" class="table-card glass-card glass-loading">
      <el-table v-loading="loading" :data="tableData" border stripe style="width:100%" class="glass-table" scrollbar-always-on>
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="title" label="标题" min-width="240" show-overflow-tooltip />
        <el-table-column label="类型" width="110">
          <template #default="{ row }">{{ row.typeText || '—' }}</template>
        </el-table-column>
        <el-table-column label="置顶" width="80">
          <template #default="{ row }">
            <el-tag v-if="row.priority === 1" type="danger" class="glass-tag">置顶</el-tag>
            <span v-else style="color:var(--glass-text-muted)">普通</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag v-if="row.status === 0" type="info" class="glass-tag">草稿</el-tag>
            <el-tag v-else-if="row.status === 1" type="success" class="glass-tag">已发布</el-tag>
            <el-tag v-else type="warning" class="glass-tag">已撤回</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="publishAdminName" label="发布人" width="110" show-overflow-tooltip />
        <el-table-column prop="viewCount" label="浏览量" width="80" />
        <el-table-column label="发布时间" width="160">
          <template #default="{ row }">{{ row.publishTime ? formatTime(row.publishTime) : '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="280" fixed="right">
          <template #default="{ row }">
            <el-button link size="small" type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button
              v-if="row.status !== 1"
              link size="small" type="success"
              v-hasPerm="'announce:publish'"
              @click="handlePublish(row.id)"
            >发布</el-button>
            <el-button
              v-if="row.status === 1"
              link size="small" type="warning"
              v-hasPerm="'announce:publish'"
              @click="handleWithdraw(row.id)"
            >撤回</el-button>
            <el-button
              link size="small" type="danger"
              v-hasPerm="'announce:publish'"
              @click="handleDelete(row.id)"
            >删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div class="pager glass-pagination">
        <el-pagination
          v-model:current-page="query.page"
          v-model:page-size="query.size"
          :total="total"
          :page-sizes="[10, 20, 50, 100]"
          layout="total, sizes, prev, pager, next, jumper"
          background
          @size-change="handleSearch"
          @current-change="fetchList"
        />
      </div>
    </el-card>

    <!-- 新增/编辑抽屉：底部两个提交按钮，分别对应 action=0 存草稿 / action=1 立即发布 -->
    <el-drawer v-model="drawerVisible" :title="form.id ? '编辑公告' : '新增公告'" size="45%" class="glass-dialog">
      <el-form :model="form" :rules="rules" ref="formRef" label-width="90px" class="form-box">
        <el-form-item label="标题" prop="title">
          <el-input v-model="form.title" maxlength="200" show-word-limit placeholder="公告标题" class="glass-input" />
        </el-form-item>
        <el-form-item label="类型" prop="type">
          <el-radio-group v-model="form.type">
            <el-radio :value="1">系统公告</el-radio>
            <el-radio :value="2">活动通知</el-radio>
            <el-radio :value="3">版本更新</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="是否置顶">
          <el-switch v-model="prioritySwitch" />
        </el-form-item>
        <el-form-item label="内容" prop="content">
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="10"
            placeholder="公告内容（支持换行）"
            class="glass-input"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="drawerVisible = false" class="glass-btn">取消</el-button>
        <el-button type="info" v-hasPerm="'announce:publish'" class="glass-btn" @click="submitForm(0)">保存草稿</el-button>
        <el-button type="primary" v-hasPerm="'announce:publish'" class="glass-btn-primary" @click="submitForm(1)">立即发布</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<script setup>
import { reactive, ref, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh, Plus } from '@element-plus/icons-vue'
// 公告 CRUD + 发布/撤回接口（@/api/announce.js）
import {
  getAnnouncePage, saveAnnounce, publishAnnounce, withdrawAnnounce, deleteAnnounce
} from '@/api/announce'

// 查询条件：keyword 标题模糊；status 0草稿/1已发布/2已撤回；type 1系统/2活动/3版本
const query = reactive({ page: 1, size: 10, keyword: '', status: null, type: null })
const loading = ref(false)
const total = ref(0)
const tableData = ref([])

// ---------- 新增/编辑抽屉表单 ----------
const drawerVisible = ref(false)
const formRef = ref(null)
// form.action 由抽屉底部两个按钮在提交时分别传入 0/1，不直接绑在表单上
const form = reactive({ id: null, title: '', content: '', type: 1, action: 0 })
// 置顶开关独立于 form，因为后端字段 priority=1 置顶，用 switch 切换更直观
const prioritySwitch = ref(false)
const rules = {
  title: [{ required: true, message: '请输入标题', trigger: 'blur' }],
  content: [{ required: true, message: '请输入内容', trigger: 'blur' }]
}

const formatTime = (t) => t ? new Date(t).toLocaleString('zh-CN', { hour12: false }) : ''

/** 拉取公告分页：GET /admin/announce/page */
async function fetchList() {
  loading.value = true
  try {
    const res = await getAnnouncePage(query)
    total.value = res.total || 0
    tableData.value = res.records || []
  } finally {
    loading.value = false
  }
}

function handleSearch() {
  query.page = 1
  fetchList()
}

function handleReset() {
  Object.assign(query, { page: 1, size: 10, keyword: '', status: null, type: null })
  fetchList()
}

/** 打开新增/编辑抽屉：有 row 回填并把 priority 转成 boolean 开关状态 */
function openEdit(row) {
  if (row) {
    form.id = row.id
    form.title = row.title
    form.content = row.content
    form.type = row.type || 1
    prioritySwitch.value = row.priority === 1
  } else {
    form.id = null
    form.title = ''
    form.content = ''
    form.type = 1
    prioritySwitch.value = false
  }
  drawerVisible.value = true
}

/**
 * 提交保存：POST /admin/announce
 * @param {number} action  0=存草稿，1=立即发布；与表单 id 配合决定后端走"新增草稿/发布/编辑草稿/编辑后发布"分支
 */
async function submitForm(action) {
  try {
    await formRef.value.validate()
  } catch {
    return
  }
  const payload = {
    id: form.id || undefined,
    title: form.title,
    content: form.content,
    type: form.type,
    priority: prioritySwitch.value ? 1 : 0,
    action
  }
  await saveAnnounce(payload)
  ElMessage.success(action === 1 ? '发布成功' : '已保存为草稿')
  drawerVisible.value = false
  fetchList()
}

/** 发布草稿：PUT /admin/announce/{id}/publish */
async function handlePublish(id) {
  await ElMessageBox.confirm('确认发布此公告？', '提示', { type: 'warning' })
  await publishAnnounce(id)
  ElMessage.success('发布成功')
  fetchList()
}

/** 撤回：PUT /admin/announce/{id}/withdraw，小程序端用户立即不可见 */
async function handleWithdraw(id) {
  await ElMessageBox.confirm('确认撤回此公告？小程序端用户将不再可见。', '提示', { type: 'warning' })
  await withdrawAnnounce(id)
  ElMessage.success('已撤回')
  fetchList()
}

/** 删除：DELETE /admin/announce/{id}，二次确认后重拉 */
async function handleDelete(id) {
  await ElMessageBox.confirm('确认删除此公告？（不可恢复）', '危险操作', { type: 'error' })
  await deleteAnnounce(id)
  ElMessage.success('已删除')
  fetchList()
}

onMounted(fetchList)
</script>

<style scoped>
.page-wrap { padding: 16px; }
.search-bar { margin-bottom: 12px; }
.table-card .pager { margin-top: 16px; text-align: right; }
.form-box { padding: 8px; }
</style>
