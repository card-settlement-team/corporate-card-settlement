import dayjs from 'dayjs'
import type { MemberAuditEvent, MemberAuditHistory } from '../api/types'

// 가짜 로그인 실패 잠금과 사용자 감사 이력(DEC-47).
// - 5회 연속 틀리면 잠금(401 ACCOUNT_LOCKED), 잠긴 계정은 비밀번호를 보지 않는다.
// - 없는 아이디는 횟수를 세지 않는다(LOGIN_FAILED).
// - 권한 변경·부서장 지정·잠금·해제를 감사 이력에 남긴다(수정·삭제 없음).

export const MAX_LOGIN_FAIL = 5

interface LoginState {
  failCount: number
  lockedAt: string | null
}

const states = new Map<number, LoginState>()

export function loginState(memberId: number): LoginState {
  let s = states.get(memberId)
  if (!s) {
    s = { failCount: 0, lockedAt: null }
    states.set(memberId, s)
  }
  return s
}

export const auditHistories: MemberAuditHistory[] = []
let nextAuditId = 1

export function addAudit(entry: Omit<MemberAuditHistory, 'auditHistoryId' | 'occurredAt'>) {
  auditHistories.unshift({ ...entry, auditHistoryId: nextAuditId++, occurredAt: dayjs().format('YYYY-MM-DDTHH:mm:ssZ') })
}

/** 비밀번호가 틀렸을 때. 5회째면 잠그고 true */
export function recordLoginFailure(member: { id: number; loginId: string; name: string }): boolean {
  const s = loginState(member.id)
  if (s.lockedAt) return true
  s.failCount += 1
  if (s.failCount >= MAX_LOGIN_FAIL) {
    s.lockedAt = dayjs().format('YYYY-MM-DDTHH:mm:ssZ')
    addAudit({
      eventType: 'ACCOUNT_LOCK',
      targetMemberId: member.id,
      targetLoginId: member.loginId,
      targetName: member.name,
      departmentCode: null,
      beforeValue: 'UNLOCKED',
      afterValue: 'LOCKED',
      actorLoginId: 'SYSTEM',
    })
    return true
  }
  return false
}

// 시연용: 정사원(jung.staff)은 이미 5회 틀려 잠겨 있고, 지난주 권한 변경 이력이 하나 있다
function seed() {
  const lockedAt = dayjs().subtract(40, 'minute').format('YYYY-MM-DDTHH:mm:ssZ')
  states.set(13, { failCount: MAX_LOGIN_FAIL, lockedAt })
  states.set(14, { failCount: 2, lockedAt: null })
  auditHistories.push(
    {
      auditHistoryId: nextAuditId++,
      eventType: 'ACCOUNT_LOCK',
      targetMemberId: 13,
      targetLoginId: 'jung.staff',
      targetName: '정사원',
      departmentCode: null,
      beforeValue: 'UNLOCKED',
      afterValue: 'LOCKED',
      actorLoginId: 'SYSTEM',
      occurredAt: lockedAt,
    },
    {
      auditHistoryId: nextAuditId++,
      eventType: 'ROLE_CHANGE',
      targetMemberId: 21,
      targetLoginId: 'seo.fin',
      targetName: '서주임',
      departmentCode: null,
      beforeValue: 'EMPLOYEE',
      afterValue: 'EMPLOYEE,FINANCE',
      actorLoginId: 'choi.admin',
      occurredAt: dayjs().subtract(6, 'day').hour(14).minute(5).format('YYYY-MM-DDTHH:mm:ssZ'),
    },
  )
}
seed()

export function resetLoginFailure(memberId: number) {
  const s = loginState(memberId)
  s.failCount = 0
}

export type { MemberAuditEvent }
