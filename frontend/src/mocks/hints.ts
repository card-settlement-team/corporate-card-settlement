import { ROLE_LABEL } from '../lib/codes'
import { MOCK_USERS } from './data'

/** 로그인 화면에 보여 줄 가짜 계정 안내(가짜 API를 쓸 때만 보임) */
export const MOCK_LOGIN_HINTS = MOCK_USERS.map((u) => ({
  loginId: u.loginId,
  description: `${u.name} · ${u.roles.map((r) => ROLE_LABEL[r]).join(', ')}`,
}))
