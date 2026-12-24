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
      ],
    },
  ],
})

// 飞书 OIDC 回调：后端 302 回 /?token=xxx&name=xxx
const params = new URLSearchParams(window.location.search)
const token = params.get('token')
if (token) {
  localStorage.setItem('yushou_token', token)
  const name = params.get('name')
  if (name) localStorage.setItem('yushou_user', name)
  window.history.replaceState({}, '', '/')
  router.replace('/')
}

export default router
