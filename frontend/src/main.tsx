import { QueryClientProvider } from '@tanstack/react-query'
import { App as AntApp, ConfigProvider } from 'antd'
import koKR from 'antd/locale/ko_KR'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { RouterProvider } from 'react-router-dom'
import 'pretendard/dist/web/variable/pretendardvariable-dynamic-subset.css'
import { queryClient } from './app/queryClient'
import { router } from './app/router'
import { theme } from './app/theme'
import './index.css'
import './lib/format' // dayjs 한국어 설정

// 개발 모드에서는 기본으로 가짜 API(MSW)를 쓴다. 백엔드에 붙일 때는 .env.local에 VITE_USE_MOCK=false.
// 조건을 여기에 그대로 써야 배포 빌드(DEV=false)에서 MSW 코드가 통째로 빠진다.
async function enableMocking() {
  if (!(import.meta.env.DEV && import.meta.env.VITE_USE_MOCK !== 'false')) return
  const { worker } = await import('./mocks/browser')
  // 아직 가짜로 만들지 않은 API는 그대로 개발 서버 프록시로 넘긴다
  await worker.start({ onUnhandledFrame: 'bypass' })
}

enableMocking().then(() => {
  createRoot(document.getElementById('root')!).render(
    <StrictMode>
      <ConfigProvider locale={koKR} theme={theme}>
        <AntApp>
          <QueryClientProvider client={queryClient}>
            <RouterProvider router={router} />
          </QueryClientProvider>
        </AntApp>
      </ConfigProvider>
    </StrictMode>,
  )
})
