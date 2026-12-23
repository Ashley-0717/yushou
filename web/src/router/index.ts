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

export default router
