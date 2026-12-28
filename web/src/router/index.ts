import { createRouter, createWebHistory } from 'vue-router'
import { t } from '../composables/useI18n'
import { useUser } from '../composables/useUser'
import { OFFICE_PERMS, PERM, canAccessAudit, canEnterConsole, resolveHome } from '../composables/useShell'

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

/** 根路径占位：实际落地由路由守卫按权限分流（resolveHome） */
const RootPlaceholder = { render: () => null }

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
      path: '/403',
      name: 'forbidden',
      component: () => import('../views/ForbiddenView.vue'),
      meta: { title: '无访问权限', titleKey: 'forbidden.title' },
    },
    {
      path: '/profile',
      component: () => import('../views/ProfileLayout.vue'),
      children: [
        {
          path: '',
          name: 'profile',
          component: () => import('../views/ProfileView.vue'),
          meta: { title: '用户中心', titleKey: 'nav.profile' },
        },
      ],
    },
    {
      path: '/',
      component: () => import('../views/MainLayout.vue'),
      children: [
        {
          path: '',
          name: 'root',
          component: RootPlaceholder,
          meta: { title: '工作台', titleKey: 'nav.home' },
        },
        {
          path: 'home',
          name: 'home',
          component: () => import('../views/HomeView.vue'),
          meta: { title: '工作台', titleKey: 'nav.home', shell: 'office', requiresPermissions: OFFICE_PERMS },
        },
        {
          path: 'chat',
          // 对话已合并到工作台：旧链接统一重定向，避免 404
          redirect: '/home',
        },
        {
          path: 'tasks',
          name: 'tasks',
          component: () => import('../views/TasksView.vue'),
          meta: { title: '任务中心', titleKey: 'nav.tasks', shell: 'office', requiresPermissions: ['task:read', 'task:manage'] },
        },
        {
          path: 'meeting',
          name: 'meeting',
          component: () => import('../views/MeetingView.vue'),
          meta: { title: '会议纪要', titleKey: 'nav.meeting', shell: 'office', requiresPermissions: ['meeting:read', 'meeting:manage'] },
        },
        {
          path: 'knowledge',
          name: 'knowledge',
          component: () => import('../views/KnowledgeBaseView.vue'),
          meta: { title: '知识库管理', titleKey: 'nav.knowledge', shell: 'office', requiresPermissions: ['kb:read', 'kb:manage'] },
        },
        {
          path: 'kb',
          name: 'kb',
          component: () => import('../views/KbView.vue'),
          meta: { title: '知识问答', titleKey: 'nav.kb', shell: 'office', requiresPermissions: ['kb:read'] },
        },
        {
          path: 'calendar',
          name: 'calendar',
          component: () => import('../views/CalendarView.vue'),
          meta: {
            title: '日程管理',
            titleKey: 'nav.calendar',
            shell: 'office',
            requiresPermissions: ['schedule:read', 'schedule:manage', 'work_item:read', 'work_item:manage'],
          },
        },
        {
          path: 'docs',
          name: 'docs',
          component: () => import('../views/DocsView.vue'),
          meta: {
            title: '文档处理',
            titleKey: 'nav.docs',
            shell: 'office',
            requiresPermissions: ['document:read', 'document:upload', 'document:process'],
          },
        },
        {
          path: 'todo',
          // 待办提醒已融合到日程管理：旧链接统一重定向，避免 404
          redirect: '/calendar',
        },
        {
          path: 'tenant/users',
          name: 'tenant-users',
          component: () => import('../views/AdminUsersView.vue'),
          props: { scope: 'tenant' },
          meta: {
            title: '成员管理',
            titleKey: 'console.teamUsers',
            shell: 'office',
            requiresPermissions: [PERM.userRead, PERM.userWrite],
            tenantOnly: true,
          },
        },
        {
          path: 'tenant/overview',
          name: 'tenant-overview',
          component: () => import('../views/console/AdminOverviewView.vue'),
          meta: {
            title: '运营概览',
            titleKey: 'console.teamOverview',
            shell: 'office',
            requiresPermissions: [PERM.metricsRead],
            tenantOnly: true,
          },
        },
      ],
    },
    {
      path: '/admin',
      component: () => import('../views/console/ConsoleLayout.vue'),
      children: [
        { path: '', redirect: '/admin/overview' },
        {
          path: 'overview',
          name: 'admin-overview',
          component: () => import('../views/console/AdminOverviewView.vue'),
          meta: { title: '运营概览', titleKey: 'console.overview', shell: 'console', requiresPermissions: [PERM.metricsRead] },
        },
        {
          path: 'tenants',
          name: 'admin-tenants',
          component: () => import('../views/console/AdminTenantsView.vue'),
          meta: { title: '租户管理', titleKey: 'console.tenants', shell: 'console', requiresPermissions: [PERM.tenantRead] },
        },
        {
          path: 'users',
          name: 'admin-users',
          component: () => import('../views/AdminUsersView.vue'),
          props: { scope: 'admin' },
          meta: {
            title: '成员与角色',
            titleKey: 'console.users',
            shell: 'console',
            requiresPermissions: [PERM.userRead, PERM.roleManage],
          },
        },
        {
          path: 'models',
          name: 'admin-models',
          component: () => import('../views/console/AdminModelsView.vue'),
          meta: { title: '模型与路由', titleKey: 'console.models', shell: 'console', requiresPermissions: [PERM.modelManage] },
        },
        {
          path: 'prompts',
          name: 'admin-prompts',
          component: () => import('../views/console/AdminPromptsView.vue'),
          meta: { title: 'Prompt 管理', titleKey: 'console.prompts', shell: 'console', requiresPermissions: [PERM.promptManage] },
        },
        {
          path: 'connectors',
          name: 'admin-connectors',
          component: () => import('../views/console/AdminConnectorsView.vue'),
          meta: { title: '连接器与工具', titleKey: 'console.connectors', shell: 'console', requiresPermissions: [PERM.connectorManage] },
        },
        {
          path: 'evals',
          name: 'admin-evals',
          component: () => import('../views/console/AdminEvalsView.vue'),
          meta: { title: '评测管理', titleKey: 'console.evals', shell: 'console', requiresPermissions: [PERM.evalManage] },
        },
      ],
    },
    {
      path: '/audit',
      component: () => import('../views/audit/AuditLayout.vue'),
      children: [
        { path: '', redirect: '/audit/logs' },
        {
          path: 'logs',
          name: 'audit-logs',
          component: () => import('../views/audit/AuditLogsView.vue'),
          meta: { title: '审计日志', titleKey: 'audit.logs', shell: 'audit', requiresPermissions: [PERM.auditRead] },
        },
      ],
    },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

// 已登录路由守卫：先加载当前用户与权限，再按权限分流、校验页面权限与壳归属
router.beforeEach(async (to) => {
  if (to.path === '/login' || to.path === '/reauth/callback') return true
  if (!localStorage.getItem(TOKEN_KEY)) {
    return {
      path: '/login',
      query: {
        ...(loginError ? { login_error: loginError } : {}),
        ...(to.fullPath !== '/' ? { redirect: to.fullPath } : {}),
      },
    }
  }

  const { permissions, loadMe } = useUser()
  let perms: string[] = []
  try {
    await loadMe()
    perms = permissions.value || []
  } catch {
    if (!localStorage.getItem(TOKEN_KEY)) {
      return { path: '/login' }
    }
    // 网络异常等场景放行，由页面请求与拦截器提示；避免死循环
    return to.path === '/' ? '/home' : true
  }

  if (to.path === '/') {
    return resolveHome(perms)
  }

  // 平台管理后台入口访问租户管理页：统一回到控制台对应页面
  if (to.meta.tenantOnly && canEnterConsole(perms)) {
    return to.path.startsWith('/tenant/users') ? '/admin/users' : '/admin/overview'
  }

  const required = to.meta.requiresPermissions as string[] | undefined
  if (required?.length && !required.some((p) => perms.includes(p))) {
    return '/403'
  }
  if (to.meta.shell === 'console' && !canEnterConsole(perms)) {
    return '/403'
  }
  if (to.meta.shell === 'audit' && !canAccessAudit(perms)) {
    return '/403'
  }
  return true
})

// 路由切换时同步浏览器标题（跟随当前界面语言）
router.afterEach((to) => {
  const key = (to.meta.titleKey as string) || 'nav.home'
  document.title = `${t(key)} · ${t('app.name')}`
})

export default router
