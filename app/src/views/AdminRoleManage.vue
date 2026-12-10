<template>
  <div class="page">
    <header class="head">
      <div>
        <h2>角色与权限</h2>
        <p class="sub">
          角色决定「能看到哪几块、能不能改」。查看 = 能打开菜单，编辑 = 能保存与删除；两个都不勾，这块对他等于不存在。
        </p>
      </div>
      <div class="ops">
        <el-button :loading="loading" @click="load">刷新</el-button>
        <el-button v-if="canEdit" type="primary" @click="openCreate">新增角色</el-button>
      </div>
    </header>

    <div class="body">
      <aside class="list">
        <div
          v-for="r in roles"
          :key="r.id"
          class="item"
          :class="{ on: current && current.id === r.id }"
          @click="pick(r)"
        >
          <div class="nm">
            {{ r.name }}
            <span v-if="r.builtin === 1" class="badge">内置</span>
          </div>
          <div class="ky">{{ r.code }} · {{ r.userCount }} 人</div>
        </div>
        <div v-if="!roles.length && !loading" class="empty">还没有角色</div>
      </aside>

      <section v-if="current" class="edit">
        <div class="grid">
          <label class="field">
            <span>角色名称</span>
            <el-input v-model="form.name" maxlength="32" :disabled="locked" />
          </label>
          <label class="field">
            <span>角色码</span>
            <el-input v-model="form.code" maxlength="32" :disabled="locked || !!form.id" placeholder="大写字母，如 EDITOR" />
          </label>
          <label class="field">
            <span>状态</span>
            <el-radio-group v-model="form.status" :disabled="locked">
              <el-radio :value="1">启用</el-radio>
              <el-radio :value="0">停用</el-radio>
            </el-radio-group>
          </label>
          <label class="field wide">
            <span>备注</span>
            <el-input v-model="form.remark" maxlength="120" placeholder="这个角色给谁用、能做什么" />
          </label>
        </div>

        <div class="perm-head">
          <div>
            <div class="perm-title">权限</div>
            <div class="perm-sub">
              {{ locked ? '内置超管角色拥有全部权限，不能修改' : '勾「查看」才看得到这个菜单，勾「编辑」才能保存与删除' }}
            </div>
          </div>
          <div v-if="!locked" class="perm-ops">
            <el-button link @click="checkAll">全选</el-button>
            <el-button link @click="clearAll">清空</el-button>
          </div>
        </div>

        <div class="perms" :class="{ locked }">
          <div v-for="g in groups" :key="g.module" class="group">
            <div class="group-head">
              <span class="group-name">{{ g.moduleName }}</span>
              <el-checkbox
                :model-value="groupChecked(g)"
                :indeterminate="groupIndeterminate(g)"
                :disabled="locked"
                @change="(v) => toggleGroup(g, v)"
              >
                整块
              </el-checkbox>
            </div>
            <div class="group-items">
              <el-checkbox
                v-for="it in g.items"
                :key="it.id"
                :model-value="picked.includes(it.id)"
                :disabled="locked"
                @change="(v) => toggleOne(it, v)"
              >
                {{ it.action === 'view' ? '查看' : '编辑' }}
              </el-checkbox>
            </div>
          </div>
        </div>

        <div class="foot">
          <div class="meta">
            <template v-if="current.builtin === 1">内置角色不可删除</template>
            <template v-else>已有 {{ current.userCount }} 个管理员在用这个角色</template>
          </div>
          <div class="ops">
            <el-button
              v-if="canEdit && current.builtin !== 1"
              type="danger"
              plain
              @click="removeRole"
            >
              删除角色
            </el-button>
            <el-button v-if="canEdit && !locked" type="primary" :loading="saving" @click="save">
              保存
            </el-button>
          </div>
        </div>
      </section>

      <section v-else class="edit hint-empty">左边选一个角色开始配置</section>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi } from '../api/request'

const props = defineProps({
  canEdit: { type: Boolean, default: false }
})

const loading = ref(false)
const saving = ref(false)
const roles = ref([])
const groups = ref([])
const current = ref(null)
const picked = ref([])

const form = reactive({ id: null, code: '', name: '', remark: '', status: 1 })

/** 超管角色锁死：改名可以，权限只能由代码给 */
const locked = computed(() => !!(current.value && current.value.builtin === 1))

async function load() {
  loading.value = true
  try {
    const [rs, gs] = await Promise.all([adminApi.roles(), adminApi.permissions()])
    roles.value = rs
    groups.value = gs
    const keepId = current.value ? current.value.id : rs[0]?.id
    const again = rs.find((x) => x.id === keepId) || rs[0]
    if (again) pick(again)
    else current.value = null
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

function pick(r) {
  current.value = r
  form.id = r.id
  form.code = r.code
  form.name = r.name
  form.remark = r.remark || ''
  form.status = r.status
  // 超管不落关联表：打开时把全部权限显示成已勾，避免看着像「什么权限都没有」
  picked.value = r.builtin === 1 ? allIds() : [...(r.permIds || [])]
}

function allIds() {
  const out = []
  for (const g of groups.value) {
    for (const it of g.items) out.push(it.id)
  }
  return out
}

function groupChecked(g) {
  return g.items.every((it) => picked.value.includes(it.id))
}

function groupIndeterminate(g) {
  const n = g.items.filter((it) => picked.value.includes(it.id)).length
  return n > 0 && n < g.items.length
}

function toggleGroup(g, on) {
  const ids = g.items.map((it) => it.id)
  if (on) {
    picked.value = [...new Set([...picked.value, ...ids])]
  } else {
    picked.value = picked.value.filter((id) => !ids.includes(id))
  }
}

function toggleOne(it, on) {
  const mod = it.code.split(':')[0]
  const siblings = groups.value.flatMap((g) => g.items).filter((x) => x.code.split(':')[0] === mod)
  if (on) {
    if (!picked.value.includes(it.id)) picked.value = [...picked.value, it.id]
    // 勾了「编辑」却没勾「查看」，等于菜单打不开但接口能调 —— 自动补上查看
    if (it.action === 'edit') {
      const view = siblings.find((x) => x.action === 'view')
      if (view && !picked.value.includes(view.id)) picked.value = [...picked.value, view.id]
    }
    return
  }
  picked.value = picked.value.filter((id) => id !== it.id)
  // 取消「查看」时把「编辑」一起摘掉，不留一个只有写权限的怪状态
  if (it.action === 'view') {
    const edit = siblings.find((x) => x.action === 'edit')
    if (edit) picked.value = picked.value.filter((id) => id !== edit.id)
  }
}

function checkAll() {
  picked.value = allIds()
}

function clearAll() {
  picked.value = []
}

function openCreate() {
  current.value = {
    id: null,
    code: '',
    name: '',
    remark: '',
    status: 1,
    builtin: 0,
    userCount: 0
  }
  form.id = null
  form.code = ''
  form.name = ''
  form.remark = ''
  form.status = 1
  picked.value = []
}

async function save() {
  if (!form.name.trim()) {
    ElMessage.warning('请填角色名称')
    return
  }
  if (!form.code.trim()) {
    ElMessage.warning('请填角色码')
    return
  }
  saving.value = true
  try {
    const payload = {
      code: form.code.trim().toUpperCase(),
      name: form.name.trim(),
      remark: form.remark,
      status: form.status,
      // 超管不提交权限：它的权限来自代码，提交反而会让人以为改了有用
      permIds: locked.value ? undefined : picked.value
    }
    if (form.id) {
      await adminApi.updateRole(form.id, payload)
    } else {
      await adminApi.createRole(payload)
    }
    ElMessage.success('已保存，持有这个角色的人下次请求就按新权限判定')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function removeRole() {
  try {
    await ElMessageBox.confirm(
      `删除角色「${current.value.name}」？已经分配出去的权限记录会一起清掉。`,
      '删除角色',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    )
    await adminApi.removeRole(current.value.id)
    ElMessage.success('已删除')
    current.value = null
    await load()
  } catch (e) {
    if (e !== 'cancel' && e !== 'close') {
      ElMessage.error(e.message || '没删成')
    }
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
  max-width: 780px;
  font-size: 12.5px;
  line-height: 1.7;
  color: #8b9099;
}

.ops {
  display: flex;
  gap: 8px;
  flex: none;
}

.body {
  display: flex;
  gap: 20px;
  flex: 1;
  min-height: 0;
  padding-top: 16px;
}

.list {
  width: 208px;
  flex: none;
  overflow: auto;
}

.item {
  padding: 11px 12px;
  border-radius: 8px;
  cursor: pointer;
  margin-bottom: 4px;
}

.item:hover {
  background: #f6f8f7;
}

.item.on {
  background: #eef4ee;
}

.nm {
  font-size: 13px;
  color: #1f2329;
  font-weight: 500;
  display: flex;
  align-items: center;
  gap: 6px;
}

.badge {
  font-size: 10.5px;
  padding: 0 5px;
  line-height: 16px;
  border-radius: 3px;
  background: #e7ede8;
  color: #5b7a60;
  font-weight: 400;
}

.ky {
  margin-top: 3px;
  font-size: 11.5px;
  color: #9aa0a8;
  font-family: ui-monospace, Menlo, Consolas, monospace;
}

.empty {
  font-size: 12.5px;
  color: #9aa0a8;
  padding: 12px;
}

.edit {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 14px;
  overflow: auto;
}

.hint-empty {
  align-items: center;
  justify-content: center;
  color: #9aa0a8;
  font-size: 13px;
}

.grid {
  display: grid;
  grid-template-columns: 1fr 1fr 1fr;
  gap: 12px 16px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.field.wide {
  grid-column: span 3;
}

.field > span {
  font-size: 12.5px;
  color: #5f6672;
}

.perm-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  padding-top: 6px;
  border-top: 1px solid #f0f2f0;
}

.perm-title {
  font-size: 13px;
  font-weight: 600;
  color: #1f2329;
}

.perm-sub {
  margin-top: 4px;
  font-size: 12px;
  color: #9aa0a8;
}

.perm-ops {
  display: flex;
  gap: 4px;
  flex: none;
}

.perms {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  align-content: start;
}

.perms.locked {
  opacity: 0.72;
}

.group {
  border: 1px solid #eef0f2;
  border-radius: 8px;
  padding: 10px 12px;
}

.group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.group-name {
  font-size: 13px;
  color: #1f2329;
  font-weight: 500;
}

.group-items {
  margin-top: 6px;
  display: flex;
  gap: 16px;
  padding-left: 2px;
}

.foot {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-top: 4px;
}

.meta {
  font-size: 12px;
  color: #9aa0a8;
}
</style>
