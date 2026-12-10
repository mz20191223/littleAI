<template>
  <div class="page">
    <div class="page-head">
      <h2>拆分管理</h2>
      <p class="sub">
        上传一本教材，先算出「会拆成几份」，人确认了才生成子文档。
        生成后点子文档后面的「切片」：系统先给推荐切法，再逐组确认知识库分类，确认后才写入知识库。
      </p>
    </div>

    <div class="toolbar">
      <el-input
        v-model="q.keyword"
        placeholder="文档标题 / 文件名 / 上传人"
        clearable
        style="width: 200px"
        @keyup.enter="search"
        @clear="search"
      />
      <el-select v-model="q.status" placeholder="全部状态" clearable style="width: 130px" @change="search">
        <el-option label="待确认" :value="0" />
        <el-option label="已拆分" :value="1" />
        <el-option label="已作废" :value="2" />
      </el-select>
      <el-select v-model="q.operator" placeholder="全部人员" clearable filterable style="width: 130px" @change="search">
        <el-option v-for="p in operators" :key="p" :label="p" :value="p" />
      </el-select>
      <el-select v-model="q.timeField" style="width: 118px" @change="search">
        <el-option label="按创建时间" value="created" />
        <el-option label="按确认时间" value="confirmed" />
        <el-option label="按更新时间" value="updated" />
      </el-select>
      <el-date-picker
        v-model="q.range"
        type="daterange"
        range-separator="至"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        value-format="YYYY-MM-DD"
        style="width: 240px"
        @change="search"
      />
      <el-button :icon="Refresh" @click="load">刷新</el-button>
      <div class="grow" />
      <el-button type="primary" :icon="Scissor" @click="openUpload">上传教材拆分</el-button>
    </div>

    <el-table v-loading="loading" :data="rows" border empty-text="还没有拆分记录，点右上角上传一本教材">
      <el-table-column prop="id" label="ID" width="66" align="center" />
      <el-table-column label="文档" min-width="200">
        <template #default="{ row }">
          <div class="doc-title">{{ docName(row) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="字数" width="86" align="right">
        <template #default="{ row }">
          <span class="mono">{{ row.charCount }}</span>
        </template>
      </el-table-column>
      <el-table-column label="拆分方式" width="132" align="center">
        <template #default="{ row }">
          <span v-if="row.strategy">{{ stratText(row.strategy) }}</span>
          <span v-if="row.pickedLevel" class="muted"> · {{ row.pickedLevel }} 层</span>
          <span v-if="!row.strategy && !row.pickedLevel" class="muted">—</span>
        </template>
      </el-table-column>
      <el-table-column label="候选 / 已拆" width="106" align="center">
        <template #default="{ row }">
          <span class="mono">{{ row.candidateCount }}</span>
          <span class="muted"> / </span>
          <span class="mono">{{ row.docCount }}</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="150" align="center">
        <template #default="{ row }">
          <el-tag :type="statusType(row.status)" size="small" effect="light">
            {{ statusText(row.status) }}
          </el-tag>
          <div v-if="row.status === 4 && row.progress" class="prog">{{ row.progress }}</div>
        </template>
      </el-table-column>
      <el-table-column label="上传人" width="96">
        <template #default="{ row }"><span class="muted">{{ row.uploader || '—' }}</span></template>
      </el-table-column>
      <el-table-column label="上传时间" width="146">
        <template #default="{ row }"><span class="muted">{{ fmt(row.createdAt) }}</span></template>
      </el-table-column>
      <el-table-column label="确认人" width="96">
        <template #default="{ row }"><span class="muted">{{ row.confirmedBy || '—' }}</span></template>
      </el-table-column>
      <el-table-column label="确认时间" width="146">
        <template #default="{ row }"><span class="muted">{{ fmt(row.confirmedAt) }}</span></template>
      </el-table-column>
      <el-table-column label="更新人" width="96">
        <template #default="{ row }"><span class="muted">{{ row.updatedBy || '—' }}</span></template>
      </el-table-column>
      <el-table-column label="更新时间" width="146">
        <template #default="{ row }"><span class="muted">{{ fmt(row.updatedAt) }}</span></template>
      </el-table-column>
      <el-table-column label="操作" width="184" align="center" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" :icon="View" @click="openView(row)">查看</el-button>
          <el-button
            v-if="row.status === 3"
            link
            type="warning"
            :icon="Refresh"
            @click="retryJob(row)"
          >
            重试
          </el-button>
          <el-button link type="danger" :icon="Delete" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pager">
      <el-pagination
        v-model:current-page="q.page"
        v-model:page-size="q.size"
        :total="total"
        :page-sizes="[10, 20, 50, 100]"
        layout="total, sizes, prev, pager, next, jumper"
        background
        @current-change="load"
        @size-change="search"
      />
    </div>

    <!-- ==================================================== 上传 → 预览 → 确认 -->
    <el-dialog
      v-model="up.visible"
      :title="up.step === 0 ? '上传教材' : '确认要拆成哪几份'"
      :width="up.step === 0 ? '640px' : '1040px'"
      :close-on-click-modal="false"
      top="6vh"
      @closed="resetUp"
    >
      <el-steps :active="up.step" align-center finish-status="success" class="steps">
        <el-step title="选择文件" />
        <el-step title="确认拆分清单" />
      </el-steps>

      <el-alert v-if="up.error" :title="up.error" type="error" show-icon :closable="false" class="dlg-err" />

      <!-- 第一步 -->
      <div v-if="up.step === 0" class="step-body">
        <!-- 标签放上方：两个字段一个是一行输入框、一个是 260px 高的拖拽区，
             横排时「选择文件」被顶在拖拽区顶部，看着像没对齐 -->
        <el-form label-position="top">
          <el-form-item label="文档标题">
            <el-input v-model="up.title" maxlength="200" placeholder="留空用文件名，如：中医内科学（教材原文）" />
          </el-form-item>
          <el-form-item label="选择文件">
            <el-upload
              class="uploader"
              drag
              :auto-upload="false"
              :limit="1"
              :show-file-list="false"
              accept=".docx,.pdf"
              :on-change="onFileChange"
              :on-remove="onFileRemove"
              :on-exceed="onExceed"
            >
              <el-icon class="up-icon"><UploadFilled /></el-icon>
              <div class="up-text">把教材拖到这里，或<em>点击选择</em></div>
              <div class="up-hint">
                支持 .docx / .pdf，单个不超过 120MB<br />
                传上来先体检版式：书签、标题样式、字号层级、正文编号几种切法各试一遍，给出份数与覆盖率，你挑一个最合意的再确认
              </div>
            </el-upload>
            <div v-if="up.file" class="picked-file">
              已选：{{ up.file.name }}（{{ fileSize(up.file.size) }}）
            </div>
          </el-form-item>
        </el-form>
      </div>

      <!-- 第二步：预览 -->
      <div v-else class="step-body">
        <div class="preview-head">
          <div>
            <b>{{ docName(up.job) }}</b>
            <span class="muted"> · 正文 {{ up.job.charCount }} 字</span>
          </div>
          <div class="muted small">{{ up.job.signals }}</div>
        </div>

        <!-- 按什么拆：系统把几种边界来源都试了一遍，各给一份量化结果，人来定 -->
        <div class="strat-bar">
          <div class="strat-cards">
            <div
              v-for="s in up.job.strategies || []"
              :key="s.code"
              class="strat"
              :class="{ on: s.code === up.job.strategy, off: !s.available }"
              @click="useStrategy(s)"
            >
              <div class="strat-top">
                <span class="strat-name">{{ s.name }}</span>
                <el-tag v-if="s.available && s.code === recommended" size="small" type="success" effect="plain">
                  建议
                </el-tag>
                <span v-else-if="s.available" class="strat-score">{{ s.score }} 分</span>
              </div>
              <div v-if="s.available" class="strat-meta">
                {{ s.count }} 份 · 平均 {{ fmtChars(s.avgChars) }} · 覆盖 {{ pct(s.coverage) }}
              </div>
              <div v-else class="strat-reason">{{ s.reason }}</div>
              <div class="strat-basis">{{ s.basis }}</div>
            </div>
          </div>
        </div>

        <div v-if="curLevels.length > 1" class="level-bar">
          <span class="level-label">按第几层拆：</span>
          <el-button
            v-for="lv in curLevels"
            :key="lv.level"
            size="small"
            :type="lv.level === up.job.pickedLevel ? 'primary' : 'default'"
            :loading="up.switching === lv.level"
            @click="useLevel(lv)"
          >
            第 {{ lv.level }} 层 · {{ lv.count }} 个标题
          </el-button>
          <span class="muted small">切得越深，一份越短</span>
        </div>

        <el-alert
          v-for="(w, i) in up.job.warnings || []"
          :key="i"
          :title="w"
          type="warning"
          :closable="false"
          show-icon
          class="warn"
        />

        <div class="preview-wrap">
          <div class="pick-list">
            <div class="pick-list-head">
              <el-checkbox
                :model-value="allPicked"
                :indeterminate="somePicked"
                @change="toggleAll"
              >
                全选
              </el-checkbox>
              <span class="muted small">已选 {{ up.picked.length }} / {{ (up.job.docs || []).length }} 份</span>
            </div>
            <div class="pick-list-body">
              <div v-for="g in groups" :key="g.name" class="pick-group">
                <div class="pick-group-head" @click="toggleGroup(g, !groupAllPicked(g))">
                  <span class="chk" @click.stop>
                    <el-checkbox
                      :model-value="groupAllPicked(g)"
                      :indeterminate="groupSomePicked(g)"
                      @change="(v) => toggleGroup(g, v)"
                    />
                  </span>
                  <span class="group-name">{{ g.name }}</span>
                  <span class="muted small">{{ g.docs.length }} 份</span>
                </div>
                <div
                  v-for="d in g.docs"
                  :key="d.id"
                  class="pick-item"
                  :class="{ active: d.id === up.activeId }"
                  @click="up.activeId = d.id"
                >
                  <span class="chk" @click.stop>
                    <el-checkbox
                      :model-value="up.picked.includes(d.id)"
                      @change="(v) => toggle(d.id, v)"
                    />
                  </span>
                  <span class="seq">{{ d.seq }}</span>
                  <div class="pick-main">
                    <div class="pick-title">{{ d.title }}</div>
                    <div class="pick-meta">
                      {{ d.charCount }} 字 · {{ d.childCount }} 个子标题
                    </div>
                    <div class="pick-path">{{ d.path }}</div>
                  </div>
                  <el-button link :icon="Edit" class="rename" @click.stop="rename(d)">改名</el-button>
                  <el-button
                    v-if="d.seq > 1"
                    link
                    :icon="Top"
                    class="merge"
                    @click.stop="mergeUp(d)"
                  >
                    并入上一份
                  </el-button>
                </div>
              </div>
              <div v-if="!(up.job.docs || []).length" class="empty">
                这一层没有识别到标题，换一层看看
              </div>
            </div>
          </div>

          <div class="pick-preview">
            <div class="pick-preview-head">
              {{ curDoc ? curDoc.title : '点左边任意一份看原文' }}
              <span v-if="curDoc" class="muted small"> · 开头 {{ curDoc.preview?.length || 0 }} 字</span>
            </div>
            <div class="pick-preview-body">{{ curDoc ? curDoc.preview : '' }}</div>
          </div>
        </div>
      </div>

      <template #footer>
        <el-button v-if="up.step === 0" @click="up.visible = false">取消</el-button>
        <el-button v-if="up.step === 0" type="primary" :loading="up.parsing" @click="doUpload">
          解析并预览
        </el-button>
        <el-button v-if="up.step === 1" @click="up.step = 0">上一步</el-button>
        <el-button v-if="up.step === 1" type="danger" plain @click="cancelJob">放弃这次拆分</el-button>
        <el-button
          v-if="up.step === 1"
          type="primary"
          :loading="up.confirming"
          :disabled="!up.picked.length"
          @click="doConfirm"
        >
          确认拆分（{{ up.picked.length }} 份）
        </el-button>
      </template>
    </el-dialog>

    <!-- ==================================================== 查看 -->
    <el-dialog v-model="view.visible" title="拆分详情" width="1080px" top="6vh">
      <div v-if="view.job" class="view">
        <div class="view-meta">
          <span><label>文档</label>{{ docName(view.job) }}</span>
          <span><label>字数</label>{{ view.job.charCount }}</span>
          <span><label>方式</label>{{ stratText(view.job.strategy) || '—' }} · 第 {{ view.job.pickedLevel }} 层</span>
          <span><label>状态</label>{{ statusText(view.job.status) }}</span>
          <span v-if="view.job.status === 4 && view.job.progress">
            <label>进度</label>{{ view.job.progress }}
          </span>
          <span v-if="view.job.status === 3 && view.job.failReason" class="fail">
            {{ view.job.failReason }}
          </span>
        </div>
        <div v-if="docFile(view.job)" class="view-meta">
          <span><label>来源文件</label>{{ view.job.fileName }}</span>
        </div>
        <div class="view-meta">
          <span><label>上传</label>{{ view.job.uploader || '—' }} · {{ fmt(view.job.createdAt) }}</span>
          <span><label>确认</label>{{ view.job.confirmedBy || '—' }} · {{ fmt(view.job.confirmedAt) }}</span>
          <span><label>更新</label>{{ view.job.updatedBy || '—' }} · {{ fmt(view.job.updatedAt) }}</span>
        </div>

        <div class="view-count">
          共 {{ (view.job.docs || []).length }} 份子文档
          <span class="muted small"> · 每份的状态从「已解析待切分」开始往后走</span>
        </div>

        <el-table :data="view.job.docs || []" border size="small" max-height="460" empty-text="还没有子文档">
          <el-table-column prop="seq" label="#" width="56" align="center" />
          <el-table-column label="子文档" min-width="180">
            <template #default="{ row }">
              <div class="doc-title">{{ row.title }}</div>
              <div v-if="row.originTitle && row.originTitle !== row.title" class="muted small">
                原名：{{ row.originTitle }}
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="path" label="标题路径" min-width="220">
            <template #default="{ row }"><span class="path">{{ row.path || '—' }}</span></template>
          </el-table-column>
          <el-table-column prop="charCount" label="字数" width="86" align="right" />
          <el-table-column prop="childCount" label="子标题" width="76" align="center" />
          <el-table-column label="状态" width="130" align="center">
            <template #default="{ row }">
              <el-tag :type="docStatusType(row.status)" size="small" effect="light">
                {{ row.statusText }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="已切" width="76" align="center">
            <template #default="{ row }">
              <span v-if="row.chunkCount">{{ row.chunkCount }}</span>
              <span v-else class="muted">—</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="96" align="center">
            <template #default="{ row }">
              <el-button
                link
                type="primary"
                :icon="Scissor"
                :disabled="!row.status"
                :title="row.status ? '切片' : '还没生成文件，先确认拆分'"
                @click="openSlice(row)"
              >
                切片
              </el-button>
            </template>
          </el-table-column>
        </el-table>

        <el-alert
          v-for="(w, i) in view.job.warnings || []"
          :key="i"
          :title="w"
          type="info"
          :closable="false"
          show-icon
          class="warn"
        />
      </div>
      <template #footer>
        <el-button @click="view.visible = false">关闭</el-button>
      </template>
    </el-dialog>

    <!-- ==================================================== 切片 -->
    <el-dialog
      v-model="sl.visible"
      :title="'切片 · ' + (sl.doc?.title || '')"
      width="1000px"
      top="5vh"
      :close-on-click-modal="false"
    >
      <div v-loading="sl.loading" class="sl-wrap">
        <template v-if="sl.plan">
          <div class="sl-sig">{{ sl.plan.signals }}</div>
          <div class="sl-diag">{{ sl.plan.diagnosis }}</div>

          <div class="sl-bar">
            <span class="lbl">切片方式</span>
            <el-select v-model="sl.method" style="width: 220px" @change="replan">
              <el-option
                v-for="m in sl.plan.methods"
                :key="m.code"
                :label="m.name"
                :value="m.code"
                :disabled="!m.available"
              >
                <span>{{ m.name }}</span>
                <span v-if="!m.available" class="opt-why">　{{ m.reason }}</span>
                <span v-else class="opt-why">　{{ m.sliceCount }} 片 · 平均 {{ m.avgChars }} 字</span>
              </el-option>
            </el-select>
            <span class="lbl">单片字数</span>
            <el-input-number
              v-model="sl.maxChars"
              :min="200"
              :max="4000"
              :step="100"
              controls-position="right"
              style="width: 118px"
              @change="replan"
            />
            <span class="lbl">重叠</span>
            <el-input-number
              v-model="sl.overlap"
              :min="0"
              :max="400"
              :step="50"
              controls-position="right"
              style="width: 106px"
              @change="replan"
            />
          </div>
          <div class="sl-basis">{{ methodBasis }}</div>

          <div class="sl-bar">
            <span class="lbl">归属知识库</span>
            <el-select
              v-model="sl.baseId"
              clearable
              placeholder="按子文档标题新建"
              style="width: 240px"
            >
              <el-option
                v-for="b in sl.plan.bases"
                :key="b.id"
                :label="b.name + '（已有 ' + b.chunkCount + ' 片）'"
                :value="b.id"
              />
            </el-select>
            <el-input
              v-if="!sl.baseId"
              v-model="sl.baseName"
              placeholder="新知识库名称"
              style="width: 180px"
            />
            <span class="muted small">切片写进这个库；不选现有库就按子文档标题新建一个</span>
          </div>

          <div class="sl-sec">
            <div class="sl-title">
              分类归属
              <span class="muted small">
                · {{ sl.groups.length }} 组 / 共 {{ sl.plan.totalSlices }} 片 ·
                改一行落整组，点行首箭头看每一片的内容
              </span>
            </div>
            <el-table
              :data="sl.groups"
              border
              size="small"
              max-height="340"
              row-key="key"
            >
              <el-table-column type="expand">
                <template #default="{ row }">
                  <div class="sl-slices">
                    <div v-for="s in row.slices" :key="s.no" class="sl-slice">
                      <span class="no">#{{ s.no }}</span>
                      <span class="ct">{{ s.charCount }} 字</span>
                      <span class="pv">{{ s.preview }}</span>
                      <button
                        v-if="(s.content || '').length > (s.preview || '').length"
                        class="pv-more"
                        @click="showFullSlice(s)"
                      >展开全文</button>
                    </div>
                  </div>
                </template>
              </el-table-column>
              <el-table-column prop="title" label="标题" min-width="140" show-overflow-tooltip />
              <el-table-column prop="sliceCount" label="片数" width="66" align="center" />
              <el-table-column prop="charCount" label="字数" width="78" align="right" />
              <el-table-column label="知识库分类" min-width="300">
                <template #default="{ row }">
                  <el-select
                    v-model="row.assign"
                    filterable
                    clearable
                    allow-create
                    default-first-option
                    :placeholder="row.categoryId ? '' : '未匹配 · 选已有、输入新名称，或选不入库'"
                    style="width: 100%"
                  >
                    <el-option
                      v-for="c in sl.categories"
                      :key="'c:' + c.id"
                      :label="c.name"
                      :value="'c:' + c.id"
                    />
                    <el-option label="不入库（这组丢弃）" value="s:skip" />
                  </el-select>
                  <div v-if="row.matchType === 'inherited'" class="muted small">
                    继承自上层栏目
                  </div>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <div class="sl-sum">
            将写入
            <b>{{ sl.baseId ? baseLabel(sl.baseId) : sl.baseName || '（未命名）' }}</b>
            ：<b>{{ willSlice }}</b> 片
            <span v-if="skipCount" class="muted"> · 跳过 {{ skipCount }} 片</span>
          </div>

          <el-alert
            v-for="(w, i) in sl.plan.warnings || []"
            :key="i"
            :title="w"
            type="info"
            :closable="false"
            show-icon
            class="warn"
          />
        </template>
      </div>
      <template #footer>
        <el-button @click="sl.visible = false">取消</el-button>
        <el-button type="primary" :loading="sl.saving" :disabled="!sl.plan" @click="doSlice">
          确认切片
        </el-button>
      </template>
    </el-dialog>

    <!-- 单片全文：清单里只显示开头 120 字，核对归属时常常要看完整的一段 -->
    <el-dialog v-model="sliceText.visible" :title="sliceText.title" width="760px" top="8vh">
      <div class="full-text">{{ sliceText.text }}</div>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete, Edit, Refresh, Scissor, Top, UploadFilled, View } from '@element-plus/icons-vue'
import { kbApi } from '../api/request.js'

const loading = ref(false)
const rows = ref([])
const total = ref(0)
const operators = ref([])

const q = reactive({
  keyword: '',
  status: null,
  operator: '',
  timeField: 'created',
  range: [],
  page: 1,
  size: 20
})

const up = reactive({
  visible: false,
  step: 0,
  title: '',
  file: null,
  parsing: false,
  switching: null,
  confirming: false,
  job: null,
  picked: [],
  activeId: null,
  error: ''
})

const view = reactive({ visible: false, job: null })

/**
 * 切片弹层。
 *
 * <p>`groups` 在 `plan.groups` 外面又包了一层，只是要给每一行挂一个 `assign`
 * （下拉框的当前值）。后端返回的是「判出来的分类」，这里是「用户改成了什么」，
 * 两者分开存，取消时不会污染后端那次的结果。
 */
const sl = reactive({
  visible: false,
  loading: false,
  saving: false,
  doc: null,
  plan: null,
  groups: [],
  method: '',
  maxChars: 800,
  overlap: 0,
  baseId: null,
  baseName: '',
  categories: []
})

/**
 * 单片正文的完整查看。
 *
 * 清单里每片只显示开头 120 字 —— 够看出「切在哪」，不够判断「该归哪类」。
 * 像【病因病机】被切成 782 + 275，第二片开头是「而病久反复…」，只看这 120 字
 * 很难确认它和上一片是什么关系，所以给一个点开看全文的口子。
 */
const sliceText = reactive({ visible: false, title: '', text: '' })

function showFullSlice(s) {
  sliceText.title = `第 ${s.no} 片 · ${s.charCount} 字`
  sliceText.text = s.content || s.preview || ''
  sliceText.visible = true
}

const methodBasis = computed(() => {
  const m = (sl.plan?.methods || []).find((x) => x.code === sl.method)
  return m ? m.basis : ''
})

/** 会真正落库的片数（扣掉选了「不入库」的组） */
const willSlice = computed(() =>
  sl.groups
    .filter((g) => g.assign !== 's:skip')
    .reduce((n, g) => n + (g.sliceCount || 0), 0)
)

const skipCount = computed(() =>
  sl.groups
    .filter((g) => g.assign === 's:skip')
    .reduce((n, g) => n + (g.sliceCount || 0), 0)
)

/** 切法代号 → 中文名。后端也会给，这里只是列表行要单独显示 */
const STRAT_TEXT = {
  bookmark: '书签目录',
  style: '标题样式',
  font: '字号层级',
  numbering: '正文编号'
}

function stratText(code) {
  return STRAT_TEXT[code] || ''
}

/** 建议用哪一种：后端已按分数排好，第一个能用的就是建议 */
const recommended = computed(() => {
  const list = up.job?.strategies || []
  const first = list.find((s) => s.available)
  return first ? first.code : ''
})

/** 当前切法有哪些层可选 */
const curLevels = computed(() => up.job?.levels || [])

const curDoc = computed(() => {
  const docs = up.job?.docs || []
  return docs.find((d) => d.id === up.activeId) || docs[0] || null
})

const allPicked = computed(() => {
  const docs = up.job?.docs || []
  return docs.length > 0 && up.picked.length === docs.length
})

const somePicked = computed(() => up.picked.length > 0 && !allPicked.value)

/**
 * 按标题路径的顶层分组。一本书通常是「总论 + 若干章」，
 * 逐条点一百多次不现实；整组一起勾选、一起取消，一条路走两步就够了。
 */
const groups = computed(() => {
  const map = new Map()
  for (const d of up.job?.docs || []) {
    const p = d.path || ''
    const i = p.indexOf('/')
    const key = i > 0 ? p.slice(0, i) : '（无上级标题）'
    if (!map.has(key)) map.set(key, { name: key, docs: [] })
    map.get(key).docs.push(d)
  }
  return [...map.values()]
})

function groupAllPicked(g) {
  return g.docs.length > 0 && g.docs.every((d) => up.picked.includes(d.id))
}

function groupSomePicked(g) {
  const n = g.docs.filter((d) => up.picked.includes(d.id)).length
  return n > 0 && n < g.docs.length
}

function toggleGroup(g, on) {
  const ids = g.docs.map((d) => d.id)
  if (on) {
    for (const id of ids) {
      if (!up.picked.includes(id)) up.picked.push(id)
    }
  } else {
    up.picked = up.picked.filter((x) => !ids.includes(x))
  }
}

/** 文件名去扩展名：「中医内科学-教材原文.docx」→「中医内科学-教材原文」 */
function stripExt(name) {
  return String(name || '').replace(/\.[^.\\/]+$/, '')
}

/** 主名：标题优先，没填就用文件名。标题默认就是文件名去扩展名，两者相同只显示一次 */
function docName(row) {
  return (row && (row.title || stripExt(row.fileName))) || '—'
}

/** 副名：只有标题被人改过（和文件名不一样）才需要把文件名单独列出来溯源 */
function docFile(row) {
  if (!row || !row.fileName || !row.title) return ''
  return row.title === stripExt(row.fileName) ? '' : row.fileName
}

function statusText(s) {
  return ['待确认', '已拆分', '已作废', '拆分失败', '生成中'][s] || '—'
}

function statusType(s) {
  return ['warning', 'success', 'info', 'danger', 'primary'][s] || 'info'
}

function docStatusType(s) {
  return ['info', 'warning', 'primary', 'success'][s] || 'info'
}

function fmt(t) {
  if (!t) return '—'
  return String(t).replace('T', ' ').slice(0, 16)
}

function fileSize(n) {
  if (!n) return '0 B'
  if (n < 1024) return n + ' B'
  if (n < 1024 * 1024) return (n / 1024).toFixed(1) + ' KB'
  return (n / 1024 / 1024).toFixed(1) + ' MB'
}

/** 平均字数：过万就用「万字」，一行里塞得下 */
function fmtChars(n) {
  if (!n) return '0 字'
  return n >= 10000 ? (n / 10000).toFixed(1) + ' 万字' : n + ' 字'
}

function pct(v) {
  return v == null ? '—' : Math.round(v * 100) + '%'
}

async function load() {
  loading.value = true
  try {
    const [from, to] = q.range || []
    const data = await kbApi.splitJobs({
      keyword: q.keyword || undefined,
      status: q.status,
      operator: q.operator || undefined,
      dateFrom: from || undefined,
      dateTo: to || undefined,
      timeField: q.timeField,
      page: q.page,
      size: q.size
    })
    rows.value = data.records || []
    total.value = data.total || 0
  } catch (e) {
    ElMessage.error(e?.message || '列表加载失败')
  } finally {
    loading.value = false
  }
}

function search() {
  q.page = 1
  load()
}

async function loadOperators() {
  try {
    operators.value = await kbApi.splitOperators()
  } catch {
    operators.value = []
  }
}

function openUpload() {
  up.visible = true
}

function resetUp() {
  up.step = 0
  up.title = ''
  up.file = null
  up.parsing = false
  up.switching = null
  up.confirming = false
  up.job = null
  up.picked = []
  up.activeId = null
  up.error = ''
}

function onFileChange(file) {
  if (!/\.(docx|pdf)$/i.test(file.name || '')) {
    ElMessage.warning('只支持 .docx 和 .pdf，其它格式请先转成这两种')
    up.file = null
    return
  }
  up.file = file.raw
  up.error = ''
}

function onFileRemove() {
  up.file = null
}

function onExceed() {
  ElMessage.warning('一次只处理一个文件')
}

async function doUpload() {
  if (!up.file) {
    up.error = '先选一个 .docx 或 .pdf 文件'
    return
  }
  up.parsing = true
  up.error = ''
  try {
    const fd = new FormData()
    fd.append('file', up.file)
    if (up.title) fd.append('title', up.title)
    up.job = await kbApi.splitUpload(fd)
    applyJob(up.job)
    up.step = 1
  } catch (e) {
    up.error = e?.message || '解析失败'
  } finally {
    up.parsing = false
  }
}

/**
 * 新拿到一份 job：默认勾上有正文的那些，正文太少的多半是书名、章名。
 *
 * <p>合并这种「只是少一份」的改动传 keepPicked，别把用户已经挑好的勾全清掉。
 */
function applyJob(job, keepPicked = false) {
  up.job = job
  const docs = job.docs || []
  if (keepPicked) {
    const ids = new Set(docs.map((d) => d.id))
    const kept = up.picked.filter((id) => ids.has(id))
    up.picked = kept.length ? kept : docs.filter((d) => (d.charCount || 0) >= 60).map((d) => d.id)
  } else {
    up.picked = docs.filter((d) => (d.charCount || 0) >= 60).map((d) => d.id)
  }
  up.activeId = docs[0]?.id || null
}

/** 换一种切法：书签 / 字号 / 编号，点了就整批重建清单 */
async function useStrategy(s) {
  if (!s.available || s.code === up.job.strategy || up.switching) return
  up.switching = s.code
  up.error = ''
  try {
    const job = await kbApi.splitStrategy(up.job.id, s.code)
    applyJob(job)
  } catch (e) {
    up.error = e?.message || '换切法失败'
  } finally {
    up.switching = null
  }
}

/** 把这一份并进上一份：自动切得不合意时就地改 */
async function mergeUp(d) {
  try {
    const job = await kbApi.splitMergeUp(up.job.id, d.id)
    applyJob(job, true)
    ElMessage.success(`已把「${d.title}」并进上一份`)
  } catch (e) {
    ElMessage.error(e?.message || '合并失败')
  }
}

async function useLevel(lv) {
  if (lv.level === up.job.pickedLevel || up.switching) return
  up.switching = lv.level
  up.error = ''
  try {
    const job = await kbApi.splitLevel(up.job.id, lv.level)
    applyJob(job)
  } catch (e) {
    up.error = e?.message || '换层级失败'
  } finally {
    up.switching = null
  }
}

function toggle(id, on) {
  if (on) {
    if (!up.picked.includes(id)) up.picked.push(id)
  } else {
    up.picked = up.picked.filter((x) => x !== id)
  }
}

function toggleAll(on) {
  up.picked = on ? (up.job.docs || []).map((d) => d.id) : []
}

async function rename(d) {
  try {
    const { value } = await ElMessageBox.prompt('子文档名会被当作这一份的标题', '改名', {
      inputValue: d.title,
      inputPattern: /\S+/,
      inputErrorMessage: '名字不能为空',
      confirmButtonText: '确定',
      cancelButtonText: '取消'
    })
    d.title = value.trim()
  } catch {
    // 取消就不动
  }
}

async function doConfirm() {
  if (!up.picked.length) return
  const docs = (up.job.docs || [])
    .filter((d) => up.picked.includes(d.id))
    .map((d) => ({ id: d.id, title: d.title }))
  up.confirming = true
  up.error = ''
  try {
    const job = await kbApi.splitConfirm(up.job.id, { docs })
    up.visible = false
    // 生成在后台跑（PDF 要逐张识别表格），页面不等着，边看进度边刷新列表
    ElMessage.info(`已开始生成 ${docs.length} 份，正在后台处理`)
    await load()
    pollJob(job.id)
  } catch (e) {
    up.error = e?.message || '确认失败'
  } finally {
    up.confirming = false
  }
}

/** 生成期间每 3 秒看一次进度，完成或失败就停 */
let pollTimer = null

function pollJob(id) {
  clearTimeout(pollTimer)
  pollTimer = setTimeout(async () => {
    try {
      const j = await kbApi.splitDetail(id)
      await load()
      if (view.job && view.job.id === id) view.job = j
      if (j.status === 4) {
        pollJob(id)
      } else if (j.status === 1) {
        ElMessage.success(`生成完成，共 ${j.docCount} 份子文档`)
      } else if (j.status === 3) {
        ElMessage.error('生成失败：' + (j.failReason || '未知原因') + '，可以点「重试」')
      }
    } catch {
      pollJob(id)
    }
  }, 3000)
}

async function retryJob(row) {
  try {
    await kbApi.splitRetry(row.id)
    ElMessage.info('已重新开始生成')
    await load()
    pollJob(row.id)
  } catch (e) {
    ElMessage.error(e?.message || '重试失败')
  }
}

// ---------------------------------------------------------------- 切片

async function openSlice(doc) {
  sl.doc = doc
  sl.plan = null
  sl.groups = []
  sl.method = ''
  sl.maxChars = 800
  sl.overlap = 0
  sl.baseId = null
  sl.visible = true
  sl.loading = true
  try {
    if (!sl.categories.length) {
      // 分类是全站共用的，取一次就够了；切片过程中新建的分类下次再进来会重新拉
      sl.categories = (await kbApi.categoryOptions()) || []
    }
    await loadPlan()
  } catch (e) {
    ElMessage.error(e?.message || '切片预览失败')
    sl.visible = false
  } finally {
    sl.loading = false
  }
}

async function loadPlan() {
  const p = await kbApi.slicePlan(sl.doc.id, {
    method: sl.method || undefined,
    maxChars: sl.maxChars,
    overlap: sl.overlap
  })
  sl.plan = p
  sl.method = p.method
  sl.maxChars = p.maxChars
  sl.overlap = p.overlap
  sl.baseId = p.baseId || null
  sl.baseName = p.baseName || ''
  // 后端给的是「判出来的」，这里加一列「用户改成什么」，取消不会改坏原结果
  sl.groups = (p.groups || []).map((g) => ({
    ...g,
    assign: g.categoryId ? 'c:' + g.categoryId : ''
  }))
}

/** 换切法 / 改参数：重新试跑一遍，分类选择会重置（组的构成变了，原来的选择对不上号） */
async function replan() {
  if (!sl.doc || sl.loading) return
  sl.loading = true
  try {
    await loadPlan()
  } catch (e) {
    ElMessage.error(e?.message || '换切法失败')
  } finally {
    sl.loading = false
  }
}

function baseLabel(id) {
  const b = (sl.plan?.bases || []).find((x) => x.id === id)
  return b ? b.name : '—'
}

async function doSlice() {
  // 三态编码：c:3 = 关联已有分类；s:skip = 不入库；其余文本 = 以它新建分类
  const assigns = []
  for (const g of sl.groups) {
    const v = (g.assign || '').trim()
    if (!v) continue
    if (v === 's:skip') {
      assigns.push({ key: g.key, skip: true })
    } else if (v.startsWith('c:')) {
      assigns.push({ key: g.key, categoryId: Number(v.slice(2)) })
    } else if (v.startsWith('s:')) {
      continue
    } else {
      assigns.push({ key: g.key, newCategoryName: v })
    }
  }
  const count = willSlice.value
  sl.saving = true
  try {
    await kbApi.sliceExec(sl.doc.id, {
      method: sl.method,
      maxChars: sl.maxChars,
      overlap: sl.overlap,
      baseId: sl.baseId || null,
      baseName: sl.baseId ? null : sl.baseName,
      assigns
    })
    sl.visible = false
    sl.categories = []
    ElMessage.success(`已切分 ${count} 片，状态转为「已切分待审核」`)
    if (view.visible && view.job) {
      view.job = await kbApi.splitDetail(view.job.id)
    }
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '切片失败')
  } finally {
    sl.saving = false
  }
}

onBeforeUnmount(() => clearTimeout(pollTimer))

async function cancelJob() {
  try {
    await ElMessageBox.confirm('放弃这次拆分？候选清单会被清掉，原件仍保留在服务器上。', '确认放弃', {
      type: 'warning'
    })
  } catch {
    return
  }
  try {
    await kbApi.splitCancel(up.job.id)
    up.visible = false
    ElMessage.success('已作废')
    await load()
  } catch (e) {
    up.error = e?.message || '作废失败'
  }
}

async function openView(row) {
  view.job = null
  view.visible = true
  try {
    view.job = await kbApi.splitDetail(row.id)
    // 还在生成就盯着，别让人对着「生成中」干等一个不会自己刷新的页面
    if (view.job.status === 4) pollJob(view.job.id)
  } catch (e) {
    ElMessage.error(e?.message || '详情加载失败')
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `删除「${docName(row)}」这条拆分记录？原件和拆出来的 ${row.docCount || 0} 份子文档会一起删掉。`,
      '确认删除',
      { type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await kbApi.splitRemove(row.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '删除失败')
  }
}

onMounted(() => {
  load()
  loadOperators()
})
</script>

<style scoped>
.page { padding: 4px 2px 24px; }
.page-head h2 { margin: 0 0 6px; font-size: 18px; }
.page-head .sub { margin: 0 0 14px; color: #909399; font-size: 13px; line-height: 1.6; }
.toolbar { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; flex-wrap: wrap; }
.grow { flex: 1; }
.muted { color: #909399; }
.small { font-size: 12px; }
.mono { font-variant-numeric: tabular-nums; }
.prog { margin-top: 2px; font-size: 11px; color: #409eff; line-height: 1.4; }
.fail { color: #f56c6c; }
.doc-title { font-weight: 600; }
.pager { display: flex; justify-content: flex-end; margin-top: 12px; }
.steps { margin-bottom: 22px; }
.dlg-err { margin-bottom: 10px; }
.step-body { min-height: 200px; }
.uploader { width: 100%; }
/* 拖拽区的宽度只跟表单可用宽度走，不让里面的说明文字把容器撑宽 */
.step-body :deep(.el-form-item__content) { min-width: 0; }
.step-body :deep(.el-upload) { width: 100%; }
.step-body :deep(.el-upload-dragger) { padding: 26px 24px 22px; }
.step-body :deep(.el-form-item__label) {
  padding-bottom: 6px;
  font-size: 13px;
  color: #606266;
  line-height: 1.4;
}
.up-icon { font-size: 38px; color: #c0c4cc; }
.up-text { color: #606266; font-size: 14px; }
.up-text em { color: #409eff; font-style: normal; }
.up-hint {
  max-width: 420px;
  margin: 8px auto 0;
  color: #909399;
  font-size: 12px;
  line-height: 1.8;
  text-align: center;
  white-space: normal;
  word-break: break-word;
}
.picked-file { margin-top: 10px; font-size: 13px; color: #606266; }

.preview-head { display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px; font-size: 14px; }
.strat-bar { margin-bottom: 10px; }
.strat-cards { display: flex; gap: 10px; flex-wrap: wrap; }
.strat { flex: 1 1 0; min-width: 196px; padding: 9px 12px; border: 1px solid #ebeef5; border-radius: 8px; cursor: pointer; background: #fff; transition: border-color .2s, background .2s; }
.strat:hover { border-color: #c6e2ff; }
.strat.on { border-color: #409eff; background: #ecf5ff; }
.strat.off { cursor: not-allowed; background: #fafafa; }
.strat-top { display: flex; align-items: center; gap: 8px; margin-bottom: 4px; }
.strat-name { font-size: 14px; font-weight: 600; color: #303133; }
.strat-score { font-size: 12px; color: #909399; }
.strat-meta { font-size: 12px; color: #606266; }
.strat-reason { font-size: 12px; color: #c0c4cc; line-height: 1.5; }
.strat-basis { font-size: 12px; color: #c0c4cc; margin-top: 2px; }
.merge { color: #909399; }
.level-bar { display: flex; align-items: center; gap: 8px; margin-bottom: 10px; flex-wrap: wrap; }
.level-label { font-size: 13px; color: #606266; }
.warn { margin-bottom: 8px; }

.preview-wrap { display: flex; gap: 12px; height: 460px; margin-top: 6px; }
.pick-list { width: 58%; display: flex; flex-direction: column; border: 1px solid #ebeef5; border-radius: 6px; overflow: hidden; }
.pick-list-head { display: flex; align-items: center; gap: 12px; padding: 8px 12px; background: #fafafa; border-bottom: 1px solid #ebeef5; }
.pick-list-body { flex: 1; overflow-y: auto; }
.pick-group-head { display: flex; align-items: center; gap: 8px; padding: 6px 12px; background: #f7f8fa; border-bottom: 1px solid #ebeef5; cursor: pointer; position: sticky; top: 0; z-index: 1; }
.pick-group-head .group-name { font-size: 13px; font-weight: 600; color: #606266; }
.pick-item { display: flex; align-items: center; gap: 8px; padding: 8px 12px; border-bottom: 1px solid #f5f7fa; cursor: pointer; }
.pick-item:hover { background: #f5f7fa; }
.pick-item.active { background: #ecf5ff; }
.pick-item .chk { display: flex; align-items: center; }
.pick-item .seq { width: 26px; text-align: right; color: #c0c4cc; font-size: 12px; }
.pick-main { flex: 1; min-width: 0; }
.pick-title { font-size: 14px; font-weight: 600; color: #303133; }
.pick-meta { font-size: 12px; color: #909399; margin-top: 2px; }
.pick-path { font-size: 12px; color: #c0c4cc; margin-top: 2px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.rename { flex: none; }
.empty { padding: 40px; text-align: center; color: #909399; font-size: 13px; }

.pick-preview { flex: 1; display: flex; flex-direction: column; border: 1px solid #ebeef5; border-radius: 6px; overflow: hidden; }
.pick-preview-head { padding: 8px 12px; background: #fafafa; border-bottom: 1px solid #ebeef5; font-weight: 600; font-size: 13px; }
.pick-preview-body { flex: 1; overflow-y: auto; padding: 12px; font-size: 13px; line-height: 1.9; color: #303133; white-space: pre-wrap; }

.view-meta { display: flex; flex-wrap: wrap; gap: 18px; font-size: 13px; color: #303133; margin-bottom: 8px; }
.view-meta label { color: #909399; margin-right: 6px; }
.view-count { font-size: 14px; font-weight: 600; margin: 12px 0 8px; }
.path { color: #606266; font-size: 12px; }

/* ---------------------------------------------------------------- 切片弹层 */
.sl-wrap { min-height: 240px; }
.sl-sig { font-size: 12px; color: #909399; margin-bottom: 6px; }
.sl-diag {
  font-size: 14px;
  color: #303133;
  background: #f4f8ff;
  border-left: 3px solid #409eff;
  padding: 8px 12px;
  border-radius: 4px;
  margin-bottom: 12px;
}
.sl-bar { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-bottom: 10px; }
.sl-bar .lbl { font-size: 13px; color: #606266; }
.sl-basis { font-size: 12px; color: #c0c4cc; margin: -4px 0 12px 2px; }
.opt-why { font-size: 12px; color: #a8abb2; }
.sl-sec { margin-top: 8px; }
.sl-title { font-size: 14px; font-weight: 600; color: #303133; margin-bottom: 8px; }
.sl-slices { padding: 6px 12px 10px 42px; background: #fcfcfd; }
.sl-slice { display: flex; gap: 10px; font-size: 12px; line-height: 1.8; color: #606266; }
.sl-slice .no { width: 34px; color: #c0c4cc; flex: none; }
.sl-slice .ct { width: 54px; color: #a8abb2; flex: none; }
.sl-slice .pv { flex: 1; min-width: 0; color: #909399; }
/* 「展开全文」做成行内小链接，不做按钮：它只是把这一行补全，不是一步操作 */
.sl-slice .pv-more {
  flex: none;
  align-self: flex-start;
  margin-top: 3px;
  padding: 0;
  border: none;
  background: none;
  color: #409eff;
  font-size: 12px;
  cursor: pointer;
}
.sl-slice .pv-more:hover { text-decoration: underline; }
.full-text { max-height: 62vh; overflow-y: auto; font-size: 13px; line-height: 1.9; color: #303133; white-space: pre-wrap; }
.sl-sum {
  margin: 12px 0 8px;
  font-size: 13px;
  color: #303133;
  background: #fafafa;
  border-radius: 4px;
  padding: 8px 12px;
}
.sl-sum b { color: #409eff; }
</style>
