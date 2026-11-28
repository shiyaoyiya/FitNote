<!--
 * ============================================================
 * 页面：账号菜单配置（角色权限分配）
 * 路由：/admin/role-menu（后端菜单表下发，侧边栏"账号管理 → 账号菜单配置"）
 * 职责：为指定"审核员(AUDITOR)"账号勾选可见菜单与按钮权限；
 *       超级管理员(ADMIN)默认拥有全部权限，不出现在下拉列表中。
 *       左侧选账号 → 右侧 el-tree 展示完整菜单树（目录/页面/按钮三级）→ 保存绑定关系。
 * 数据流：
 *   GET  /admin/list?roleCode=AUDITOR&status=1  加载可选审核员下拉
 *   GET  /admin/menu/tree                       加载完整菜单树（含按钮 type=3）
 *   GET  /admin/account/menu-ids?adminId=xx     加载该账号已勾选的菜单ID
 *   POST /admin/account/menu {adminId, menuIds} 保存勾选结果（含半选父节点）
 * 注意：保存后目标账号需重新登录，token 中的 menus/perms 才会刷新。
 * ============================================================
 -->
<template>
  <div class="page-wrap">
    <el-page-header @back="$router.back()" :title="$route.meta.title || '账号菜单配置'" class="glass-page-header" />
    <el-divider class="glass-divider" />

    <el-card shadow="never" class="form-card glass-card">
      <template #header>
        <!-- 顶部工具条：左侧选账号 + 角色标签；右侧"重新加载/保存配置"按钮 -->
        <div style="display:flex;justify-content:space-between;align-items:center">
          <div>
            选择账号：
            <!-- 切换账号时触发 loadAdminMenuIds，把该账号已绑定的菜单回显到树上 -->
            <el-select v-model="adminId" style="width:280px" class="glass-select" placeholder="请选择管理员账号" @change="loadAdminMenuIds">
              <el-option
                v-for="item in adminOptions"
                :key="item.id"
                :label="`${item.username}（${item.nickname}）`"
                :value="item.id"
              />
            </el-select>
            <el-tag v-if="selectedAdmin" type="info" style="margin-left:10px" class="glass-tag">
              {{ selectedAdmin.roleText }}
            </el-tag>
          </div>
          <div>
            <el-button :icon="Refresh" class="glass-btn" @click="reloadAll">重新加载</el-button>
            <el-button type="primary" v-hasPerm="'admin:rolemenu'" :loading="saving" :disabled="!adminId" @click="submitSave" class="glass-btn-primary">
              保存配置
            </el-button>
          </div>
        </div>
      </template>

      <!-- 提示区：未选账号时引导先选；已选时警告"目标账号需重新登录" -->
      <div v-if="adminId" style="margin-bottom:12px">
        <el-alert
          type="warning"
          :closable="false"
          :title="`当前配置「${selectedAdmin?.username}」的菜单权限，保存后该账号需重新登录以刷新权限。`"
        />
      </div>
      <div v-else style="margin-bottom:12px">
        <el-alert
          type="info"
          :closable="false"
          title="请先在上方选择一个管理员账号，超级管理员不在列表中（默认拥有全部权限）。"
        />
      </div>

      <!-- 菜单权限树：show-checkbox 允许多选；default-expand-all 默认全展开；
           node-key 为菜单 id；props 把后端 title 映射成节点 label -->
      <div class="tree-wrap">
        <el-tree
          ref="treeRef"
          :data="treeData"
          node-key="id"
          show-checkbox
          default-expand-all
          :props="{ label: 'title', children: 'children' }"
          :render-content="renderTreeNode"
        />
      </div>

      <!-- 底部统计：实时显示已勾选节点数（含半选父节点） -->
      <div class="stat-row">
        <el-tag class="glass-tag">已选：{{ checkedIds.length }} 项</el-tag>
        <el-tag type="info" class="glass-tag">叶节点/按钮：统计</el-tag>
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref, onMounted, computed, h, nextTick } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
// 权限分配相关接口：账号下拉 / 菜单树 / 已选ID / 保存绑定
import { getAdminList, getMenuTree, getAdminMenuIds, saveAdminMenu } from '@/api/admin'

const adminId = ref(null)           // 当前选中的审核员账号 id
const adminOptions = ref([])        // 可选审核员下拉数据
const treeRef = ref(null)           // el-tree 实例引用，用于读/写勾选状态
const treeData = ref([])            // 完整菜单树（含目录/页面/按钮三级）
const loadingIds = ref(false)
const saving = ref(false)

/** 当前选中的管理员对象（从 adminOptions 中按 id 查找） */
const selectedAdmin = computed(() => adminOptions.value.find(a => a.id === adminId.value))

/**
 * 实时统计已勾选的菜单 id：
 *   getCheckedNodes(false,false) = 完全勾选的节点；getHalfCheckedNodes() = 半选父节点
 * 保存时必须把"完全选 + 半选"都提交，否则后端无法还原整棵树的勾选状态。
 */
const checkedIds = computed(() => {
  const all = treeRef.value ? treeRef.value.getCheckedNodes(false, false).map(n => n.id) : []
  const half = treeRef.value ? treeRef.value.getHalfCheckedNodes().map(n => n.id) : []
  return [...all, ...half]
})

/**
 * 自定义树节点渲染：根据 type 打 tag（1目录/2页面/3按钮），并追加图标与 perms 权限码。
 * 用 h() 渲染函数而不是 slot，是为了在每个节点上动态加 el-tag / el-icon。
 */
function renderTreeNode(h2, { node, data }) {
  const tags = []
  if (data.type === 1) {
    tags.push(h('el-tag', { size: 'small', type: 'info', effect: 'plain', style: 'margin-right:6px' }, () => '目录'))
  } else if (data.type === 2) {
    tags.push(h('el-tag', { size: 'small', type: '', effect: 'plain', style: 'margin-right:6px' }, () => '页面'))
  } else if (data.type === 3) {
    tags.push(h('el-tag', { size: 'small', type: 'success', effect: 'plain', style: 'margin-right:6px' }, () => '按钮'))
  }
  // 按钮/页面节点带 perms 权限码（如 user:list），用灰色小字展示
  const permTag = data.perms
    ? h('span', { style: 'color:var(--glass-text-muted);font-size:12px;margin-left:6px' }, `[${data.perms}]`)
    : null
  const icon = data.icon
    ? h('el-icon', { style: 'margin-right:4px;color:#409eff' }, () => h('component', { is: data.icon }))
    : null
  return h('span', { style: 'display:inline-flex;align-items:center' }, [
    icon,
    ...tags,
    h('span', node.label),
    permTag
  ])
}

/** 加载可选账号下拉：只取启用中的审核员（超管不参与分配） */
async function loadAdminOptions() {
  const res = await getAdminList({ page: 1, size: 100, roleCode: 'AUDITOR', status: 1 })
  adminOptions.value = res.records || []
}

/** 加载完整菜单树：GET /admin/menu/tree，一次拿到三级（目录/页面/按钮） */
async function loadMenuTree() {
  treeData.value = await getMenuTree() || []
}

/**
 * 切换账号后回显已勾选菜单：
 *   1) GET /admin/account/menu-ids 拿该账号已绑定的 id 列表
 *   2) 等 nextTick 确保 el-tree 已渲染完成
 *   3) 先清空再逐个 setChecked（leafOnly=false 让父子联动由 el-tree 自动处理）
 */
async function loadAdminMenuIds() {
  if (!adminId.value) return
  loadingIds.value = true
  try {
    const ids = (await getAdminMenuIds(adminId.value)) || []
    await nextTick()
    if (treeRef.value) {
      treeRef.value.setCheckedKeys([])
      ids.map(Number).forEach(id => {
        treeRef.value.setChecked(id, true, false)
      })
    }
  } finally {
    loadingIds.value = false
  }
}

/** 重新加载：下拉 + 菜单树 + 当前账号已选 全部刷新 */
async function reloadAll() {
  await loadAdminOptions()
  await loadMenuTree()
  if (adminId.value) await loadAdminMenuIds()
}

/**
 * 保存权限：
 *   - 收集"完全勾选 + 半选父节点"的 id 数组
 *   - ElMessageBox 二次确认
 *   - POST /admin/account/menu，成功后重新拉一次该账号已选 id 保持前端一致
 */
async function submitSave() {
  const nodes = treeRef.value.getCheckedNodes(false, false)
  const half = treeRef.value.getHalfCheckedNodes()
  const menuIds = [...nodes, ...half].map(n => Number(n.id)).filter(Boolean)

  const admin = selectedAdmin.value
  const warn = `确认保存账号「${admin?.username}（${admin?.nickname}）」的菜单绑定（共 ${menuIds.length} 项）？`
  await ElMessageBox.confirm(warn, '提示', { type: 'warning' })
  saving.value = true
  try {
    await saveAdminMenu({ adminId: adminId.value, menuIds })
    ElMessage.success('已保存（目标账号需重新登录刷新权限）')
    await loadAdminMenuIds()
  } finally {
    saving.value = false
  }
}

// 页面首次进入：一次性加载下拉、菜单树
onMounted(reloadAll)
</script>

<style scoped>
.page-wrap { padding: 16px; }
.tree-wrap {
  border: 1px solid var(--glass-border);
  border-radius: var(--glass-radius-sm);
  padding: 16px;
  max-height: 62vh;
  overflow: auto;
  background: var(--glass-bg-light);
}
.stat-row { margin-top: 14px; display: flex; gap: 10px; }
</style>
