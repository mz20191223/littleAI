<template>
  <div class="page">
    <div class="page-head">
      <h2>意图管理</h2>
    </div>

    <!-- 工具栏 -->
    <div class="toolbar">
      <el-input
        v-model="keyword"
        placeholder="搜索意图名称"
        clearable
        style="width: 260px"
        :prefix-icon="Search"
        @keyup.enter="search"
        @clear="search"
      />
      <el-select v-model="statusFilter" placeholder="全部状态" clearable style="width: 130px" @change="search">
        <el-option label="启用" :value="1" />
        <el-option label="停用" :value="0" />
      </el-select>
      <el-button :icon="Refresh" @click="search">刷新</el-button>

      <div class="grow" />

      <el-button type="primary" :icon="Plus" @click="openCreate(null)">新增一级意图</el-button>
    </div>

    <el-table
      v-loading="loading"
      :data="rows"
      row-key="id"
      :tree-props="{ children: 'children' }"
      :default-expand-all="!isSearching"
      border
      empty-text="还没有意图，点右上角新增"
    >
      <el-table-column prop="id" label="ID" width="70" align="center" />

      <el-table-column prop="name" label="意图名称" min-width="200" />

      <el-table-column label="层级" width="90" align="center">
        <template #default="{ row }">
          <el-tag :type="row.level === 1 ? 'primary' : 'success'" size="small" effect="light">
            {{ row.level === 1 ? '一级' : '二级' }}
          </el-tag>
        </template>
      </el-table-column>

      <el-table-column v-if="isSearching" prop="parentName" label="上级" width="130">
        <template #default="{ row }">
          <span class="muted">{{ row.parentName || '—' }}</span>
        </template>
      </el-table-column>

      <el-table-column prop="code" label="业务编码" width="120">
        <template #default="{ row }">
          <span class="mono">{{ row.code || '—' }}</span>
        </template>
      </el-table-column>

      <el-table-column prop="sort" label="排序" width="80" align="center" />

      <el-table-column label="状态" width="90" align="center">
        <template #default="{ row }">
          <el-switch
            :model-value="row.status"
            :active-value="1"
            :inactive-value="0"
            :before-change="() => toggleStatus(row)"
          />
        </template>
      </el-table-column>

      <el-table-column label="操作" width="290" align="center" fixed="right">
        <template #default="{ row }">
          <el-button v-if="row.level === 1" link type="primary" :icon="Plus" @click="openCreate(row)">
            加二级
          </el-button>
          <el-button v-if="row.level === 2" link type="primary" :icon="Connection" @click="openAgent(row)">
            工作流
          </el-button>
          <el-button link type="primary" :icon="Edit" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" :icon="Delete" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="isSearching" class="pager">
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :total="total"
        :page-sizes="[20, 50, 100]"
        background
        layout="total, sizes, prev, pager, next, jumper"
        @current-change="load"
        @size-change="onSizeChange"
      />
    </div>


    <AgentDrawer v-model="agent.visible" :intent-id="agent.intentId" :intent-name="agent.intentName" />

    <!-- 新增 / 编辑 -->
    <el-dialog
      v-model="dialog.visible"
      :title="dialog.title"
      width="520px"
      :close-on-click-modal="false"
      @closed="resetForm"
    >
      <el-alert v-if="dialog.error" :title="dialog.error" type="error" show-icon :closable="false" class="dlg-err" />

      <el-form ref="formRef" :model="form" :rules="rules" label-width="88px" @submit.prevent>
        <el-form-item v-if="dialog.parentName" label="上级意图">
          <span class="parent-text">{{ dialog.parentName }}</span>
        </el-form-item>

        <el-form-item label="名称" prop="name">
          <el-input v-model="form.name" maxlength="50" show-word-limit placeholder="如：辨证问诊" />
        </el-form-item>

        <el-form-item label="业务编码" prop="code">
          <el-input v-model="form.code" maxlength="50" placeholder="可留空，如 INQ_DZ" />
        </el-form-item>

        <el-form-item label="备注" prop="remark">
          <el-input
            v-model="form.remark"
            type="textarea"
            :rows="3"
            maxlength="255"
            show-word-limit
            placeholder="这条意图是做什么的"
          />
        </el-form-item>

        <el-form-item label="排序">
          <el-input-number v-model="form.sort" :min="0" :max="9999" controls-position="right" />
          <span class="hint">数字越小越靠前</span>
        </el-form-item>

        <el-form-item label="状态">
          <el-switch v-model="form.status" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialog.visible = false">取消</el-button>
        <el-button type="primary" :loading="dialog.saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Connection, Delete, Edit, Plus, Refresh, Search } from '@element-plus/icons-vue'
import { intentApi } from '../api/request.js'
import AgentDrawer from '../components/AgentDrawer.vue'

const loading = ref(false)

const page = ref(1)
const size = ref(20)
const total = ref(0)

function onSizeChange() {
  page.value = 1
  load()
}

/** 搜索或筛选变了，回到第 1 页 */
function search() {
  page.value = 1
  load()
}

const keyword = ref('')
const statusFilter = ref(null)
const treeRows = ref([])
const flatRows = ref([])

const isSearching = computed(() => keyword.value.trim() !== '' || statusFilter.value !== null)

// 搜索时用扁平结果（后端已带 parentName），否则用树
const rows = computed(() => (isSearching.value ? flatRows.value : treeRows.value))

async function load() {
  loading.value = true
  try {
    if (isSearching.value) {
      const params = { page: page.value, size: size.value }
      if (keyword.value.trim()) params.keyword = keyword.value.trim()
      if (statusFilter.value !== null) params.status = statusFilter.value
      const res = await intentApi.list(params)
      flatRows.value = res.records
      total.value = res.total
      // 搜索结果里二级按上级排在一起，方便看
      flatRows.value.sort((a, b) => a.parentId - b.parentId || a.sort - b.sort || a.id - b.id)
    } else {
      treeRows.value = await intentApi.tree()
      total.value = 0
    }
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

// ------------------------------------------------------------------ 弹窗

const formRef = ref()
const form = reactive({ name: '', code: '', remark: '', sort: 0, status: 1 })
const dialog = reactive({
  visible: false,
  title: '',
  saving: false,
  error: '',
  editingId: null,
  parentId: 0,
  parentName: ''
})

const rules = {
  name: [
    { required: true, message: '名称不能为空', trigger: 'blur' },
    { max: 50, message: '最长 50 字', trigger: 'blur' }
  ],
  code: [{ max: 50, message: '最长 50 字', trigger: 'blur' }],
  remark: [{ max: 255, message: '最长 255 字', trigger: 'blur' }]
}

function resetForm() {
  formRef.value?.clearValidate()
  Object.assign(form, { name: '', code: '', remark: '', sort: 0, status: 1 })
  Object.assign(dialog, { error: '', editingId: null, parentId: 0, parentName: '' })
}

function openCreate(parent) {
  resetForm()
  dialog.title = parent ? `在「${parent.name}」下新增二级意图` : '新增一级意图'
  dialog.parentId = parent ? parent.id : 0
  dialog.parentName = parent ? parent.name : ''
  if (parent) form.sort = 10
  dialog.visible = true
}

function openEdit(row) {
  resetForm()
  dialog.title = `编辑「${row.name}」`
  dialog.editingId = row.id
  dialog.parentId = row.parentId
  dialog.parentName = row.parentName || ''
  Object.assign(form, {
    name: row.name,
    code: row.code || '',
    remark: row.remark || '',
    sort: row.sort ?? 0,
    status: row.status
  })
  dialog.visible = true
}

async function submit() {
  const ok = await formRef.value.validate().catch(() => false)
  if (!ok) return

  dialog.saving = true
  dialog.error = ''
  const payload = {
    name: form.name.trim(),
    code: form.code.trim(),
    remark: form.remark.trim(),
    sort: form.sort,
    status: form.status
  }
  try {
    if (dialog.editingId) {
      await intentApi.update(dialog.editingId, payload)
      ElMessage.success('已保存')
    } else {
      await intentApi.create({ ...payload, parentId: dialog.parentId })
      ElMessage.success('已新增')
    }
    dialog.visible = false
    await load()
  } catch (e) {
    // 同级重名这类冲突留在弹窗里显示，不关掉，用户改个字就能再存
    dialog.error = e.message
  } finally {
    dialog.saving = false
  }
}

// ------------------------------------------------------------------ 行操作

async function toggleStatus(row) {
  const next = row.status === 1 ? 0 : 1
  try {
    await intentApi.update(row.id, { name: row.name, status: next })
    row.status = next
    ElMessage.success(next === 1 ? `「${row.name}」已启用` : `「${row.name}」已停用`)
    return true
  } catch (e) {
    ElMessage.error(e.message)
    return false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      row.level === 1
        ? `确定删除一级意图「${row.name}」吗？它下面如果还有二级，会先被拦住。`
        : `确定删除二级意图「${row.name}」吗？`,
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await intentApi.remove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ------------------------------------------------------------------ 工作流

const agent = reactive({ visible: false, intentId: null, intentName: '' })

function openAgent(row) {
  agent.intentId = row.id
  agent.intentName = row.name
  agent.visible = true
}

onMounted(load)
</script>

<style scoped>
.mono {
  font-family: Consolas, Monaco, monospace;
  color: #606266;
}

.parent-text {
  font-weight: 500;
}

.hint {
  margin-left: 10px;
  font-size: 12px;
  color: #a8abb2;
}

.dlg-err {
  margin-bottom: 14px;
}
</style>
