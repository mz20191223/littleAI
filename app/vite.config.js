import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    host: '0.0.0.0',
    // 通过 Cloudflare 隧道（xxx.trycloudflare.com）访问时，Vite 会因为 Host 不在白名单里
    // 直接返回 "Blocked request. This host is not allowed"。演示环境放开，仅 dev 生效。
    allowedHosts: true,
    proxy: {
      // 前端统一请求 /api，由 Vite 转到后端，避免跨域
      '/api': {
        target: 'http://127.0.0.1:8080',
        changeOrigin: true
      }
    }
  }
})
