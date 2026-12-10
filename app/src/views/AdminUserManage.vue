<template>
  <div class="page">
    <header class="head">
      <div>
        <h2>管理员账号</h2>
        <p class="sub">这里的人能进配置台。角色决定他能看到哪几块、能不能改。</p>
      </div>
      <div class="ops">
        <el-input
          v-model="keyword"
          placeholder="搜账号或姓名"
          clearable
          class="search"
          @keyup.enter="load"
          @clear="load"
        />
        <el-button :loading="loading" @click="load">刷新</el-button>
        <el-button v-if="canEdit" type="primary" @click="openCreate">新增账号</el-button>
      </div>
    </header>

    <el-table v-loading="loading" :data="rows" class="tbl" height="100%">
      <el-table-column label="账号" min-width="150">
        <template #default="{ row }">
          <div class="cell-name">{{ row.username }}</div>
          <div class="cell-sub">{{ row.displayName }}</div>
        </template>
      </el-table-column>

      <el-table-column label="角色" min-width="180">
        <template #default="{ row }">
          <span v-if="!row.roleNames?.length" class="muted">未分配</span>
          <el-tag v-for="n in row.roleNames" :key="n" size="small" class="tag">{{ n }}</el-tag>
        </template>
      </el-table-column>

      <el-table-column label="状态" width="120">
        <template #default="{ row }">
          <span class="dot" :class="row.status === 1 ? 'on' : 'off'"></span>
          {{ row.status === 1 ? '启用' : '已停用' }}
        </template>
      </el-table-column>

      <el-table-column label="最近登录" width="170">
        <template #default="{ row }">{{ fmt(row.lastLoginAt) }}</template>
      </el-table-column>

      <el-table-column label="操作" width="190" align="right">
        <template #default="{ row }">
          <template v-if="canEdit">
            <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button link @click="askReset(row)">改密码</el-button>
            <el-button link :type="row.status === 1 ? 'danger' : 'success'" @click="toggle(row)">
              {{ row.status === 1 ? '停用' : '启用' }}
            </el-button>
          </template>
          <span v-else class="muted">只读</span>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dlg" :title="form.id ? '编辑账号' : '新增账号'" width="520px" :close-on-click-modal="false">
      <el-form label-width="86px" label-position="left">
        <el-form-item label="登录名" required>
          <el-input v-model="form.username" placeholder="字母、数字、下划线，3-32 位" />
        </el-form-item>
        <el-form-item label="显示名">
          <el-input v-model="form.displayName" placeholder="不填就用登录名" />
        </el-form-item>
        <el-form-item :label="form.id ? '新密码' : '初始密码'" :required="!form.id">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            :placeholder="form.id ? '留空表示不改密码' : '至少 8 位'"
          />
          <div v-if="form.id" class="tip">改密码会让这个账号立刻掉线，需要重新登录。</div>
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="form.roleIds" multiple class="w-full" placeholder="不选就等于什么都看不到">
            <el-option v-for="r in roles" :key="r.id" :label="r.name" :value="r.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-radio-group v-model="form.status">
            <el-radio :value="1">启用</el-radio>
            <el-radio :value="0">停用</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="120" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api/request'

defineProps({
  canEdit: { type: Boolean, default: false }
})

const loading = ref(false)
const saving = ref(false)
const dlg = ref(false)
const keyword = ref('')
const rows = ref([])
const roles = ref([])

const form = reactive({
  id: null,
  username: '',
  displayName: '',
  password: '',
  status: 1,
  remark: '',
  roleIds: []
})

function fmt(t) {
  if (!t) return '—'
  return String(t).replace('T', ' ').slice(0, 16)
}

async function load() {
  loading.value = true
  try {
    rows.value = await adminApi.users(keyword.value || undefined)
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

async function loadRoles() {
  try {
    roles.value = await adminApi.roles()
  } catch (e) {
    // 角色拉不到不影响看列表，保存时会再报一次
  }
}

function reset(row) {
  form.id = row ? row.id : null
  form.username = row ? row.username : ''
  form.displayName = row ? row.displayName : ''
  form.password = ''
  form.status = row ? row.status : 1
  form.remark = row ? row.remark || '' : ''
  form.roleIds = row && row.roleIds ? [...row.roleIds] : []
}

function openCreate() {
  reset(null)
  dlg.value = true
}

function openEdit(row) {
  reset(row)
  dlg.value = true
}

async function save() {
  if (!form.username.trim()) {
    ElMessage.warning('请填登录名')
    return
  }
  if (!form.id && !form.password) {
    ElMessage.warning('新账号要设一个初始密码')
    return
  }
  saving.value = true
  try {
    const payload = {
      username: form.username.trim(),
      displayName: form.displayName.trim(),
      password: form.password || undefined,
      status: form.status,
      remark: form.remark,
      roleIds: form.roleIds
    }
    if (form.id) {
      await adminApi.updateUser(form.id, payload)
    } else {
      await adminApi.createUser(payload)
    }
    ElMessage.success('已保存')
    dlg.value = false
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function askReset(row) {
  try {
    const { value } = await ElMessageBox.prompt(
      `给「${row.displayName || row.username}」设一个新密码，至少 8 位。改完这个账号会立刻掉线。`,
      '重置密码',
      {
        confirmButtonText: '确定重置',
        cancelButtonText: '取消',
        inputType: 'password',
        inputPlaceholder: '至少 8 位',
        inputValidator: (v) => (v && v.length >= 8 ? true : '至少 8 位')
      }
    )
    await adminApi.resetPassword(row.id, value)
    ElMessage.success('密码已重置')
    await load()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(e.message || '没改成')
    }
  }
}

async function toggle(row) {
  const next = row.status === 1 ? 0 : 1
  try {
    if (next === 0) {
      await ElMessageBox.confirm(
        `停用后「${row.displayName || row.username}」立刻掉线，之后也登不进来。确认停用？`,
        '停用账号',
        { confirmButtonText: '停用', cancelButtonText: '取消', type: 'warning' }
      )
    }
    await adminApi.toggleUser(row.id, next)
    ElMessage.success(next === 1 ? '已启用' : '已停用')
    await load()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(e.message || '没改成')
    }
  }
}

onMounted(async () => {
  await loadRoles()
  await load()
})
</script>

<style scoped>
.page {
  display: flex;
  flex-direction: column;
  height: 100%;
  padding: 20px 24px;
  box-sizing: border-box;
  background: var(--card);
  border: 1px solid var(--line);
  border-radius: var(--r-md);
}

.head {
  flex: none;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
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
  margin: 6px 0 0;
  font-size: 12.5px;
  color: #8b9099;
}

.ops {
  display: flex;
  align-items: center;
  gap: 8px;
}

.search {
  width: 190px;
}

.tbl {
  flex: 1;
  min-height: 0;
  margin-top: 4px;
}

.cell-name {
  font-size: 13.5px;
  color: #1f2329;
  font-weight: 500;
  line-height: 1.5;
}

.cell-sub {
  font-size: 12px;
  color: #9aa0a8;
  line-height: 1.5;
}

.tag {
  margin-right: 6px;
}

.muted {
  color: #b0b5bb;
  font-size: 12.5px;
}

.dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  margin-right: 6px;
  vertical-align: 1px;
}

.dot.on {
  background: #4f7155;
}

.dot.off {
  background: #c9cdd2;
}

.w-full {
  width: 100%;
}

.tip {
  margin-top: 4px;
  font-size: 11.5px;
  line-height: 1.6;
  color: #a8adb5;
}
</style>
