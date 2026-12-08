import { useSyncExternalStore } from 'react'
import type { LoginResponse, LoginUser, Role } from '../api/types'

// 토큰은 sessionStorage에만 둔다(API 명세서 공통 규칙, DEC-27). localStorage 금지.
// 탭을 닫으면 로그아웃되고, 새 탭에서는 다시 로그인한다.

const STORAGE_KEY = 'ccs.session'

export interface Session {
  token: string
  user: LoginUser
  /** 로그인할 때 쓴 ID. 응답 user에는 없어서 따로 둔다(이체 등록자 createdBy와 비교) */
  loginId?: string
  /** epoch ms */
  expiresAt: number
}

export type LogoutReason = 'logout' | 'expired'

let current: Session | null = load()
let lastLogoutReason: LogoutReason | null = null
const listeners = new Set<() => void>()

function load(): Session | null {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw) as Session
    if (!parsed.token || Date.now() >= parsed.expiresAt) {
      sessionStorage.removeItem(STORAGE_KEY)
      return null
    }
    return parsed
  } catch {
    return null
  }
}

function emit() {
  listeners.forEach((listener) => listener())
}

export function getSession(): Session | null {
  if (current && Date.now() >= current.expiresAt) {
    clearSession('expired')
  }
  return current
}

export function getToken(): string | null {
  return getSession()?.token ?? null
}

export function saveSession(res: LoginResponse, loginId?: string) {
  current = {
    token: res.accessToken,
    user: res.user,
    loginId,
    expiresAt: Date.now() + res.expiresIn * 1000,
  }
  lastLogoutReason = null
  try {
    sessionStorage.setItem(STORAGE_KEY, JSON.stringify(current))
  } catch {
    // 저장이 막힌 환경에서도 이번 탭 안에서는 메모리 값으로 동작
  }
  emit()
}

/** 로그아웃은 화면에서 토큰을 지우는 것(DEC-27). 401을 받아도 여기로 온다. */
export function clearSession(reason: LogoutReason = 'logout') {
  if (!current) return
  current = null
  lastLogoutReason = reason
  try {
    sessionStorage.removeItem(STORAGE_KEY)
  } catch {
    // 무시
  }
  emit()
}

/** 로그인 화면에서 "로그인이 만료되었습니다" 안내를 한 번만 보여 주기 위해 꺼내 쓴다. */
export function consumeLogoutReason(): LogoutReason | null {
  const reason = lastLogoutReason
  lastLogoutReason = null
  return reason
}

function subscribe(listener: () => void) {
  listeners.add(listener)
  return () => listeners.delete(listener)
}

export function useSession(): Session | null {
  return useSyncExternalStore(subscribe, () => current)
}

/** 메뉴 표시용. API 권한은 서버가 요청마다 다시 확인한다. */
export function hasRole(user: LoginUser | null | undefined, ...roles: Role[]): boolean {
  if (!user) return false
  if (roles.length === 0) return true
  return roles.some((role) => user.roles.includes(role))
}
