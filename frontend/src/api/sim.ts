import { simApi } from './client'

// 외부 시스템 제어판용 모의 서버 API(인터페이스 정의서 IF-SIM-001~004).
// nginx가 /sim/card/**, /sim/bank/**, /sim/erp/**를 각 모의 서버로 바로 넘긴다(팀 합의 11/27).
//
// nginx 규칙(infra/nginx/default.conf.template): /sim/card/X → mock-card:8081/sim/X,
//   /sim/bank/X → mock-bank:8082/sim/X, /sim/erp/X → mock-erp:8083/sim/X (#32부터 모의 ERP 있음).
//   예) /sim/card/mode → 모의 카드사 /sim/mode, /sim/erp/journals → 모의 ERP /sim/journals
//   배포 서버는 /sim/** 전체에 Basic Auth가 걸려 있다(브라우저가 처음 한 번 묻는다).
//   vite.config.ts의 개발 프록시도 같은 규칙으로 맞춰 두었다.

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
  const res = await simApi.get<SimModeResponse>(simUrl(server, '/mode'))
  return res.data
}

/** IF-SIM-001 모드 변경 */
export async function setSimMode(server: SimServer, body: SimModeRequest): Promise<SimModeResponse> {
  const res = await simApi.post<SimModeResponse>(simUrl(server, '/mode'), body)
  return res.data
}

/** 서버별 모드(인터페이스 정의서 '모의 모드' 시트) */
export const SIM_MODES: Record<SimServer, { mode: string; label: string; description: string }[]> = {
  card: [
    { mode: 'NORMAL', label: '정상', description: '카드 내역과 청구 내역을 그대로 보내요.' },
    { mode: 'DUPLICATE', label: '같은 내역 중복 전달', description: '같은 내역을 한 응답에 두 번 넣어요. 우리 쪽은 1건만 저장해야 해요.' },
    { mode: 'WRONG_BILL', label: '청구액 틀리게', description: '한 카드사의 거래 1건 청구 금액을 바꿔요. 월 마감 대사가 불일치를 잡아야 해요.' },
  ],
  bank: [
    { mode: 'NORMAL', label: '정상', description: '이체를 처리하고 바로 응답해요.' },
    { mode: 'DELAY', label: '응답 지연', description: '처리한 뒤 늦게 응답해요(기본 5초 > 응답 제한 3초).' },
    { mode: 'NO_RESPONSE', label: '무응답(처리는 됨)', description: '이체는 처리하고 응답만 보내지 않아요. 우리 쪽은 실패가 아니라 처리 중이어야 해요.' },
    { mode: 'BANK_RECORD_DIFF', label: '은행 기록 어긋나게', description: '일자별 이체 내역에서 금액을 1원 바꿔요. 이체 대사가 불일치를 잡아야 해요.' },
  ],
  erp: [
    { mode: 'NORMAL', label: '정상', description: '확정 전표를 받아요.' },
    { mode: 'FAILURE', label: '일시 장애', description: '전표 전송에 503으로 응답해요. 승인은 그대로 되고, 정상으로 돌리면 같은 전표번호로 다시 보내요.' },
  ],
}

// ── 시연용 카드·거래 (IF-SIM-002~004, 모의 카드사) ──

/** IF-CARD-001 items[] 한 건과 같은 형식 */
export interface SimCardTransaction {
  cardCompanyCode: string
  approvalNo: string
  transactionType: 'APPROVAL' | 'CANCEL'
  cardRefNo: string
  cardNoLast4: string
  transactedAt: string
  totalAmount: number
  supplyAmount: number
  vatAmount: number
  merchantName: string
  merchantBusinessNo: string | null
  registeredAt: string
}

export interface SimCard {
  cardRefNo: string
  cardCompanyCode: string
  cardNoLast4: string
  holderName: string
}

export interface SimTransactionRequest {
  cardRefNo: string
  transactionType: 'APPROVAL' | 'CANCEL'
  /** CANCEL이면 원 승인번호 필수 */
  approvalNo?: string
  /** APPROVAL이면 필수 */
  totalAmount?: number
  vatAmount?: number
  merchantName?: string
  transactedAt?: string
}

/** IF-SIM-003 시연용 카드 목록 */
export async function getSimCards(): Promise<SimCard[]> {
  const res = await simApi.get<{ items: SimCard[] }>(simUrl('card', '/cards'))
  return res.data.items
}

/** IF-SIM-004 최근 승인 중 취소되지 않은 것 */
export async function getSimRecentApprovals(cardRefNo?: string, limit = 20): Promise<SimCardTransaction[]> {
  const res = await simApi.get<{ items: SimCardTransaction[] }>(simUrl('card', '/transactions'), {
    params: { cardRefNo, limit },
  })
  return res.data.items
}

/** IF-SIM-002 카드 사용(승인)·취소 발생 */
export async function createSimTransaction(body: SimTransactionRequest): Promise<SimCardTransaction> {
  const res = await simApi.post<{ item: SimCardTransaction }>(simUrl('card', '/transactions'), body)
  return res.data.item
}

/** IF-SIM-005 모의 ERP가 받은 전표(같은 전표번호로 받은 요청 수). ERP 증명 장면용(DEC-44) */
export interface SimErpJournal {
  entryNo: string
  entryType: 'NORMAL' | 'REVERSAL'
  receivedAt: string
  requestCount: number
}

export async function getSimErpJournals(entryNo?: string): Promise<SimErpJournal[]> {
  const res = await simApi.get<{ items: SimErpJournal[] }>(simUrl('erp', '/journals'), { params: entryNo ? { entryNo } : undefined })
  return res.data.items
}

export const simKeys = {
  mode: (server: SimServer) => ['sim', 'mode', server] as const,
  cards: ['sim', 'cards'] as const,
  approvals: (cardRefNo?: string) => ['sim', 'approvals', cardRefNo ?? 'all'] as const,
  erpJournals: ['sim', 'erp-journals'] as const,
}
