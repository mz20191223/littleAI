<template>
  <LoginH5 v-if="route === '#login'" />
  <RecordsH5 v-else-if="route === '#records'" />
  <ConsultH5 v-else-if="isH5" />
  <AdminLogin v-else-if="!admin" @ok="onLogin" />

  <el-container v-else class="layout">
    <el-aside width="210px" class="aside">
      <div class="brand">
        <div class="brand-name">浅浅</div>
        <div class="brand-sub">管理后台</div>
        <button class="h5-entry" @click="openH5">打开患者端 →</button>
      </div>

      <!--
        菜单由权限决定：没有某个模块的查看权限，就不出现这一栏。
        这里只是「不显示」，真正的拦截在服务端 —— 前端藏起来不等于安全，
        但该藏的还是要藏，不然点进去一片 403，比看不到更让人困惑。
      -->
      <el-menu :default-active="activeMenu" class="menu" @select="onSelect">
        <template v-for="node in menuTree" :key="node.key">
          <!-- 分组菜单：只有它下面至少有一个能看的子项才会出现，权限过滤在 menuTree 里做完了 -->
          <el-sub-menu v-if="node.children" :index="node.key">
            <template #title>
              <el-icon><component :is="node.icon" /></el-icon>
              <span>{{ node.name }}</span>
            </template>
            <el-menu-item v-for="c in node.children" :key="c.key" :index="c.key">
              <span>{{ c.name }}</span>
            </el-menu-item>
          </el-sub-menu>
          <el-menu-item v-else :index="node.key">
            <el-icon><component :is="node.icon" /></el-icon>
            <span>{{ node.name }}</span>
          </el-menu-item>
        </template>
      </el-menu>

      <div class="acct">
        <div class="acct-main">
          <div class="acct-name">{{ adminName }}</div>
          <div class="acct-role">{{ roleText }}</div>
        </div>
        <button class="acct-out" title="退出登录" @click="logout">退出</button>
      </div>
    </el-aside>

    <el-main class="main">
      <AdminUserManage v-if="activeMenu === 'admin_user'" :can-edit="can('admin_user:edit')" />
      <AdminRoleManage v-else-if="activeMenu === 'admin_role'" :can-edit="can('admin_role:edit')" />
      <component v-else :is="activeComp" />
    </el-main>
  </el-container>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import {
  Aim,
  ChatDotRound,
  Collection,
  Document,
  Files,
  FirstAidKit,
  FolderOpened,
  Grid,
  Lock,
  Notebook,
  PriceTag,
  Scissor,
  Setting,
  SetUp,
  Tickets,
  User,
  Warning
} from '@element-plus/icons-vue'

/*
 * 后台 12 个页面全部惰性加载。
 * 原因：患者端（#h5）和后台共用这个 App.vue，静态 import 会把后台那一堆表格、
 * 表单、抽屉连同 Element Plus 一起打进入口包，患者首屏被迫下载几百 KB 用不到的代码。
 * 改成 defineAsyncComponent 后，每个后台页单独成 chunk，患者端一个都不加载。
 */
const IntentManage = defineAsyncComponent(() => import('./views/IntentManage.vue'))
/*
 * 2026-11-23 按新方案（模型规划问诊）清掉了 7 个旧配置页：
 * 维度管理 / 修饰标签 / 症状管理 / 红旗库 / 指征库 / 疾病管理 / 证候管理。
 * 新流程里症状、病、证型、调护全部从知识库切片长出，不再单独维护。
 */
const ConsultRecordManage = defineAsyncComponent(() => import('./views/ConsultRecordManage.vue'))
// 新问诊流程的调试页：患者端还没切过来，先在这里跑通链路、对比效果
const FlowTest = defineAsyncComponent(() => import('./views/FlowTest.vue'))
const KbBaseManage = defineAsyncComponent(() => import('./views/KbBaseManage.vue'))
const KbSplitManage = defineAsyncComponent(() => import('./views/KbSplitManage.vue'))
const KbCategoryManage = defineAsyncComponent(() => import('./views/KbCategoryManage.vue'))
const KbChunkManage = defineAsyncComponent(() => import('./views/KbChunkManage.vue'))
const SysConfigManage = defineAsyncComponent(() => import('./views/SysConfigManage.vue'))
const AdminLogin = defineAsyncComponent(() => import('./views/AdminLogin.vue'))
const AdminUserManage = defineAsyncComponent(() => import('./views/AdminUserManage.vue'))
const PatientUserManage = defineAsyncComponent(() => import('./views/PatientUserManage.vue'))
const AdminRoleManage = defineAsyncComponent(() => import('./views/AdminRoleManage.vue'))

// 患者端三页是首屏关键路径，必须同步进来，不能异步
import ConsultH5 from './views/ConsultH5.vue'
import LoginH5 from './views/LoginH5.vue'
import RecordsH5 from './views/RecordsH5.vue'
import { ADMIN_KEY, adminApi } from './api/request'

/**
 * 患者端用 hash 分屏：不引路由库，三个页面这点规模不值得为它加一层依赖。
 * #login 是独立一页而不是弹层 —— 登录要填账号密码还要拖一次滑块，
 * 压在对话上面的弹层里做这些事，手指和键盘会打架。
 *
 * 配置台不用 hash：它只有一个入口，未登录时直接显示登录卡片就行。
 */
const route = ref(window.location.hash || '#admin')

const isH5 = computed(() => route.value === '#h5')

/** 菜单表。perm 是查看权限码；没有它就不显示这一栏 */
const MENUS = [
  { key: 'intent', name: '意图管理', perm: 'intent:view', icon: SetUp, comp: IntentManage },
  { key: 'flow_test', name: '问诊流程（新）', perm: 'config:view', icon: ChatDotRound, comp: FlowTest },
  { key: 'record', name: '问诊记录', perm: 'record:view', icon: Document, comp: ConsultRecordManage },
  { key: 'patient_user', name: '患者用户', perm: 'patient_user:view', icon: User, comp: PatientUserManage },
  // 知识库是一个分组：拆书（一病一份）→ 库（疾病）→ 分类（知识类型）→ 切片
  { key: 'kb_split', name: '拆分管理', perm: 'kb_split:view', icon: Scissor,
    comp: KbSplitManage, group: '知识库', groupIcon: FolderOpened },
  { key: 'kb_base', name: '知识库', perm: 'kb_base:view', icon: Collection,
    comp: KbBaseManage, group: '知识库', groupIcon: FolderOpened },
  { key: 'kb_category', name: '知识分类', perm: 'kb_category:view', icon: Files,
    comp: KbCategoryManage, group: '知识库', groupIcon: FolderOpened },
  { key: 'kb_chunk', name: '知识切片', perm: 'kb_chunk:view', icon: Tickets,
    comp: KbChunkManage, group: '知识库', groupIcon: FolderOpened },
  { key: 'config', name: '系统配置', perm: 'config:view', icon: Setting, comp: SysConfigManage },
  { key: 'admin_user', name: '管理员账号', perm: 'admin_user:view', icon: User, comp: AdminUserManage },
  { key: 'admin_role', name: '角色与权限', perm: 'admin_role:view', icon: Lock, comp: AdminRoleManage }
]

const admin = ref(readAdmin())
const activeMenu = ref('')

function readAdmin() {
  try {
    return JSON.parse(localStorage.getItem(ADMIN_KEY) || 'null')
  } catch (e) {
    return null
  }
}

const adminName = computed(() => {
  const u = admin.value?.user
  return u?.displayName || u?.username || '管理员'
})

const roleText = computed(() => {
  const a = admin.value
  if (!a) return ''
  if (a.superAdmin) return '超级管理员 · 全部权限'
  const names = a.user?.roleNames || []
  return names.length ? names.join('、') : '未分配角色'
})

/** 有没有这个权限。超管恒为 true，前端不必为它单独写分支 */
function can(code) {
  const a = admin.value
  if (!a) return false
  if (a.superAdmin) return true
  return (a.perms || []).includes(code)
}

const menus = computed(() => MENUS.filter((m) => can(m.perm)))

/**
 * 菜单树：带 group 的收进同一个分组，其余原样平铺。
 *
 * 分组只影响显示，权限仍然按单项判 —— 某一项没权限就进不了 children，
 * 组里一个都不剩时整组不出现（否则会出现一个点开空白的折叠项）。
 */
const menuTree = computed(() => {
  const out = []
  const groups = new Map()
  for (const m of menus.value) {
    if (!m.group) {
      out.push(m)
      continue
    }
    let g = groups.get(m.group)
    if (!g) {
      g = { key: `group:${m.group}`, name: m.group, icon: m.groupIcon, children: [] }
      groups.set(m.group, g)
      out.push(g)
    }
    g.children.push(m)
  }
  return out
})

const activeComp = computed(() => menus.value.find((m) => m.key === activeMenu.value)?.comp || null)

watch(
  menus,
  (list) => {
    // 权限变了导致当前这一栏消失时，落到第一个还能看的菜单，别停在空白页
    if (!list.length) {
      activeMenu.value = ''
      return
    }
    if (!list.some((m) => m.key === activeMenu.value)) {
      activeMenu.value = list[0].key
    }
  },
  { immediate: true }
)

function onSelect(key) {
  activeMenu.value = key
}

function openH5() {
  window.open(`${window.location.pathname}#h5`, '_blank')
}

function syncHash() {
  route.value = window.location.hash || '#admin'
}

function onLogin() {
  admin.value = readAdmin()
}

async function logout() {
  try {
    await adminApi.logout()
  } catch (e) {
    // 令牌可能已经过期了，退出这一步失败不影响本地清身份
  }
  localStorage.removeItem(ADMIN_KEY)
  admin.value = null
}

/** 令牌失效时拦截器会喊一声，这里把界面切回登录卡片 */
function onExpired() {
  admin.value = null
}

onMounted(async () => {
  window.addEventListener('hashchange', syncHash)
  window.addEventListener('ai-admin-expired', onExpired)
  // 本地有身份就回服务端确认一次：角色被改、账号被停用，本地那份不会自己变
  if (admin.value?.token) {
    try {
      const vo = await adminApi.me()
      const next = { ...admin.value, user: vo.user, perms: vo.perms || [], superAdmin: !!vo.superAdmin }
      localStorage.setItem(ADMIN_KEY, JSON.stringify(next))
      admin.value = next
    } catch (e) {
      // 401 已经由拦截器清掉了；其它错误（比如后端没起）保留本地身份，别把人无端踢出去
    }
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('hashchange', syncHash)
  window.removeEventListener('ai-admin-expired', onExpired)
})
</script>

<style scoped>
.layout {
  height: 100vh;
  /* 溢出挡在最外层：不挡的话 el-main 被表格撑宽后整页出现横向滚动条，
     侧栏跟着被推出可视区，右上角的按钮和表格最后一列就都看不全了 */
  overflow: hidden;
}

/* 侧栏固定 216：再宽菜单就空，再窄「红旗库 / 指征库」这种三字项会挤。
   flex 要写完整：只写 width 时它仍按内容参与收缩，窗口一窄就变细 */
.aside {
  flex: 0 0 216px;
  width: 216px;
  background: var(--card);
  border-right: 1px solid var(--line);
  display: flex;
  flex-direction: column;
}

/* 品牌区只放字：这里是配置台，不是营销页 */
.brand {
  padding: 20px 18px 16px;
}

.brand-name {
  font-size: 16px;
  font-weight: 600;
  letter-spacing: 0.02em;
  color: var(--ink);
}

.brand-sub {
  margin-top: 3px;
  font-size: 11.5px;
  letter-spacing: 0.06em;
  color: var(--mute);
}

/* 患者端入口是「另一个界面」，做成小按钮而不是菜单项：它不该被误当成后台的一栏 */
.h5-entry {
  margin-top: 12px;
  height: 28px;
  padding: 0 10px;
  border: 1px solid var(--line);
  border-radius: 6px;
  background: var(--card);
  font-size: 12px;
  color: var(--brand-deep);
  cursor: pointer;
  transition: background 0.15s ease, border-color 0.15s ease;
}

.h5-entry:hover {
  background: var(--brand-soft);
  border-color: var(--el-color-primary-light-7);
}

.menu {
  border-right: none;
  flex: 1;
  min-height: 0;          /* flex 子项默认 min-height:auto，不加这条 overflow 不生效，菜单会被压变形 */
  overflow-y: auto;
  overflow-x: hidden;
  padding: 4px 0 12px;
  /* 滚动条收窄到 6px 并做成半透明浮层：原来吃 17px，把「药丸」右边缘啃掉一截 */
  scrollbar-width: thin;
  scrollbar-color: #d9dcd4 transparent;
}

.menu::-webkit-scrollbar {
  width: 6px;
}

.menu::-webkit-scrollbar-thumb {
  background: #d9dcd4;
  border-radius: 3px;
}

.menu::-webkit-scrollbar-thumb:hover {
  background: #c4c8be;
}

.menu::-webkit-scrollbar-track {
  background: transparent;
}

/* 菜单项做成「药丸」：选中态只换底色和字重，不加左侧色条 ——
   色条会和表格第一列的层级竖线打架 */
.menu :deep(.el-menu-item) {
  height: 38px;
  line-height: 38px;
  margin: 1px 10px;
  padding: 0 10px !important;
  border-radius: 8px;
  font-size: 13px;
  color: var(--sub);
}

.menu :deep(.el-menu-item .el-icon) {
  font-size: 15px;
  margin-right: 8px;
  color: var(--mute);
}

.menu :deep(.el-menu-item:hover) {
  background: #f6f7f3;
  color: var(--ink);
}

.menu :deep(.el-menu-item.is-active) {
  background: var(--brand-soft);
  color: var(--brand-deep);
  font-weight: 600;
}

.menu :deep(.el-menu-item.is-active .el-icon) {
  color: var(--brand);
}

/* 账号区放最底下：它是「我是谁、我要走」，跟上面的业务菜单不是一类东西 */
.acct {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 8px 10px 12px;
  padding: 9px 10px;
  border-top: 1px solid var(--line);
  padding-top: 12px;
}

.acct-main {
  flex: 1;
  min-width: 0;
}

.acct-name {
  font-size: 12.5px;
  color: var(--ink);
  font-weight: 500;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.acct-role {
  margin-top: 2px;
  font-size: 11px;
  color: var(--mute);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.acct-out {
  flex: none;
  border: none;
  background: none;
  padding: 2px 2px;
  font-family: inherit;
  font-size: 11.5px;
  color: var(--mute);
  cursor: pointer;
}

.acct-out:hover {
  color: #b0675c;
}

.main {
  padding: 18px 20px;
  overflow: auto;
  background: var(--bg);
  /* 关键的 min-width:0：el-main 默认 min-width:auto，表格宽过容器时它自己会跟着变宽，
     于是整页横向滚动、侧栏被顶出屏幕。设成 0 后宽度锁在剩余空间内，由表格内部滚动 */
  min-width: 0;
  scrollbar-width: thin;
  scrollbar-color: #d9dcd4 transparent;
}

.main::-webkit-scrollbar {
  width: 8px;
  height: 8px;
}

.main::-webkit-scrollbar-thumb {
  background: #d9dcd4;
  border-radius: 4px;
}

.main::-webkit-scrollbar-thumb:hover {
  background: #c4c8be;
}

.main::-webkit-scrollbar-track {
  background: transparent;
}
</style>
