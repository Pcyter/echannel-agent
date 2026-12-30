import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      // 所有 /api/** 统一转发 Python 网关 :9080（前缀剥离与转发由网关负责）
      '/api': {
        target: 'http://127.0.0.1:9080',
        changeOrigin: true
      }
    }
  }
})
