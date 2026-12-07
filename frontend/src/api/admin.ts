import { api } from './client'
import type { MemberAdminItem, Page, Role } from './types'

// 사용자·조직도 관리 (백엔드 B, API-ADM-001~003). ADMIN 전용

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

export const adminKeys = {
  all: ['admin'] as const,
  members: (departmentCode?: string) => ['admin', 'members', departmentCode ?? 'all'] as const,
}
