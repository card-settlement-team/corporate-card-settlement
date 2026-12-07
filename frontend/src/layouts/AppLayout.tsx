import {
  BellOutlined,
  DownOutlined,
  LogoutOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
} from '@ant-design/icons'
import { useQuery } from '@tanstack/react-query'
import { Avatar, Badge, Button, Dropdown, Flex, Layout, Menu, Tag, Tooltip, Typography } from 'antd'
import type { MenuProps } from 'antd'
import { useState } from 'react'
import { Outlet, useLocation, useNavigate } from 'react-router-dom'
import { getHomeSummary, homeKeys } from '../api/home'
import { HOME_PAGE, MENU_GROUPS } from '../app/menu'
import { colors } from '../app/theme'
import { clearSession, hasRole, useSession } from '../auth/session'
import { BrandMark, BrandName } from '../components/BrandMark'
import { ROLE_LABEL } from '../lib/codes'
import { POLL_SLOW_MS } from '../lib/polling'

const { Header, Sider, Content } = Layout

/** 모든 사용자가 같은 틀(상단 바 + 왼쪽 메뉴)을 쓰고, 권한에 따라 메뉴 그룹이 더 보인다(기획서 6장). */
export function AppLayout() {
  const session = useSession()
  const navigate = useNavigate()
  const location = useLocation()
  const [collapsed, setCollapsed] = useState(false)
  const user = session?.user
  const isApprover = hasRole(user, 'APPROVER')

  // 결재 대기 배지는 홈 요약의 pendingApprovalCount를 30초마다(API-APV-001 처리 규칙)
  const summary = useQuery({
    queryKey: homeKeys.summary,
    queryFn: getHomeSummary,
    refetchInterval: POLL_SLOW_MS,
    enabled: !!user,
  })
  const pendingCount = summary.data?.pendingApprovalCount ?? 0

  const visibleGroups = MENU_GROUPS.filter((group) => hasRole(user, ...group.roles))
  const allPages = [HOME_PAGE, ...visibleGroups.flatMap((g) => g.pages)]

  const items: MenuProps['items'] = [
    { key: HOME_PAGE.path, icon: HOME_PAGE.icon, label: HOME_PAGE.label },
    ...visibleGroups.map((group) => ({
      key: group.key,
      type: 'group' as const,
      label: collapsed ? null : group.label,
      children: group.pages.map((page) => ({
        key: page.path,
        icon: page.icon,
        label:
          page.path === '/approvals' && pendingCount > 0 ? (
            <Flex justify="space-between" align="center">
              {page.label}
              <Badge count={pendingCount} size="small" />
            </Flex>
          ) : (
            page.label
          ),
      })),
    })),
  ]

  // 가장 길게 일치하는 메뉴를 선택 표시 (/my/claims/new가 /my/claims보다 우선)
  const current =
    allPages
      .filter((p) => (p.path === '/' ? location.pathname === '/' : location.pathname.startsWith(p.path)))
      .sort((a, b) => b.path.length - a.path.length)[0] ?? HOME_PAGE
  const currentGroup = visibleGroups.find((g) => g.pages.some((p) => p.path === current.path))

  const logout = () => {
    clearSession('logout')
    navigate('/login', { replace: true })
  }

  const userMenu: MenuProps = {
    items: [
      {
        key: 'info',
        disabled: true,
        label: (
          <div style={{ padding: '4px 0', cursor: 'default' }}>
            <div style={{ fontWeight: 600, color: colors.ink }}>{user?.name}</div>
            <div style={{ fontSize: 12, color: colors.muted }}>
              {user?.departmentName} · {user?.position}
            </div>
            <Flex gap={4} wrap style={{ marginTop: 8 }}>
              {user?.roles.map((r) => (
                <Tag key={r} color="blue" style={{ marginInlineEnd: 0 }}>
                  {ROLE_LABEL[r]}
                </Tag>
              ))}
            </Flex>
          </div>
        ),
      },
      { type: 'divider' },
      { key: 'logout', icon: <LogoutOutlined />, label: '로그아웃', onClick: logout },
    ],
  }

  return (
    <Layout style={{ minHeight: '100vh' }}>
      <Sider
        className="app-sider"
        width={236}
        collapsedWidth={72}
        collapsed={collapsed}
        trigger={null}
        style={{ position: 'sticky', top: 0, height: '100vh', overflow: 'auto' }}
      >
        <Flex
          align="center"
          gap={10}
          style={{ height: 64, padding: collapsed ? '0 20px' : '0 20px', cursor: 'pointer' }}
          onClick={() => navigate('/')}
        >
          <BrandMark size={32} />
          {!collapsed && <BrandName light />}
        </Flex>
        <Menu
          theme="dark"
          mode="inline"
          selectedKeys={[current.path]}
          items={items}
          onClick={({ key }) => navigate(key)}
          style={{ borderInlineEnd: 'none', paddingBottom: 24 }}
        />
      </Sider>
      <Layout>
        <Header
          style={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            borderBottom: `1px solid ${colors.border}`,
            position: 'sticky',
            top: 0,
            zIndex: 10,
          }}
        >
          <Flex align="center" gap={12}>
            <Button
              type="text"
              icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={() => setCollapsed((v) => !v)}
              aria-label="메뉴 접기"
            />
            <Typography.Text type="secondary">
              {currentGroup ? `${currentGroup.label}  /  ` : ''}
              <Typography.Text strong>{current.label}</Typography.Text>
            </Typography.Text>
          </Flex>
          <Flex align="center" gap={8}>
            {isApprover && (
              <Tooltip title={pendingCount > 0 ? `결재 대기 ${pendingCount}건` : '결재 대기 없음'}>
                <Badge count={pendingCount} size="small" offset={[-4, 4]}>
                  <Button type="text" shape="circle" icon={<BellOutlined />} onClick={() => navigate('/approvals')} />
                </Badge>
              </Tooltip>
            )}
            <Dropdown menu={userMenu} trigger={['click']} placement="bottomRight">
              <Button type="text" style={{ height: 44, paddingInline: 8 }}>
                <Flex align="center" gap={10}>
                  <Avatar style={{ background: colors.primary }}>{user?.name.slice(0, 1)}</Avatar>
                  <div style={{ textAlign: 'left', lineHeight: 1.2 }}>
                    <div style={{ fontWeight: 600 }}>{user?.name}</div>
                    <div style={{ fontSize: 12, color: colors.muted }}>
                      {user?.departmentName} · {user?.position}
                    </div>
                  </div>
                  <DownOutlined style={{ fontSize: 10, color: colors.muted }} />
                </Flex>
              </Button>
            </Dropdown>
          </Flex>
        </Header>
        <Content style={{ padding: 28 }}>
          <div style={{ maxWidth: 1280, margin: '0 auto' }}>
            <Outlet />
          </div>
        </Content>
      </Layout>
    </Layout>
  )
}
