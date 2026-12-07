import type { ThemeConfig } from 'antd'

// 화면 전체의 색·글꼴·모서리. 화면 코드에서 색을 직접 쓰지 말고 여기 값을 쓴다.

export const colors = {
  /** 대표색(남색 계열) */
  primary: '#2547d0',
  primaryDark: '#1a2f8a',
  primarySoft: '#eef2ff',
  /** 왼쪽 메뉴 바탕 */
  navy: '#0f1b3d',
  navyLight: '#1a2a55',
  ink: '#111827',
  muted: '#6b7280',
  border: '#e5e7eb',
  page: '#f4f6fb',
  surface: '#ffffff',
  success: '#16a34a',
  successSoft: '#ecfdf3',
  warning: '#d97706',
  warningSoft: '#fff7ed',
  danger: '#dc2626',
  dangerSoft: '#fef2f2',
  info: '#0891b2',
  infoSoft: '#ecfeff',
  violet: '#7c3aed',
  violetSoft: '#f5f3ff',
}

/** 아이콘 배경·강조에 쓰는 색 묶음 */
export type Tone = 'primary' | 'success' | 'warning' | 'danger' | 'info' | 'violet' | 'neutral'

const TONES: Record<Tone, { fg: string; bg: string }> = {
  primary: { fg: colors.primary, bg: colors.primarySoft },
  success: { fg: colors.success, bg: colors.successSoft },
  warning: { fg: colors.warning, bg: colors.warningSoft },
  danger: { fg: colors.danger, bg: colors.dangerSoft },
  info: { fg: colors.info, bg: colors.infoSoft },
  violet: { fg: colors.violet, bg: colors.violetSoft },
  neutral: { fg: colors.muted, bg: '#f3f4f6' },
}

export function toneColors(tone: Tone) {
  return TONES[tone]
}

export const FONT_FAMILY =
  "'Pretendard Variable', Pretendard, -apple-system, BlinkMacSystemFont, 'Malgun Gothic', 'Apple SD Gothic Neo', sans-serif"

export const theme: ThemeConfig = {
  token: {
    colorPrimary: colors.primary,
    colorSuccess: colors.success,
    colorWarning: colors.warning,
    colorError: colors.danger,
    colorInfo: colors.primary,
    colorText: colors.ink,
    colorTextSecondary: colors.muted,
    colorBorder: colors.border,
    colorBorderSecondary: '#eef0f4',
    colorBgLayout: colors.page,
    fontFamily: FONT_FAMILY,
    fontSize: 14,
    borderRadius: 8,
    borderRadiusLG: 12,
    controlHeight: 36,
    boxShadowTertiary: '0 1px 2px rgba(16, 24, 40, 0.04), 0 1px 3px rgba(16, 24, 40, 0.06)',
  },
  components: {
    Layout: {
      siderBg: colors.navy,
      headerBg: colors.surface,
      headerHeight: 64,
      headerPadding: '0 24px',
      bodyBg: colors.page,
    },
    Menu: {
      darkItemBg: colors.navy,
      darkSubMenuItemBg: colors.navy,
      darkItemSelectedBg: colors.primary,
      darkItemColor: 'rgba(255,255,255,0.72)',
      darkItemHoverColor: '#ffffff',
      darkGroupTitleColor: 'rgba(255,255,255,0.4)',
      itemHeight: 40,
      itemBorderRadius: 8,
      itemMarginInline: 12,
      groupTitleFontSize: 12,
    },
    Card: {
      paddingLG: 20,
    },
    Table: {
      headerBg: '#f8fafc',
      headerColor: colors.muted,
      rowHoverBg: '#f8faff',
    },
    Tag: {
      defaultBg: '#f3f4f6',
    },
  },
}
