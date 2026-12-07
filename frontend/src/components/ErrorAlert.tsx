import { Alert, Typography } from 'antd'
import { ApiError } from '../api/client'
import { errorMessage } from '../lib/errors'

interface Props {
  error: unknown
  style?: React.CSSProperties
}

/** 서버 message를 그대로 보여 주고, traceId는 구석에 작게(팀 합의 11/27). */
export function ErrorAlert({ error, style }: Props) {
  if (!error) return null
  const traceId = error instanceof ApiError ? error.traceId : undefined
  return (
    <Alert
      type="error"
      showIcon
      style={style}
      title={errorMessage(error)}
      description={
        traceId ? (
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            오류 번호: {traceId}
          </Typography.Text>
        ) : undefined
      }
    />
  )
}
