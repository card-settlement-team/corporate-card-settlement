import { LockOutlined, UserOutlined } from '@ant-design/icons'
import { useMutation } from '@tanstack/react-query'
import { Alert, Button, Card, Flex, Form, Input, Typography } from 'antd'
import { lazy, Suspense, useState } from 'react'
import { Navigate, useLocation, useNavigate } from 'react-router-dom'
import { login } from '../api/auth'
import { ApiError } from '../api/client'
import type { LoginRequest } from '../api/types'
import { colors } from '../app/theme'
import { consumeLogoutReason, saveSession, useSession } from '../auth/session'
import { BrandMark } from '../components/BrandMark'
import { ErrorAlert } from '../components/ErrorAlert'

// import.meta.env.DEV가 false인 배포 빌드에서는 이 import 자체가 빠진다(테스트 계정이 배포본에 남지 않게).
const MockLoginHint =
  import.meta.env.DEV && import.meta.env.VITE_USE_MOCK !== 'false'
    ? lazy(() => import('../mocks/MockLoginHint'))
    : null

/** 남색 배경 위에 흰 로그인 박스 */
export function LoginPage() {
  const session = useSession()
  const navigate = useNavigate()
  const location = useLocation()
  const [form] = Form.useForm<LoginRequest>()
  const from = (location.state as { from?: string } | null)?.from ?? '/'
  // 만료로 튕겨 왔을 때 한 번만 안내
  const [expired] = useState(() => consumeLogoutReason() === 'expired')

  const mutation = useMutation({
    mutationFn: login,
    onSuccess: (res, body) => {
      saveSession(res, body.loginId)
      navigate(from, { replace: true })
    },
  })

  if (session) return <Navigate to={from} replace />

  return (
    <Flex
      vertical
      align="center"
      justify="center"
      style={{ minHeight: '100vh', padding: '32px 16px', background: colors.navy }}
    >
      <Card
        style={{ width: '100%', maxWidth: 400, borderRadius: 16, border: 'none' }}
        styles={{ body: { padding: '36px 32px 32px' } }}
      >
        <Flex vertical align="center" gap={12} style={{ marginBottom: 28 }}>
          <BrandMark size={44} />
          <Typography.Title level={3} style={{ margin: 0, fontWeight: 700, letterSpacing: '-0.02em' }}>
            법인카드 정산
          </Typography.Title>
        </Flex>

        {expired && !mutation.error && (
          <Alert
            type="warning"
            showIcon
            title="로그인이 만료되었습니다. 다시 로그인해 주세요."
            style={{ marginBottom: 16 }}
          />
        )}
        {mutation.error instanceof ApiError && mutation.error.code === 'ACCOUNT_LOCKED' ? (
          // 5회 실패 잠금(DEC-47): 비밀번호를 다시 넣어도 소용없으니 관리자에게 해제를 요청하도록 안내
          <Alert
            type="warning"
            showIcon
            icon={<LockOutlined />}
            title={mutation.error.message}
            description="관리자가 사용자·권한 화면에서 잠금을 풀면 다시 로그인할 수 있어요."
            style={{ marginBottom: 16 }}
          />
        ) : (
          <ErrorAlert error={mutation.error} style={{ marginBottom: 16 }} />
        )}

        <Form<LoginRequest>
          form={form}
          layout="vertical"
          size="large"
          onFinish={(values) => mutation.mutate(values)}
          requiredMark={false}
        >
          <Form.Item name="loginId" label="아이디" rules={[{ required: true, message: '아이디를 입력해 주세요.' }]}>
            <Input prefix={<UserOutlined style={{ color: colors.muted }} />} autoComplete="username" autoFocus />
          </Form.Item>
          <Form.Item name="password" label="비밀번호" rules={[{ required: true, message: '비밀번호를 입력해 주세요.' }]}>
            <Input.Password prefix={<LockOutlined style={{ color: colors.muted }} />} autoComplete="current-password" />
          </Form.Item>
          <Button type="primary" htmlType="submit" block loading={mutation.isPending} style={{ marginTop: 8 }}>
            로그인
          </Button>
        </Form>

        {MockLoginHint && (
          <Suspense fallback={null}>
            <MockLoginHint onPick={(loginId, password) => form.setFieldsValue({ loginId, password })} />
          </Suspense>
        )}
      </Card>
    </Flex>
  )
}
