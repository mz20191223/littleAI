import { createApp } from 'vue'
import App from './App.vue'
import './style.css'

/**
 * 患者端和后台是两套完全不同的东西：
 *   患者端（#h5 / #login / #records）不用任何 el- 组件，只要 Vue + 自己的样式；
 *   后台全是 Element Plus（表格、表单、弹窗）。
 *
 * 所以按 hash 决定要不要加载后台那套 UI 依赖 —— 患者首屏因此不再下载
 * 1MB 的 Element Plus JS 和 414KB 的全量样式。
 *
 * 这里不做「先挂载再补装组件」：Element Plus 的全局组件必须在 render 前注册，
 * 后装会出现一帧未识别标签。宁可后台晚 100ms 出图，也不要患者多下 500KB。
 */
const PATIENT_ROUTES = ['#h5', '#login', '#records']
const isPatient = PATIENT_ROUTES.includes(window.location.hash)

const app = createApp(App)

if (isPatient) {
  app.mount('#app')
} else {
  import('./admin-bootstrap.js')
    .then(({ installAdminUI }) => {
      installAdminUI(app)
      app.mount('#app')
    })
    .catch((err) => {
      // 后台依赖加载失败不能白屏，至少把错误打到控制台，并给用户一句人话
      console.error('[boot] 后台 UI 依赖加载失败', err)
      document.body.innerHTML =
        '<div style="padding:40px;font:15px/1.8 system-ui;color:#333">' +
        '后台界面加载失败，请刷新页面重试。<br>' +
        '<span style="color:#999;font-size:13px">若持续失败，清一下浏览器缓存。</span>' +
        '</div>'
    })
}
