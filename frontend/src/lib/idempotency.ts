import { useCallback, useState } from 'react'
import { ApiError } from '../api/client'

// 멱등키 규칙(API 명세서 공통 규칙, DEC-15)
// - 결의 작성 화면이나 이체 확인 창이 열릴 때 한 번 만든다. 클릭할 때마다 만들지 않는다.
// - 5xx·시간 초과·연결 끊김 → 같은 키로 다시 보낸다(서버는 4xx·5xx를 저장하지 않는다).
// - 409 REQUEST_IN_PROGRESS → 1~2초 뒤 같은 키, 같은 요청으로 다시 보낸다.
// - 그 밖의 4xx(내용을 고쳐야 하는 오류)나 성공 → 다음 제출 때 새 키를 쓴다.
// - 요청 중에는 버튼을 비활성화한다.

export const IDEMPOTENCY_HEADER = 'Idempotency-Key'

export function newIdempotencyKey(): string {
  return crypto.randomUUID()
}

/** 이 오류 뒤에 같은 키로 다시 보내도 되는가 */
export function shouldKeepKey(err: unknown): boolean {
  if (!(err instanceof ApiError)) return true
  return err.isNoResponse || err.status >= 500 || err.code === 'REQUEST_IN_PROGRESS'
}

export function idempotencyHeaders(key: string) {
  return { [IDEMPOTENCY_HEADER]: key }
}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

/**
 * REQUEST_IN_PROGRESS가 오면 같은 키로 1.5초 뒤 다시 보낸다(최대 attempts번).
 * 다른 오류는 그대로 던진다.
 */
export async function sendWithIdempotency<T>(
  send: () => Promise<T>,
  attempts = 3,
): Promise<T> {
  for (let i = 0; ; i++) {
    try {
      return await send()
    } catch (err) {
      const inProgress = err instanceof ApiError && err.code === 'REQUEST_IN_PROGRESS'
      if (!inProgress || i >= attempts - 1) throw err
      await sleep(1500)
    }
  }
}

/**
 * 화면(또는 확인 창)이 열릴 때 키를 하나 만든다.
 * 요청이 끝나면 settle(error)를 불러 규칙에 따라 키를 유지하거나 새로 만든다.
 */
export function useIdempotencyKey() {
  const [key, setKey] = useState(newIdempotencyKey)

  const renew = useCallback(() => setKey(newIdempotencyKey()), [])

  /** 성공이면 error 없이, 실패면 error를 넘긴다. */
  const settle = useCallback((error?: unknown) => {
    if (error === undefined || !shouldKeepKey(error)) {
      setKey(newIdempotencyKey())
    }
  }, [])

  return { key, renew, settle }
}
