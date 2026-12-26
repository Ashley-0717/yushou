import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
      meta: { title: '登录' },
    },
    {
      path: '/reauth/callback',
      name: 'reauth-callback',
      component: () => import('../views/ReauthCallbackView.vue'),
      meta: { title: '二次验证' },
    },
    {
      path: '/',
      component: () => import('../views/MainLayout.vue'),
      children: [
        {
          path: '',
          name: 'home',
          component: () => import('../views/HomeView.vue'),
          meta: { title: '工作台' },
        },
        {
          path: 'chat',
          name: 'chat',
          component: () => import('../views/ChatView.vue'),
          meta: { title: '对话任务' },
        },
        {
          path: 'tasks',
          name: 'tasks',
          component: () => import('../views/TasksView.vue'),
          meta: { title: '任务中心' },
        },
        {
          path: 'meeting',
          name: 'meeting',
          component: () => import('../views/MeetingView.vue'),
          meta: { title: '会议纪要' },
        },
        {
          path: 'kb',
          name: 'kb',
          component: () => import('../views/KbView.vue'),
          meta: { title: '知识问答' },
        },
        {
          path: 'calendar',
          name: 'calendar',
          component: () => import('../views/CalendarView.vue'),
          meta: { title: '日程管理' },
        },
        {
          path: 'docs',
          name: 'docs',
          component: () => import('../views/DocsView.vue'),
          meta: { title: '文档处理' },
        },
        {
          path: 'todo',
          name: 'todo',
          component: () => import('../views/TodoView.vue'),
          meta: { title: '待办提醒' },
        },
        {
          path: 'admin/users',
          name: 'admin-users',
          component: () => import('../views/AdminUsersView.vue'),
          meta: { title: '成员开通与管理' },
        },
      ],
    },
  ],
})

const TOKEN_KEY = 'yushou_token'
const REFRESH_KEY = 'yushou_refresh_token'
const USER_KEY = 'yushou_user'

// 飞书 OIDC 回调：后端 302 回 /?token=xxx&refresh_token=xxx&name=xxx，失败为 /?login_error=xxx
const params = new URLSearchParams(window.location.search)
const token = params.get('token')
const refreshToken = params.get('refresh_token')
const loginError = params.get('login_error')
const cleanPath = window.location.pathname
if (token) {
  localStorage.setItem(TOKEN_KEY, token)
  if (refreshToken) localStorage.setItem(REFRESH_KEY, refreshToken)
  const name = params.get('name')
  if (name) localStorage.setItem(USER_KEY, name)
}
if (loginError) {
  // 回调失败时清掉残留的旧登录态，避免已失效 token 继续渲染旧用户与原型数据
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(REFRESH_KEY)
  localStorage.removeItem(USER_KEY)
}
if (token || refreshToken || loginError) {
  // 令牌不留在地址栏/历史记录中
  window.history.replaceState({}, '', cleanPath)
}

// 未登录统一引导到登录页，不再直接渲染首页原型数据
router.beforeEach((to) => {
  if (to.path === '/login') return true
  if (!localStorage.getItem(TOKEN_KEY)) {
    return {
      path: '/login',
      query: {
        ...(loginError ? { login_error: loginError } : {}),
        ...(to.fullPath !== '/' ? { redirect: to.fullPath } : {}),
      },
    }
  }
  return true
})

export default router
