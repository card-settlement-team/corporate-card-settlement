import type { ReactNode } from 'react'
import { createBrowserRouter } from 'react-router-dom'
import { RequireAuth, RequireRole } from '../auth/guards'
import { AppLayout } from '../layouts/AppLayout'
import { MembersPage } from '../pages/admin/MembersPage'
import { SimulatorPage } from '../pages/admin/SimulatorPage'
import { ApprovalsPage } from '../pages/approvals/ApprovalsPage'
import { ClaimCreatePage, ClaimEditPage } from '../pages/claims/ClaimCreatePage'
import { JournalEntriesPage } from '../pages/finance/JournalEntriesPage'
import { CardTransactionsPage } from '../pages/my/CardTransactionsPage'
import { MyClaimsPage } from '../pages/my/MyClaimsPage'
import { ClosingPage } from '../pages/finance/ClosingPage'
import { ReconciliationsPage } from '../pages/finance/ReconciliationsPage'
import { TransfersPage } from '../pages/finance/TransfersPage'
import { BudgetsPage } from '../pages/finance/BudgetsPage'
import { ErpOutboxPage } from '../pages/finance/ErpOutboxPage'
import { HomePage } from '../pages/HomePage'
import { LoginPage } from '../pages/LoginPage'
import { NotFoundPage } from '../pages/NotFoundPage'
import { PlaceholderPage } from '../pages/PlaceholderPage'
import { MENU_GROUPS } from './menu'

// 다 만든 화면. 여기 없는 메뉴는 PlaceholderPage("준비 중")로 뜬다.
const PAGES: Record<string, ReactNode> = {
  '/my/claims/new': <ClaimCreatePage />,
  '/my/card-transactions': <CardTransactionsPage />,
  '/my/claims': <MyClaimsPage />,
  '/finance/journal-entries': <JournalEntriesPage />,
  '/approvals': <ApprovalsPage />,
  '/finance/closings': <ClosingPage />,
  '/finance/reconciliations': <ReconciliationsPage />,
  '/finance/transfers': <TransfersPage />,
  '/finance/budgets': <BudgetsPage />,
  '/finance/erp-outbox': <ErpOutboxPage />,
  '/admin/simulator': <SimulatorPage />,
  '/admin/members': <MembersPage />,
}

const pageRoutes = MENU_GROUPS.flatMap((group) =>
  group.pages.map((page) => ({
    path: page.path,
    element: <RequireRole roles={group.roles}>{PAGES[page.path] ?? <PlaceholderPage page={page} />}</RequireRole>,
  })),
)

export const router = createBrowserRouter([
  { path: '/login', element: <LoginPage /> },
  {
    path: '/',
    element: (
      <RequireAuth>
        <AppLayout />
      </RequireAuth>
    ),
    children: [
      { index: true, element: <HomePage /> },
      ...pageRoutes,
      { path: '/my/claims/:claimId/edit', element: <ClaimEditPage /> }, { path: '*', element: <NotFoundPage /> }],
  },
])
