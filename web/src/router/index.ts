import { createRouter, createWebHistory } from 'vue-router'
import { t } from '../composables/useI18n'

const TOKEN_KEY = 'yushou_token'
const REFRESH_KEY = 'yushou_refresh_token'
const USER_KEY = 'yushou_user'

/** 当前 localStorage 中的 accessToken 是否仍未过期（仅解析 exp，不验签） */
function hasValidSession(): boolean {
  const token = localStorage.getItem(TOKEN_KEY)
  if (!token) return false
  try {
    const part = token.split('.')[1] || ''
    const payload = JSON.parse(atob(part.replace(/-/g, '+').replace(/_/g, '/')))
    return typeof payload?.exp === 'number' && payload.exp * 1000 > Date.now()
  } catch {
    return false
  }
}

// 飞书 OIDC 回调：后端 302 回 /?token=xxx&refresh_token=xxx&name=xxx，失败为 /?login_error=xxx
// 必须先于 createRouter 消费参数并清理地址栏：createWebHistory 创建时即记录当前 URL 为初始位置，
// 之后再 replaceState 会把带令牌的地址重新写回地址栏 / 历史记录（BUG-R1-006）。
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
if (loginError && !hasValidSession()) {
  // 仅登录回调失败且当前无有效登录态时清理旧态；二次验证失败不得清空现有登录态（BUG-R2-002）
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(REFRESH_KEY)
  localStorage.removeItem(USER_KEY)
}
if (token || refreshToken || loginError) {
  // 令牌不留在地址栏/历史记录中
  window.history.replaceState({}, '', cleanPath)
}

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
      meta: { title: '登录', titleKey: 'nav.login' },
    },
    {
      path: '/reauth/callback',
      name: 'reauth-callback',
      component: () => import('../views/ReauthCallbackView.vue'),
      meta: { title: '二次验证', titleKey: 'nav.reauth' },
    },
    {
      path: '/',
      component: () => import('../views/MainLayout.vue'),
      children: [
        {
          path: '',
          name: 'home',
          component: () => import('../views/HomeView.vue'),
          meta: { title: '工作台', titleKey: 'nav.home' },
        },
        {
          path: 'chat',
          // 对话已合并到工作台：旧链接统一重定向，避免 404
          redirect: '/',
        },
        {
          path: 'tasks',
          name: 'tasks',
          component: () => import('../views/TasksView.vue'),
          meta: { title: '任务中心', titleKey: 'nav.tasks' },
        },
        {
          path: 'meeting',
          name: 'meeting',
          component: () => import('../views/MeetingView.vue'),
          meta: { title: '会议纪要', titleKey: 'nav.meeting' },
        },
        {
          path: 'knowledge',
          name: 'knowledge',
          component: () => import('../views/KnowledgeBaseView.vue'),
          meta: { title: '知识库管理', titleKey: 'nav.knowledge' },
        },
        {
          path: 'kb',
          name: 'kb',
          component: () => import('../views/KbView.vue'),
          meta: { title: '知识问答', titleKey: 'nav.kb' },
        },
        {
          path: 'calendar',
          name: 'calendar',
          component: () => import('../views/CalendarView.vue'),
          meta: { title: '日程管理', titleKey: 'nav.calendar' },
        },
        {
          path: 'docs',
          name: 'docs',
          component: () => import('../views/DocsView.vue'),
          meta: { title: '文档处理', titleKey: 'nav.docs' },
        },
        {
          path: 'todo',
          // 待办提醒已融合到日程管理：旧链接统一重定向，避免 404
          redirect: '/calendar',
        },
        {
          path: 'profile',
          name: 'profile',
          component: () => import('../views/ProfileView.vue'),
          meta: { title: '用户中心', titleKey: 'nav.profile' },
        },
        {
          path: 'admin/users',
          name: 'admin-users',
          component: () => import('../views/AdminUsersView.vue'),
          meta: { title: '成员开通与管理', titleKey: 'nav.adminUsers' },
        },
      ],
    },
  ],
})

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

// 路由切换时同步浏览器标题（跟随当前界面语言）
router.afterEach((to) => {
  const key = (to.meta.titleKey as string) || 'nav.home'
  document.title = `${t(key)} · ${t('app.name')}`
})

export default router
