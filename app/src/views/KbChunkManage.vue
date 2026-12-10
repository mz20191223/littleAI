<template>
  <div class="page">
    <div class="page-head">
      <h2>知识切片</h2>
    </div>

    <!-- 筛选：一行放不下会自动折行。审核状态是个下拉，不再单独占一行 tab -->
    <div class="toolbar">
      <el-input
        v-model="filter.keyword"
        placeholder="搜索切片内容 / 标题"
        clearable
        style="width: 200px"
        :prefix-icon="Search"
        @keyup.enter="search"
        @clear="search"
      />
      <el-select v-model="auditTab" style="width: 132px" @change="search">
        <el-option label="全部审核状态" :value="-1" />
        <el-option :label="`待审核（${summary.pending}）`" :value="0" />
        <el-option :label="`已通过（${summary.passed}）`" :value="1" />
        <el-option :label="`已驳回（${summary.rejected}）`" :value="2" />
      </el-select>
      <el-select v-model="filter.baseId" placeholder="全部知识库" clearable style="width: 150px" @change="search">
        <el-option v-for="b in bases" :key="b.id" :label="b.name" :value="b.id" />
      </el-select>
      <el-select v-model="filter.categoryId" placeholder="全部分类" clearable style="width: 140px" @change="search">
        <el-option label="未分类" :value="0" />
        <el-option v-for="c in categories" :key="c.id" :label="c.name" :value="c.id" />
      </el-select>
      <el-select v-model="filter.embedStatus" placeholder="入库不限" clearable style="width: 118px" @change="search">
        <el-option label="已入库" :value="1" />
        <el-option label="未入库" :value="0" />
        <el-option label="入库失败" :value="2" />
      </el-select>
      <el-select v-model="filter.status" placeholder="启用不限" clearable style="width: 112px" @change="search">
        <el-option label="启用" :value="1" />
        <el-option label="停用" :value="0" />
      </el-select>

      <!-- 人员：先选按谁筛，再选人。维度留空 = 上传/审核/入库/更新 四个人都匹配 -->
      <el-select v-model="filter.personField" style="width: 120px" @change="onPersonFieldChange">
        <el-option label="人员不限" value="" />
        <el-option label="按上传人" value="uploader" />
        <el-option label="按审核人" value="audit" />
        <el-option label="按入库人" value="embed" />
        <el-option label="按更新人" value="update" />
      </el-select>
      <el-select
        v-model="filter.person"
        clearable
        filterable
        :placeholder="filter.personField ? '选择人员' : '全部人员'"
        style="width: 132px"
        @change="search"
      >
        <el-option v-for="p in people" :key="p.id" :label="p.name" :value="p.name" />
      </el-select>

      <!-- 时间：先选按哪个时间，再给范围。换维度时日期保留，方便「同一段时间换个角度看」 -->
      <el-select v-model="filter.timeField" style="width: 124px" @change="search">
        <el-option label="按上传时间" value="created" />
        <el-option label="按审核时间" value="audit" />
        <el-option label="按入库时间" value="embed" />
        <el-option label="按更新时间" value="update" />
      </el-select>
      <el-date-picker
        v-model="filter.range"
        type="daterange"
        range-separator="至"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        value-format="YYYY-MM-DD"
        style="width: 236px"
        @change="search"
      />
      <el-button :icon="Refresh" @click="load">刷新</el-button>

      <div class="grow" />

      <el-tooltip content="只通过「待审核」的；已驳回的不碰，与当前筛选无关">
        <el-button
          type="success"
          plain
          :icon="Select"
          :loading="auditing"
          :disabled="!summary.pending"
          @click="passAllPending"
        >
          一键通过{{ summary.pending ? `（${summary.pending}）` : '' }}
        </el-button>
      </el-tooltip>
      <el-tooltip :content="ragTip">
        <el-button
          type="success"
          plain
          :icon="UploadFilled"
          :loading="ragIndexing"
          :disabled="!summary.unembedded"
          @click="indexPending"
        >
          一键入库{{ summary.unembedded ? `（${summary.unembedded}）` : '' }}
        </el-button>
      </el-tooltip>
      <el-button :icon="Setting" @click="openSetting">切片设置</el-button>
      <el-button type="primary" :icon="Plus" @click="openUpload">新增</el-button>
    </div>

    <div v-if="picked.length" class="batch-bar">
      <span>已选 <b>{{ picked.length }}</b> 条</span>
      <el-button size="small" type="success" :loading="auditing" @click="batchAudit(1)">批量通过</el-button>
      <el-button size="small" type="danger" plain :loading="auditing" @click="batchAudit(2)">批量驳回</el-button>
      <el-button size="small" link @click="clearPick">取消选择</el-button>
    </div>

    <el-table
      ref="tableRef"
      v-loading="loading"
      :data="rows"
      border
      :empty-text="emptyText"
      @selection-change="onPickChange"
    >
      <el-table-column type="selection" width="42" />

      <el-table-column prop="id" label="ID" width="70" align="center" />

      <el-table-column label="知识库" width="120">
        <template #default="{ row }">
          <el-tag v-if="baseNameOf(row.baseId)" size="small" effect="dark" type="info">
            {{ baseNameOf(row.baseId) }}
          </el-tag>
          <span v-else class="muted">未分库</span>
        </template>
      </el-table-column>

      <el-table-column label="分类" width="120">
        <template #default="{ row }">
          <el-tag v-if="row.categoryName" size="small" effect="light">{{ row.categoryName }}</el-tag>
          <span v-else class="muted">未分类</span>
        </template>
      </el-table-column>

      <el-table-column prop="title" label="文档" width="150" show-overflow-tooltip />

      <el-table-column label="切片内容" min-width="360">
        <template #default="{ row }">
          <div class="content-cell" @click="openView(row)">{{ row.content }}</div>
        </template>
      </el-table-column>

      <el-table-column label="长度" width="106" align="center">
        <template #default="{ row }">
          <div class="mono">{{ row.charCount }} 字</div>
          <div class="mono tk" :class="{ over: overTokens(row) }" :title="tokenTip(row)">
            {{ row.tokenEstimated ? '≈' : '' }}{{ row.tokenCount }} token
          </div>
        </template>
      </el-table-column>

      <el-table-column prop="uploader" label="上传人" width="100">
        <template #default="{ row }">
          <span class="muted">{{ row.uploader || '—' }}</span>
        </template>
      </el-table-column>

      <el-table-column label="上传时间" width="160">
        <template #default="{ row }">
          <span class="muted">{{ fmtTime(row.createdAt) }}</span>
        </template>
      </el-table-column>

      <!-- 拆成三列：结果 / 审核人 / 审核时间。
           合成一行时列宽只有 132，中文名 + 时间一定被截成「超级管理员 · 11-23 …」，
           等于两个字段都没看清。 -->
      <el-table-column label="审核" align="center">
        <el-table-column label="结果" width="90" align="center">
          <template #default="{ row }">
            <el-tag v-if="row.auditStatus === 1" size="small" type="success" effect="light">已通过</el-tag>
            <el-tag v-else-if="row.auditStatus === 2" size="small" type="danger" effect="light">已驳回</el-tag>
            <el-tag v-else size="small" type="warning" effect="light">待审核</el-tag>
          </template>
        </el-table-column>

        <el-table-column label="审核人" width="110" align="center">
          <template #default="{ row }">
            <span class="muted">{{ row.auditBy || '—' }}</span>
          </template>
        </el-table-column>

        <el-table-column label="审核时间" width="150" align="center">
          <template #default="{ row }">
            <span class="muted" :title="row.auditRemark || ''">
              {{ row.auditAt ? fmtTime(row.auditAt) : '—' }}
            </span>
          </template>
        </el-table-column>
      </el-table-column>

      <!-- 是否入库：和「审核」是两个概念 —— 审核是「内容能不能用」，
           入库是「有没有写进向量库」。已入库的不再给按钮，避免重复算一遍向量 -->
      <el-table-column label="是否入库" width="106" align="center">
        <template #default="{ row }">
          <el-tooltip
            v-if="row.embedStatus === 1"
            :content="`${row.embedParts || 1} 段向量 · ${row.embedModel || ''}`"
          >
            <el-tag size="small" type="success" effect="plain">已入库</el-tag>
          </el-tooltip>
          <el-tooltip v-else-if="row.embedStatus === 2" :content="row.embedError || '入库失败，点右侧「入库」重试'">
            <el-tag size="small" type="danger" effect="plain">失败</el-tag>
          </el-tooltip>
          <el-tag v-else size="small" type="info" effect="plain">未入库</el-tag>
        </template>
      </el-table-column>

      <el-table-column label="是否启用" width="100" align="center">
        <template #default="{ row }">
          <el-switch
            :model-value="row.status"
            :active-value="1"
            :inactive-value="0"
            :before-change="() => toggleStatus(row)"
          />
        </template>
      </el-table-column>

      <el-table-column label="操作" width="360" align="center" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" :icon="View" @click="openView(row)">查看</el-button>
          <el-button link type="primary" :icon="Edit" @click="openEdit(row)">编辑</el-button>
          <el-button
            v-if="row.auditStatus !== 1"
            link
            type="success"
            :icon="Select"
            @click="passOne(row)"
          >通过</el-button>
          <!-- 已入库的没有这个按钮；一键入库也不作用于它 -->
          <el-button
            v-if="row.embedStatus !== 1"
            link
            type="primary"
            :icon="UploadFilled"
            @click="indexOne(row)"
          >入库</el-button>
          <el-button
            v-if="row.auditStatus !== 2"
            link
            type="warning"
            :icon="Close"
            @click="rejectOne(row)"
          >驳回</el-button>
          <el-button link type="danger" :icon="Delete" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pager">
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

    <!-- ============================================================ 新增：上传 → 预览 → 切片 -->
    <el-dialog
      v-model="up.visible"
      title="新增知识文档"
      width="760px"
      :close-on-click-modal="false"
      @closed="resetUpload"
    >
      <el-steps :active="up.step" align-center finish-status="success" class="steps">
        <el-step title="选择文件" />
        <el-step title="确认切分" />
        <el-step title="完成" />
      </el-steps>

      <el-alert v-if="up.error" :title="up.error" type="error" show-icon :closable="false" class="dlg-err" />

      <!-- 第一步 -->
      <div v-if="up.step === 0" class="step-body">
        <el-form label-width="92px">
          <el-form-item label="文档标题">
            <el-input v-model="up.title" maxlength="200" placeholder="留空用文件名，如：中医内科学·头痛" />
          </el-form-item>

          <el-form-item label="知识类型">
            <el-select
              v-model="up.picked"
              multiple
              collapse-tags
              collapse-tags-tooltip
              clearable
              placeholder="可不选，默认全部启用"
              style="width: 100%"
            >
              <el-option v-for="c in categories" :key="c.id" :label="c.name" :value="c.id" />
            </el-select>
          </el-form-item>

          <el-form-item label="选择文件">
            <el-upload
              class="uploader"
              drag
              :auto-upload="false"
              :limit="1"
              :on-change="onFileChange"
              :on-remove="onFileRemove"
              :on-exceed="onExceed"
              accept=".pdf,.doc,.docx,.xls,.xlsx,.txt,.md,.csv"
            >
              <el-icon class="up-icon"><UploadFilled /></el-icon>
              <div class="up-text">把文件拖到这里，或<em>点击选择</em></div>
              <div class="up-hint">
                支持 pdf / doc / docx / xls / xlsx / txt / md / csv，单个不超过 120MB<br />
                表格会自动还原成行列；整本书建议先走「拆分管理」再逐份切
              </div>
            </el-upload>
            <div v-if="up.file" class="picked-file">
              已选：{{ up.file.name }}（{{ fileSize(up.file.size) }}）
            </div>
          </el-form-item>
        </el-form>
      </div>

      <!-- 第二步 -->
      <div v-else-if="up.step === 1" class="step-body">
        <div class="preview-head">
          <div>
            <b>{{ up.preview.title }}</b>
            <span class="muted"> · {{ up.preview.fileName }} · 正文 {{ up.preview.charCount }} 字</span>
          </div>
          <div class="muted">共 {{ pieceTotal }} 片</div>
        </div>

        <div class="preview-text">{{ up.preview.previewText }}</div>

        <el-alert
          v-for="(w, i) in up.preview.warnings"
          :key="i"
          :title="w"
          type="warning"
          :closable="false"
          show-icon
          class="warn"
        />

        <div v-if="(up.preview.diseases || []).length" class="diseases">
          <div class="diseases-head">
            识别出 <b>{{ up.preview.diseaseCount }}</b> 个疾病
          </div>
          <div class="disease-list">
            <div v-for="(d, i) in up.preview.diseases" :key="i" class="disease">
              <div class="disease-name">{{ d.disease || '（未识别出疾病，整篇归到一个库）' }}</div>
              <div class="disease-meta">
                {{ d.count }} 片 · {{ d.chars }} 字
                <span v-if="d.chapter" class="muted"> · {{ d.chapter }}</span>
              </div>
              <div class="disease-types">
                <el-tag v-for="(g, j) in d.groups" :key="j" size="small" effect="plain">
                  {{ g.categoryName }} {{ g.count }}
                </el-tag>
              </div>
            </div>
          </div>
        </div>

        <div class="pick-head">
          <span>预览</span>
          <div>
            <el-button link type="primary" @click="pickAll">全选</el-button>
            <el-button link @click="up.picked = []">清空</el-button>
          </div>
        </div>

        <div class="groups">
          <div
            v-for="(g, i) in visibleGroups"
            :key="i"
            class="group"
            :class="{ active: g.categoryId && up.picked.includes(g.categoryId) }"
          >
            <div class="group-head">
              <el-checkbox
                v-if="g.categoryId"
                :model-value="up.picked.includes(g.categoryId)"
                @change="(v) => togglePick(g.categoryId, v)"
              >
                {{ g.categoryName }}
              </el-checkbox>
              <span v-else class="unclassified">未分类</span>
              <span class="group-stat">{{ g.count }} 片 · {{ g.chars }} 字</span>
            </div>
            <div v-for="(s, j) in g.samples" :key="j" class="sample">{{ s }}</div>
          </div>
        </div>
      </div>

      <!-- 第三步 -->
      <div v-else class="step-body done">
        <el-result icon="success" :title="`已切成 ${up.doneCount} 片`" :sub-title="up.doneTitle" />
      </div>

      <template #footer>
        <el-button v-if="up.step !== 2" @click="up.visible = false">取消</el-button>
        <el-button v-if="up.step === 0" type="primary" :loading="up.parsing" @click="doParse">
          解析文档
        </el-button>
        <el-button v-if="up.step === 1" @click="up.step = 0">上一步</el-button>
        <el-button v-if="up.step === 1" type="primary" :loading="up.committing" @click="doCommit">
          开始切片
        </el-button>
        <el-button v-if="up.step === 2" type="primary" @click="up.visible = false">知道了</el-button>
      </template>
    </el-dialog>

    <!-- ============================================================ 查看 -->
    <el-dialog v-model="view.visible" title="切片详情" width="720px">
      <div v-if="view.row" class="view">
        <div class="view-meta">
          <span><label>分类</label>{{ view.row.categoryName || '未分类' }}</span>
          <span><label>文档</label>{{ view.row.title }}</span>
          <span><label>第</label>{{ view.row.chunkNo }} 片</span>
          <span><label>长度</label>{{ view.row.charCount }} 字 · {{ view.row.tokenEstimated ? '≈' : '' }}{{ view.row.tokenCount }} token</span>
          <span><label>上传人</label>{{ view.row.uploader || '—' }}</span>
          <span><label>上传时间</label>{{ fmtTime(view.row.createdAt) }}</span>
          <span><label>审核结果</label>{{ auditText(view.row) }}</span>
          <span><label>审核人</label>{{ view.row.auditBy || '—' }}</span>
          <span><label>审核时间</label>{{ view.row.auditAt ? fmtTime(view.row.auditAt) : '—' }}</span>
          <span><label>入库状态</label>{{ embedText(view.row) }}</span>
          <span><label>入库人</label>{{ view.row.embedBy || '—' }}</span>
          <span><label>入库时间</label>{{ view.row.embeddedAt ? fmtTime(view.row.embeddedAt) : '—' }}</span>
          <span><label>更新人</label>{{ view.row.updatedBy || '—' }}</span>
          <span><label>更新时间</label>{{ view.row.updatedAt ? fmtTime(view.row.updatedAt) : '—' }}</span>
        </div>
        <div v-if="view.row.auditRemark" class="view-hint">
          审核备注：{{ view.row.auditRemark }}
        </div>
        <div v-if="view.row.matchHint" class="view-hint">
          切点依据：<code>{{ view.row.matchHint }}</code>
        </div>
        <div class="view-body">{{ view.row.content }}</div>
      </div>
      <template #footer>
        <el-button @click="view.visible = false">关闭</el-button>
        <el-button type="primary" @click="editFromView">编辑这条</el-button>
      </template>
    </el-dialog>

    <!-- ============================================================ 编辑 -->
    <el-dialog
      v-model="edit.visible"
      title="编辑切片"
      width="680px"
      :close-on-click-modal="false"
      @closed="edit.error = ''"
    >
      <el-alert v-if="edit.error" :title="edit.error" type="error" show-icon :closable="false" class="dlg-err" />

      <el-form label-width="80px">
        <el-form-item label="分类">
          <el-select v-model="edit.categoryId" clearable placeholder="未分类" style="width: 100%">
            <el-option v-for="c in categories" :key="c.id" :label="c.name" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="内容">
          <el-input v-model="edit.content" type="textarea" :rows="12" placeholder="切片正文" />
          <div class="tip">{{ countChars(edit.content) }} 字（去空白）</div>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="edit.status" :active-value="1" :inactive-value="0"
                     active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="edit.visible = false">取消</el-button>
        <el-button type="primary" :loading="edit.saving" @click="submitEdit">保存</el-button>
      </template>
    </el-dialog>

    <!-- ============================================================ 切片设置 -->
    <el-dialog v-model="set.visible" title="切片与索引设置" width="640px" :close-on-click-modal="false">
      <el-alert v-if="set.error" :title="set.error" type="error" show-icon :closable="false" class="dlg-err" />

      <el-form label-width="110px">
        <el-divider content-position="left">切片</el-divider>

        <el-form-item label="单片上限">
          <el-input-number v-model="set.form.chunkMaxChars" :min="200" :max="6000" :step="100" controls-position="right" />
          <span class="hint">字。不能超过向量模型的上下文窗口</span>
        </el-form-item>

        <el-form-item label="单片下限">
          <el-input-number v-model="set.form.chunkMinChars" :min="10" :max="3000" controls-position="right" />
          <span class="hint">低于它并到相邻同类片</span>
        </el-form-item>

        <el-form-item label="重叠字数">
          <el-input-number v-model="set.form.chunkOverlap" :min="0" :max="3000" controls-position="right" />
          <span class="hint">0 表示不重叠</span>
        </el-form-item>

        <el-alert type="warning" :closable="false" show-icon class="inline-note"
                  title="改上面三项：已有切片会过时，需要重新提交切片才会按新长度生效" />

        <el-divider content-position="left">向量与索引</el-divider>

        <el-form-item label="向量模型">
          <el-select
            v-model="set.form.embeddingModel"
            filterable
            allow-create
            default-first-option
            placeholder="选择模型"
            style="width: 320px"
            @change="onModelChange"
          >
            <el-option v-for="m in EMBED_MODELS" :key="m.value" :label="m.label" :value="m.value" />
          </el-select>
        </el-form-item>

        <el-form-item label="向量维度">
          <el-input-number
            v-model="set.form.embeddingDim"
            :min="64"
            :max="8192"
            controls-position="right"
            :disabled="dimLocked"
          />
        </el-form-item>

        <el-form-item label="向量库">
          <el-select v-model="set.form.vectorStore" style="width: 200px">
            <el-option label="未启用" value="none" />
            <el-option label="MySQL（应用层算相似度）" value="mysql" />
            <el-option label="Qdrant" value="qdrant" />
          </el-select>
        </el-form-item>

        <el-form-item v-if="set.form.vectorStore !== 'none'" label="向量库地址">
          <el-input v-model="set.form.vectorUrl" placeholder="http://127.0.0.1:6333" />
        </el-form-item>

        <el-alert type="info" :closable="false" show-icon class="inline-note"
                  title="改这一组：只需要重算向量、重建索引，切片内容不用重切" />
      </el-form>

      <template #footer>
        <el-button @click="set.visible = false">取消</el-button>
        <el-button type="primary" :loading="set.saving" @click="saveSetting">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Close, Delete, Edit, Plus, Refresh, Search, Select, Setting, UploadFilled, View } from '@element-plus/icons-vue'
import { kbApi } from '../api/request.js'

// ------------------------------------------------------------------ 列表

const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const categories = ref([])
const bases = ref([])

// 审核状态：0 待审核 / 1 通过 / 2 驳回 / -1 全部（不传该条件）。
// 默认「全部」—— 进来先看到库里的全貌，而不是空着的待审核列表。
const auditTab = ref(-1)
const summary = reactive({ pending: 0, passed: 0, rejected: 0, total: 0, unembedded: 0 })
const picked = ref([])
const auditing = ref(false)
const tableRef = ref(null)

// 入库状态：pending = 还没入库的条数（一键入库只处理这些）
const rag = reactive({ pending: 0, points: 0, modelReady: null, bm25Docs: 0, reachable: null })
const ragIndexing = ref(false)

/*
 * 一键入库那个按钮的说明文字。
 * 可点性看 summary.unembedded（查库得来的事实），不看 rag.pending ——
 * 后者要连向量库，连不上就是 0，会让按钮在真有待入库时也点不了。
 */
const ragTip = computed(() => {
  if (rag.reachable === false) {
    return '向量库状态没取到（不影响入库判断）；下面这个数字来自切片表，可以点'
  }
  if (rag.modelReady === false) {
    return '向量模型没加载，入库会失败；先检查模型文件在不在服务器上'
  }
  if (!summary.unembedded) {
    return '没有待入库的切片：已通过且已启用的都已经进向量库了'
  }
  return `只处理「未入库」的 ${summary.unembedded} 条；已入库的一条都不动`
})

// 人员下拉的候选：后台全部启用用户，不是从切片表 distinct 出来的
const people = ref([])

const filter = reactive({
  keyword: '',
  baseId: null,
  categoryId: null,
  status: null,
  embedStatus: null,
  personField: '',
  person: '',
  timeField: 'created',
  range: null
})

// 换人员维度就清掉已选的人：维度变了，「这个人是张三」的含义也变了
// （按上传人=张三 切到 按审核人=张三，多数时候一条都查不到，容易被当成筛坏了）
function onPersonFieldChange() {
  filter.person = ''
  search()
}

const emptyText = computed(() => {
  if (auditTab.value === 0) return '没有待审核的切片；新切出来的会自动出现在这里'
  if (auditTab.value === 1) return '还没有审核通过的切片'
  if (auditTab.value === 2) return '没有驳回过的切片'
  return '还没有切片，点右上角新增上传文档'
})

async function load() {
  loading.value = true
  try {
    const params = { page: page.value, size: size.value }
    if (filter.keyword.trim()) params.keyword = filter.keyword.trim()
    if (filter.baseId) params.baseId = filter.baseId
    if (filter.categoryId !== null && filter.categoryId !== '') params.categoryId = filter.categoryId
    if (filter.status !== null) params.status = filter.status
    if (filter.embedStatus !== null) params.embedStatus = filter.embedStatus
    if (auditTab.value >= 0) params.auditStatus = auditTab.value
    // 人员：维度为空也要把名字带上 —— 后端收到空维度会同时匹配四种人
    if (filter.person) {
      params.person = filter.person
      if (filter.personField) params.personField = filter.personField
    }
    // 时间：只有真选了范围才传，否则「按上传时间」这个默认值会让后端白跑一个空条件
    if (filter.range && filter.range.length === 2) {
      params.timeField = filter.timeField
      params.dateFrom = filter.range[0]
      params.dateTo = filter.range[1]
    }
    const res = await kbApi.chunks(params)
    rows.value = res.records || []
    total.value = res.total || 0
    picked.value = []
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
  loadSummary()
  loadRagStatus()
}

// 入库状态：数字来自 /api/rag/status（向量库里的点数 + 待入库条数）
async function loadRagStatus() {
  try {
    const s = await kbApi.ragStatus()
    rag.pending = s.pending || 0
    rag.points = s.points || 0
    rag.modelReady = !!s.modelReady
    rag.bm25Docs = s.bm25Docs || 0
    rag.reachable = true
  } catch (e) {
    /*
     * 不再静默：这个接口挂了要留痕，否则界面只会显示「按钮点不了」这种
     * 看不出因果的现象。但也不弹框打扰 —— 切片管理本身还能用。
     */
    rag.reachable = false
    console.warn('[切片管理] 向量库状态获取失败：', e?.message || e)
  }
}

async function indexPending() {
  ragIndexing.value = true
  try {
    const r = await kbApi.ragIndexPending()
    if (!r.total) {
      ElMessage.info('没有待入库的切片')
    } else if (r.errors && r.errors.length) {
      ElMessage.warning(`入库 ${r.indexed}/${r.total} 条，${r.errors.length} 条失败：${r.errors[0]}`)
    } else {
      ElMessage.success(`已入库 ${r.indexed} 条，共 ${r.parts} 段向量`)
    }
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    ragIndexing.value = false
  }
}

// 单条入库：已入库的不给按钮，所以这里只会被未入库/失败的调用
async function indexOne(row) {
  try {
    const r = await kbApi.ragIndexOne(row.id)
    ElMessage.success(`#${row.id} 已入库，${r.parts} 段向量`)
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// 计数单独一个接口：列表是分页的，用当页 20 条去数「待审核」会差两个数量级
async function loadSummary() {
  try {
    const params = {}
    if (filter.baseId) params.baseId = filter.baseId
    if (filter.categoryId !== null && filter.categoryId !== '') params.categoryId = filter.categoryId
    Object.assign(summary, await kbApi.chunkAuditSummary(params))
  } catch {
    // 数字拿不到不影响列表本身，不弹错
  }
}

function search() {
  page.value = 1
  load()
}

function onSizeChange() {
  page.value = 1
  load()
}

async function loadCategories() {
  try {
    categories.value = await kbApi.categoryOptions()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function loadBases() {
  try {
    bases.value = (await kbApi.bases({})) || []
  } catch {
    bases.value = []
  }
}

// ------------------------------------------------------------------ 工具

function baseNameOf(id) {
  if (!id) return ''
  const b = bases.value.find((x) => x.id === id)
  return b ? b.name : ''
}

function fmtTime(v) {
  if (!v) return '—'
  return String(v).replace('T', ' ').slice(0, 16)
}

// 模型窗口按 token 算，不按字数：一片 745 字带表格可能就是 800 多 token。
// 超过上限的片存不进一次向量，要续切成几段 —— 列表上直接标出来，别等人点进去才发现。
function overTokens(row) {
  return row.tokenCount != null && row.maxTokens && row.tokenCount > row.maxTokens
}

function tokenTip(row) {
  if (row.tokenEstimated) {
    return '这是估算值（分词器没就绪），实际可能略有出入'
  }
  if (overTokens(row)) {
    return `超过模型上限 ${row.maxTokens} token，入库时会续切成多段`
  }
  return `上限 ${row.maxTokens || 510} token`
}

function fileSize(bytes) {
  if (!bytes) return '0 B'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

function countChars(s) {
  return (s || '').replace(/\s/g, '').length
}

async function toggleStatus(row) {
  const next = row.status === 1 ? 0 : 1
  try {
    await kbApi.setChunkStatus(row.id, next)
    row.status = next
    ElMessage.success(next === 1 ? '已启用，可被检索' : '已停用，不再参与检索')
    return true
  } catch (e) {
    ElMessage.error(e.message)
    return false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除这条切片吗？这是「${row.title}」第 ${row.chunkNo} 片，删了不会自动补回来。`,
      '删除确认',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  try {
    await kbApi.removeChunk(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ------------------------------------------------------------------ 审核

function auditText(row) {
  if (!row) return '—'
  if (row.auditStatus === 1) return '已通过'
  if (row.auditStatus === 2) return '已驳回'
  return '待审核'
}

function embedText(row) {
  if (!row) return '—'
  if (row.embedStatus === 1) return `已入库 · ${row.embedParts || 1} 段${row.embedModel ? ` · ${row.embedModel}` : ''}`
  if (row.embedStatus === 2) return `失败：${row.embedError || '未知原因'}`
  return '未入库'
}

function categoryNameOf(id) {
  const c = categories.value.find((x) => x.id === id)
  return c ? c.name : ''
}

function onPickChange(list) {
  picked.value = list || []
}

function clearPick() {
  tableRef.value?.clearSelection()
  picked.value = []
}

// 范围跟着筛选走（知识库 + 分类）。关键词不参与：否则「一键通过」变成「按词通过」，
// 打错一个字就会漏掉一批，很难预期
function auditScope() {
  const p = {}
  if (filter.baseId) p.baseId = filter.baseId
  if (filter.categoryId !== null && filter.categoryId !== '') p.categoryId = filter.categoryId
  return p
}

async function doAudit(ids, st, remark) {
  auditing.value = true
  try {
    const n = await kbApi.auditChunks({ ids, auditStatus: st, remark })
    ElMessage.success(st === 1 ? `已通过 ${n} 条` : `已驳回 ${n} 条`)
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    auditing.value = false
  }
}

async function askReason(title, tip) {
  try {
    const r = await ElMessageBox.prompt(tip, title, {
      inputPlaceholder: '例如：表格错位 / 与原文不符 / 分错类',
      inputValidator: (v) => (v && v.trim() ? true : '写一句原因，改的人才知道改什么'),
      confirmButtonText: '驳回',
      cancelButtonText: '取消'
    })
    return r.value
  } catch {
    return null
  }
}

async function passOne(row) {
  await doAudit([row.id], 1, '')
}

async function rejectOne(row) {
  const reason = await askReason('驳回这条切片', '驳回后这条不进向量库；以后改动正文会自动退回待审核。')
  if (reason === null) return
  await doAudit([row.id], 2, reason)
}

async function batchAudit(st) {
  if (!picked.value.length) return
  const ids = picked.value.map((r) => r.id)
  if (st === 1) {
    await doAudit(ids, 1, '')
    return
  }
  const reason = await askReason(`驳回选中的 ${ids.length} 条`, '同一个原因会写进每一条，方便一起改。')
  if (reason === null) return
  await doAudit(ids, 2, reason)
}

async function passAllPending() {
  const n = summary.pending
  if (!n) return
  const scopeText =
    [
      filter.baseId ? `知识库「${baseNameOf(filter.baseId)}」` : null,
      filter.categoryId !== null && filter.categoryId !== ''
        ? `分类「${filter.categoryId ? categoryNameOf(filter.categoryId) : '未分类'}」`
        : null
    ]
      .filter(Boolean)
      .join(' + ') || '全部'
  try {
    await ElMessageBox.confirm(
      `会把${scopeText}范围内 ${n} 条「待审核」全部标为通过。已驳回的不会被一起通过。`,
      '一键通过确认',
      { type: 'warning', confirmButtonText: '全部通过', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  auditing.value = true
  try {
    const done = await kbApi.auditPendingChunks({ ...auditScope(), auditStatus: 1 })
    ElMessage.success(`已通过 ${done} 条`)
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    auditing.value = false
  }
}

// ------------------------------------------------------------------ 新增向导

const up = reactive({
  visible: false,
  step: 0,
  title: '',
  picked: [],
  file: null,
  preview: null,
  parsing: false,
  committing: false,
  error: '',
  doneCount: 0,
  doneTitle: ''
})

const pieceTotal = computed(() =>
  (up.preview?.groups || []).reduce((n, g) => n + (g.count || 0), 0)
)

// 只显示「勾了的分类」和「未分类」两组：没勾的分类不会入库，列出来只会让人以为它们也会切
const visibleGroups = computed(() => {
  const groups = up.preview?.groups || []
  if (!up.picked.length) return groups
  return groups.filter((g) => g.categoryId === null || up.picked.includes(g.categoryId))
})

function openUpload() {
  resetUpload()
  up.visible = true
}

function resetUpload() {
  Object.assign(up, {
    step: 0,
    title: '',
    picked: [],
    file: null,
    preview: null,
    parsing: false,
    committing: false,
    error: '',
    doneCount: 0,
    doneTitle: ''
  })
}

function onFileChange(file) {
  up.file = file.raw || null
  up.error = ''
}

function onFileRemove() {
  up.file = null
}

function onExceed(files) {
  // 只允许一份：换文件时把旧的清掉，否则 parse 用的是第一次选的那份，很难发现
  up.file = files[0]
  ElMessage.info('已换成新选择的文件')
}

function togglePick(id, checked) {
  if (!id) return
  if (checked) {
    if (!up.picked.includes(id)) up.picked.push(id)
  } else {
    up.picked = up.picked.filter((x) => x !== id)
  }
}

function pickAll() {
  up.picked = categories.value.map((c) => c.id)
}

async function doParse() {
  if (!up.file) {
    up.error = '还没选择文件'
    return
  }
  up.parsing = true
  up.error = ''
  try {
    const fd = new FormData()
    fd.append('file', up.file)
    if (up.title.trim()) fd.append('title', up.title.trim())
    up.picked.forEach((id) => fd.append('categoryIds', String(id)))

    const res = await kbApi.parse(fd)
    up.preview = res
    // 没勾分类时，默认全勾上 —— 大多数情况用户就是想全切，少点一次
    if (!up.picked.length) {
      up.picked = (res.groups || []).filter((g) => g.categoryId).map((g) => g.categoryId)
    }
    up.step = 1
  } catch (e) {
    up.error = e.message
  } finally {
    up.parsing = false
  }
}

async function doCommit() {
  if (!up.picked.length) {
    up.error = '至少勾一个分类，否则不知道按什么规则切'
    return
  }
  up.committing = true
  up.error = ''
  try {
    const doc = await kbApi.commit(up.preview.docId, { categoryIds: up.picked })
    up.doneCount = doc.chunkCount || 0
    up.doneTitle = doc.title
    up.step = 2
    await loadBases()
    await load()
  } catch (e) {
    up.error = e.message
  } finally {
    up.committing = false
  }
}

// ------------------------------------------------------------------ 查看 / 编辑

const view = reactive({ visible: false, row: null })

function openView(row) {
  view.row = row
  view.visible = true
}

const edit = reactive({ visible: false, saving: false, error: '', id: null, categoryId: null, content: '', status: 1 })

function openEdit(row) {
  Object.assign(edit, {
    visible: true,
    saving: false,
    error: '',
    id: row.id,
    categoryId: row.categoryId ?? null,
    content: row.content || '',
    status: row.status
  })
}

function editFromView() {
  const row = view.row
  view.visible = false
  openEdit(row)
}

async function submitEdit() {
  if (!edit.content.trim()) {
    edit.error = '内容不能为空'
    return
  }
  edit.saving = true
  edit.error = ''
  try {
    const before = rows.value.find((r) => r.id === edit.id)
    const wasPassed = before && before.auditStatus === 1
    const changed = before && (before.content || '') !== edit.content
    await kbApi.updateChunk(edit.id, {
      categoryId: edit.categoryId ?? 0,
      content: edit.content,
      status: edit.status
    })
    // 正文改过就退回待审核：不提示的话，用户会以为这条还在「已通过」里
    ElMessage.success(wasPassed && changed ? '已保存；正文有改动，已退回待审核' : '已保存')
    edit.visible = false
    await load()
  } catch (e) {
    edit.error = e.message
  } finally {
    edit.saving = false
  }
}

// ------------------------------------------------------------------ 设置

// 模型与维度是绑定的，选模型自动带出维度；表里没有的才手动填
const EMBED_MODELS = [
  { value: 'BAAI/bge-small-zh-v1.5', label: 'BAAI/bge-small-zh-v1.5（512 维）', dim: 512 },
  { value: 'BAAI/bge-base-zh-v1.5', label: 'BAAI/bge-base-zh-v1.5（768 维）', dim: 768 },
  { value: 'BAAI/bge-large-zh-v1.5', label: 'BAAI/bge-large-zh-v1.5（1024 维）', dim: 1024 },
  { value: 'BAAI/bge-m3', label: 'BAAI/bge-m3（1024 维）', dim: 1024 },
  { value: 'text-embedding-v3', label: 'text-embedding-v3（1024 维）', dim: 1024 }
]

const set = reactive({ visible: false, saving: false, error: '', form: {} })

const dimLocked = computed(() => EMBED_MODELS.some((m) => m.value === set.form.embeddingModel))

function onModelChange(v) {
  const hit = EMBED_MODELS.find((m) => m.value === v)
  if (hit) {
    set.form.embeddingDim = hit.dim
  }
}

async function openSetting() {
  set.error = ''
  try {
    const s = await kbApi.setting()
    set.form = {
      chunkMaxChars: s.chunkMaxChars,
      chunkMinChars: s.chunkMinChars,
      chunkOverlap: s.chunkOverlap,
      embeddingModel: s.embeddingModel,
      embeddingDim: s.embeddingDim,
      vectorStore: s.vectorStore || 'none',
      vectorUrl: s.vectorUrl || ''
    }
    set.visible = true
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function saveSetting() {
  set.saving = true
  set.error = ''
  try {
    await kbApi.saveSetting(set.form)
    ElMessage.success('已保存')
    set.visible = false
  } catch (e) {
    set.error = e.message
  } finally {
    set.saving = false
  }
}

onMounted(async () => {
  await loadCategories()
  await loadBases()
  await loadPeople()
  await load()
})

// 人员名单：后台全部启用用户。拿不到就让下拉空着，不影响列表
async function loadPeople() {
  try {
    people.value = await kbApi.chunkPeople()
  } catch {
    people.value = []
  }
}
</script>

<style scoped>
.batch-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
  padding: 8px 12px;
  border: 1px solid #d9ecff;
  border-radius: 6px;
  background: #f4f8ff;
  font-size: 13px;
  color: #303133;
}

.audit-meta {
  margin-top: 3px;
  font-size: 11px;
  line-height: 1.5;
  color: #a8abb2;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.sub {
  margin: 6px 0 0;
  font-size: 13px;
  color: #909399;
  line-height: 1.7;
  max-width: 860px;
}

.mono {
  font-family: Consolas, Monaco, monospace;
  color: #606266;
}

/* token 数比字数更小一号：它是个辅助判断依据，不该跟字数抢视觉重量 */
.tk {
  font-size: 11px;
  color: #a8abb2;
  line-height: 1.6;
  cursor: help;
}

/* 超过模型窗口：橙色，表示这片入库时要续切 */
.tk.over {
  color: #e6a23c;
  font-weight: 600;
}

.muted {
  color: #a8abb2;
}

.content-cell {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  line-height: 1.6;
  color: #303133;
  cursor: pointer;
}

.content-cell:hover {
  color: #409eff;
}

.pager {
  margin-top: 14px;
  display: flex;
  justify-content: flex-end;
}

.steps {
  margin-bottom: 20px;
}

.step-body {
  min-height: 260px;
}

.tip {
  margin-top: 6px;
  font-size: 12px;
  color: #909399;
  line-height: 1.7;
}

.bottom-tip {
  margin-top: 14px;
}

.uploader {
  width: 100%;
}

.up-icon {
  font-size: 38px;
  color: #c0c4cc;
  margin-top: 18px;
}

.up-text {
  font-size: 13px;
  color: #606266;
  line-height: 1.8;
}

.up-text em {
  color: #409eff;
  font-style: normal;
}

.up-hint {
  font-size: 12px;
  color: #a8abb2;
  margin-top: 4px;
  margin-bottom: 14px;
}

.picked-file {
  margin-top: 8px;
  font-size: 13px;
  color: #409eff;
}

.preview-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 13px;
  margin-bottom: 8px;
}

.preview-text {
  max-height: 90px;
  overflow: auto;
  padding: 10px 12px;
  border-radius: 4px;
  background: #f7f8fa;
  font-size: 12px;
  line-height: 1.7;
  color: #606266;
  white-space: pre-wrap;
}

.warn {
  margin-top: 10px;
}

.pick-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin: 16px 0 8px;
  font-size: 13px;
  font-weight: 500;
}

.groups {
  max-height: 260px;
  overflow: auto;
  padding-right: 4px;
}

.group {
  padding: 10px 12px;
  margin-bottom: 8px;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  background: #fafafa;
}

.group.active {
  border-color: #b3d8ff;
  background: #f0f7ff;
}

.group-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.group-stat {
  font-size: 12px;
  color: #909399;
}

.unclassified {
  font-size: 13px;
  color: #e6a23c;
}

.sample {
  margin-top: 6px;
  font-size: 12px;
  color: #909399;
  line-height: 1.6;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.done {
  display: flex;
  flex-direction: column;
  justify-content: center;
}

.view-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 22px;
  font-size: 13px;
  color: #303133;
  padding-bottom: 12px;
  border-bottom: 1px solid #f0f0f0;
}

.view-meta label {
  color: #909399;
  margin-right: 6px;
}

.view-hint {
  margin-top: 12px;
  font-size: 12px;
  color: #909399;
}

.view-hint code {
  padding: 1px 6px;
  border-radius: 3px;
  background: #f4f4f5;
  font-family: Consolas, Monaco, monospace;
  color: #606266;
}

.view-body {
  margin-top: 12px;
  max-height: 420px;
  overflow: auto;
  padding: 14px;
  border-radius: 6px;
  background: #fafafa;
  font-size: 14px;
  line-height: 1.9;
  color: #303133;
  white-space: pre-wrap;
}

.hint {
  margin-left: 10px;
  font-size: 12px;
  color: #a8abb2;
}

.inline-note {
  margin: 4px 0 12px;
}

.dlg-err {
  margin-bottom: 14px;
}
.diseases {
  margin: 14px 0 6px;
  border: 1px solid #ebeef5;
  border-radius: 6px;
  padding: 12px;
  background: #fafafa;
}
.diseases-head { font-size: 13px; margin-bottom: 10px; color: #303133; }
.disease-list {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(240px, 1fr));
  gap: 10px;
}
.disease { background: #fff; border: 1px solid #ebeef5; border-radius: 6px; padding: 10px; }
.disease-name { font-weight: 600; margin-bottom: 4px; }
.disease-meta { font-size: 12px; color: #909399; margin-bottom: 6px; }
.disease-types { display: flex; flex-wrap: wrap; gap: 4px; }
</style>
