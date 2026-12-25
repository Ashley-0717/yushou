import vue from '@vitejs/plugin-vue'
import { defineConfig, loadEnv } from 'vite'

// 前后端联调：/api 由 Vite 代理，默认直连线上 HK 生产后端。
// 需要连本地 api 时：VITE_API_TARGET=http://localhost:8080 npm run dev
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const target = env.VITE_API_TARGET || 'https://yushou.yanlei.fun'
  return {
    plugins: [vue()],
    server: {
      port: 5173,
      proxy: {
        '/api': {
          target,
          changeOrigin: true,
          secure: true,
        },
      },
    },
  }
})
