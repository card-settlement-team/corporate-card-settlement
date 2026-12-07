// 자주 쓰는 용도와 연결된 계정과목.
// 실제 서비스(고위드 '용도별 계정과목 설정' 등)처럼 용도를 고르면 계정과목이 같이 채워진다.
// 계정과목 코드는 테이블 정의서 '코드값' 시트의 초기 데이터.

export interface PurposePreset {
  label: string
  purpose: string
  accountCode: string
}

export const PURPOSE_PRESETS: PurposePreset[] = [
  { label: '팀 식대·회식', purpose: '팀 식대', accountCode: '811' },
  { label: '고객 미팅', purpose: '고객사 미팅', accountCode: '813' },
  { label: '출장 교통비', purpose: '출장 교통비', accountCode: '812' },
  { label: '차량 주유', purpose: '업무 차량 주유', accountCode: '822' },
  { label: '사무용품', purpose: '사무용품 구매', accountCode: '830' },
  { label: '통신비', purpose: '업무용 통신비', accountCode: '814' },
]
