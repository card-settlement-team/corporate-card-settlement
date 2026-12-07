import { api } from './client'
import type { HomeSummary } from './types'

/** API-HOME-001 홈 요약. 화면이 30초마다 조회하고, 결재 배지도 이 값을 쓴다. */
export async function getHomeSummary(): Promise<HomeSummary> {
  const res = await api.get<HomeSummary>('/home/summary')
  return res.data
}

export const homeKeys = {
  summary: ['home', 'summary'] as const,
}
