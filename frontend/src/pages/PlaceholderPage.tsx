import { Card, Empty, Flex, Tag, Typography } from 'antd'
import type { MenuPage } from '../app/menu'
import { colors } from '../app/theme'
import { PageHeader } from '../components/PageHeader'

/** 아직 만들지 않은 화면. 메뉴·권한·라우팅 확인용. */
export function PlaceholderPage({ page }: { page: MenuPage }) {
  return (
    <>
      <PageHeader title={page.label} description="이 화면은 곧 준비돼요." />
      <Card className="surface-card" styles={{ body: { padding: '56px 24px' } }}>
        <Empty
          image={
            <div
              style={{
                width: 72,
                height: 72,
                margin: '0 auto',
                borderRadius: 20,
                background: colors.primarySoft,
                color: colors.primary,
                display: 'grid',
                placeItems: 'center',
                fontSize: 30,
              }}
            >
              {page.icon}
            </div>
          }
          styles={{ image: { height: 80 } }}
          description={
            <div>
              <Typography.Text strong style={{ fontSize: 16 }}>
                {page.label} 화면을 만들고 있어요
              </Typography.Text>
              <Typography.Paragraph type="secondary" style={{ marginTop: 4 }}>
                이 화면에서 쓸 API
              </Typography.Paragraph>
              <Flex gap={6} wrap justify="center">
                {page.apis.map((id) => (
                  <Tag key={id} style={{ marginInlineEnd: 0 }}>
                    {id}
                  </Tag>
                ))}
              </Flex>
            </div>
          }
        />
      </Card>
    </>
  )
}
