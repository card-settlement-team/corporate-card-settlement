// 가짜 모의 서버 모드(인터페이스 정의서 '모의 모드' 시트).
// 제어판 화면이 /sim/{card|bank|erp}/sim/mode로 바꾸고, 가짜 마감·이체·대사가 이 값을 본다.

export interface SimState {
  mode: string
  delayMillis: number | null
  cardCompanyCode?: string
  diffAmount?: number
  transferNo?: string
  changedAt: string
}

const nowIso = () => new Date().toISOString()

export const simModes: Record<'card' | 'bank' | 'erp', SimState> = {
  card: { mode: 'NORMAL', delayMillis: null, changedAt: nowIso() },
  bank: { mode: 'NORMAL', delayMillis: null, changedAt: nowIso() },
  erp: { mode: 'NORMAL', delayMillis: null, changedAt: nowIso() },
}
