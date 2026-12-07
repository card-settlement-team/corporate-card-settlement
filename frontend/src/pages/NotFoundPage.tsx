import { Button, Result } from 'antd'
import { useNavigate } from 'react-router-dom'

export function NotFoundPage() {
  const navigate = useNavigate()
  return (
    <Result
      status="404"
      title="화면을 찾을 수 없습니다"
      extra={
        <Button type="primary" onClick={() => navigate('/')}>
          홈으로
        </Button>
      }
    />
  )
}
