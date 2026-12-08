import {
  AuditOutlined,
  BankOutlined,
  CalendarOutlined,
  CloudUploadOutlined,
  ControlOutlined,
  CreditCardOutlined,
  FileAddOutlined,
  FileSearchOutlined,
  FileTextOutlined,
  HomeOutlined,
  ReconciliationOutlined,
  TeamOutlined,
  WalletOutlined,
} from '@ant-design/icons'
import type { ReactNode } from 'react'
import type { Role } from '../api/types'

// 화면 목록(기획서 6장). 권한에 따라 메뉴 그룹이 더 보인다.
// roles가 비어 있으면 로그인한 모든 사용자.

export interface MenuPage {
  path: string
  label: string
  icon: ReactNode
  /** 이 화면이 쓰는 API (준비 중 화면에 안내용으로 보여 줌) */
  apis: string[]
}

export interface MenuGroup {
  key: string
  label: string
  roles: Role[]
  pages: MenuPage[]
}

export const HOME_PAGE: MenuPage = {
  path: '/',
  label: '홈',
  icon: <HomeOutlined />,
  apis: ['API-HOME-001'],
}

export const MENU_GROUPS: MenuGroup[] = [
  {
    key: 'my',
    label: '내 경비',
    roles: [],
    pages: [
      {
        path: '/my/card-transactions',
        label: '카드 사용 내역',
        icon: <CreditCardOutlined />,
        apis: ['API-CARD-001', 'API-COM-001'],
      },
      {
        path: '/my/claims/new',
        label: '지출결의 작성',
        icon: <FileAddOutlined />,
        apis: ['API-CLM-001', 'API-CLM-002', 'API-CLM-003', 'API-CLM-007', 'API-COM-002'],
      },
      {
        path: '/my/claims',
        label: '내 결의 현황',
        icon: <FileTextOutlined />,
        apis: ['API-CLM-005', 'API-CLM-006', 'API-CLM-004'],
      },
    ],
  },
  {
    key: 'approval',
    label: '결재함',
    roles: ['APPROVER'],
    pages: [
      {
        path: '/approvals',
        label: '결재 대기·완료',
        icon: <AuditOutlined />,
        apis: ['API-APV-001', 'API-APV-002', 'API-APV-003', 'API-CLM-006'],
      },
    ],
  },
  {
    key: 'finance',
    label: '재무',
    roles: ['FINANCE'],
    pages: [
      {
        path: '/finance/journal-entries',
        label: '전표 조회',
        icon: <FileSearchOutlined />,
        apis: ['API-LED-001', 'API-LED-002'],
      },
      {
        path: '/finance/closings',
        label: '월 마감',
        icon: <CalendarOutlined />,
        apis: ['API-CLS-001', 'API-CLS-002', 'API-CLS-003'],
      },
      {
        path: '/finance/reconciliations',
        label: '대사 결과',
        icon: <ReconciliationOutlined />,
        apis: ['API-RCN-001', 'API-RCN-002', 'API-RCN-003'],
      },
      {
        path: '/finance/transfers',
        label: '카드 대금 이체',
        icon: <BankOutlined />,
        apis: ['API-PAY-001', 'API-PAY-002', 'API-PAY-003', 'API-PAY-004', 'API-PAY-005', 'API-PAY-006'],
      },
      {
        path: '/finance/budgets',
        label: '부서 예산',
        icon: <WalletOutlined />,
        apis: ['API-BUD-001', 'API-BUD-002'],
      },
      {
        path: '/finance/erp-outbox',
        label: 'ERP 전송 현황',
        icon: <CloudUploadOutlined />,
        apis: ['API-ERP-001'],
      },
    ],
  },
  {
    key: 'admin',
    label: '관리',
    roles: ['ADMIN'],
    pages: [
      {
        path: '/admin/members',
        label: '사용자·권한',
        icon: <TeamOutlined />,
        apis: ['API-ADM-001', 'API-ADM-002', 'API-ADM-003', 'API-ADM-004', 'API-ADM-005'],
      },
      {
        path: '/admin/simulator',
        label: '외부 시스템 제어판',
        icon: <ControlOutlined />,
        apis: ['IF-SIM-001', 'IF-SIM-002', 'IF-SIM-003', 'IF-SIM-004', 'API-CARD-002'],
      },
    ],
  },
]
