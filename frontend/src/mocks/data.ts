import type { HomeSummary, LoginUser } from '../api/types'

// 가짜 API용 데이터. 값은 API 명세서 v0.0.7의 예시 응답을 따른다.
// 실제 초기 데이터(테이블 정의서 '공유 기준 데이터')와 다를 수 있다.

export const MOCK_PASSWORD = 'password'

export interface MockUser extends LoginUser {
  loginId: string
}

export const MOCK_USERS: MockUser[] = [
  {
    id: 12,
    loginId: 'kim.employee',
    name: '김직원',
    departmentCode: 'D110',
    departmentName: '영업1팀',
    position: '사원',
    roles: ['EMPLOYEE'],
  },
  {
    id: 3,
    loginId: 'park.lead',
    name: '박팀장',
    departmentCode: 'D110',
    departmentName: '영업1팀',
    position: '팀장',
    roles: ['EMPLOYEE', 'APPROVER'],
  },
  {
    id: 20,
    loginId: 'lee.finance',
    name: '이재무',
    departmentCode: 'D300',
    departmentName: '재무팀',
    position: '대리',
    roles: ['EMPLOYEE', 'FINANCE'],
  },
  {
    // 이체 2인 승인 시연용 두 번째 재무 담당자(DEC-45: lee.finance 등록 → park.finance 승인)
    id: 23,
    loginId: 'park.finance',
    name: '박재무',
    departmentCode: 'D300',
    departmentName: '재무팀',
    position: '사원',
    roles: ['EMPLOYEE', 'FINANCE'],
  },
  {
    id: 1,
    loginId: 'choi.admin',
    name: '최관리',
    departmentCode: 'D900',
    departmentName: '경영지원팀',
    position: '과장',
    roles: ['EMPLOYEE', 'ADMIN'],
  },
]

export function homeSummaryFor(user: LoginUser): HomeSummary {
  const isApprover = user.roles.includes('APPROVER')
  const isFinance = user.roles.includes('FINANCE')
  return {
    monthlyUsageAmount: 182000,
    unclaimedCount: 3,
    pendingApprovalCount: isApprover ? 2 : null,
    closingMonth: isFinance ? '2026-11' : null,
    closingStatus: isFinance ? 'OPEN' : null,
    processingTransferCount: isFinance ? 0 : null,
    reconMismatchCount: isFinance ? 0 : null,
  }
}
