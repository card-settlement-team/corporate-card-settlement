import axios, { AxiosError } from 'axios'
import { clearSession, getToken } from '../auth/session'
import type { ErrorResponse, FieldError } from './types'

/**
 * 화면에서 다루는 오류는 모두 이 형식으로 바꾼다.
 * 분기는 code로 하고, 화면에는 message를 그대로 보여 준다(API 명세서 '오류 코드' 시트).
 */
export class ApiError extends Error {
  /** HTTP 상태. 응답을 못 받았으면 0 */
  status: number
  code: string
  fieldErrors: FieldError[]
  traceId?: string

  constructor(status: number, body: ErrorResponse) {
    super(body.message)
    this.name = 'ApiError'
    this.status = status
    this.code = body.code
    this.fieldErrors = body.fieldErrors ?? []
    this.traceId = body.traceId
  }

  /** 응답을 받지 못함(시간 초과·연결 끊김). 서버에는 요청이 들어갔을 수 있다. */
  get isNoResponse() {
    return this.status === 0
  }
}

export const NETWORK_ERROR = 'NETWORK_ERROR'
export const TIMEOUT = 'TIMEOUT'

function toApiError(err: AxiosError<ErrorResponse>): ApiError {
  const res = err.response
  if (!res) {
    const timedOut = err.code === 'ECONNABORTED' || err.code === 'ETIMEDOUT'
    return new ApiError(0, {
      code: timedOut ? TIMEOUT : NETWORK_ERROR,
      message: timedOut
        ? '응답이 늦어지고 있습니다. 잠시 후 결과를 다시 확인해 주세요.'
        : '서버와 연결하지 못했습니다. 잠시 후 다시 시도해 주세요.',
    })
  }
  const body = res.data
  if (body && typeof body === 'object' && 'code' in body) {
    return new ApiError(res.status, {
      ...body,
      traceId: body.traceId ?? res.headers['x-trace-id'],
    })
  }
  return new ApiError(res.status, {
    code: `HTTP_${res.status}`,
    message: '처리 중 오류가 발생했습니다.',
    traceId: res.headers['x-trace-id'],
  })
}

/** 메인 서버 /api/** 호출용 */
export const api = axios.create({
  baseURL: '/api',
  timeout: 10_000,
  headers: { 'Content-Type': 'application/json' },
})

api.interceptors.request.use((config) => {
  const token = getToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

api.interceptors.response.use(
  (res) => res,
  (err: AxiosError<ErrorResponse>) => {
    const apiError = toApiError(err)
    // 토큰 없음·만료 → 로그인 화면. 로그인 요청 자체의 401(LOGIN_FAILED, ACCOUNT_LOCKED)은
    // 로그인 화면이 message만 보여 준다('만료' 안내가 남지 않게 세션을 건드리지 않는다).
    const isLoginRequest = err.config?.url === '/auth/login'
    if (apiError.status === 401 && !isLoginRequest && apiError.code !== 'LOGIN_FAILED') {
      clearSession('expired')
    }
    return Promise.reject(apiError)
  },
)

/**
 * 모의 서버 제어판 /sim/** 호출용. 토큰을 붙이지 않는다(배포 서버는 nginx 기본 인증).
 * 브라우저 비밀번호 창이 떠 있는 동안에도 시간이 흘러, 입력 중에 취소되지 않게 30초로 둔다.
 */
export const simApi = axios.create({
  timeout: 30_000,
  headers: { 'Content-Type': 'application/json' },
})

simApi.interceptors.response.use(
  (res) => res,
  (err: AxiosError<ErrorResponse>) => Promise.reject(toApiError(err)),
)
