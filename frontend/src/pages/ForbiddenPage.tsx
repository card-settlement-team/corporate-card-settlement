import { Button, Result } from 'antd'
import { useNavigate } from 'react-router-dom'

/** 403 안내 화면(팀 합의 11/27) */
export function ForbiddenPage() {
  const navigate = useNavigate()
  return (
    <Result
      status="403"
      title="권한이 없습니다"
      subTitle="이 기능을 사용할 권한이 없습니다. 권한이 바뀌었다면 다시 로그인해 주세요."
      extra={
        <Button type="primary" onClick={() => navigate('/')}>
          홈으로
        </Button>
      }
    />
  )
}
