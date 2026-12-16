import { ApiError } from '../api/client'

/** 화면에 보여 줄 문구. 서버 message를 그대로 쓴다. */
export function errorMessage(err: unknown): string {
  if (err instanceof ApiError) return err.message
  if (err instanceof Error) return err.message
  return '처리 중 오류가 발생했습니다.'
}

/**
 * "items[0].purpose" → ['items', 0, 'purpose']
 * antd Form.setFields의 name 경로와 같은 모양으로 바꾼다(DEC-17, 배열 0부터).
 */
export function fieldPath(field: string): (string | number)[] {
  return field
    .replace(/\[(\d+)\]/g, '.$1')
    .split('.')
    .filter(Boolean)
    .map((part) => (/^\d+$/.test(part) ? Number(part) : part))
}

/** 400 fieldErrors를 antd Form에 붙인다. form.setFields(toFormFields(err)) */
export function toFormFields(err: unknown) {
  if (!(err instanceof ApiError)) return []
  return err.fieldErrors.map((fe) => ({
    name: fieldPath(fe.field),
    errors: [fe.message],
  }))
}

/** 대사 결과가 아직 없음(404 RECON_RESULT_NOT_FOUND). 오류가 아니라 빈 화면으로 보여 준다. */
export function isReconNotFound(err: unknown) {
  return err instanceof ApiError && (err.code === 'RECON_RESULT_NOT_FOUND' || err.status === 404)
}

/** 서버가 이력에 남긴 자바 예외 이름을 화면용 문구로 바꾼다(예: java.net.http.HttpTimeoutException: ... → 시간 초과) */
export function plainDetail(message: string): string {
  return message.replace(/(?:[a-z][\w$]*\.)+[\w$]*(?:Exception|Error)\b.*/s, (raw) => (/time(d\s?)?out/i.test(raw) ? '시간 초과' : '연결 실패'))
}
