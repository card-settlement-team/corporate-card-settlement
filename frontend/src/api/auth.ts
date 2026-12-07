import { api } from './client'
import type { LoginRequest, LoginResponse } from './types'

/** API-AUTH-001 로그인 */
export async function login(body: LoginRequest): Promise<LoginResponse> {
  const res = await api.post<LoginResponse>('/auth/login', body)
  return res.data
}
