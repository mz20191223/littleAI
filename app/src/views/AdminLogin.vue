<template>
  <div class="page">
    <!--
      左侧这一块是「打开域名第一眼看到的东西」。
      备案审核员打开首页时，如果只看到一个登录框，会被判「网站未建设完成」
      或「与备案信息不符」—— 这比敏感字眼更容易被驳回。所以这里必须有内容。

      文案口径：只描述系统做什么、不做什么，不出现「问诊 / 患者 / 医生 /
      诊断 / 处方 / 中医 / 疾病」这些字眼。最后一段把边界写死，它本身就是
      备案时最有说服力的一句：本平台不提供诊断与治疗。
    -->
    <section class="intro">
      <div class="intro-in">
        <div class="brand">
          <span class="brand-name">浅浅</span>
          <span class="brand-suffix">健康笔记</span>
        </div>

        <h2 class="slogan">把公开出版的健康资料，整理成自己的健康笔记</h2>

        <p class="lead">
          这是我给自己做的一个小工具：把公开出版的健康科普资料按章节整理成笔记，
          再用日常口语去问它，它按笔记里的原文回一句生活上的参考。
          纯属个人学习与资料整理，不对外提供服务。
        </p>

        <ul class="points">
          <li>
            <b>说法都有出处</b>
            <span>每条回答都能翻回笔记里的原始段落，不凭印象编。</span>
          </li>
          <li>
            <b>只作参考</b>
            <span>不给诊断结论，也不给用药建议。</span>
          </li>
          <li>
            <b>内容仅自己可见</b>
            <span>问过的话只留给自己回看，不对外公开、不用于其他用途。</span>
          </li>
        </ul>

        <p class="scope">
          本页面仅为个人健康知识整理与学习记录展示，不提供诊断与治疗。
          如出现急症或身体明显不适，请立即前往正规医疗机构。
        </p>
      </div>

      <footer class="site-foot">
        <span>© 2026 浅浅健康笔记 · 个人学习项目，非商业用途</span>
        <!-- 备案号下来后填 ICP 常量，这里自动出现，不用改模板 -->
        <span v-if="ICP">备案号：{{ ICP }}</span>
      </footer>
    </section>

    <!-- 右侧登录卡。窄屏下左侧整块隐藏，只剩这一张卡 -->
    <section class="panel">
      <div class="card">
        <h1>浅浅健康笔记</h1>
        <p class="sub">管理端登录</p>

        <form class="form" @submit.prevent="submit">
          <label class="field" :class="{ bad: errUser }">
            <span>账号</span>
            <input
              v-model.trim="username"
              type="text"
              autocomplete="username"
              placeholder="登录名"
              :disabled="loading"
              @input="errUser = ''"
            />
          </label>
          <p v-if="errUser" class="err">{{ errUser }}</p>

          <label class="field" :class="{ bad: errPass }">
            <span>密码</span>
            <input
              v-model="password"
              :type="showPwd ? 'text' : 'password'"
              autocomplete="current-password"
              placeholder="至少 8 位"
              :disabled="loading"
              @input="errPass = ''"
            />
            <button type="button" class="eye" @click="showPwd = !showPwd">
              {{ showPwd ? '隐藏' : '显示' }}
            </button>
          </label>
          <p v-if="errPass" class="err">{{ errPass }}</p>

          <p v-if="errMsg" class="err msg">{{ errMsg }}</p>

          <button class="go" type="submit" :disabled="loading">
            {{ loading ? '正在验证…' : '登录' }}
          </button>

          <p class="foot">忘记密码只能由超级管理员在「管理员账号」里重置。</p>
        </form>
      </div>

      <!-- 窄屏下左侧整块隐藏，边界声明跟着挪到卡片底下，否则手机上就一句都没有 -->
      <p class="m-scope">个人健康知识整理，仅供参考，不提供诊断与治疗。</p>
      <p v-if="ICP" class="m-icp">备案号：{{ ICP }}</p>
    </section>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { adminApi, ADMIN_KEY } from '../api/request'

const emit = defineEmits(['ok'])

/**
 * 备案号。下来后填在这一行（形如「粤ICP备2026xxxxxx号-1」），
 * 页面底部和手机端会自动出现，不用再动模板。
 * 留空时整行不渲染 —— 别写「待填」之类的占位字，审核员看到会觉得站点没做完。
 */
const ICP = '粤ICP备2026202381号-1'

const username = ref('')
const password = ref('')
const showPwd = ref(false)
const loading = ref(false)
const errUser = ref('')
const errPass = ref('')
const errMsg = ref('')

async function submit() {
  errMsg.value = ''
  errUser.value = ''
  errPass.value = ''
  if (!username.value) {
    errUser.value = '请填账号'
    return
  }
  if (!password.value) {
    errPass.value = '请填密码'
    return
  }
  loading.value = true
  try {
    const vo = await adminApi.login({ username: username.value, password: password.value })
    // 令牌 + 身份 + 权限码一起存：刷新页面后不必再请求一次就能画出菜单
    localStorage.setItem(ADMIN_KEY, JSON.stringify({
      token: vo.token,
      user: vo.user,
      perms: vo.perms || [],
      superAdmin: !!vo.superAdmin
    }))
    emit('ok')
  } catch (e) {
    const m = e.message || '登录失败'
    if (m.includes('密码')) {
      errPass.value = m
    } else {
      errMsg.value = m
    }
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.page {
  min-height: 100vh;
  display: flex;
  background: #f7f6f1;
}

/* ---------------- 左：品牌介绍 ----------------
   深墨绿底 + 米白字，和右边白卡一眼分开。
   审核员不登录时，这一屏就是他看到的全部内容，所以正文要够读。
   不要在这里放假插画或大圆角卡片，越像营销页越容易被要求补材料。 */
.intro {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: 52px 56px 26px;
  box-sizing: border-box;
  background: #33473a;
}

.intro-in {
  max-width: 512px;
}

.brand {
  display: flex;
  align-items: baseline;
  gap: 9px;
}

.brand-name {
  font-size: 20px;
  font-weight: 600;
  letter-spacing: 3px;
  color: #fff;
}

.brand-suffix {
  font-size: 12.5px;
  letter-spacing: 4px;
  color: #9db0a1;
}

.slogan {
  margin: 40px 0 0;
  font-size: 26px;
  line-height: 1.55;
  font-weight: 600;
  letter-spacing: 0.5px;
  color: #fff;
}

.lead {
  margin: 18px 0 0;
  font-size: 13.5px;
  line-height: 2.05;
  color: #c2cec4;
}

.points {
  margin: 34px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 18px;
}

.points li {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding-left: 13px;
  border-left: 2px solid #4d6354;
}

.points b {
  font-size: 13px;
  font-weight: 600;
  color: #eef1ea;
}

.points span {
  font-size: 12.5px;
  line-height: 1.85;
  color: #a9b9ad;
}

/* 边界声明单独用一条线隔开：这段话是备案时最有用的一句，混在正文里会被读漏 */
.scope {
  margin: 36px 0 0;
  padding-top: 20px;
  border-top: 1px solid rgba(255, 255, 255, 0.13);
  font-size: 12.5px;
  line-height: 1.95;
  color: #a3b3a7;
}

.site-foot {
  display: flex;
  flex-wrap: wrap;
  gap: 18px;
  margin-top: 44px;
  font-size: 11.5px;
  color: #84978a;
}

/* ---------------- 右：登录卡 ---------------- */
.panel {
  flex: 0 0 520px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 40px 24px;
  box-sizing: border-box;
}

.card {
  width: 400px;
  max-width: 100%;
  padding: 34px 34px 28px;
  box-sizing: border-box;
  background: #fff;
  border: 1px solid var(--line);
  border-radius: var(--r-lg);
  box-shadow: 0 18px 44px rgba(28, 34, 30, 0.07);
}

h1 {
  margin: 0 0 7px;
  font-size: 19px;
  font-weight: 600;
  color: #1c221e;
  letter-spacing: 1px;
  text-align: center;
}

.sub {
  margin: 0 0 28px;
  font-size: 11.5px;
  letter-spacing: 3px;
  color: #a5aba5;
  text-align: center;
}

/* 手机上左侧整块不显示，边界声明和备案号挪到卡片底下 */
.m-scope,
.m-icp {
  display: none;
}

.form {
  display: flex;
  flex-direction: column;
}

.field {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 7px;
  margin-bottom: 4px;
}

.field > span {
  font-size: 12.5px;
  color: #5f6660;
}

.field input {
  height: 44px;
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: var(--r-sm);
  background: #fff;
  font-family: inherit;
  font-size: 14px;
  color: #1c221e;
  outline: none;
  transition: border-color 0.16s ease, box-shadow 0.16s ease;
}

.field input:focus {
  border-color: #9db3a1;
  box-shadow: 0 0 0 3px rgba(79, 113, 85, 0.09);
}

.field input::placeholder {
  color: #b6bbb5;
}

/* 出错只描红这一格 + 下面一行小字，不弹窗：弹窗会盖住输入框，改完还得关一次 */
.field.bad input {
  border-color: #d08a80;
}

.field.bad > span {
  color: #b0675c;
}

.eye {
  position: absolute;
  right: 10px;
  bottom: 12px;
  border: none;
  background: none;
  padding: 2px 4px;
  font-size: 12px;
  color: #9aa09a;
  cursor: pointer;
  font-family: inherit;
}

.err {
  margin: 6px 0 0;
  font-size: 12px;
  color: #b0675c;
  line-height: 1.6;
}

.err.msg {
  margin: 12px 0 0;
  padding: 9px 11px;
  background: #fbf3f1;
  border-radius: var(--r-sm);
}

.go {
  margin-top: 22px;
  height: 46px;
  border: none;
  border-radius: var(--r-sm);
  background: #4f7155;
  color: #fff;
  font-family: inherit;
  font-size: 14.5px;
  font-weight: 600;
  letter-spacing: 0.5px;
  cursor: pointer;
  transition: background 0.16s ease;
}

.go:hover:not(:disabled) {
  background: #456449;
}

.go:disabled {
  background: #b9c6ba;
  cursor: default;
}

.foot {
  margin: 18px 0 0;
  font-size: 11.5px;
  line-height: 1.8;
  color: #a8ada8;
}

/* 900 往下（平板竖屏、手机）：左边整块走 display:none，只剩登录卡。
   不用 v-if 判窗口宽，是因为这里没有图片和接口，省下的只是几十字文本，
   换一个 resize 监听不划算，还容易出现折叠屏横竖切换后判断没更新。 */
@media (max-width: 900px) {
  .intro {
    display: none;
  }

  .panel {
    flex: 1 1 auto;
    padding: 26px 20px;
  }

  .m-scope {
    display: block;
    max-width: 380px;
    margin: 22px 0 0;
    font-size: 11.5px;
    line-height: 1.85;
    color: #a5aba5;
    text-align: center;
  }

  .m-icp {
    display: block;
    margin: 10px 0 0;
    font-size: 11px;
    color: #b6bbb5;
  }
}
</style>
