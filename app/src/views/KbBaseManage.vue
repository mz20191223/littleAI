<template>
  <div class="page">
    <div class="page-head">
      <h2>知识库</h2>
    </div>

    <div class="toolbar">
      <el-input
        v-model="keyword"
        placeholder="搜索库名（病名）"
        clearable
        style="width: 240px"
        :prefix-icon="Search"
        @keyup.enter="load"
        @clear="load"
      />
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="grow" />
      <span class="muted">共 {{ rows.length }} 个库</span>
    </div>

    <el-table
      v-loading="loading"
      :data="rows"
      border
      highlight-current-row
      empty-text="还没有知识库，上传教材并切片后自动生成"
      @current-change="pick"
    >
      <el-table-column prop="id" label="ID" width="70" align="center" />

      <el-table-column prop="name" label="知识库（疾病）" width="170">
        <template #default="{ row }">
          <span class="kb-name">{{ row.name }}</span>
        </template>
      </el-table-column>

      <el-table-column label="章节" min-width="200">
        <template #default="{ row }">
          <span class="muted">{{ row.chapter || '—' }}</span>
        </template>
      </el-table-column>

      <el-table-column label="切片" width="90" align="center">
        <template #default="{ row }">
          <span :class="{ zero: !row.chunkCount }">{{ row.chunkCount || 0 }}</span>
        </template>
      </el-table-column>

      <el-table-column label="来源文档" width="100" align="center">
        <template #default="{ row }">{{ row.docCount || 0 }}</template>
      </el-table-column>

      <el-table-column label="状态" width="90" align="center">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small">
            {{ row.status === 1 ? '启用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="190" align="center">
        <template #default="{ row }">
          <el-button link type="primary" @click.stop="pick(row)">查看切片</el-button>
          <el-button link @click.stop="toggle(row)">
            {{ row.status === 1 ? '停用' : '启用' }}
          </el-button>
          <el-button link type="danger" @click.stop="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div v-if="current" class="detail">
      <div class="detail-head">
        <span class="detail-title">「{{ current.name }}」的切片 · {{ chunks.length }} 条</span>
        <el-select
          v-model="categoryId"
          placeholder="全部类型"
          clearable
          style="width: 180px"
          @change="loadChunks"
        >
          <el-option
            v-for="c in categories"
            :key="c.id"
            :label="c.name"
            :value="c.id"
          />
        </el-select>
      </div>

      <el-table
        v-loading="chunkLoading"
        :data="chunks"
        border
        size="small"
        empty-text="这个库下还没有切片"
      >
        <el-table-column prop="chunkNo" label="#" width="60" align="center" />

        <el-table-column label="章节路径" min-width="240">
          <template #default="{ row }">
            <span class="path">{{ row.sectionPath || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="知识类型" width="120">
          <template #default="{ row }">
            <el-tag v-if="row.categoryName" size="small" effect="plain">{{ row.categoryName }}</el-tag>
            <el-tag v-else size="small" type="warning" effect="plain">未分类</el-tag>
          </template>
        </el-table-column>

        <el-table-column label="内容" min-width="320" show-overflow-tooltip>
          <template #default="{ row }">{{ row.content }}</template>
        </el-table-column>

        <el-table-column prop="charCount" label="字数" width="80" align="center" />
      </el-table>
    </div>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import { kbApi } from '../api/request.js'

const loading = ref(false)
const rows = ref([])
const keyword = ref('')

const current = ref(null)
const chunks = ref([])
const chunkLoading = ref(false)
const categories = ref([])
const categoryId = ref(null)

async function load() {
  loading.value = true
  try {
    const res = await kbApi.bases({ keyword: keyword.value || undefined })
    rows.value = res || []
  } catch (e) {
    ElMessage.error(e?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

async function loadCategories() {
  try {
    categories.value = (await kbApi.categoryOptions()) || []
  } catch {
    categories.value = []
  }
}

function pick(row) {
  if (!row) return
  current.value = row
  categoryId.value = null
  loadChunks()
}

async function loadChunks() {
  if (!current.value) return
  chunkLoading.value = true
  try {
    const res = await kbApi.chunks({
      baseId: current.value.id,
      categoryId: categoryId.value || undefined,
      page: 1,
      size: 200
    })
    chunks.value = res?.records || []
  } catch (e) {
    ElMessage.error(e?.message || '加载切片失败')
  } finally {
    chunkLoading.value = false
  }
}

async function toggle(row) {
  const to = row.status === 1 ? 0 : 1
  try {
    await kbApi.setBaseStatus(row.id, to)
    ElMessage.success(to === 1 ? '已启用' : '已停用，该库检索不到了')
    await load()
    if (current.value?.id === row.id) {
      current.value = rows.value.find((r) => r.id === row.id) || current.value
    }
  } catch (e) {
    ElMessage.error(e?.message || '操作失败')
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `删除知识库「${row.name}」？库里有切片时会被拒绝，先清空切片再删。`,
      '确认删除',
      { type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await kbApi.removeBase(row.id)
    ElMessage.success('已删除')
    if (current.value?.id === row.id) {
      current.value = null
      chunks.value = []
    }
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '删除失败')
  }
}

onMounted(() => {
  load()
  loadCategories()
})
</script>

<style scoped>
.page { padding: 4px 2px 24px; }
.page-head h2 { margin: 0 0 6px; font-size: 18px; }
.page-head .sub { margin: 0 0 14px; color: #909399; font-size: 13px; line-height: 1.6; }
.toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; }
.grow { flex: 1; }
.muted { color: #909399; }
.zero { color: #c0c4cc; }
.kb-name { font-weight: 600; }
.detail { margin-top: 18px; }
.detail-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; }
.detail-title { font-size: 14px; font-weight: 600; }
.path { color: #606266; font-size: 12px; }
.hint { margin-top: 20px; font-size: 13px; text-align: center; }
</style>
