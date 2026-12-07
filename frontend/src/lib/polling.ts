import type { Query } from '@tanstack/react-query'

// 폴링 주기(팀 합의 11/27): 이체·마감·제어판 3초, 결재 배지·홈 30초.
// 처리 중인 것이 없으면 멈춘다.

export const POLL_FAST_MS = 3_000
export const POLL_SLOW_MS = 30_000

/**
 * React Query refetchInterval에 넣는다.
 * 예: refetchInterval: pollWhile((d) => d.processingCount > 0)
 */
export function pollWhile<T>(isActive: (data: T) => boolean, intervalMs = POLL_FAST_MS) {
  return (query: Query<T, Error, T, readonly unknown[]>) => {
    const data = query.state.data
    if (data === undefined) return false
    return isActive(data) ? intervalMs : false
  }
}
