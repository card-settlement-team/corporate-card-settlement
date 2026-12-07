import { colors } from '../app/theme'

/** 로고 표시: 카드 모양 위에 체크 표시(정산 완료) */
export function BrandMark({ size = 32 }: { size?: number }) {
  return (
    <svg width={size} height={size} viewBox="0 0 32 32" aria-hidden="true">
      <rect x="1" y="1" width="30" height="30" rx="9" fill={colors.primary} />
      <rect x="7" y="9" width="18" height="13" rx="2.5" fill="none" stroke="#fff" strokeWidth="1.8" />
      <path d="M7 13h18" stroke="#fff" strokeWidth="1.8" />
      <path d="M13.5 18.2l2 2 4-4" fill="none" stroke="#a5f3c4" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  )
}

export function BrandName({ light = false }: { light?: boolean }) {
  return (
    <div style={{ lineHeight: 1.15 }}>
      <div style={{ fontWeight: 700, fontSize: 15, color: light ? '#fff' : colors.ink, letterSpacing: '-0.01em' }}>
        법인카드 정산
      </div>
      <div style={{ fontSize: 11, color: light ? 'rgba(255,255,255,0.55)' : colors.muted }}>Corporate Card Settlement</div>
    </div>
  )
}
