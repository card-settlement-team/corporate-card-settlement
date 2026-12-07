import { simApi } from './client'

// 외부 시스템 제어판용 모의 서버 API(인터페이스 정의서 IF-SIM-001~004).
// nginx가 /sim/card/**, /sim/bank/**, /sim/erp/**를 각 모의 서버로 바로 넘긴다(팀 합의 11/27).
//
// TODO(한승희 확인): nginx가 앞부분(/sim/card)을 떼고 넘기는지에 따라 실제 주소가 달라진다.
//   떼고 넘기면 → /sim/card + /sim/mode = /sim/card/sim/mode (지금 설정)
//   그대로 넘기면 → 모의 서버 경로에 맞춰 아래 path만 고친다.
//   vite.config.ts의 개발 프록시도 같은 규칙(앞부분 떼기)으로 맞춰 두었다.

export type SimServer = 'card' | 'bank' | 'erp'

const BASE: Record<SimServer, string> = {
  card: '/sim/card',
  bank: '/sim/bank',
  erp: '/sim/erp',
}

export function simUrl(server: SimServer, path: string) {
  return `${BASE[server]}${path}`
}

export interface SimModeResponse {
  server: 'CARD' | 'BANK' | 'ERP'
  mode: string
  delayMillis: number | null
  changedAt: string
}

export interface SimModeRequest {
  mode: string
  delayMillis?: number
  cardCompanyCode?: string
  diffAmount?: number
  transferNo?: string
}

/** IF-SIM-001 현재 모드 조회 */
export async function getSimMode(server: SimServer): Promise<SimModeResponse> {
  const res = await simApi.get<SimModeResponse>(simUrl(server, '/sim/mode'))
  return res.data
}

/** IF-SIM-001 모드 변경 */
export async function setSimMode(server: SimServer, body: SimModeRequest): Promise<SimModeResponse> {
  const res = await simApi.post<SimModeResponse>(simUrl(server, '/sim/mode'), body)
  return res.data
}

/** 서버별 모드(인터페이스 정의서 '모의 모드' 시트) */
export const SIM_MODES: Record<SimServer, { mode: string; label: string }[]> = {
  card: [
    { mode: 'NORMAL', label: '정상' },
    { mode: 'DUPLICATE', label: '같은 내역 중복 전달' },
    { mode: 'WRONG_BILL', label: '청구액 틀리게' },
  ],
  bank: [
    { mode: 'NORMAL', label: '정상' },
    { mode: 'DELAY', label: '응답 지연' },
    { mode: 'NO_RESPONSE', label: '무응답(처리는 됨)' },
    { mode: 'BANK_RECORD_DIFF', label: '은행 기록 어긋나게' },
  ],
  erp: [
    { mode: 'NORMAL', label: '정상' },
    { mode: 'FAILURE', label: '일시 장애' },
  ],
}
