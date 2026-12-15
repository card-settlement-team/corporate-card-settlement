import { Button, Divider, Flex, Typography } from 'antd'
import { MOCK_PASSWORD } from './data'
import { MOCK_LOGIN_HINTS } from './hints'

interface Props {
  onPick: (loginId: string, password: string) => void
}

/** 가짜 API를 쓸 때 로그인 화면에 보여 줄 테스트 계정. 누르면 입력칸이 채워진다. 배포 빌드에는 들어가지 않는다. */
export default function MockLoginHint({ onPick }: Props) {
  return (
    <div style={{ marginTop: 28 }}>
      <Divider plain style={{ fontSize: 12, color: '#9ca3af' }}>
        가짜 API(MSW) 테스트 계정
      </Divider>
      <Flex vertical gap={6}>
        {MOCK_LOGIN_HINTS.map((hint) => (
          <Button
            key={hint.loginId}
            block
            onClick={() => onPick(hint.loginId, MOCK_PASSWORD)}
            style={{ display: 'flex', justifyContent: 'space-between' }}
          >
            <code>{hint.loginId}</code>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {hint.description}
            </Typography.Text>
          </Button>
        ))}
      </Flex>
      <Typography.Text type="secondary" style={{ display: 'block', marginTop: 8, fontSize: 12, textAlign: 'center' }}>
        누르면 아이디와 비밀번호가 채워집니다
      </Typography.Text>
    </div>
  )
}
