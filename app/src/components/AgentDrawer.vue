<template>
  <el-drawer v-model="open" size="900px" :title="title" @open="load">
    <div v-loading="loading">
      <div class="wf-head">
        <div class="wf-line">
          <span class="lbl">任务完成</span>
          <el-checkbox-group v-model="form.exits" class="exits">
            <el-checkbox v-for="e in options.exitOptions" :key="e" :value="e">{{ e }}</el-checkbox>
          </el-checkbox-group>
          <span class="hint">命中任一条即正常收尾</span>
        </div>
        <div class="wf-line">
          <span class="lbl">强制止损</span>
          <span class="lbl sub">最多</span>
          <el-input-number v-model="form.maxRounds" :min="1" :max="10" size="small" controls-position="right" style="width: 96px" />
          <span class="unit">圈</span>
          <span class="sep"></span>
          <span class="lbl sub">总耗时</span>
          <el-input-number v-model="form.timeoutSeconds" :min="30" :max="600" :step="10" size="small" controls-position="right" style="width: 110px" />
          <span class="unit">秒</span>
          <span class="sep"></span>
          <span class="lbl sub">连续模型失败</span>
          <el-input-number v-model="form.maxLlmFailures" :min="1" :max="10" size="small" controls-position="right" style="width: 96px" />
          <span class="unit">次</span>
          <span class="grow"></span>
          <el-button size="small" type="primary" :loading="saving" @click="saveWorkflow">保存</el-button>
          <el-button size="small" @click="resetWorkflow">恢复默认</el-button>
        </div>
        <div class="wf-line">
          <span class="lbl">未命中回复</span>
          <el-input
            v-model="form.fallbackReply"
            size="small"
            maxlength="300"
            show-word-limit
            class="fb"
            placeholder="患者说的和本病无关时，回给他看的这一句"
          />
        </div>
      </div>

      <div v-for="g in groups" :key="g.stage" class="stage">
        <div class="stage-head">
          <span class="stage-name">{{ g.stage }}</span>
          <span class="stage-tip">{{ stageTip(g.stage) }}</span>
        </div>

        <div v-for="(s, i) in g.steps" :key="s.id" class="step" :class="{ off: s.status === 0 }">
          <div class="step-row" @click="expand(s.id)">
            <span class="idx">{{ i + 1 }}</span>
            <span class="name">{{ s.name }}</span>
            <el-tag size="small" :type="typeTag(s.stepType)" effect="plain">{{ s.stepType }}</el-tag>
            <span class="grow"></span>
            <span class="meta">{{ s.stepType === '模型' ? s.model || '未设模型' : '—' }}</span>
            <el-switch
              :model-value="s.status"
              :active-value="1"
              :inactive-value="0"
              size="small"
              @click.stop
              :before-change="() => toggleStep(s)"
            />
            <el-icon class="arrow"><ArrowDown v-if="expanded === s.id" /><ArrowRight v-else /></el-icon>
          </div>

          <div v-if="expanded === s.id" class="step-body">
            <div class="row">
              <span class="lbl">类型</span>
              <el-select v-model="s.stepType" size="small" style="width: 110px" @change="saveStep(s)">
                <el-option v-for="t in options.stepTypes" :key="t" :label="t" :value="t" />
              </el-select>
              <template v-if="s.stepType === '模型'">
                <span class="lbl">模型</span>
                <el-input v-model="s.model" size="small" style="width: 160px" placeholder="如 deepseek-chat" @blur="saveStep(s)" />
                <span class="lbl">温度</span>
                <el-input-number v-model="s.temperature" :min="0" :max="2" :step="0.1" size="small" controls-position="right" style="width: 100px" @change="saveStep(s)" />
                <span class="lbl">最大输出</span>
                <el-input-number v-model="s.maxTokens" :min="1" :max="32000" size="small" controls-position="right" style="width: 110px" @change="saveStep(s)" />
              </template>
              <span class="lbl">出错</span>
              <el-select v-model="s.failMode" size="small" style="width: 90px" @change="saveStep(s)">
                <el-option v-for="m in options.failModes" :key="m" :label="m" :value="m" />
              </el-select>
            </div>

            <div v-if="s.params && s.params.length" class="row params">
              <span class="lbl">参数</span>
              <div class="kv">
                <div v-for="(p, pi) in s.params" :key="pi" class="kv-row">
                  <el-input v-model="p.k" size="small" class="kv-k" @blur="saveStep(s)" />
                  <el-input v-model="p.v" size="small" class="kv-v" @blur="saveStep(s)" />
                  <el-button link type="danger" size="small" @click="s.params.splice(pi, 1); saveStep(s)">删</el-button>
                </div>
                <el-button link type="primary" size="small" @click="s.params.push({ k: '', v: '' })">加参数</el-button>
              </div>
            </div>

            <div class="prompts">
            <div class="prompts-head">
              <span class="lbl">提示词 {{ s.prompts.length }} 条</span>
              <el-button link type="primary" size="small" :icon="Plus" @click="openPrompt(s, null)">新增</el-button>
              <span class="grow"></span>
              <el-button
                v-if="s.stepType === '模型' || s.prompts.length"
                link
                type="primary"
                size="small"
                :icon="VideoPlay"
                @click="openPreview(s)"
              >试运行</el-button>
            </div>
              <div v-for="p in s.prompts" :key="p.id" class="prompt" :class="{ off: p.status === 0 }">
                <div class="prompt-head">
                  <span class="prompt-name">{{ p.name || '未命名' }}</span>
                  <span class="grow"></span>
                  <el-switch
                    :model-value="p.status"
                    :active-value="1"
                    :inactive-value="0"
                    size="small"
                    :before-change="() => togglePrompt(p)"
                  />
                  <el-button link type="primary" size="small" @click="openPrompt(s, p)">编辑</el-button>
                  <el-button link type="danger" size="small" @click="removePrompt(s, p)">删除</el-button>
                </div>
                <div class="prompt-body">{{ p.content }}</div>
              </div>
              <div v-if="!s.prompts.length" class="empty">—</div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <el-dialog
      v-model="pd.visible"
      :title="pd.title"
      width="760px"
      :close-on-click-modal="false"
      append-to-body
    >
      <el-alert v-if="pd.error" :title="pd.error" type="error" show-icon :closable="false" class="dlg-err" />
      <el-form label-width="72px" @submit.prevent>
        <el-form-item label="名称">
          <el-input v-model="pf.name" maxlength="50" placeholder="如 系统提示词" />
        </el-form-item>
        <el-form-item label="可用值">
          <div class="ph-list">
            <el-tag
              v-for="ph in pd.placeholders"
              :key="ph"
              size="small"
              class="ph"
              @click="insert(ph)"
            >{{ ph }}</el-tag>
          </div>
        </el-form-item>
        <el-form-item label="内容">
          <div class="skel-row">
            <span class="hint">按五要素写：角色 / 指令 / 约束 / 示例 / 输出格式</span>
            <el-button link type="primary" size="small" @click="insertSkeleton">插入骨架</el-button>
          </div>
          <el-input ref="contentRef" v-model="pf.content" type="textarea" :rows="12" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="pd.visible = false">取消</el-button>
        <el-button type="primary" :loading="pd.saving" @click="submitPrompt">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="pv.visible"
      :title="`试运行 · ${pv.stepName}`"
      width="880px"
      :close-on-click-modal="false"
      append-to-body
    >
      <div class="pv-row">
        <el-input v-model="pv.input" size="small" placeholder="填一句患者原话，会替换掉 {{患者原话}}；其余占位符用示例值" />
        <el-button type="primary" size="small" :loading="pv.running" @click="runPreview">跑一次</el-button>
      </div>
      <el-alert v-if="pv.error" :title="pv.error" type="error" show-icon :closable="false" class="dlg-err" />
      <div v-if="pv.rendered" class="pv-cols">
        <div class="pv-col">
          <div class="pv-title">发给模型的完整文本</div>
          <pre class="pv-box">{{ pv.rendered }}</pre>
        </div>
        <div class="pv-col">
          <div class="pv-title">
            模型回答
            <span v-if="pv.model" class="pv-meta">{{ pv.model }} · {{ pv.ms }}ms</span>
          </div>
          <pre class="pv-box">{{ pv.output || '（等模型返回）' }}</pre>
        </div>
      </div>
    </el-dialog>
  </el-drawer>
</template>

<script setup>
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowRight, Plus, VideoPlay } from '@element-plus/icons-vue'
import { agentApi } from '../api/request.js'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  intentId: { type: Number, default: null },
  intentName: { type: String, default: '' }
})
const emit = defineEmits(['update:modelValue'])

const open = computed({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v)
})

const loading = ref(false)
const saving = ref(false)
const expanded = ref(null)
const steps = ref([])
const options = reactive({ stages: [], stepTypes: [], failModes: [], exitOptions: [] })
const form = reactive({ maxRounds: 5, exits: [], timeoutSeconds: 120, maxLlmFailures: 3, fallbackReply: '' })

const DEFAULTS = { maxRounds: 5, timeoutSeconds: 120, maxLlmFailures: 3 }

function fillForm(vo) {
  form.maxRounds = vo.maxRounds ?? DEFAULTS.maxRounds
  form.exits = (vo.exitConditions || '').split(',').filter(Boolean)
  form.timeoutSeconds = vo.timeoutSeconds ?? DEFAULTS.timeoutSeconds
  form.maxLlmFailures = vo.maxLlmFailures ?? DEFAULTS.maxLlmFailures
  form.fallbackReply = vo.fallbackReply || ''
}

const title = computed(() => `${props.intentName || '意图'} · 工作流`)

const groups = computed(() =>
  options.stages.map((stage) => ({
    stage,
    steps: steps.value.filter((s) => s.stage === stage)
  }))
)

function stageTip(stage) {
  if (stage === '入口') return '每次会话只跑一次'
  if (stage === '循环') return `每条患者回答跑一圈，最多 ${form.maxRounds} 圈`
  return '信息够了或止损触发才跑'
}

function typeTag(t) {
  if (t === '模型') return 'primary'
  if (t === '查表') return 'success'
  if (t === '规则') return 'warning'
  if (t === '输出') return 'info'
  return ''
}

function parseParams(raw) {
  if (!raw) return []
  try {
    const obj = JSON.parse(raw)
    return Object.keys(obj).map((k) => ({ k, v: String(obj[k]) }))
  } catch {
    return []
  }
}

function buildParams(list) {
  const obj = {}
  for (const p of list || []) {
    if (!p.k.trim()) continue
    const v = p.v.trim()
    if (v === 'true') obj[p.k.trim()] = true
    else if (v === 'false') obj[p.k.trim()] = false
    else if (v !== '' && !Number.isNaN(Number(v))) obj[p.k.trim()] = Number(v)
    else obj[p.k.trim()] = v
  }
  return Object.keys(obj).length ? JSON.stringify(obj) : ''
}

async function load() {
  if (!props.intentId) return
  loading.value = true
  try {
    if (!options.stages.length) Object.assign(options, await agentApi.options())
    const vo = await agentApi.get(props.intentId)
    fillForm(vo)
    steps.value = (vo.steps || []).map((s) => ({ ...s, params: parseParams(s.params) }))
    if (!expanded.value && steps.value.length) expanded.value = steps.value[0].id
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    loading.value = false
  }
}

watch(
  () => props.intentId,
  () => {
    expanded.value = null
    if (props.modelValue) load()
  }
)

function expand(id) {
  expanded.value = expanded.value === id ? null : id
}

async function saveWorkflow() {
  if (!form.exits.length) {
    ElMessage.warning('任务完成口径至少要留一条，否则流程永远不会正常收尾')
    return
  }
  saving.value = true
  try {
    const vo = await agentApi.save(props.intentId, {
      maxRounds: form.maxRounds,
      exitConditions: form.exits.join(','),
      timeoutSeconds: form.timeoutSeconds,
      maxLlmFailures: form.maxLlmFailures,
      fallbackReply: form.fallbackReply
    })
    fillForm(vo)
    ElMessage.success('已保存')
  } catch (e) {
    ElMessage.error(e.message)
  } finally {
    saving.value = false
  }
}

async function resetWorkflow() {
  try {
    await ElMessageBox.confirm('恢复默认会删掉已改的步骤和提示词，确定吗？', '恢复默认', {
      type: 'warning',
      confirmButtonText: '恢复',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    const vo = await agentApi.reset(props.intentId)
    fillForm(vo)
    steps.value = (vo.steps || []).map((s) => ({ ...s, params: parseParams(s.params) }))
    expanded.value = steps.value.length ? steps.value[0].id : null
    ElMessage.success('已恢复默认')
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function toggleStep(s) {
  const next = s.status === 1 ? 0 : 1
  try {
    await agentApi.updateStep(s.id, { status: next })
    s.status = next
    ElMessage.success(next === 1 ? '已启用' : '已停用')
    return true
  } catch (e) {
    ElMessage.error(e.message)
    return false
  }
}

async function saveStep(s) {
  try {
    await agentApi.updateStep(s.id, {
      stepType: s.stepType,
      model: s.model || '',
      temperature: s.temperature,
      maxTokens: s.maxTokens,
      failMode: s.failMode,
      params: buildParams(s.params)
    })
  } catch (e) {
    ElMessage.error(e.message)
  }
}

// ------------------------------------------------------------------ 试运行

const pv = reactive({ visible: false, stepId: null, stepName: '', input: '', running: false, error: '', rendered: '', output: '', model: '', ms: 0 })

function openPreview(step) {
  pv.stepId = step.id
  pv.stepName = step.name
  pv.error = ''
  pv.rendered = ''
  pv.output = ''
  pv.ms = 0
  pv.model = ''
  pv.visible = true
}

async function runPreview() {
  pv.running = true
  pv.error = ''
  try {
    const vo = await agentApi.preview(pv.stepId, { input: pv.input })
    pv.rendered = vo.rendered
    pv.output = vo.output
    pv.model = vo.model
    pv.ms = vo.ms
  } catch (e) {
    pv.error = e.message
  } finally {
    pv.running = false
  }
}

// ------------------------------------------------------------------ 提示词

const contentRef = ref()
const pd = reactive({ visible: false, title: '', saving: false, error: '', stepId: null, promptId: null, placeholders: [] })
const pf = reactive({ name: '', content: '' })

function openPrompt(step, prompt) {
  pd.error = ''
  pd.stepId = step.id
  pd.promptId = prompt ? prompt.id : null
  pd.title = prompt ? '编辑提示词' : '新增提示词'
  pd.placeholders = step.placeholders || []
  pf.name = prompt ? prompt.name || '' : ''
  pf.content = prompt ? prompt.content || '' : ''
  pd.visible = true
}

async function insert(ph) {
  const el = contentRef.value?.textarea
  if (!el) {
    pf.content += ph
    return
  }
  const start = el.selectionStart ?? pf.content.length
  const end = el.selectionEnd ?? start
  pf.content = pf.content.slice(0, start) + ph + pf.content.slice(end)
  await nextTick()
  el.focus()
  el.setSelectionRange(start + ph.length, start + ph.length)
}

async function insertSkeleton() {
  const block = [
    '# 角色',
    '你是一位……（这个模型扮演谁，带一点经验背景）',
    '',
    '# 指令',
    '……（具体要干什么，一句话说清）',
    '',
    '# 约束',
    '- 只能从给定范围里选，不许自造',
    '- 信息不足时按约定输出，不许猜',
    '- 不得编造原文里没有的信息',
    '',
    '# 示例',
    '输入：""',
    '输出：',
    '',
    '# 输出格式',
    '只输出以下内容，不要包含任何解释：'
  ].join('\n')
  if (pf.content.trim()) {
    try {
      await ElMessageBox.confirm('内容不为空，骨架会追加到末尾，确定吗？', '插入骨架', {
        type: 'info',
        confirmButtonText: '插入',
        cancelButtonText: '取消'
      })
    } catch {
      return
    }
    pf.content = `${pf.content}\n\n${block}`
  } else {
    pf.content = block
  }
}

async function submitPrompt() {
  if (!pf.content.trim()) {
    pd.error = '内容不能为空'
    return
  }
  pd.saving = true
  pd.error = ''
  const payload = { name: pf.name.trim(), content: pf.content }
  try {
    if (pd.promptId) {
      await agentApi.updatePrompt(pd.promptId, payload)
    } else {
      await agentApi.addPrompt(pd.stepId, payload)
    }
    pd.visible = false
    ElMessage.success('已保存')
    await load()
  } catch (e) {
    pd.error = e.message
  } finally {
    pd.saving = false
  }
}

async function togglePrompt(p) {
  const next = p.status === 1 ? 0 : 1
  try {
    await agentApi.updatePrompt(p.id, { content: p.content, name: p.name, status: next })
    p.status = next
    return true
  } catch (e) {
    ElMessage.error(e.message)
    return false
  }
}

async function removePrompt(step, p) {
  try {
    await ElMessageBox.confirm(`确定删除提示词「${p.name || '未命名'}」吗？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return
  }
  try {
    await agentApi.removePrompt(p.id)
    ElMessage.success('已删除')
    await load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}
</script>

<style scoped>
.wf-head {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-bottom: 14px;
  border-bottom: 1px solid #ebeef5;
  margin-bottom: 4px;
}

.wf-line {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.hint {
  font-size: 12px;
  color: #909399;
}

.skel-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}

.sub {
  color: #909399;
}

.unit {
  font-size: 13px;
  color: #606266;
  margin-left: -4px;
}

.sep {
  width: 1px;
  height: 16px;
  background: #e4e7ed;
  margin: 0 4px;
}

.fb {
  flex: 1;
  min-width: 320px;
}

.lbl {
  font-size: 13px;
  color: #606266;
}

.exits {
  display: flex;
  gap: 4px;
}

.stage {
  margin-top: 18px;
}

.stage-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 8px;
}

.stage-name {
  font-size: 14px;
  font-weight: 600;
  color: #303133;
}

.stage-tip {
  font-size: 12px;
  color: #a8abb2;
}

.step {
  border: 1px solid #ebeef5;
  border-radius: 4px;
  margin-bottom: 8px;
}

.step.off {
  opacity: 0.55;
}

.step-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 12px;
  cursor: pointer;
}

.step-row:hover {
  background: #fafafa;
}

.idx {
  width: 18px;
  font-size: 12px;
  color: #a8abb2;
  text-align: center;
}

.name {
  font-size: 13px;
  color: #303133;
}

.grow {
  flex: 1;
}

.meta {
  font-size: 12px;
  color: #909399;
}

.arrow {
  color: #a8abb2;
}

.step-body {
  border-top: 1px solid #f2f4f7;
  padding: 12px;
  background: #fcfcfd;
}

.row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}

.params {
  align-items: flex-start;
}

.kv {
  flex: 1;
}

.kv-row {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}

.kv-k {
  width: 160px;
}

.kv-v {
  width: 180px;
}

.prompts-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}

.prompt {
  border: 1px solid #ebeef5;
  border-radius: 4px;
  background: #fff;
  padding: 8px 10px;
  margin-bottom: 6px;
}

.prompt.off {
  opacity: 0.55;
}

.prompt-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.prompt-name {
  font-size: 12px;
  font-weight: 600;
  color: #606266;
}

.prompt-body {
  margin-top: 6px;
  font-size: 12px;
  color: #909399;
  white-space: pre-wrap;
  line-height: 1.6;
  max-height: 86px;
  overflow: hidden;
}

.empty {
  font-size: 12px;
  color: #c0c4cc;
}

.ph-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.ph {
  cursor: pointer;
}

.dlg-err {
  margin-bottom: 14px;
}

.pv-row {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
}

.pv-cols {
  display: flex;
  gap: 12px;
}

.pv-col {
  flex: 1;
  min-width: 0;
}

.pv-title {
  font-size: 12px;
  color: #606266;
  margin-bottom: 6px;
}

.pv-meta {
  color: #a8abb2;
  margin-left: 6px;
}

.pv-box {
  margin: 0;
  padding: 10px;
  height: 340px;
  overflow: auto;
  background: #fafafa;
  border: 1px solid #ebeef5;
  border-radius: 4px;
  font-size: 12px;
  line-height: 1.6;
  color: #303133;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>
