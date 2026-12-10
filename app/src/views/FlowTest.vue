<template>
  <div class="flow-test">
    <div class="head">
      <div>
        <h2>问诊流程（新）</h2>
        <p class="sub">
          判意图 → 认症状 → 定病 → 定证型 → 结论。模型只出问句，证型由本地按证据算。
          <span v-if="meta"> 当前词表 {{ meta.symptomCount }} 条、病库 {{ meta.diseaseCount }} 个。</span>
        </p>
      </div>
      <el-button @click="reset">重开一次</el-button>
    </div>

    <div class="chat">
      <div v-for="(t, i) in turns" :key="i" :class="['bubble', t.role]">
        <div class="who">{{ t.role === 'patient' ? '患者' : '助手' }}</div>
        <div class="text">{{ t.text }}</div>
      </div>
      <el-empty v-if="!turns.length" description="在下面说一句，比如「我流鼻涕了」" :image-size="70" />
    </div>

    <div v-if="ask" class="ask">
      <div class="q">{{ ask.question }}</div>
      <div class="opts">
        <el-button
          v-for="o in ask.options"
          :key="o.key"
          :type="o.none || o.unknown ? 'info' : 'primary'"
          :plain="o.none || o.unknown"
          @click="pick(o.key)"
        >{{ o.text }}</el-button>
      </div>
    </div>

    <div v-if="stage === 'RESULT' && result" class="result">
      <pre>{{ result.text }}</pre>
    </div>

    <div v-if="!ask && stage !== 'RESULT'" class="input">
      <el-input
        v-model="draft"
        placeholder="说一句，比如「我流鼻涕了」"
        @keyup.enter="send"
        :disabled="sending"
      />
      <el-button type="primary" :loading="sending" @click="send">发送</el-button>
    </div>

    <el-collapse v-if="trace.length || pool.length" class="trace">
      <el-collapse-item title="链路留痕（患者端不显示）" name="1">
        <div v-if="picked.length" class="row"><b>已认症状</b>{{ picked.join('、') }}</div>
        <div v-if="pool.length" class="row"><b>当前候选</b>{{ pool.join(' / ') }}</div>
        <div v-for="(t, i) in trace" :key="i" class="row">{{ t }}</div>
        <div v-if="ask && ask.rejects && ask.rejects.length" class="row warn">
          <b>校验拦下</b>{{ ask.rejects.join('；') }}
        </div>
      </el-collapse-item>
    </el-collapse>

    <el-collapse v-if="ragCalls.length" class="trace llm">
      <el-collapse-item :title="`召回记录（这一次问诊从资料库捞了 ${ragCalls.length} 次）`" name="1">
        <p class="llm-tip">
          每一次「认症状」之前都先按患者原话召回教材原文，这里留的是全过程：
          捞到哪几段、每段粗排怎么打的分、最后是被留下、被重排筛掉，还是粗排太靠后没送去重排。
          结论不对时先看这里 —— 池子里就没有对的原文是补库的事，有却被筛掉是提示词的事。
        </p>
        <div v-for="r in ragCalls" :key="r.no" class="call">
          <div class="call-h">
            <span class="no">召回 {{ r.no }}</span>
            <span class="purpose">{{ r.query }}</span>
            <span class="ms">捞 {{ r.recalled }} 条 · 进模型 {{ keptCount(r) }} 段 · {{ r.ms }} ms</span>
          </div>
          <div v-if="(r.matchedTerms || []).length" class="rag-meta">
            BM25 拆出的词：{{ r.matchedTerms.join('、') }}
          </div>
          <div v-if="r.note" class="note">{{ r.note }}</div>
          <div v-for="(g, gi) in r.segs" :key="g.chunkId" class="seg" :class="g.state">
            <div class="seg-line">
              <span class="seg-i">{{ gi + 1 }}</span>
              <span class="seg-src">
                <b>{{ g.baseName || '（无书名）' }}</b>
                <span class="seg-path">{{ g.sectionPath || g.categoryName || '' }}</span>
              </span>
              <span class="seg-score">{{ g.coarseScore.toFixed(3) }}</span>
              <span v-if="routeName(g)" class="seg-route" :class="routeCls(g)">{{ routeName(g) }}</span>
              <span class="seg-state" :class="g.state">{{ stateName(g.state) }}</span>
              <button class="cp" @click="toggleSeg(r.no + ':' + g.chunkId)">
                {{ openedSeg[r.no + ':' + g.chunkId] ? '收起' : '原文' }}
              </button>
            </div>
            <div class="seg-fac">
              名次 {{ g.recallRank }}
              <template v-if="g.denseRank != null || g.bm25Rank != null">
                (向量 {{ g.denseRank == null ? '—' : g.denseRank }} / 关键词
                {{ g.bm25Rank == null ? '—' : g.bm25Rank }})
              </template>
              · 融合 {{ g.rrf.toFixed(2) }} · 实词 {{ g.termHit.toFixed(2) }}
              · 类型 {{ g.catPrior.toFixed(2) }} · 集中 {{ g.topicSupport.toFixed(2) }}
              <template v-if="g.llmRank"> · 重排第 {{ g.llmRank }} 位</template>
            </div>
            <pre v-show="openedSeg[r.no + ':' + g.chunkId]" class="io-b">{{ g.text }}</pre>
          </div>
        </div>
      </el-collapse-item>
    </el-collapse>

    <el-collapse v-if="llmCalls.length" class="trace llm">
      <el-collapse-item :title="`模型往来（这一次问诊调了 ${llmCalls.length} 次模型${tokenTotal ? `，共 ${tokenTotal} token` : ''}）`" name="1">
        <p class="llm-tip">
          发出去的是完整提示词，拿回来的是模型原文（没清洗过）。看三处最有用：
          提示词里有没有把候选切片喂进去、返回有没有多吐话导致解析失败、校验那行把什么丢掉了。
          右边是两个方向的 token —— 输入通常远大于输出，因为提示词里塞着整段教材。
        </p>
        <div v-for="c in llmCalls" :key="c.no" class="call">
          <div class="call-h">
            <span class="no">#{{ c.no }}</span>
            <span class="purpose">{{ c.purpose }}</span>
            <span class="ms">{{ c.ms }} ms</span>
            <span class="tk">{{ tk(c) }}</span>
            <button class="cp" @click="copyCall(c)">复制</button>
          </div>
          <div class="io">
            <div class="io-h">发出去</div>
            <pre class="io-b">{{ c.prompt }}</pre>
          </div>
          <div class="io">
            <div class="io-h">拿回来</div>
            <pre class="io-b">{{ c.response || '（空）' }}</pre>
          </div>
          <div v-if="c.note" class="note">校验：{{ c.note }}</div>
          <div class="usage">{{ usageLine(c) }}</div>
        </div>
      </el-collapse-item>
    </el-collapse>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { flowDebugApi } from '../api/request'

const sessionId = ref('')
const turns = ref([])
const ask = ref(null)
const result = ref(null)
const stage = ref('')
const trace = ref([])
const picked = ref([])
const pool = ref([])
const llmCalls = ref([])
const ragCalls = ref([])
const openedSeg = ref({})
const draft = ref('')
const sending = ref(false)
const meta = ref(null)

onMounted(async () => {
  try {
    meta.value = await flowDebugApi.meta()
  } catch (e) {
    /* 数据规模取不到不影响用 */
  }
})

function apply(vo) {
  sessionId.value = vo.sessionId
  turns.value = vo.turns || []
  ask.value = vo.ask
  result.value = vo.result
  stage.value = vo.stage
  trace.value = vo.trace || []
  picked.value = vo.picked || []
  pool.value = (vo.syndromePool && vo.syndromePool.length) ? vo.syndromePool : (vo.diseasePool || [])
  // 调试入口每次回的都是整份快照，模型往来也是累计的，直接覆盖不用拼
  llmCalls.value = vo.llmCalls || []
  ragCalls.value = vo.ragCalls || []
}

function keptCount(r) {
  return (r.segs || []).filter((g) => g.state === 'kept').length
}

function stateName(state) {
  if (state === 'kept') return '留下'
  if (state === 'cut') return '重排筛掉'
  if (state === 'over') return '超上限'
  return '未进重排'
}

/** 这一段是谁带进来的：两路都捞到 = 最可靠；单路独占要看是哪一路 */
function routeName(g) {
  if (g.denseRank != null && g.bm25Rank != null) return '双路'
  if (g.denseRank != null) return '向量'
  if (g.bm25Rank != null) return '关键词'
  return ''
}
function routeCls(g) {
  if (g.denseRank != null && g.bm25Rank != null) return 'both'
  return g.denseRank != null ? 'dense' : 'bm25'
}

function toggleSeg(key) {
  openedSeg.value = { ...openedSeg.value, [key]: !openedSeg.value[key] }
}

/** 一条调用的用量：输入→输出。没返回就明说，不填 0 冒充「没花」 */
function tk(c) {
  if (!c || c.totalTokens == null || c.totalTokens < 0) return '用量未返回'
  return `${c.promptTokens} → ${c.completionTokens} tok`
}

function usageLine(c) {
  const model = c.model ? `模型 ${c.model} · ` : ''
  if (c.totalTokens == null || c.totalTokens < 0) {
    return `${model}服务商这一次没返回用量`
  }
  return `${model}输入 ${c.promptTokens} token · 输出 ${c.completionTokens} token · 合计 ${c.totalTokens}`
}

const tokenTotal = computed(() => {
  let sum = 0
  llmCalls.value.forEach((c) => {
    if (c.totalTokens != null && c.totalTokens >= 0) sum += c.totalTokens
  })
  return sum
})

/** 复制一条往返：贴到别处对照时，提示词和返回得在一起，分两次复制容易错位 */
async function copyCall(c) {
  const text = `#${c.no} ${c.purpose}（${c.ms}ms · ${c.totalTokens >= 0 ? `输入 ${c.promptTokens} / 输出 ${c.completionTokens} token` : '用量未返回'}）
———— 发出去 ————
${c.prompt}
———— 拿回来 ————
${c.response || '（空）'}
———— 校验 ————
${c.note || '（无）'}`
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('已复制这一条')
  } catch (e) {
    ElMessage.error('浏览器不让写剪贴板，手动选中复制吧')
  }
}

async function send() {
  const text = draft.value.trim()
  if (!text) return
  sending.value = true
  try {
    const vo = sessionId.value
      ? await flowDebugApi.answer(sessionId.value, { text })
      : await flowDebugApi.start({ text })
    draft.value = ''
    apply(vo)
  } catch (e) {
    ElMessage.error(e.message || '调用失败')
  } finally {
    sending.value = false
  }
}

async function pick(key) {
  if (!sessionId.value) return
  sending.value = true
  try {
    const vo = await flowDebugApi.answer(sessionId.value, { pick: key })
    apply(vo)
  } catch (e) {
    ElMessage.error(e.message || '调用失败')
  } finally {
    sending.value = false
  }
}

function reset() {
  if (sessionId.value) {
    flowDebugApi.drop(sessionId.value).catch(() => {})
  }
  sessionId.value = ''
  turns.value = []
  ask.value = null
  result.value = null
  stage.value = ''
  trace.value = []
  picked.value = []
  pool.value = []
  llmCalls.value = []
  ragCalls.value = []
  openedSeg.value = {}
  draft.value = ''
}
</script>

<style scoped>
.flow-test { padding: 20px 24px; max-width: 860px; }
.head { display: flex; justify-content: space-between; align-items: flex-start; margin-bottom: 16px; }
.head h2 { margin: 0 0 6px; font-size: 18px; }
.sub { margin: 0; color: #8a8f99; font-size: 13px; line-height: 1.6; }
.chat { border: 1px solid #ebeef5; border-radius: 8px; padding: 16px; min-height: 200px; max-height: 460px; overflow: auto; background: #fafbfc; }
.bubble { margin-bottom: 14px; }
.bubble .who { font-size: 12px; color: #9aa0a6; margin-bottom: 4px; }
.bubble .text { display: inline-block; padding: 9px 13px; border-radius: 8px; background: #fff; border: 1px solid #ebeef5; font-size: 14px; line-height: 1.7; white-space: pre-wrap; }
.bubble.patient { text-align: right; }
.bubble.patient .text { background: #409eff; color: #fff; border-color: #409eff; }
.ask { margin-top: 16px; }
.ask .q { font-size: 15px; margin-bottom: 10px; font-weight: 500; }
.opts { display: flex; flex-wrap: wrap; gap: 8px; }
.input { display: flex; gap: 8px; margin-top: 16px; }
.result { margin-top: 16px; background: #f6f8fa; border: 1px solid #ebeef5; border-radius: 8px; padding: 14px 16px; }
.result pre { margin: 0; white-space: pre-wrap; font-family: inherit; font-size: 14px; line-height: 1.8; }
.trace { margin-top: 18px; }
.trace .row { font-size: 12px; color: #6b7280; line-height: 1.9; }
.trace .row b { color: #303133; margin-right: 6px; }
.trace .warn { color: #e6a23c; }
/* 模型往来：提示词动辄上千字，一块块全铺开会顶出去，所以每块自己滚 */
.llm .llm-tip { margin: 0 0 12px; font-size: 12px; color: #8a8f99; line-height: 1.7; }
.llm .call { border: 1px solid #ebeef5; border-radius: 6px; padding: 10px 12px; margin-bottom: 12px; }
.llm .call-h { display: flex; align-items: center; gap: 10px; margin-bottom: 8px; }
.llm .no { font-family: ui-monospace, Menlo, monospace; font-size: 12px; color: #fff; background: #5b6b7c; border-radius: 4px; padding: 1px 6px; }
.llm .purpose { font-size: 13px; font-weight: 500; color: #303133; }
.llm .ms { font-size: 12px; color: #9aa0a6; }
.llm .cp { margin-left: auto; font-size: 12px; color: #409eff; background: none; border: none; cursor: pointer; padding: 0; }
.llm .io + .io { margin-top: 8px; }
.llm .io-h { font-size: 12px; color: #8a8f99; margin-bottom: 3px; }
.llm .io-b { margin: 0; max-height: 300px; overflow: auto; background: #fafbfc; border: 1px solid #f0f2f5; border-radius: 4px; padding: 8px 10px; font-family: ui-monospace, Menlo, monospace; font-size: 12px; line-height: 1.65; color: #444b55; white-space: pre-wrap; word-break: break-word; }
.llm .note { margin-top: 8px; font-size: 12px; color: #b8770f; background: #fdf6ec; border-radius: 4px; padding: 6px 10px; line-height: 1.6; }
.llm .tk { font-family: ui-monospace, Menlo, monospace; font-size: 11.5px; color: #5b7da8; }
.llm .usage { margin-top: 8px; font-family: ui-monospace, Menlo, monospace; font-size: 11.5px; color: #6b7280; }
.rag-meta { font-size: 12px; color: #8a8f99; margin-bottom: 8px; }
/* 召回候选：一行一段，留下的那几段底色提亮 */
.seg { border-bottom: 1px solid #f0f2f5; padding: 6px 0; }
.seg:last-child { border-bottom: none; }
.seg.kept { background: #f6fcf8; }
.seg-line { display: flex; align-items: center; gap: 8px; font-size: 12.5px; }
.seg-i { flex: none; width: 16px; text-align: right; font-family: ui-monospace, Menlo, monospace; font-size: 11.5px; color: #9aa0a6; }
.seg-src { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 1px; }
.seg-src b { font-weight: 600; color: #303133; }
.seg-path { font-size: 11.5px; color: #9aa0a6; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.seg-score { flex: none; font-family: ui-monospace, Menlo, monospace; font-size: 11.5px; color: #6b7280; }
.seg-state { flex: none; padding: 0 6px; border-radius: 3px; font-size: 11.5px; line-height: 18px; }
.seg-state.kept { background: #e8f7ef; color: #0f9960; }
.seg-state.cut { background: #fdecea; color: #c0392b; }
.seg-state.over { background: #fff7e6; color: #b8770f; }
.seg-state.below { background: #f2f3f5; color: #9aa0a6; }
/* 谁带进来的：单路独占才要警惕，双路都同意说明两路互证 */
.seg-route { flex: none; padding: 0 5px; border-radius: 3px; font-size: 11px; line-height: 17px; border: 1px solid transparent; }
.seg-route.both { background: #eaf2fd; color: #2f6fbb; border-color: #cfe1f8; }
.seg-route.dense { background: #eef7f2; color: #2e7d5b; border-color: #d3ebdf; }
.seg-route.bm25 { background: #fdf6ec; color: #b8770f; border-color: #f3e1c4; }
.seg-fac { margin: 3px 0 0 24px; font-family: ui-monospace, Menlo, monospace; font-size: 11.5px; color: #a3a9b1; line-height: 1.5; }
.seg .io-b { margin: 6px 0 2px 24px; max-height: 200px; }
</style>
