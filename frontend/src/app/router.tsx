import { createBrowserRouter } from 'react-router-dom'
import { RequireAuth, RequireRole } from '../auth/guards'
import { AppLayout } from '../layouts/AppLayout'
import { HomePage } from '../pages/HomePage'
import { LoginPage } from '../pages/LoginPage'
import { NotFoundPage } from '../pages/NotFoundPage'
import { PlaceholderPage } from '../pages/PlaceholderPage'
import { MENU_GROUPS } from './menu'

// 화면을 하나씩 만들 때 PlaceholderPage를 실제 화면으로 바꾼다.
const pageRoutes = MENU_GROUPS.flatMap((group) =>
  group.pages.map((page) => ({
    path: page.path,
    element: (
      <RequireRole roles={group.roles}>
        <PlaceholderPage page={page} />
      </RequireRole>
    ),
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
    children: [{ index: true, element: <HomePage /> }, ...pageRoutes, { path: '*', element: <NotFoundPage /> }],
  },
])
