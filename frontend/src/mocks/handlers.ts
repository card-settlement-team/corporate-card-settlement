import { http, HttpResponse, delay } from 'msw'
import type { ErrorResponse, LoginRequest, LoginResponse } from '../api/types'
import { MOCK_PASSWORD, MOCK_USERS, homeSummaryFor, type MockUser } from './data'

// API 명세서의 예시 응답으로 만든 가짜 API.
// 화면을 하나 만들 때마다 그 화면이 쓰는 API를 여기에 더한다.

const TOKEN_PREFIX = 'mock-token-'

function traceId() {
  return crypto.randomUUID().replaceAll('-', '').slice(0, 16)
}

function error(status: number, code: string, message: string) {
  const body: ErrorResponse = { code, message, fieldErrors: null, traceId: traceId() }
  return HttpResponse.json(body, { status })
}

/** Authorization 헤더로 가짜 사용자를 찾는다. 없으면 null → 401 */
function currentUser(request: Request): MockUser | null {
  const auth = request.headers.get('Authorization') ?? ''
  const token = auth.replace(/^Bearer /, '')
  if (!token.startsWith(TOKEN_PREFIX)) return null
  const id = Number(token.slice(TOKEN_PREFIX.length))
  return MOCK_USERS.find((u) => u.id === id) ?? null
}

const unauthorized = () => error(401, 'UNAUTHORIZED', '로그인이 필요합니다.')

export const handlers = [
  // API-AUTH-001 로그인
  http.post('/api/auth/login', async ({ request }) => {
    await delay(300)
    const body = (await request.json()) as LoginRequest
    const user = MOCK_USERS.find((u) => u.loginId === body.loginId)
    if (!user || body.password !== MOCK_PASSWORD) {
      return error(401, 'LOGIN_FAILED', '아이디 또는 비밀번호가 올바르지 않습니다.')
    }
    const { loginId: _loginId, ...loginUser } = user
    const res: LoginResponse = {
      accessToken: `${TOKEN_PREFIX}${user.id}`,
      expiresIn: 7200,
      user: loginUser,
    }
    return HttpResponse.json(res)
  }),

  // API-HOME-001 홈 요약
  http.get('/api/home/summary', async ({ request }) => {
    await delay(200)
    const user = currentUser(request)
    if (!user) return unauthorized()
    return HttpResponse.json(homeSummaryFor(user))
  }),
]
