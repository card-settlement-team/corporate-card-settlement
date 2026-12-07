import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// 개발 서버 프록시. 배포에서는 nginx가 같은 일을 한다.
// - /api/**        → 메인 서버(8080)
// - /sim/card/**   → 모의 카드사(8081)
// - /sim/bank/**   → 모의 은행(8082)
// - /sim/erp/**    → 모의 ERP(8083)
// 포트는 backend application.yml의 external.* 기본값과 같다.
// /sim/card/X → 모의 카드사 /sim/X (nginx 규칙과 같게, src/api/sim.ts 참고).
const MAIN_SERVER = process.env.VITE_PROXY_API ?? 'http://localhost:8080'

function simProxy(prefix: string, target: string) {
  return {
    target,
    changeOrigin: true,
    rewrite: (path: string) => path.replace(new RegExp(`^${prefix}`), '/sim'),
  }
}

export default defineConfig({
  plugins: [react()],
  server: {
    port: 5173,
    proxy: {
      '/api': { target: MAIN_SERVER, changeOrigin: true },
      '/sim/card': simProxy('/sim/card', 'http://localhost:8081'),
      '/sim/bank': simProxy('/sim/bank', 'http://localhost:8082'),
      '/sim/erp': simProxy('/sim/erp', 'http://localhost:8083'),
    },
  },
})
