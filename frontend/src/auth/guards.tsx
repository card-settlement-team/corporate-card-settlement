import type { ReactNode } from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import type { Role } from '../api/types'
import { ForbiddenPage } from '../pages/ForbiddenPage'
import { hasRole, useSession } from './session'

/** 로그인하지 않았거나 토큰이 만료되면 로그인 화면으로 */
export function RequireAuth({ children }: { children: ReactNode }) {
  const session = useSession()
  const location = useLocation()
  if (!session) {
    return <Navigate to="/login" replace state={{ from: location.pathname }} />
  }
  return children
}

/**
 * 메뉴에 없는 화면을 주소로 직접 열었을 때 안내 화면을 보여 준다.
 * 실제 권한 판단은 서버가 하고(403), 이건 화면 안내용이다.
 */
export function RequireRole({ roles, children }: { roles: Role[]; children: ReactNode }) {
  const session = useSession()
  if (!hasRole(session?.user, ...roles)) {
    return <ForbiddenPage />
  }
  return children
}
