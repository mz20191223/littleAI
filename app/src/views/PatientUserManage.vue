<template>
  <div class="page">
    <div class="page-head">
      <h2>患者用户</h2>
    </div>

    <div class="toolbar">
      <el-input
        v-model="keyword"
        placeholder="搜账号、昵称或设备号"
        clearable
        style="width: 260px"
        :prefix-icon="Search"
        @keyup.enter="search"
        @clear="search"
      />
      <el-button :icon="Refresh" :loading="loading" @click="search">刷新</el-button>
      <span class="count">共 {{ total }} 人</span>
    </div>

    <el-table v-loading="loading" :data="rows" border height="100%">
      <el-table-column label="用户" min-width="180">
        <template #default="{ row }">
          <div class="cell-name">{{ displayName(row) }}</div>
          <div class="cell-sub">{{ row.username ? '账号 ' + row.username : '未注册（游客）' }}</div>
        </template>
      </el-table-column>

      <el-table-column label="来源" width="100">
        <template #default="{ row }">
          <el-tag size="small" :type="sourceType(row.source)" effect="plain">{{ row.source }}</el-tag>
        </template>
      </el-table-column>

      <el-table-column label="问诊次数" width="110" align="center">
        <template #default="{ row }">
          <b :class="{ zero: !row.recordCount }">{{ row.recordCount }}</b>
        </template>
      </el-table-column>

      <el-table-column label="就诊人数" width="110" align="center">
        <template #default="{ row }">
          <b :class="{ zero: !row.memberCount }">{{ row.memberCount }}</b>
        </template>
      </el-table-column>

      <el-table-column label="注册时间" width="160">
        <template #default="{ row }">
          <span class="time">{{ fmt(row.createdAt) }}</span>
        </template>
      </el-table-column>

      <el-table-column label="最近活跃" width="160">
        <template #default="{ row }">
          <span class="time">{{ fmt(row.lastActiveAt) }}</span>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="90" align="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row)">详情</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="total > 0" class="pager">
      <el-pagination
        v-model:current-page="page"
        :page-size="size"
        :total="total"
        layout="total, prev, pager, next"
        background
        @current-change="load"
      />
    </div>

    <el-drawer v-model="detailOpen" title="用户详情" size="min(560px, 92%)" destroy-on-close>
      <div v-if="detail" class="detail">
        <dl class="kv">
          <dt>身份</dt>
          <dd>{{ displayName(detail.user) }}</dd>
          <dt>账号</dt>
          <dd>{{ detail.user.username || '—' }}</dd>
          <dt>来源</dt>
          <dd>{{ detail.user.source }}</dd>
          <dt>设备号</dt>
          <dd class="mono">{{ detail.deviceId || '—' }}</dd>
          <dt>微信 openid</dt>
          <dd class="mono">{{ detail.openId || '—' }}</dd>
          <dt>问诊次数</dt>
          <dd>{{ detail.user.recordCount }} 次</dd>
          <dt>注册时间</dt>
          <dd>{{ fmt(detail.user.createdAt) }}</dd>
          <dt>最近活跃</dt>
          <dd>{{ fmt(detail.user.lastActiveAt) }}</dd>
        </dl>

        <h3 class="sec">就诊人档案（{{ detail.members.length }}）</h3>
        <div v-if="!detail.members.length" class="empty">还没建过档案</div>
        <el-table v-else :data="detail.members" size="small" border>
          <el-table-column label="姓名" min-width="90">
            <template #default="{ row }">{{ row.name || '未填' }}</template>
          </el-table-column>
          <el-table-column label="关系" width="80">
            <template #default="{ row }">{{ row.relation || '—' }}</template>
          </el-table-column>
          <el-table-column label="性别" width="70">
            <template #default="{ row }">{{ row.gender === 1 ? '男' : row.gender === 2 ? '女' : '—' }}</template>
          </el-table-column>
          <el-table-column label="出生日期" width="120">
            <template #default="{ row }">{{ row.birthday || '—' }}</template>
          </el-table-column>
          <el-table-column label="状态" width="80">
            <template #default="{ row }">
              <span :class="row.status === 1 ? 'on' : 'off'">{{ row.status === 1 ? '启用' : '停用' }}</span>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Search, Refresh } from '@element-plus/icons-vue'
import { patientUserApi } from '../api/request'

const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const keyword = ref('')

const detailOpen = ref(false)
const detail = ref(null)

function fmt(t) {
  if (!t) return '—'
  return String(t).replace('T', ' ').slice(0, 16)
}

function displayName(row) {
  return row.nickname || row.username || '游客'
}

function sourceType(s) {
  if (s === '注册') return 'success'
  if (s === '小程序') return 'warning'
  return 'info'
}

async function load() {
  loading.value = true
  try {
    const r = await patientUserApi.list({
      keyword: keyword.value || undefined,
      page: page.value,
      size: size.value
    })
    rows.value = r.records || []
    total.value = r.total || 0
  } catch (e) {
    ElMessage.error(e.message)
    rows.value = []
    total.value = 0
  } finally {
    loading.value = false
  }
}

function search() {
  page.value = 1
  load()
}

async function openDetail(row) {
  detail.value = null
  detailOpen.value = true
  try {
    detail.value = await patientUserApi.detail(row.id)
  } catch (e) {
    ElMessage.error(e.message)
    detailOpen.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 20px 24px;
  box-sizing: border-box;
  background: var(--card, #fff);
  border: 1px solid var(--line, #eef0f2);
  border-radius: var(--r-md, 8px);
}

.page-head {
  flex: none;
  padding-bottom: 16px;
  border-bottom: 1px solid #eef0f2;
}

h2 {
  margin: 0;
  font-size: 17px;
  font-weight: 600;
  color: #1f2329;
}

.sub {
  margin-top: 6px;
  font-size: 12.5px;
  line-height: 1.7;
  color: #8b9099;
}

.toolbar {
  flex: none;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 14px 0;
}

.count {
  margin-left: auto;
  font-size: 12.5px;
  color: #8b9099;
}

.cell-name {
  font-size: 13.5px;
  font-weight: 500;
  color: #1f2329;
  line-height: 1.5;
}

.cell-sub {
  font-size: 12px;
  color: #9aa0a8;
  line-height: 1.5;
}

.time {
  font-size: 12.5px;
  color: #5c636b;
}

b.zero {
  color: #c0c4c9;
  font-weight: 400;
}

.pager {
  flex: none;
  display: flex;
  justify-content: flex-end;
  margin-top: 14px;
}

.detail {
  padding: 0 4px 20px;
}

.kv {
  display: grid;
  grid-template-columns: 90px 1fr;
  gap: 10px 12px;
  margin: 0 0 8px;
  font-size: 13px;
}

.kv dt {
  color: #8b9099;
}

.kv dd {
  margin: 0;
  color: #1f2329;
  word-break: break-all;
}

.mono {
  font-family: var(--mono, ui-monospace, Menlo, Consolas, monospace);
  font-size: 12px;
  color: #5c636b;
}

.sec {
  margin: 20px 0 10px;
  font-size: 14px;
  font-weight: 600;
  color: #1f2329;
}

.empty {
  padding: 16px 0;
  font-size: 13px;
  color: #b0b5bb;
}

.on {
  color: #4f7155;
}

.off {
  color: #b0b5bb;
}
</style>
