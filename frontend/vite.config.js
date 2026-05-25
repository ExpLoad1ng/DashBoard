import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { fileURLToPath, URL } from 'node:url'

const projectRoot = fileURLToPath(new URL('.', import.meta.url))

export default defineConfig({
  // 显式指定 root，方便在仓库根目录或 frontend 目录下都能稳定构建。
  root: projectRoot,
  plugins: [vue()],
  build: {
    rollupOptions: {
      output: {
        // 将大依赖拆成独立 chunk，避免业务代码和 ECharts/Vue 混在一个包里。
        manualChunks: {
          vue: ['vue'],
          echarts: ['echarts'],
          stomp: ['@stomp/stompjs', 'sockjs-client']
        }
      }
    }
  },
  server: {
    host: '0.0.0.0',
    port: 5173,
    proxy: {
      // 开发环境把 REST 与 WebSocket 请求代理到 Spring Boot，前端代码无需写死后端地址。
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true
      },
      '/ws-monitor': {
        target: 'http://localhost:8080',
        changeOrigin: true,
        ws: true
      }
    }
  }
})
