<template>
  <div class="page">
    <div class="page-head">
      <h2>问诊记录</h2>
      <div class="sub">
        每一次问诊走完的完整留痕：患者说了什么、系统按哪几步判成什么结论。
        进行中的记录也在里面——患者问到一半关掉页面的，往往比问完的更值得看。
      </div>
    </div>

    <div class="toolbar">
      <el-input
        v-model="keyword"
        placeholder="搜姓名、第一句原话、症状或证候"
        clearable
        style="width: 260px"
        :prefix-icon="Search"
        @keyup.enter="search"
        @clear="search"
      />
      <el-select v-model="status" placeholder="全部状态" clearable style="width: 130px" @change="search">
        <el-option label="进行中" value="进行中" />
        <el-option label="已完成" value="已完成" />
        <el-option label="患者重来" value="患者重来" />
      </el-select>
      <el-select v-model="certainty" placeholder="全部档位" clearable style="width: 130px" @change="search">
        <el-option label="确定" value="确定" />
        <el-option label="倾向" value="倾向" />
        <el-option label="候选" value="候选" />
        <el-option label="信息不足" value="信息不足" />
      </el-select>
      <el-button :icon="Refresh" @click="search">刷新</el-button>
    </div>

    <el-table v-loading="loading" :data="rows" border>
      <el-table-column label="发起时间" width="145">
        <template #default="{ row }">
          <span class="time">{{ fmt(row.createdAt) }}</span>
        </template>
      </el-table-column>

      <el-table-column label="问诊人" width="130">
        <template #default="{ row }">
          <span>{{ row.memberName || '未建档' }}</span>
          <span v-if="row.memberRelation" class="rel">{{ row.memberRelation }}</span>
        </template>
      </el-table-column>

      <el-table-column label="主诉" min-width="200" show-overflow-tooltip>
        <template #default="{ row }">
          <span>{{ row.chiefText || '—' }}</span>
          <el-tag v-if="row.chiefSymptom" size="small" type="info" effect="plain" class="sym">
            {{ row.chiefSymptom }}
          </el-tag>
        </template>
      </el-table-column>

      <el-table-column label="结论" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          <template v-if="row.syndromeName">
            <span>{{ row.syndromeName }}</span>
            <el-tag v-if="row.certainty" size="small" :type="certType(row.certainty)" effect="plain" class="sym">
              {{ row.certainty }}
            </el-tag>
          </template>
          <span v-else class="muted">还没出结论</span>
        </template>
      </el-table-column>

      <el-table-column prop="department" label="建议科室" width="110" show-overflow-tooltip />

      <el-table-column label="轮次" width="70" align="center">
        <template #default="{ row }">{{ row.rounds ?? 0 }}</template>
      </el-table-column>

      <!-- 一次问诊花多少 token：成本优化的排序依据，所以放在列表上而不是只在详情里 -->
      <el-table-column label="token" width="88" align="right">
        <template #default="{ row }">
          <span v-if="row.tokens > 0" class="tk">{{ row.tokens }}</span>
          <span v-else class="muted">—</span>
        </template>
      </el-table-column>

      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="statusType(row.status)" size="small" effect="plain">{{ row.status }}</el-tag>
        </template>
      </el-table-column>

      <el-table-column label="操作" width="130" align="center" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row)">看过程</el-button>
          <el-button link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>

      <template #empty>
        <div class="empty">还没有问诊记录。去患者端问一次，这里就会出现。</div>
      </template>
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

    <!-- 详情：一次问诊从头到尾。宽度取 min：后台窗口拉窄时抽屉跟着收，不横向溢出 -->
    <el-drawer v-model="detailOpen" :title="drawerTitle" size="min(680px, 92%)" destroy-on-close>
      <div v-if="detail" class="detail">
        <div class="meta">
          <div class="meta-row">
            <span class="k">问诊人</span>
            <span class="v">
              {{ detail.memberName || '未建档' }}
              <span v-if="detail.memberRelation" class="rel">{{ detail.memberRelation }}</span>
            </span>
          </div>
          <div class="meta-row">
            <span class="k">第一句</span>
            <span class="v">{{ detail.chiefText || '—' }}</span>
          </div>
          <div class="meta-row">
            <span class="k">停在</span>
            <span class="v">{{ detail.stopReason || '—' }}</span>
          </div>
          <div class="meta-row">
            <span class="k">轮次 / 链路</span>
            <span class="v">{{ detail.rounds }} 轮 · {{ detail.traceCount }} 步</span>
          </div>
          <!-- token 合计：成本优化的入口。分开列输入/输出 —— 问诊链路提示词里塞着整段教材，
               输入通常是输出的一两百倍，只看合计会误以为「让模型少说两句」能省钱 -->
          <div class="meta-row">
            <span class="k">模型消耗</span>
            <span class="v">
              <template v-if="tokenSum.total > 0">
                {{ tokenSum.total }} token（输入 {{ tokenSum.prompt }} / 输出 {{ tokenSum.completion }}）
                <span class="tk-hint">有效 {{ tokenSum.calls }} 次 · 平均 {{ Math.round(tokenSum.total / tokenSum.calls) }}/次</span>
              </template>
              <template v-else-if="(detail.llmCalls || []).length">服务商没返回用量</template>
              <template v-else>—</template>
            </span>
          </div>
        </div>

        <el-tabs v-model="tab" class="dtabs">
          <el-tab-pane label="对话回放" name="chat">
            <div class="chat">
              <div
                v-for="(b, i) in detail.bubbles"
                :key="i"
                class="brow"
                :class="b.role === 'patient' ? 'me' : 'doc'"
              >
                <div class="who-lbl">{{ b.role === 'patient' ? (detail.memberName || '患者') : '问诊助手' }}</div>
                <!-- 温馨提示卡片：引导语 + 逐条 + 收尾 -->
                <div v-if="b.kind === 'notice'" class="bub notice">
                  <div class="bub-t">{{ b.text }}</div>
                  <ul v-if="b.items && b.items.length" class="bub-ul">
                    <li v-for="(it, j) in b.items" :key="j">{{ it }}</li>
                  </ul>
                  <div v-if="b.tail" class="bub-tail">{{ b.tail }}</div>
                </div>
                <div v-else class="bub">
                  <template v-if="b.items && b.items.length">
                    <div v-for="(it, j) in b.items" :key="j">{{ it }}</div>
                  </template>
                  <template v-else>{{ b.text }}</template>
                </div>
              </div>
            </div>
          </el-tab-pane>

          <el-tab-pane label="工作流溯源" name="trace">
            <!-- 新流程留下的是「一步一句中文」，不是旧引擎那种节点表：
                 没有节点编号、没有毫秒，所以不再按列拆，逐行铺开。
                 以全角空格开头的行是某一步的细节（选项挂在谁身上、模型为什么这么问）。 -->
            <div class="tr-hint">
              每一步下面挂着「模型往返」的，点开就是这一步当时<b>发出去</b>的完整提示词和模型<b>拿回来</b>的原文，
              以及这次花了多少 token。没挂的说明这一步是本地判的，没花模型调用。<br />
              从资料库找依据的步骤还会多一条「<b>召回 #</b>」：点开是这个患者原话捞到的<b>全部段落</b>、
              每段粗排怎么打的分、最后是被留下、被重排筛掉，还是粗排太靠后没送去重排。
            </div>
            <el-table :data="detail.traces" size="small" border class="tbl">
              <el-table-column type="index" label="#" width="52" align="center" />
              <el-table-column label="这一步做了什么" min-width="320">
                <template #default="{ row, $index }">
                  <div class="tr-txt" :class="{ sub: isSubTrace(row) }">{{ row }}</div>

                  <!-- 召回记录：这一步如果是从资料库捞依据，就把「捞到了什么、筛掉了什么」铺开。
                       放在模型往返上面 —— 先看输入是从库里怎么来的，再看模型怎么答。 -->
                  <div v-for="r in ragsAt[$index] || []" :key="'r' + r.no" class="rc">
                    <div class="io-bar" @click="toggleRag(r.no)">
                      <span class="rc-tag">召回 #{{ r.no }}</span>
                      <span class="io-p">{{ r.query }}</span>
                      <span class="io-ms">捞 {{ r.recalled }} 条 · 进模型 {{ keptCount(r) }} 段 · {{ r.ms }} ms</span>
                      <span class="io-act">{{ openedRag[r.no] ? '收起' : '看召回池' }}</span>
                    </div>
                    <div v-show="openedRag[r.no]" class="rc-body">
                      <div class="rc-meta">
                        <span v-if="(r.matchedTerms || []).length">BM25 拆出的词：{{ r.matchedTerms.join('、') }}</span>
                        <span v-else-if="r.bm25Used">BM25 参与了，但没有词进词表（这个查询全靠语义召回）</span>
                        <span v-else>BM25 没参与（词表未就绪，这次只走语义召回）</span>
                      </div>
                      <div v-if="r.note" class="rc-note">{{ r.note }}</div>
                      <!-- 重排留的条数可能多于每轮上限，这时候要说清「留了几条、实际进了几条」，
                           不然窄条上的「进模型 4 段」和重排那句「留下 5 条」看着像打架 -->
                      <div v-if="overCount(r)" class="rc-meta">
                        重排共留下 {{ keptCount(r) + overCount(r) }} 条，按每轮上限取前
                        {{ keptCount(r) }} 条进模型，其余标「超上限」。
                      </div>

                      <div v-if="(r.segs || []).length" class="rc-list">
                        <div
                          v-for="(g, gi) in r.segs"
                          :key="g.chunkId"
                          class="rc-row"
                          :class="g.state"
                        >
                          <div class="rc-line">
                            <span class="rc-i">{{ gi + 1 }}</span>
                            <span class="rc-src">
                              <b>{{ g.baseName || '（无书名）' }}</b>
                              <span class="rc-path">{{ g.sectionPath || g.categoryName || '' }}</span>
                            </span>
                            <span class="rc-score">{{ g.coarseScore.toFixed(3) }}</span>
                            <span v-if="routeName(g)" class="rc-route" :class="routeCls(g)">
                              {{ routeName(g) }}
                            </span>
                            <span class="rc-state" :class="g.state">{{ stateName(g.state) }}</span>
                            <span class="rc-more" @click="toggleSeg(r.no + ':' + g.chunkId)">
                              {{ openedSeg[r.no + ':' + g.chunkId] ? '收起原文' : '原文' }}
                            </span>
                          </div>
                          <div class="rc-fac">
                            融合名次 {{ g.recallRank }}
                            <template v-if="g.denseRank != null || g.bm25Rank != null">
                              （向量 {{ g.denseRank == null ? '—' : g.denseRank }} / 关键词
                              {{ g.bm25Rank == null ? '—' : g.bm25Rank }}）
                            </template>
                            · 融合分 {{ g.rrf.toFixed(2) }}
                            · 实词命中 {{ g.termHit.toFixed(2) }}
                            · 类型先验 {{ g.catPrior.toFixed(2) }}
                            · 主题集中 {{ g.topicSupport.toFixed(2) }}
                            <template v-if="g.llmRank"> · 重排第 {{ g.llmRank }} 位</template>
                          </div>
                          <pre v-show="openedSeg[r.no + ':' + g.chunkId]" class="io-b">{{ g.text }}</pre>
                        </div>
                      </div>
                      <div v-else class="rc-empty">这次没捞出任何段落（库里没有对应内容，或向量库没起来）。</div>
                    </div>
                  </div>

                  <div v-for="c in callsAt[$index] || []" :key="c.no" class="io">
                    <div class="io-bar" @click="toggleCall(c.no)">
                      <span class="io-tag">模型 #{{ c.no }}</span>
                      <span class="io-p">{{ c.purpose }}</span>
                      <span class="io-ms">{{ c.ms }} ms</span>
                      <span class="io-tk">{{ tk(c) }}</span>
                      <span class="io-act">
                        {{ opened[c.no] ? '收起' : `发出去 ${(c.prompt || '').length} 字 / 拿回来 ${(c.response || '').length} 字` }}
                      </span>
                    </div>
                    <div v-show="opened[c.no]">
                      <div class="io-h">发出去</div>
                      <pre class="io-b">{{ c.prompt }}</pre>
                      <div class="io-h">拿回来</div>
                      <pre class="io-b">{{ c.response || '（空）' }}</pre>
                      <div class="io-usage">{{ usageLine(c) }}</div>
                      <div v-if="c.note" class="io-note">本地校验：{{ c.note }}</div>
                    </div>
                  </div>
                </template>
              </el-table-column>
            </el-table>
            <div v-if="!detail.traces.length" class="empty">这次没留下链路记录。</div>

            <!-- 挂不上步骤的往返：改动之前的旧记录没有 traceIndex，还有兜底话术那类
                 本来就没有对应步骤的调用。留在下面单独看，不至于丢。 -->
            <div v-if="orphanCalls.length" class="llm">
              <div class="llm-h">
                没挂上步骤的模型往返
                <span class="llm-n">共 {{ orphanCalls.length }} 次，点开看原文</span>
              </div>
              <el-collapse class="llm-list">
                <el-collapse-item
                  v-for="c in orphanCalls"
                  :key="c.no"
                  :name="c.no"
                  :title="`#${c.no}　${c.purpose}　${c.ms} ms　${tk(c)}`"
                >
                  <div class="io-h">发出去</div>
                  <pre class="io-b">{{ c.prompt }}</pre>
                  <div class="io-h">拿回来</div>
                  <pre class="io-b">{{ c.response || '（空）' }}</pre>
                  <div class="io-usage">{{ usageLine(c) }}</div>
                  <div v-if="c.note" class="io-note">本地校验：{{ c.note }}</div>
                </el-collapse-item>
              </el-collapse>
            </div>
            <div v-else-if="!(detail.llmCalls || []).length" class="empty">
              这条记录没有模型往来。改这一版之前的旧记录不会补，新跑的问诊都有。
            </div>
            <div v-if="orphanRags.length" class="empty">
              另有 {{ orphanRags.length }} 次召回没挂上步骤，内容在库里存着（记录生成时的链路较短）。
            </div>
          </el-tab-pane>

          <el-tab-pane label="结论" name="result">
            <template v-if="detail.result">
              <div class="res-head">
                <span class="res-name">{{ detail.result.syndromeName || '未给出证候' }}</span>
                <el-tag v-if="detail.result.certainty" :type="certType(detail.result.certainty)" effect="plain">
                  {{ detail.result.certainty }}
                </el-tag>
              </div>
              <div v-if="detail.result.certaintyText" class="res-line">{{ detail.result.certaintyText }}</div>
              <div v-if="detail.result.treatment" class="res-line">
                <b>治法</b>{{ detail.result.treatment }}
              </div>
              <div v-if="detail.result.department" class="res-line">
                <b>建议科室</b>{{ detail.result.department }}
              </div>

              <div v-if="detail.result.alert" class="alert-box">
                红旗中断：{{ (detail.result.alertItems || []).join('；') }}
              </div>

              <div v-if="detail.result.evidence && detail.result.evidence.length" class="block">
                <div class="block-t">判据</div>
                <div v-for="(e, i) in detail.result.evidence" :key="i" class="block-li">{{ e }}</div>
              </div>

              <div v-if="detail.result.careGood && detail.result.careGood.length" class="block">
                <div class="block-t">宜</div>
                <div v-for="(e, i) in detail.result.careGood" :key="i" class="block-li">{{ e }}</div>
              </div>

              <div v-if="detail.result.careBad && detail.result.careBad.length" class="block">
                <div class="block-t">忌</div>
                <div v-for="(e, i) in detail.result.careBad" :key="i" class="block-li">{{ e }}</div>
              </div>

              <div v-if="detail.result.urgent && detail.result.urgent.length" class="block">
                <div class="block-t">马上就医的情况</div>
                <div v-for="(e, i) in detail.result.urgent" :key="i" class="block-li">{{ e }}</div>
              </div>
            </template>
            <div v-else class="empty">这次还没走到出结论。</div>
          </el-tab-pane>
        </el-tabs>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import { recordApi } from '../api/request'

const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const loading = ref(false)
const keyword = ref('')
const status = ref('')
const certainty = ref('')

const detailOpen = ref(false)
const detail = ref(null)
const tab = ref('chat')

// 溯源表里每一行下面挂的模型往返，按 traceIndex 归到步骤上。
// 后端在「写完这行溯源」时才挂，所以下标不会因为中间插了重试行而错位。
const opened = ref({})
const callsAt = computed(() => {
  const map = {}
  const len = (detail.value?.traces || []).length
  ;(detail.value?.llmCalls || []).forEach((c) => {
    if (typeof c.traceIndex === 'number' && c.traceIndex >= 0 && c.traceIndex < len) {
      ;(map[c.traceIndex] = map[c.traceIndex] || []).push(c)
    }
  })
  return map
})
const orphanCalls = computed(() => {
  const len = (detail.value?.traces || []).length
  return (detail.value?.llmCalls || []).filter(
    (c) => !(typeof c.traceIndex === 'number' && c.traceIndex >= 0 && c.traceIndex < len)
  )
})
function toggleCall(no) {
  opened.value = { ...opened.value, [no]: !opened.value[no] }
}

// ---------------------------------------------------------------- 召回记录
// 和模型往返同一套挂载方式：后端在写完那行溯源时挂上 traceIndex。
const openedRag = ref({})
const openedSeg = ref({})
const ragsAt = computed(() => {
  const map = {}
  const len = (detail.value?.traces || []).length
  ;(detail.value?.ragCalls || []).forEach((r) => {
    if (typeof r.traceIndex === 'number' && r.traceIndex >= 0 && r.traceIndex < len) {
      ;(map[r.traceIndex] = map[r.traceIndex] || []).push(r)
    }
  })
  return map
})
function toggleRag(no) {
  openedRag.value = { ...openedRag.value, [no]: !openedRag.value[no] }
}
function toggleSeg(key) {
  openedSeg.value = { ...openedSeg.value, [key]: !openedSeg.value[key] }
}
const orphanRags = computed(() => {
  const len = (detail.value?.traces || []).length
  return (detail.value?.ragCalls || []).filter(
    (r) => !(typeof r.traceIndex === 'number' && r.traceIndex >= 0 && r.traceIndex < len)
  )
})
function keptCount(r) {
  return (r.segs || []).filter((g) => g.state === 'kept').length
}
function overCount(r) {
  return (r.segs || []).filter((g) => g.state === 'over').length
}
/** 四段去向必须分清：同样是「没留下」，改法完全不同 ——
    被重排筛掉要改提示词，粗排靠后要调权重，超出条数上限要调 topK */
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

// ---------------------------------------------------------------- token
/** 一条调用：输入→输出。服务商没返回就明说，不填 0 冒充「没花」 */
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
const tokenSum = computed(() => {
  const out = { prompt: 0, completion: 0, total: 0, calls: 0 }
  ;(detail.value?.llmCalls || []).forEach((c) => {
    if (c.totalTokens != null && c.totalTokens >= 0) {
      out.prompt += c.promptTokens || 0
      out.completion += c.completionTokens || 0
      out.total += c.totalTokens || 0
      out.calls += 1
    }
  })
  return out
})

const drawerTitle = computed(() => {
  if (!detail.value) return '问诊过程'
  return `${detail.value.memberName || '未建档'} · ${fmt(detail.value.createdAt)}`
})

async function load() {
  loading.value = true
  try {
    const r = await recordApi.list({
      keyword: keyword.value || undefined,
      status: status.value || undefined,
      certainty: certainty.value || undefined,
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
  try {
    detail.value = await recordApi.detail(row.id)
    opened.value = {}
    tab.value = 'chat'
    detailOpen.value = true
  } catch (e) {
    ElMessage.error(e.message)
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      '这条记录里有患者的原话和既往情况，删掉不能恢复。确认删除？',
      '删除问诊记录',
      { confirmButtonText: '删除', cancelButtonText: '算了', type: 'warning' }
    )
  } catch {
    return
  }
  try {
    await recordApi.remove(row.id)
    ElMessage.success('已删除')
    load()
  } catch (e) {
    ElMessage.error(e.message)
  }
}

/** 后端给的是 ISO 时间（2026-11-13T17:35:00），列表里只要到分钟 */
function fmt(t) {
  if (!t) return '—'
  return String(t).replace('T', ' ').slice(0, 16)
}

function statusType(s) {
  if (s === '已完成') return 'success'
  if (s === '患者重来') return 'info'
  return 'warning'
}

function certType(c) {
  if (c === '确定') return 'success'
  if (c === '倾向') return 'warning'
  if (c === '候选') return 'info'
  return 'danger'
}

/** 细节行以全角空格开头（后端约定的缩进），显示上退后一格、颜色降一档 */
function isSubTrace(line) {
  return typeof line === 'string' && line.charCodeAt(0) === 0x3000
}

onMounted(load)
</script>

<style scoped>
.time {
  font-size: 12px;
  color: #5b6169;
  font-variant-numeric: tabular-nums;
}

.rel {
  margin-left: 5px;
  font-size: 11px;
  color: #98a2b3;
}

.sym {
  margin-left: 6px;
}

.empty {
  padding: 26px 0;
  text-align: center;
  color: #a8aeb8;
  font-size: 13px;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 14px;
}

/* ---------------- 详情 ---------------- */
.detail {
  padding: 0 4px 20px;
}

.meta {
  background: #f7f9f7;
  border: 1px solid #e8ede8;
  border-radius: 8px;
  padding: 12px 14px;
  margin-bottom: 14px;
}

.meta-row {
  display: flex;
  gap: 12px;
  font-size: 13px;
  line-height: 1.9;
}

.meta-row .k {
  width: 76px;
  color: #8b9099;
  flex-shrink: 0;
}

.meta-row .v {
  color: #2b323a;
  word-break: break-all;
}

.dtabs {
  margin-top: 4px;
}

.chat {
  padding-right: 6px;
}

.brow {
  margin-bottom: 14px;
}

.brow .who-lbl {
  font-size: 11px;
  color: #a0a6b0;
  margin-bottom: 4px;
}

.brow.me {
  text-align: right;
}

.brow.me .bub {
  display: inline-block;
  text-align: left;
  background: #5f8468;
  color: #fff;
  border-radius: 3px 14px 14px 14px;
  padding: 9px 13px;
  max-width: 82%;
  font-size: 13px;
  line-height: 1.75;
  white-space: pre-wrap;
}

.brow.doc .bub {
  display: inline-block;
  background: #edf4eb;
  color: #29412e;
  border-radius: 14px 3px 14px 14px;
  padding: 9px 13px;
  max-width: 82%;
  font-size: 13px;
  line-height: 1.75;
  white-space: pre-wrap;
}

.brow .bub.notice {
  background: #fdfaf1;
  color: #4a4232;
  border: 1px solid #f0e6cf;
}

.bub-t {
  margin-bottom: 6px;
}

.bub-ul {
  margin: 0;
  padding-left: 18px;
}

.bub-ul li {
  margin: 3px 0;
}

.bub-tail {
  margin-top: 7px;
  padding-top: 6px;
  border-top: 1px dashed #e3d9c2;
  font-size: 12px;
  color: #8a8170;
}

.tbl {
  margin-top: 4px;
}

/* 溯源逐行：主行给正文字色，细节行退后一格、降一档灰 —— 靠缩进和明度分行级，
   不再另加图标或色块，一张表里颜色一多就分不出哪行是主线 */
.tr-txt {
  font-size: 13px;
  line-height: 1.7;
  color: #2f3438;
  white-space: pre-wrap;
  word-break: break-word;
}

.tr-txt.sub {
  padding-left: 14px;
  font-size: 12.5px;
  color: #6b7280;
}

.tr-hint {
  margin: 2px 0 10px;
  font-size: 12.5px;
  line-height: 1.7;
  color: #8a8f99;
}

/* 步骤下面那条「模型往返」：一行窄条，不展开时不占地方。
   提示词一屏上万字，展开后限高自己滚，否则抽屉会被顶出去 */
.io {
  margin: 6px 0 8px 14px;
  border: 1px solid #e6e8ec;
  border-radius: 4px;
  background: #fafbfc;
}

.io-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 5px 10px;
  font-size: 12px;
  cursor: pointer;
  user-select: none;
}

.io-bar:hover {
  background: #f2f5f8;
}

.io-tag {
  flex: none;
  padding: 1px 6px;
  border-radius: 3px;
  background: #eef2f7;
  color: #4b5563;
  font-family: ui-monospace, Menlo, monospace;
}

.io-p {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #4b5563;
}

.io-ms {
  flex: none;
  color: #9aa0a6;
  font-family: ui-monospace, Menlo, monospace;
}

.io-act {
  flex: none;
  color: #7c8b9a;
}

.io .io-h,
.io .io-b,
.io .io-note {
  margin-left: 10px;
  margin-right: 10px;
}

.io .io-b {
  margin-bottom: 10px;
}

/* 模型往来：提示词动辄上万字，整块铺开会把抽屉顶出去，所以每块自己滚。
   给个上边界而不是全展开 —— 排查时先扫用途和耗时，需要细看再点开那一条 */
.llm {
  margin-top: 22px;
  border-top: 1px solid #ebeef5;
  padding-top: 16px;
}

.llm-h {
  font-size: 14px;
  font-weight: 500;
  color: #303133;
  margin-bottom: 10px;
}

.llm-n {
  margin-left: 8px;
  font-size: 12px;
  font-weight: 400;
  color: #9aa0a6;
}

.llm-list :deep(.el-collapse-item__header) {
  font-size: 13px;
  color: #2f3438;
  font-family: ui-monospace, Menlo, monospace;
}

.llm-list :deep(.el-collapse-item__content) {
  padding-bottom: 12px;
}

.io-h {
  font-size: 12px;
  color: #8a8f99;
  margin: 6px 0 4px;
}

.io-b {
  margin: 0;
  max-height: 320px;
  overflow: auto;
  background: #fafbfc;
  border: 1px solid #f0f2f5;
  border-radius: 4px;
  padding: 9px 11px;
  font-family: ui-monospace, Menlo, monospace;
  font-size: 12px;
  line-height: 1.65;
  color: #444b55;
  white-space: pre-wrap;
  word-break: break-word;
}

.io-note {
  margin-top: 10px;
  font-size: 12px;
  color: #b8770f;
  background: #fdf6ec;
  border-radius: 4px;
  padding: 6px 10px;
  line-height: 1.6;
}

/* token：窄条上只放「输入→输出」两个数，完整一行在展开里 */
.io-tk {
  flex: none;
  color: #5b7da8;
  font-family: ui-monospace, Menlo, monospace;
  font-size: 11.5px;
}

.io-usage {
  margin: 0 10px 10px;
  font-size: 11.5px;
  color: #6b7280;
  font-family: ui-monospace, Menlo, monospace;
}

.tk-hint {
  margin-left: 8px;
  color: #9aa0a6;
  font-size: 12px;
}

.tk {
  font-family: ui-monospace, Menlo, monospace;
  font-size: 12.5px;
  color: #5b7da8;
}

/* ---------------------------------------------------------------- 召回记录
   一条窄条 + 下面一列候选。不做成表格：抽屉只有 680px，
   九列表格会把书名和路径压成两三个字，看不清是哪一段。 */
.rc {
  margin: 6px 0 8px 14px;
  border: 1px solid #e3e8ef;
  border-radius: 4px;
  background: #fafbfc;
}

.rc-tag {
  flex: none;
  padding: 1px 6px;
  border-radius: 3px;
  background: #eaf3ff;
  color: #2f6fbb;
  font-family: ui-monospace, Menlo, monospace;
}

.rc-body {
  padding: 0 10px 8px;
}

.rc-meta {
  font-size: 12px;
  color: #8a8f99;
  margin: 4px 0 6px;
  line-height: 1.6;
}

.rc-note {
  font-size: 12px;
  color: #b8770f;
  background: #fdf6ec;
  border-radius: 4px;
  padding: 6px 10px;
  line-height: 1.6;
  margin-bottom: 8px;
}

.rc-list {
  border-top: 1px solid #eef0f3;
}

.rc-row {
  border-bottom: 1px solid #f0f2f5;
  padding: 6px 0 7px;
}

/* 留下的那几段底色略微提亮：一眼看出「进了模型的是哪几条」 */
.rc-row.kept {
  background: #f6fcf8;
}

.rc-line {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
}

.rc-i {
  flex: none;
  width: 16px;
  text-align: right;
  color: #9aa0a6;
  font-family: ui-monospace, Menlo, monospace;
  font-size: 11.5px;
}

.rc-src {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}

.rc-src b {
  font-weight: 600;
  color: #303133;
}

.rc-path {
  color: #9aa0a6;
  font-size: 11.5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.rc-score {
  flex: none;
  color: #6b7280;
  font-family: ui-monospace, Menlo, monospace;
  font-size: 11.5px;
}

.rc-state {
  flex: none;
  padding: 0 6px;
  border-radius: 3px;
  font-size: 11.5px;
  line-height: 18px;
}

/* 谁带进来的：单路独占才需要报警，双路命中说明两路都同意，可信度高 */
.rc-route {
  flex: none;
  padding: 0 5px;
  border-radius: 3px;
  font-size: 11px;
  line-height: 17px;
  border: 1px solid transparent;
}

.rc-route.both {
  background: #eaf2fd;
  color: #2f6fbb;
  border-color: #cfe1f8;
}

.rc-route.dense {
  background: #eef7f2;
  color: #2e7d5b;
  border-color: #d3ebdf;
}

.rc-route.bm25 {
  background: #fdf6ec;
  color: #b8770f;
  border-color: #f3e1c4;
}

.rc-state.kept {
  background: #e8f7ef;
  color: #0f9960;
}

.rc-state.cut {
  background: #fdecea;
  color: #c0392b;
}

.rc-state.over {
  background: #fff7e6;
  color: #b8770f;
}

.rc-state.below {
  background: #f2f3f5;
  color: #9aa0a6;
}

.rc-more {
  flex: none;
  color: #2f6fbb;
  cursor: pointer;
  font-size: 11.5px;
}

.rc-more:hover {
  text-decoration: underline;
}

.rc-fac {
  margin: 3px 0 0 24px;
  font-size: 11.5px;
  color: #a3a9b1;
  font-family: ui-monospace, Menlo, monospace;
  line-height: 1.5;
}

.rc-row .io-b {
  margin: 6px 0 2px 24px;
  max-height: 200px;
  font-size: 11.5px;
}

.rc-empty {
  font-size: 12px;
  color: #9aa0a6;
  padding: 6px 0;
}

.st {
  font-size: 12px;
  font-weight: 600;
}

.st-通过 {
  color: #4a8a5c;
}

.st-降级 {
  color: #c08a2e;
}

.st-跳过,
.st-关闭 {
  color: #a0a6b0;
}

.st-中断 {
  color: #c45656;
}

.res-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}

.res-name {
  font-size: 17px;
  font-weight: 600;
  color: #29412e;
}

.res-line {
  font-size: 13px;
  color: #3a424b;
  line-height: 1.9;
}

.res-line b {
  color: #8b9099;
  font-weight: 400;
  margin-right: 8px;
}

.block {
  margin-top: 14px;
}

.block-t {
  font-size: 12px;
  color: #8b9099;
  margin-bottom: 5px;
}

.block-li {
  font-size: 13px;
  color: #3a424b;
  line-height: 1.8;
  padding-left: 10px;
  position: relative;
}

.block-li::before {
  content: '';
  position: absolute;
  left: 0;
  top: 10px;
  width: 3px;
  height: 3px;
  border-radius: 50%;
  background: #b9c7bb;
}

.alert-box {
  margin: 10px 0;
  padding: 9px 12px;
  border-radius: 7px;
  background: #fdf3f3;
  border: 1px solid #f5d5d5;
  color: #b04848;
  font-size: 13px;
  line-height: 1.7;
}
</style>
