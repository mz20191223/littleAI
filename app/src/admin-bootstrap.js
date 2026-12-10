/**
 * 后台专用的 UI 依赖。
 *
 * 为什么单独一个文件：患者端（#h5 / #login / #records）一个 el- 组件都没用，
 * 但以前 main.js 里 `app.use(ElementPlus)` 是全量的，患者首屏要白下 1MB 的
 * Element Plus JS + 414KB 样式。gzip 后约 500KB，1Mbps 带宽就是 4 秒。
 *
 * 拆出来之后，只有进后台才会 import 这个文件，Rollup 会把它单独打成一个
 * chunk，患者端永远不下载。
 */
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import 'element-plus/dist/index.css'

export function installAdminUI(app) {
  // 图标按名字全局注册，后台各页面直接写 <el-icon><Setting /></el-icon> 或 :icon="Plus"
  for (const [key, comp] of Object.entries(ElementPlusIconsVue)) {
    app.component(key, comp)
  }
  app.use(ElementPlus, { locale: zhCn })
}
