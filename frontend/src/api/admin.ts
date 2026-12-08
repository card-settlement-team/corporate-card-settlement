import { api } from './client'
import type { MemberAdminItem, MemberAuditEvent, MemberAuditHistory, Page, Role, UnlockResponse } from './types'

// 사용자·조직도 관리 (백엔드 B, API-ADM-001~005). ADMIN 전용

/** API-ADM-001 사용자 목록. roles의 APPROVER는 부서장이면 서버가 계산해 넣는다 */
export async function getMembers(query: { departmentCode?: string; page?: number; size?: number }): Promise<Page<MemberAdminItem>> {
  const res = await api.get<Page<MemberAdminItem>>('/admin/members', { params: query })
  return res.data
}

/**
 * API-ADM-002 권한 변경(목록을 통째로). EMPLOYEE·FINANCE·ADMIN 중에서만.
 * APPROVER를 보내면 400, 본인 권한을 바꾸면 403 SELF_ROLE_CHANGE_NOT_ALLOWED
 */
export async function updateMemberRoles(memberId: number, roles: Exclude<Role, 'APPROVER'>[]): Promise<{ memberId: number; roles: Role[] }> {
  const res = await api.put<{ memberId: number; roles: Role[] }>(`/admin/members/${memberId}/roles`, { roles })
  return res.data
}

/** API-ADM-003 부서장 지정. 그 부서 소속만 가능(아니면 400) */
export async function setDepartmentManager(departmentCode: string, memberId: number): Promise<{ departmentCode: string; managerMemberId: number }> {
  const res = await api.put<{ departmentCode: string; managerMemberId: number }>(`/admin/departments/${departmentCode}/manager`, { memberId })
  return res.data
}

/** API-ADM-004 잠금 해제(DEC-47). 잠기지 않았으면 409 ACCOUNT_NOT_LOCKED(두 번 누른 경우) */
export async function unlockMember(memberId: number): Promise<UnlockResponse> {
  const res = await api.put<UnlockResponse>(`/admin/members/${memberId}/unlock`)
  return res.data
}

/** API-ADM-005 사용자 감사 이력(권한 변경·부서장 지정·잠금·해제). 최근 순 */
export async function getAuditHistories(query: {
  memberId?: number
  eventType?: MemberAuditEvent
  page?: number
  size?: number
}): Promise<Page<MemberAuditHistory>> {
  const res = await api.get<Page<MemberAuditHistory>>('/admin/member-audit-histories', { params: query })
  return res.data
}

export const adminKeys = {
  all: ['admin'] as const,
  members: (departmentCode?: string) => ['admin', 'members', departmentCode ?? 'all'] as const,
  audits: (query: object) => ['admin', 'audits', query] as const,
}
