<!--
 * ============================================================
 * 页面：C 端用户列表（小程序注册用户管理）
 * 路由：/user/list（后端菜单表下发，侧边栏"用户管理 → 用户列表"）
 * 职责：分页查看小程序端注册用户；支持按用户名/昵称、正常/封禁状态筛选；
 *       展示用户的登录方式(账号密码/微信)、性别、累计训练天数与训练容量；
 *       操作列支持：跳转用户画像详情页、封禁/解封。
 * 数据流：
 *   GET /admin/user/list          分页查询用户（keyword/status/page/size）
 *   PUT /admin/user/{id}/ban      封禁用户
 *   PUT /admin/user/{id}/unban    解封用户
 *   详情跳转：router.push('/user/detail?id=xx')，该路由在 permission store 中硬编码补充（不在菜单树）。
 *   封禁按钮显隐受 v-hasPerm="'user:status'" 控制。
 * ============================================================
 -->
<template>
  <div class="page-wrap">
    <!-- 搜索栏：关键词 + 状态筛选 -->
    <el-card shadow="never" class="search-bar glass-card">
      <el-form :inline="true" :model="query" @submit.prevent>
        <el-form-item label="关键词">
          <el-input
            v-model="query.keyword"
            placeholder="用户名/昵称"
            clearable
            style="width: 200px"
            class="glass-input"
            @keyup.enter="handleSearch"
          />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" style="width: 140px" clearable class="glass-select">
            <el-option label="全部" :value="undefined" />
            <el-option label="正常" :value="1" />
            <el-option label="封禁" :value="0" />
          </el-select>
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :icon="Search" class="glass-btn-primary" @click="handleSearch">搜索</el-button>
          <el-button :icon="Refresh" class="glass-btn" @click="handleReset">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 用户表格：登录方式/性别/状态用不同色 tag；训练容量做千分位格式化；
         操作列固定右侧，封禁/解封按钮根据当前 status 二选一显示 -->
    <el-card shadow="never" class="table-card glass-card glass-loading">
      <el-table
        v-loading="loading"
        :data="tableData"
        border
        stripe
        style="width: 100%"
        class="glass-table"
        scrollbar-always-on
      >
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column prop="username" label="用户名" min-width="120" />
        <el-table-column prop="nickname" label="昵称" min-width="120" />
        <el-table-column prop="phone" label="手机号" min-width="130" />
        <el-table-column label="登录方式" width="100">
          <template #default="{ row }">
            <el-tag v-if="row.loginType === 1" type="primary" class="glass-tag">账号密码</el-tag>
            <el-tag v-else-if="row.loginType === 2" type="success" class="glass-tag">微信登录</el-tag>
            <span v-else class="text-muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="性别" width="90">
          <template #default="{ row }">
            <el-tag :type="genderTagType(row.gender)" class="glass-tag">{{ genderText(row.gender) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'danger'" class="glass-tag">
              {{ row.status === 1 ? '正常' : '封禁' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="totalTrainDays" label="训练天数" width="100" />
        <el-table-column label="训练容量(kg)" width="130">
          <template #default="{ row }">
            {{ formatVolume(row.totalVolumeKg) }}
          </template>
        </el-table-column>
        <el-table-column label="最后登录时间" width="160">
          <template #default="{ row }">{{ formatTime(row.lastLoginTime) }}</template>
        </el-table-column>
        <el-table-column label="注册时间" width="160">
          <template #default="{ row }">{{ formatTime(row.registerTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="180" fixed="right">
          <template #default="{ row }">
            <el-button
              link size="small" type="primary"
              @click="$router.push({ path: '/user/detail', query: { id: row.id } })"
            >查看详情</el-button>
            <el-button
              v-if="row.status === 1"
              v-hasPerm="'user:status'"
              type="danger"
              size="small"
              class="glass-btn-danger"
              @click="handleBan(row)"
            >封禁</el-button>
            <el-button
              v-else
              v-hasPerm="'user:status'"
              type="success"
              size="small"
              class="glass-btn-success"
              @click="handleUnban(row)"
            >解封</el-button>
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
  </div>
</template>

<script setup>
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search, Refresh } from '@element-plus/icons-vue'
// 用户列表/封禁/解封接口（@/api/user.js）
import { getUserList, banUser, unbanUser } from '@/api/user'

const loading = ref(false)
const tableData = ref([])
const total = ref(0)

// 查询条件：keyword 用户名/昵称模糊；status 1正常/0封禁/undefined全部
const query = reactive({
  keyword: '',
  status: undefined,
  page: 1,
  size: 10
})

/** 后端返回的时间是 ISO 'yyyy-MM-ddTHH:mm:ss'，这里把 T 换成空格并截断到分钟 */
function formatTime(t) {
  return t?.replace('T', ' ').slice(0, 16) || '-'
}

/** 训练容量(kg)千分位格式化；非法值显示 '0' */
function formatVolume(v) {
  if (v === null || v === undefined || isNaN(Number(v))) return '0'
  return Number(v).toLocaleString()
}

// 性别字典：1男/2女/其他未知
function genderText(g) {
  if (g === 1) return '男'
  if (g === 2) return '女'
  return '未知'
}
function genderTagType(g) {
  if (g === 1) return 'primary'
  if (g === 2) return 'warning'
  return 'default'
}

/** 拉取用户分页：GET /admin/user/list */
async function fetchList() {
  loading.value = true
  try {
    const res = await getUserList({ ...query })
    tableData.value = res?.records || []
    total.value = res?.total || 0
  } catch (e) {
    // 错误已在 request 拦截器中提示
  } finally {
    loading.value = false
  }
}

function handleSearch() {
  query.page = 1
  fetchList()
}

function handleReset() {
  query.keyword = ''
  query.status = undefined
  query.page = 1
  query.size = 10
  fetchList()
}

/** 封禁用户：PUT /admin/user/{id}/ban，取消确认时静默忽略 */
async function handleBan(row) {
  try {
    await ElMessageBox.confirm(`确定封禁用户「${row.username || row.nickname || row.id}」吗？`, '提示', {
      type: 'warning'
    })
    await banUser(row.id)
    ElMessage.success('已封禁')
    fetchList()
  } catch (e) {
    // 用户点取消（ElMessageBox reject 'cancel'），不弹错误提示
    if (e === 'cancel' || e?.toString?.().includes('cancel')) return
  }
}

/** 解封用户：PUT /admin/user/{id}/unban */
async function handleUnban(row) {
  try {
    await ElMessageBox.confirm(`确定解封用户「${row.username || row.nickname || row.id}」吗？`, '提示', {
      type: 'warning'
    })
    await unbanUser(row.id)
    ElMessage.success('已解封')
    fetchList()
  } catch (e) {
    if (e === 'cancel' || e?.toString?.().includes('cancel')) return
  }
}

onMounted(fetchList)
</script>

<style scoped>
.page-wrap { padding: 16px; }
.search-bar { margin-bottom: 16px; }
.search-bar :deep(.el-form-item) { margin-bottom: 0; }
.table-card :deep(.el-card__body) { padding: 16px; }
.pager {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}
</style>
