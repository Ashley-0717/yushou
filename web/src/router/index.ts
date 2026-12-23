import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/LoginView.vue'),
    },
    {
      path: '/',
      component: () => import('../views/MainLayout.vue'),
      children: [
        {
          path: '',
          name: 'workbench',
          component: () => import('../views/WorkBench.vue'),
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
  if (name) localStorage.setItem('yushou_user', decodeURIComponent(name))
  window.history.replaceState({}, '', '/')
  router.replace('/')
}

export default router
