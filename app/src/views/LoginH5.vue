<template>
  <div class="lg">
    <main class="lg-body">
      <div class="lg-brand">
        <span class="lg-logo">
          <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M10 3h4v7h7v4h-7v7h-4v-7H3v-4h7z" fill="currentColor" />
          </svg>
        </span>
        <span class="lg-brand-name">浅医</span>
      </div>

      <label class="lg-f">
        <span class="lg-l">
          <svg class="lg-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <circle cx="12" cy="8" r="3.5" />
            <path d="M5 20c0-3.6 3.1-5.5 7-5.5s7 1.9 7 5.5" />
          </svg>
          账号
        </span>
        <input
          v-model.trim="username"
          class="lg-i"
          :class="{ bad: !!err }"
          type="text"
          autocomplete="username"
          placeholder="4-20 位字母、数字或下划线"
          @input="err = ''"
        />
      </label>

      <label class="lg-f">
        <span class="lg-l">
          <svg class="lg-ic" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
            <rect x="5" y="10" width="14" height="10" rx="2" />
            <path d="M8 10V7a4 4 0 0 1 8 0v3" />
          </svg>
          密码
        </span>
        <input
          v-model="password"
          class="lg-i"
          :class="{ bad: !!err }"
          type="password"
          autocomplete="current-password"
          placeholder="6-32 位，建议加个数字"
          @input="err = ''"
          @keyup.enter="submit"
        />
      </label>

      <!-- 人机验证：挡的是「拿脚本直接刷登录接口」，不是拦正常用户 -->
      <div class="cap">
        <div class="cap-row">
          <input
            v-model="capText"
            class="cap-in"
            :class="{ bad: !!capMsg }"
            type="text"
            autocomplete="off"
            maxlength="4"
            placeholder="输入图中字符"
            @input="capMsg = ''"
            @keyup.enter="submit"
          />
          <img v-if="cap" class="cap-img" :src="cap.img" alt="看不清点一下换一张" title="点一下换一张" @click="loadCaptcha" />
          <span v-else class="cap-img cap-ph">出题…</span>
        </div>
        <p v-if="capMsg" class="cap-msg">{{ capMsg }}</p>
      </div>

      <div v-if="err" class="lg-err">{{ err }}</div>

      <button class="lg-go" :disabled="busy || !capText" @click="submit">
        {{ busy ? '稍等…' : '登录' }}
      </button>

      <button class="lg-guest" @click="back">游客</button>
      <button class="lg-forgot-link" @click="openForgot">忘记密码？</button>
    </main>

    <!-- 忘记密码：输账号取短码 → 发到公众号换验证码 → 回来改密 -->
    <div v-if="forgotOn" class="fp-mask" @click.self="closeForgot">
      <div class="fp-card">
        <button class="fp-x" aria-label="关闭" @click="closeForgot">×</button>
        <h2 class="fp-t">找回密码</h2>

        <template v-if="fpStep === 1">
          <p class="fp-hint">输入注册时的账号，获取一个 4 位短码。</p>
          <label class="lg-f">
            <span class="lg-l">账号</span>
            <input v-model.trim="fpUser" class="lg-i" type="text" autocomplete="username" placeholder="你的用户名" />
          </label>
          <div v-if="fpErr" class="lg-err">{{ fpErr }}</div>
          <button class="lg-go" :disabled="fpBusy || !fpUser" @click="sendShort">
            {{ fpBusy ? '稍等…' : '获取短码' }}
          </button>
        </template>

        <template v-else>
          <p class="fp-hint">
            <b class="fp-em">长按关注</b>公众号（识别下方二维码），发送下面这串短码，收到验证码后填在下面。
          </p>
          <button class="fp-code" type="button" title="点一下复制" @click="copyShort">
            <b>{{ fpShort }}</b>
            <span class="fp-copy">{{ copied ? '已复制' : '复制' }}</span>
          </button>
          <img class="fp-qr" src="/gzh-qrcode.jpg" alt="公众号二维码" title="点一下放大" @click="qrBig = true" />
          <p class="fp-qr-tip">点二维码可放大</p>
          <p class="fp-sub">验证码 5 分钟内有效，改完密码旧登录会自动退出。</p>
          <label class="lg-f">
            <span class="lg-l">验证码</span>
            <input v-model.trim="fpCode" class="lg-i" type="text" inputmode="numeric" placeholder="公众号回复的 6 位数字" />
          </label>
          <label class="lg-f">
            <span class="lg-l">新密码</span>
            <input v-model="fpNew" class="lg-i" type="password" autocomplete="new-password" placeholder="6-32 位" />
          </label>
          <div v-if="fpErr" class="lg-err">{{ fpErr }}</div>
          <button class="lg-go" :disabled="fpBusy || !fpCode || !fpNew" @click="doReset">
            {{ fpBusy ? '稍等…' : '确认改密' }}
          </button>
          <button class="fp-back" :disabled="fpBusy" @click="fpStep = 1; fpShort = ''; fpErr = ''">换个账号</button>
        </template>
      </div>
    </div>

    <!-- 二维码放大：长按/点小图后看清了再关 -->
    <div v-if="qrBig" class="qr-mask" @click="qrBig = false">
      <img class="qr-big" src="/gzh-qrcode.jpg" alt="公众号二维码" />
      <p class="qr-big-tip">点任意处关闭</p>
    </div>
  </div>
</template>

<script setup>
import { onMounted, ref } from 'vue'
import { authApi, captchaApi, configApi } from '../api/request'

const ME_KEY = 'ai_inquiry_me'
const DEVICE_KEY = 'ai_inquiry_device'

const username = ref('')
const password = ref('')
const err = ref('')
const busy = ref(false)

/* ---------- 忘记密码 ---------- */

const forgotOn = ref(false)
const fpStep = ref(1)
const fpUser = ref('')
const fpShort = ref('')
const fpCode = ref('')
const fpNew = ref('')
const fpErr = ref('')
const fpBusy = ref(false)
const qrBig = ref(false)
const copied = ref(false)

/** 点短码就复制，跟复制快递单号一样；HTTPS 下走 Clipboard API，不行就退回老办法 */
async function copyShort() {
  const s = fpShort.value
  if (!s) return
  try {
    if (navigator.clipboard && window.isSecureContext) {
      await navigator.clipboard.writeText(s)
    } else {
      const ta = document.createElement('textarea')
      ta.value = s
      ta.style.position = 'fixed'
      ta.style.opacity = '0'
      document.body.appendChild(ta)
      ta.select()
      document.execCommand('copy')
      document.body.removeChild(ta)
    }
    copied.value = true
    setTimeout(() => (copied.value = false), 1800)
  } catch (e) {
    copied.value = false
  }
}

function openForgot() {
  forgotOn.value = true
  fpStep.value = 1
  // 登录页输过账号就带过来，少打一遍
  fpUser.value = username.value
  fpShort.value = ''
  fpCode.value = ''
  fpNew.value = ''
  fpErr.value = ''
}

function closeForgot() {
  if (qrBig.value) {
    qrBig.value = false
    return
  }
  if (fpBusy.value) return
  forgotOn.value = false
}

async function sendShort() {
  if (fpBusy.value || !fpUser.value) return
  fpErr.value = ''
  fpBusy.value = true
  try {
    fpShort.value = await authApi.forgotSend(fpUser.value)
    fpStep.value = 2
  } catch (e) {
    fpErr.value = e.message
  } finally {
    fpBusy.value = false
  }
}

async function doReset() {
  if (fpBusy.value || !fpCode.value || !fpNew.value) return
  fpErr.value = ''
  fpBusy.value = true
  try {
    await authApi.forgotReset(fpUser.value, fpCode.value, fpNew.value)
    forgotOn.value = false
    err.value = '密码已改好，请用新密码登录'
    password.value = ''
    // 改密会清掉服务端令牌，本地这份必须删，否则问诊页还当已登录
    localStorage.removeItem(ME_KEY)
  } catch (e) {
    fpErr.value = e.message
  } finally {
    fpBusy.value = false
  }
}

/* ---------- 图形验证码 ---------- */

const cap = ref(null)
const capText = ref('')
const capMsg = ref('')

/**
 * 换一张题。
 * 换题时把输入一起清掉 —— 旧字符对应的是作废的那张图，留着只会让人输错。
 * capMsg 不清：输错的原因要留给患者看，不能被「换题」顺手擦掉。
 */
async function loadCaptcha() {
  capText.value = ''
  try {
    cap.value = await captchaApi.get()
  } catch (e) {
    cap.value = null
    capMsg.value = e.message
  }
}

/* ---------- 提交 ---------- */

function deviceId() {
  let id = localStorage.getItem(DEVICE_KEY)
  if (!id) {
    id = 'd_' + Math.random().toString(36).slice(2) + Date.now().toString(36)
    localStorage.setItem(DEVICE_KEY, id)
  }
  return id
}

async function submit() {
  if (busy.value || !capText.value) return
  err.value = ''
  if (!username.value) {
    err.value = '请输入用户名'
    return
  }
  if (!password.value) {
    err.value = '请输入密码'
    return
  }
  busy.value = true
  try {
    // 先验字符，对上了这张才挂牌通过，再拿它去登录
    await captchaApi.check(cap.value.id, capText.value)
    const u = await authApi.signIn(username.value, password.value, deviceId(), cap.value.id)
    // 本地只留打码值：完整账号没必要长期躺在浏览器里，认人靠 userId + token
    const shown = u.usernameMasked || u.username || ''
    // 存起来再回问诊页：那边是重新挂载的，靠这段本地数据认人
    localStorage.setItem(
      ME_KEY,
      JSON.stringify({
        userId: u.userId,
        usernameMasked: u.usernameMasked || '',
        token: u.token
      })
    )
    localStorage.setItem(
      'ai_inquiry_login_tip',
      u.created ? `账号 ${shown} 已建好，下次用它登录` : `已登录 ${shown}`
    )
    back()
  } catch (e) {
    err.value = e.message
    // 这张验证码已经被核销掉了，不管失败原因是字符还是密码，都得换一张
    await loadCaptcha()
  } finally {
    busy.value = false
  }
}

function back() {
  // 用 replace 而不是 push：登录页不该留在返回栈里，否则「返回」又跳回登录页
  if (window.location.hash !== '#login') {
    return
  }
  // 从「我的记录」被踢过来登录的，登完回记录页；没记就回问诊页
  let to = 'h5'
  try {
    to = sessionStorage.getItem('ai_inquiry_back') || 'h5'
    sessionStorage.removeItem('ai_inquiry_back')
  } catch (e) {
    // 无痕模式读不到就用默认的
  }
  window.location.replace(`${window.location.pathname}${window.location.search}#${to}`)
}

onMounted(async () => {
  /*
   * 入口关掉时（备案期只留游客模式），直连 #login 也不该停在登录页 ——
   * 否则「藏掉按钮」只是把路牌摘了，路还在，随手改个地址就进来了。
   * 取不到配置就照常显示：网络差不该让人连登录都点不开。
   */
  try {
    const map = await configApi.switches()
    if (map && String(map.h5_login_enabled) === '0') {
      back()
      return
    }
  } catch (e) {
    // 读不到开关，按「开着」处理
  }
  loadCaptcha()
})
</script>

<style scoped>
/*
 * 与问诊页同一套 token：一个主色（墨绿）、三档灰、五档字号、三档圆角。
 * 登录页不放插画、不放五彩渐变 —— 它只是问诊开始前的一道门。
 */
.lg {
  --c-ink: #1c221e;
  --c-sub: #6b736d;
  --c-mute: #9aa19b;
  --c-line: rgba(28, 34, 30, 0.08);
  --c-brand: #4a6b50;
  --c-brand-soft: #edf1e8;
  --bg-app: #f7f6f1;

  min-height: 100vh;
  min-height: 100dvh;
  background: var(--bg-app);
  color: var(--c-ink);
  display: flex;
  flex-direction: column;
  font-family: -apple-system, BlinkMacSystemFont, 'PingFang SC', 'Helvetica Neue', sans-serif;
}

.lg-head {
  height: 52px;
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  padding: 0 8px;
}

.lg-back {
  width: 40px;
  height: 40px;
  border: none;
  background: none;
  font-size: 26px;
  line-height: 1;
  color: var(--c-ink);
  cursor: pointer;
  /* 细长的一撇，压一压视觉重量，别比标题还抢眼 */
  padding-bottom: 4px;
}

.lg-name {
  font-size: 13px;
  letter-spacing: 0.14em;
  color: var(--c-mute);
}

.lg-body {
  flex: 1 1 auto;
  width: 100%;
  max-width: 420px;
  margin: 0 auto;
  padding: 26px 24px calc(28px + env(safe-area-inset-bottom));
  box-sizing: border-box;
}

/* ---------- 品牌 ---------- */

.lg-brand {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 30px;
}

.lg-logo {
  width: 34px;
  height: 34px;
  flex: 0 0 auto;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 8px;
  background: var(--c-brand);
  color: #fff;
}

.lg-logo svg {
  width: 20px;
  height: 20px;
}

.lg-brand-name {
  font-size: 17px;
  font-weight: 600;
  letter-spacing: 0.06em;
  color: var(--c-ink);
}

.lg-f {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.lg-l {
  flex: 0 0 auto;
  width: 46px;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 13px;
  white-space: nowrap;
  color: var(--c-sub);
}

.lg-ic {
  width: 17px;
  height: 17px;
  flex: 0 0 auto;
  color: var(--c-mute);
}

.lg-i {
  flex: 1 1 auto;
  min-width: 0;
  height: 44px;
  padding: 0 12px;
  box-sizing: border-box;
  border: 1px solid var(--c-line);
  border-radius: 8px;
  background: #fff;
  font-family: inherit;
  font-size: 15px;
  color: var(--c-ink);
  outline: none;
  transition: border-color 0.16s ease;
  -webkit-appearance: none;
}

.lg-i::placeholder {
  color: #a8aea9;
  font-size: 13.5px;
}

.lg-i:focus {
  border-color: var(--c-brand);
}

/* 出错只描边不填红底：整片红会让人以为账号被锁了 */
.lg-i.bad {
  border-color: #b4453f;
}

/* ---------- 图形验证码 ---------- */

.cap {
  margin: 20px 0 16px;
}

.cap-row {
  display: flex;
  align-items: center;
  gap: 10px;
}

.cap-img {
  flex: 0 0 auto;
  width: 120px;
  height: 40px;
  border-radius: 8px;
  border: 1px solid var(--c-line);
  object-fit: cover;
  cursor: pointer;
}

.cap-ph {
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  color: var(--c-mute);
  background: #eef0eb;
}

.cap-in {
  flex: 1 1 auto;
  min-width: 0;
  height: 44px;
  padding: 0 12px;
  box-sizing: border-box;
  border: 1px solid var(--c-line);
  border-radius: 8px;
  background: #fff;
  font-family: inherit;
  font-size: 16px;
  letter-spacing: 2px;
  color: var(--c-ink);
  outline: none;
  transition: border-color 0.16s ease;
  -webkit-appearance: none;
}

.cap-in::placeholder {
  color: #a8aea9;
  font-size: 13px;
  letter-spacing: 0;
}

.cap-in:focus {
  border-color: var(--c-brand);
}

.cap-in.bad {
  border-color: #b4453f;
}

.cap-msg {
  margin: 8px 0 0;
  font-size: 12px;
  color: #b4453f;
}

.lg-err {
  margin: -4px 0 12px;
  font-size: 12.5px;
  line-height: 1.6;
  color: #b4453f;
}

.lg-go {
  width: 100%;
  height: 48px;
  margin-top: 6px;
  border: none;
  border-radius: 8px;
  background: linear-gradient(180deg, #4f7155 0%, #4a6b50 100%);
  color: #fff;
  font-family: inherit;
  font-size: 15px;
  font-weight: 600;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.lg-go:disabled {
  background: #e7e6e0;
  color: var(--c-mute);
  cursor: default;
}

.lg-guest {
  width: 100%;
  height: 44px;
  margin-top: 10px;
  border: none;
  background: none;
  font-family: inherit;
  font-size: 13px;
  color: var(--c-sub);
  cursor: pointer;
}

.lg-note {
  margin: 8px 0 0;
  font-size: 11.5px;
  line-height: 1.7;
  color: var(--c-mute);
  text-align: center;
}

/* ---------- 忘记密码 ---------- */

.lg-forgot-link {
  width: 100%;
  margin-top: 2px;
  border: none;
  background: none;
  font-family: inherit;
  font-size: 12px;
  color: var(--c-mute);
  cursor: pointer;
}

.fp-mask {
  position: fixed;
  inset: 0;
  z-index: 20;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  box-sizing: border-box;
  background: rgba(20, 26, 22, 0.45);
}

.fp-card {
  position: relative;
  width: 100%;
  max-width: 380px;
  padding: 24px 22px 22px;
  box-sizing: border-box;
  border-radius: 12px;
  background: var(--bg-app);
}

.fp-x {
  position: absolute;
  top: 8px;
  right: 12px;
  width: 32px;
  height: 32px;
  border: none;
  background: none;
  font-size: 24px;
  line-height: 1;
  color: var(--c-mute);
  cursor: pointer;
}

.fp-t {
  margin: 0 0 6px;
  font-size: 20px;
  font-weight: 600;
}

.fp-hint {
  margin: 0 0 18px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--c-sub);
}

.fp-em {
  color: var(--c-brand);
  font-weight: 600;
}

.fp-code {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 10px;
  width: 100%;
  margin: -4px 0 14px;
  padding: 10px 14px;
  box-sizing: border-box;
  border: 1px solid var(--c-brand-soft);
  border-radius: 8px;
  background: var(--c-brand-soft);
  color: var(--c-brand);
  font-family: inherit;
  font-size: 18px;
  font-weight: 600;
  letter-spacing: 2px;
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.fp-code:active {
  background: var(--c-brand);
  color: #fff;
}

.fp-code b {
  font-weight: 600;
}

.fp-copy {
  flex: 0 0 auto;
  padding: 3px 8px;
  border-radius: 6px;
  background: #fff;
  color: var(--c-brand);
  font-size: 11px;
  font-weight: 400;
  letter-spacing: 0;
}

.fp-qr {
  display: block;
  width: 150px;
  height: 150px;
  margin: 0 auto;
  border-radius: 8px;
  border: 1px solid var(--c-line);
  cursor: pointer;
}

.fp-qr-tip {
  margin: 6px 0 0;
  font-size: 11px;
  text-align: center;
  color: var(--c-mute);
}

.fp-sub {
  margin: 12px 0 16px;
  font-size: 11.5px;
  line-height: 1.6;
  text-align: center;
  color: var(--c-mute);
}

.fp-back {
  width: 100%;
  margin-top: 8px;
  border: none;
  background: none;
  font-family: inherit;
  font-size: 12px;
  color: var(--c-mute);
  cursor: pointer;
}

/* ---------- 二维码放大 ---------- */

.qr-mask {
  position: fixed;
  inset: 0;
  z-index: 30;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 24px;
  box-sizing: border-box;
  background: rgba(20, 26, 22, 0.86);
}

.qr-big {
  width: min(78vw, 320px);
  height: min(78vw, 320px);
  border-radius: 12px;
  background: #fff;
}

.qr-big-tip {
  margin: 16px 0 0;
  font-size: 12px;
  color: rgba(255, 255, 255, 0.7);
}
</style>
