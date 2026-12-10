<template>
  <div class="page">
    <div class="page-head">
      <h2>知识分类</h2>
    </div>

    <div class="toolbar">
      <el-input
        v-model="keyword"
        placeholder="搜索分类名 / 编码"
        clearable
        style="width: 240px"
        :prefix-icon="Search"
        @keyup.enter="load"
        @clear="load"
      />
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="grow" />
      <el-button type="primary" :icon="Plus" @click="openCreate">新增分类</el-button>
    </div>

    <el-table v-loading="loading" :data="rows" border empty-text="还没有分类，点右上角新增">
      <el-table-column prop="id" label="ID" width="70" align="center" />

      <el-table-column prop="name" label="分类名" width="130" />

      <el-table-column prop="code" label="编码" width="190">
        <template #default="{ row }">
          <span class="mono">{{ row.code }}</span>
        </template>
      </el-table-column>

      <el-table-column prop="remark" label="说明" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="muted">{{ row.remark || '—' }}</span>
        </template>
      </el-table-column>

      <el-table-column label="切片数" width="90" align="center">
        <template #default="{ row }">
          <span :class="{ zero: !row.chunkCount }">{{ row.chunkCount || 0 }}</span>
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

      <el-table-column label="操作" width="160" align="center" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" :icon="Edit" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" :icon="Delete" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <!-- 新增 / 编辑 -->
    <el-dialog
      v-model="dialog.visible"
      :title="dialog.title"
      width="640px"
      :close-on-click-modal="false"
      @closed="resetForm"
    >
      <el-alert v-if="dialog.error" :title="dialog.error" type="error" show-icon :closable="false" class="dlg-err" />

      <el-form ref="formRef" :model="form" :rules="rules" label-width="96px" @submit.prevent>
        <el-form-item label="分类名" prop="name">
          <el-input v-model="form.name" maxlength="64" show-word-limit placeholder="如：证型表现" />
        </el-form-item>

        <el-form-item label="编码" prop="code">
          <el-input v-model="form.code" maxlength="32" placeholder="留空自动生成；建议英文，如 syndrome_manifestation" />
        </el-form-item>

        <el-form-item label="说明">
          <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="255" show-word-limit
                    placeholder="这个分类装什么、给谁用" />
        </el-form-item>

        <el-form-item label="排序">
          <el-input-number v-model="form.sort" :min="0" :max="9999" controls-position="right" />
        </el-form-item>

        <el-form-item label="状态">
          <el-switch v-model="form.status" :active-value="1" :inactive-value="0"
                     active-text="启用" inactive-text="停用" />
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
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete, Edit, Plus, Refresh, Search } from '@element-plus/icons-vue'
import { kbApi } from '../api/request.js'

const loading = ref(false)
const keyword = ref('')
const rows = ref([])

async function load() {
  loading.value = true
  try {
    const res = await kbApi.categories({ keyword: keyword.value.trim() || undefined })
    rows.value = res.records || []
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

// ------------------------------------------------------------------ 弹窗

const formRef = ref()
const form = reactive({ name: '', code: '', regex: '', remark: '', sort: 100, status: 1 })
const dialog = reactive({ visible: false, title: '', saving: false, error: '', editingId: null })

const rules = {
  name: [
    { required: true, message: '分类名不能为空', trigger: 'blur' },
    { max: 64, message: '最长 64 字', trigger: 'blur' }
  ]
}

function resetForm() {
  formRef.value?.clearValidate()
  Object.assign(form, { name: '', code: '', regex: '', remark: '', sort: 100, status: 1 })
  Object.assign(dialog, { error: '', editingId: null })
}

function openCreate() {
  resetForm()
  dialog.title = '新增知识分类'
  // 新增的排到最后，避免一加就插到「疾病概述」前面把顺序打乱
  form.sort = rows.value.length ? Math.max(...rows.value.map((r) => r.sort || 0)) + 10 : 10
  dialog.visible = true
}

function openEdit(row) {
  resetForm()
  dialog.title = `编辑「${row.name}」`
  dialog.editingId = row.id
  Object.assign(form, {
    name: row.name,
    code: row.code || '',
    regex: row.regex || '',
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
    regex: form.regex.trim(),
    remark: form.remark.trim(),
    sort: form.sort,
    status: form.status
  }
  try {
    if (dialog.editingId) {
      await kbApi.updateCategory(dialog.editingId, payload)
      ElMessage.success('已保存')
    } else {
      await kbApi.createCategory(payload)
      ElMessage.success('已新增')
    }
    dialog.visible = false
    await load()
  } catch (e) {
    // 正则写错这类问题留在弹窗里显示，不关窗，改一个字就能再存
    dialog.error = e.message
  } finally {
    dialog.saving = false
  }
}

// ------------------------------------------------------------------ 行操作

async function toggleStatus(row) {
  const next = row.status === 1 ? 0 : 1
  try {
    await kbApi.updateCategory(row.id, {
      name: row.name,
      code: row.code,
      regex: row.regex,
      remark: row.remark,
      sort: row.sort,
      status: next
    })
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
      row.chunkCount
        ? `「${row.name}」下还有 ${row.chunkCount} 条切片，删分类前要先把它们删掉或改归别处。`
        : `确定删除分类「${row.name}」吗？`,
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await kbApi.removeCategory(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

onMounted(load)
</script>

<style scoped>
.sub {
  margin: 6px 0 0;
  font-size: 13px;
  color: #909399;
  line-height: 1.7;
  max-width: 820px;
}

.mono {
  font-family: Consolas, Monaco, monospace;
  color: #606266;
}

.muted {
  color: #a8abb2;
}

.zero {
  color: #c0c4cc;
}

.rx {
  font-family: Consolas, Monaco, monospace;
  font-size: 12px;
  color: #475569;
  word-break: break-all;
  line-height: 1.5;
}

.rx.bad {
  color: #c45656;
}

.rx-err {
  margin-top: 2px;
  font-size: 12px;
  color: #c45656;
}

.tip {
  margin-top: 6px;
  font-size: 12px;
  color: #909399;
  line-height: 1.7;
}

.tip code {
  padding: 1px 5px;
  border-radius: 3px;
  background: #f4f4f5;
  font-family: Consolas, Monaco, monospace;
  color: #606266;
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
