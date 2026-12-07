import { QueryClient } from '@tanstack/react-query'
import { ApiError } from '../api/client'

export const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      // 4xx는 다시 불러도 결과가 같으니 재시도하지 않는다. 연결 오류·5xx만 한 번.
      retry: (failureCount, error) => {
        if (error instanceof ApiError && error.status >= 400 && error.status < 500) return false
        return failureCount < 1
      },
      refetchOnWindowFocus: false,
    },
    mutations: {
      // 상태를 바꾸는 요청은 자동 재시도하지 않는다(멱등키 규칙은 화면에서 직접 다룸).
      retry: false,
    },
  },
})
