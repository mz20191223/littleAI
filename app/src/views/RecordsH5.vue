<template>
  <div class="rc">
    <div class="rc-phone">
      <div class="rc-top">
        <button class="rc-back" aria-label="返回" @click="goBack">
          <svg viewBox="0 0 16 16" width="16" height="16">
            <path
              d="M10 3 5 8l5 5"
              fill="none"
              stroke="currentColor"
              stroke-width="1.5"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
        </button>
        <span class="rc-title">我的记录</span>
      </div>

      <div class="rc-body">
        <div v-if="loading" class="rc-hint">加载中…</div>

        <div v-else-if="err" class="rc-hint">{{ err }}</div>

        <div v-else-if="!list.length" class="rc-empty">
          <p class="rc-empty-t">还没有问诊记录</p>
          <p class="rc-empty-d">问完一次就会存在这里。游客记录只跟着这台设备走，换手机就看不到了。</p>
        </div>

        <template v-else>
          <button
            v-for="r in list"
            :key="r.id"
            class="rc-row"
            :class="{ open: openId === r.id }"
            @click="toggle(r)"
          >
            <span class="rc-line1">
              <span class="rc-sym">{{ r.chiefSymptom || shortChief(r.chiefText) }}</span>
              <span class="rc-tag" :class="isDone(r) ? 'ok' : 'part'">
                {{ isDone(r) ? '已完成' : '未完成' }}
              </span>
            </span>
            <span class="rc-line2">{{ summary(r) }}</span>
            <span class="rc-line3">
              {{ when(r.createdAt) }}<template v-if="r.memberName"> · {{ r.memberName }}</template>
            </span>
          </button>

          <!-- 展开的详情只在被点开的那一条下面出现，不做二级页：一屏能对比着看 -->
          <div v-if="openId" class="rc-detail">
            <div v-if="loadingDetail" class="rc-hint">加载中…</div>
            <template v-else-if="detail">
              <div class="rc-bubbles">
                <div
                  v-for="(b, i) in detail.bubbles || []"
                  :key="i"
                  class="rc-b"
                  :class="b.role === 'patient' ? 'me' : 'doc'"
                >
                  {{ b.text }}
                  <ul v-if="b.items && b.items.length" class="rc-b-items">
                    <li v-for="(it, j) in b.items" :key="j">{{ it }}</li>
                  </ul>
                </div>
              </div>
              <div v-if="ended" class="rc-act-tip">
                {{ ended.done ? '这次已经出结论了。要接着看，就从新的不舒服说起。' : '这次没问完，可以接着答。' }}
              </div>
              <button class="rc-act" @click="act(ended)">{{ ended.done ? '接着说新的不舒服' : '接着答这次' }}</button>
            </template>
          </div>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { flowApi } from '../api/request'

const ME_KEY = 'ai_inquiry_me'
const SID_KEY = 'ai_inquiry_sid'

const list = ref([])
const loading = ref(false)
const err = ref('')
const openId = ref(null)
const detail = ref(null)
const loadingDetail = ref(false)

const me = computed(() => {
  try {
    const raw = localStorage.getItem(ME_KEY)
    return raw ? JSON.parse(raw) : null
  } catch (e) {
    return null
  }
})

/** 记录算「完成」的只有一种：后端判出结论并把这次问诊收口了 */
function isDone(r) {
  return !!r.done
}

function shortChief(t) {
  const v = (t || '').trim()
  if (!v) return '未记录主诉'
  return v.length > 12 ? v.slice(0, 12) + '…' : v
}

function summary(r) {
  if (r.syndromeName) return r.syndromeName
  if (r.status === '患者重来') return '重新开始了这次问诊'
  if (r.rounds) return `问了 ${r.rounds} 轮，还没问完`
  return '还没得出结论'
}

function when(v) {
  if (!v) return ''
  const d = new Date(String(v).replace(' ', 'T'))
  if (Number.isNaN(d.getTime())) return ''
  const p = (n) => String(n).padStart(2, '0')
  const hm = `${p(d.getHours())}:${p(d.getMinutes())}`
  const now = new Date()
  if (d.toDateString() === now.toDateString()) return `今天 ${hm}`
  const md = `${d.getMonth() + 1} 月 ${d.getDate()} 日`
  return d.getFullYear() === now.getFullYear() ? `${md} ${hm}` : `${d.getFullYear()} 年 ${md}`
}

/** 目前展开的那一条，操作按钮要用它的 done / sessionId */
const ended = computed(() => {
  const r = list.value.find((x) => x.id === openId.value)
  return r && detail.value ? { ...r, done: !!(detail.value.done ?? r.done) } : null
})

async function load() {
  loading.value = true
  err.value = ''
  try {
    const u = me.value
    // 认人靠令牌：只有 userId 没有令牌是旧版本留下的脏数据，服务端照样会挡
    if (!u || !u.token) {
      list.value = []
      err.value = '还没登录，先回问诊页聊一句再来'
      return
    }
    list.value = await flowApi.mine()
  } catch (e) {
    err.value = e.message
  } finally {
    loading.value = false
  }
}

async function toggle(r) {
  if (openId.value === r.id) {
    openId.value = null
    detail.value = null
    return
  }
  openId.value = r.id
  detail.value = null
  loadingDetail.value = true
  try {
    detail.value = await flowApi.myRecord(r.id)
  } catch (e) {
    err.value = e.message
  } finally {
    loadingDetail.value = false
  }
}

/**
 * 回到问诊页。
 *
 * 未完成的：把会话号写回本地，问诊页会按这个号把会话捞回来接着答。
 * 已完成的：一定要清掉本地会话号 —— 留着它就等于「接着上一个已经收口的会话」，
 * 后端会直接返回旧结论，患者说新的一句根本进不去。
 * 新会话开起来时，后端会把上一次的结论当记忆读进去，所以「再问一次」不用把话题搬过来。
 */
function act(r) {
  if (!r || !me.value) return
  const key = `${SID_KEY}_${me.value.userId}`
  try {
    if (r.done) localStorage.removeItem(key)
    else localStorage.setItem(key, r.sessionId)
  } catch (e) {
    // 存不了就按新会话走，大不了重答一次
  }
  window.location.hash = '#h5'
}

function goBack() {
  window.location.hash = '#h5'
}

onMounted(load)
</script>

<style scoped>
/*
 * 我的记录 · 与对话页同一套变量（改 ConsultH5 那套时要同步这里）
 *
 * 这页只做一件事：让患者看见「我问过什么、当时判了什么、哪次没问完」。
 * 所以不做卡片堆叠、不加阴影，一条记录就是三行字，靠间距分组。
 */
.rc {
  --c-ink: #1c221e;
  --c-sub: #6b736d;
  --c-mute: #9aa19b;
  --c-line: rgba(28, 34, 30, 0.08);
  --c-line-2: rgba(28, 34, 30, 0.12);

  --c-brand: #4a6b50;
  --c-brand-soft: #edf1e8;
  --c-ok: #547a4e;

  --bg-page: #e7e9e4;
  --bg-app: #f7f6f1;
  --bg-card: #ffffff;

  --fs-xs: 11px;
  --fs-sm: 12.5px;
  --fs-base: 14px;
  --fs-lg: 17px;

  --r-sm: 8px;
  --r-md: 14px;

  --sp-el: 8px;
  --sp-card: 16px;

  display: flex;
  justify-content: center;
  min-height: 100vh;
  background: var(--bg-page);
}

/* 大屏上不铺满：手机页内容拉宽到 900px 会变成一行行半空的长条 */
.rc-phone {
  display: flex;
  flex-direction: column;
  width: 100%;
  max-width: 430px;
  min-height: 100vh;
  background: var(--bg-app);
}

.rc-top {
  flex: none;
  display: flex;
  align-items: center;
  gap: var(--sp-el);
  padding: 14px 16px 12px;
  background: var(--bg-app);
}

.rc-back {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  padding: 0;
  margin-left: -6px;
  border: none;
  border-radius: var(--r-sm);
  background: none;
  color: var(--c-ink);
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.rc-back:active {
  background: rgba(28, 34, 30, 0.05);
}

.rc-title {
  font-size: var(--fs-lg);
  font-weight: 600;
  color: var(--c-ink);
  letter-spacing: -0.01em;
}

.rc-body {
  flex: 1;
  padding: 4px 16px 32px;
  overflow-y: auto;
}

.rc-hint {
  padding: 24px 0;
  font-size: var(--fs-sm);
  color: var(--c-mute);
}

.rc-empty {
  padding: 64px 8px;
  text-align: center;
}

.rc-empty-t {
  margin: 0 0 10px;
  font-size: var(--fs-base);
  color: var(--c-sub);
}

.rc-empty-d {
  margin: 0;
  font-size: var(--fs-sm);
  line-height: 1.7;
  color: var(--c-mute);
}

/* 一条记录：白卡 + 一行极浅描边。不加阴影，一屏七八条会糊成一片 */
.rc-row {
  display: block;
  width: 100%;
  margin-bottom: var(--sp-el);
  padding: 14px 14px 13px;
  border: 1px solid var(--c-line);
  border-radius: var(--r-md);
  background: var(--bg-card);
  text-align: left;
  font-family: inherit;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.rc-row.open {
  border-color: var(--c-line-2);
  border-bottom-left-radius: 0;
  border-bottom-right-radius: 0;
}

.rc-line1 {
  display: flex;
  align-items: center;
  gap: var(--sp-el);
}

.rc-sym {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: var(--fs-base);
  font-weight: 600;
  color: var(--c-ink);
}

/* 标签只有两种，靠颜色区分，不用图标 —— 图标在这个尺寸上认不出 */
.rc-tag {
  flex: none;
  padding: 2px 7px;
  border-radius: 4px;
  font-size: var(--fs-xs);
  line-height: 1.5;
}

.rc-tag.ok {
  background: var(--c-brand-soft);
  color: var(--c-ok);
}

.rc-tag.part {
  background: #f2efe6;
  color: var(--c-mute);
}

.rc-line2 {
  display: block;
  margin-top: 7px;
  font-size: var(--fs-sm);
  line-height: 1.6;
  color: var(--c-sub);
}

.rc-line3 {
  display: block;
  margin-top: 6px;
  font-size: var(--fs-xs);
  color: var(--c-mute);
  letter-spacing: 0.02em;
}

/* 详情接在卡下面，视觉上仍属同一条记录：去掉上圆角、上描边 */
.rc-detail {
  margin: -9px 0 var(--sp-el);
  padding: 14px;
  border: 1px solid var(--c-line-2);
  border-top: none;
  border-radius: 0 0 var(--r-md) var(--r-md);
  background: var(--bg-card);
}

.rc-bubbles {
  max-height: 320px;
  overflow-y: auto;
  padding-bottom: 4px;
}

.rc-b {
  margin-bottom: var(--sp-el);
  padding: 9px 11px;
  border-radius: var(--r-sm);
  font-size: var(--fs-sm);
  line-height: 1.7;
  white-space: pre-wrap;
}

.rc-b.doc {
  background: #f4f3ee;
  color: var(--c-ink);
}

/* 患者自己说的靠右、用主色浅底：回放时一眼看得出哪句是医生、哪句是自己 */
.rc-b.me {
  margin-left: auto;
  max-width: 82%;
  background: var(--c-brand-soft);
  color: var(--c-ink);
}

.rc-b-items {
  margin: 6px 0 0;
  padding-left: 16px;
}

.rc-act-tip {
  margin: 12px 0 10px;
  font-size: var(--fs-xs);
  line-height: 1.6;
  color: var(--c-mute);
}

.rc-act {
  width: 100%;
  height: 42px;
  border: none;
  border-radius: var(--r-sm);
  background: var(--c-brand-soft);
  color: var(--c-brand);
  font-family: inherit;
  font-size: var(--fs-base);
  font-weight: 600;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.rc-act:active {
  background: #e3ebdf;
}
</style>
