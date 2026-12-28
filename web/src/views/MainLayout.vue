<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

const route = useRoute()
const router = useRouter()

const mainMenus = [
  { path: '/', ico: '🏠', label: '工作台' },
  { path: '/chat', ico: '💬', label: '对话任务' },
  { path: '/tasks', ico: '📋', label: '任务中心' },
]

const sceneMenus = [
  { path: '/meeting', ico: '📝', label: '会议纪要' },
  { path: '/knowledge', ico: '📚', label: '知识库' },
  { path: '/kb', ico: '🔍', label: '知识问答' },
  { path: '/calendar', ico: '📅', label: '日程管理' },
  { path: '/docs', ico: '📄', label: '文档处理' },
  { path: '/todo', ico: '✅', label: '待办提醒' },
]

const pageTitle = computed(() => (route.meta.title as string) || '工作台')
const userName = ref(localStorage.getItem('yushou_user') || '')
const avatarChar = computed(() => (userName.value ? userName.value.slice(0, 1) : '?'))
const canManageUsers = ref(false)

const notifOpen = ref(false)
const notifications = ref<any[]>([])

function isActive(path: string) {
  return route.path === path
}

function go(path: string) {
  notifOpen.value = false
  router.push(path)
}

/** 5.4 当前用户：把顶栏头像名换成后端真实身份 */
async function loadMe() {
  try {
    const me = await api.get('/auth/me')
    const name = me?.user?.name
    if (name) {
      userName.value = name
      localStorage.setItem('yushou_user', name)
    }
    const roles: string[] = me?.user?.roles || []
    const permissions: string[] = me?.user?.permissions || []
    canManageUsers.value = roles.includes('PLATFORM_ADMIN') || permissions.includes('admin:user:write')
  } catch {
    if (!localStorage.getItem('yushou_token')) {
      router.replace('/login')
    }
  }
}

/** 通知列表 */
async function loadNotifications() {
  try {
    const d = await api.get('/messages', { pageSize: 20 })
    notifications.value = (d?.list || []).map((n: any) => ({
      tag: n.messageType || '通知',
      tagClass: n.readStatus === 'UNREAD' ? 'tag-orange' : 'tag-gray',
      title: n.title || n.content || '通知',
      meta: `${n.bizType || '系统'} · ${n.createdAt || ''}`,
    }))
  } catch {
    notifications.value = []
  }
}

/** 6.4 更新通知阅读状态（写操作需 Idempotency-Key） */
async function markAllRead() {
  try {
    const d = await api.put('/messages/read_flags', { readStatus: 'READ', markAll: true }, true)
    toast(`已标记已读 ${d?.updatedCount ?? 0} 条`)
    await loadNotifications()
  } catch {
    /* 拦截器已提示 */
  }
}

/** 5.3 退出登录 */
async function logout() {
  try {
    await api.post('/auth/logout', {
      refreshToken: localStorage.getItem('yushou_refresh_token') || undefined,
    })
  } catch {
    /* 忽略：本地登录态照常清除 */
  } finally {
    localStorage.removeItem('yushou_token')
    localStorage.removeItem('yushou_refresh_token')
    localStorage.removeItem('yushou_user')
    router.push('/login')
  }
}

function toggleNotif() {
  notifOpen.value = !notifOpen.value
  if (notifOpen.value) void loadNotifications()
}

function closePanels() {
  notifOpen.value = false
}

onMounted(() => {
  document.addEventListener('click', closePanels)
  void loadMe()
})
onBeforeUnmount(() => document.removeEventListener('click', closePanels))
</script>

<template>
  <div class="app">
    <!-- Sidebar -->
    <aside class="sidebar">
      <div class="logo">
        <div class="logo-icon">御</div>
        <div>
          <div class="logo-name">御助手</div>
          <div class="logo-sub">智能办公协同平台</div>
        </div>
      </div>
      <nav class="nav">
        <div
          v-for="m in mainMenus"
          :key="m.path"
          class="nav-item"
          :class="{ active: isActive(m.path) }"
          @click="go(m.path)"
        >
          <span class="ico">{{ m.ico }}</span>{{ m.label }}
        </div>
        <div class="nav-group">办公场景</div>
        <div
          v-for="m in sceneMenus"
          :key="m.path"
          class="nav-item"
          :class="{ active: isActive(m.path) }"
          @click="go(m.path)"
        >
          <span class="ico">{{ m.ico }}</span>{{ m.label }}
        </div>
        <template v-if="canManageUsers">
          <div class="nav-group">管理后台</div>
          <div
            class="nav-item"
            :class="{ active: isActive('/admin/users') }"
            @click="go('/admin/users')"
          >
            <span class="ico">👥</span>成员开通
          </div>
        </template>
      </nav>
      <div class="user-card">
        <div class="avatar">{{ avatarChar }}</div>
        <div>
          <div class="user-name">{{ userName || '未登录' }}</div>
          <div class="user-role" style="cursor: pointer" title="退出登录" @click.stop="logout">
            点击退出登录
          </div>
        </div>
      </div>
    </aside>

    <!-- Main -->
    <div class="main">
      <header class="topbar">
        <h1>{{ pageTitle }}</h1>
        <div class="spacer"></div>
        <button class="icon-btn" title="消息通知" @click.stop="toggleNotif">
          🔔<span class="badge-dot"></span>
        </button>
        <div class="avatar avatar-sm">{{ avatarChar }}</div>

        <div v-if="notifOpen" class="notif-panel" @click.stop>
          <div class="notif-head">
            消息通知
            <span class="more" style="cursor: pointer" @click.stop="markAllRead">全部标为已读 →</span>
          </div>
          <div class="notif-list">
            <div v-if="!notifications.length" class="empty-hint" style="padding: 20px 16px">暂无消息通知</div>
            <div v-for="(n, i) in notifications" :key="i" class="todo-item" style="padding: 10px 16px">
              <span class="tag" :class="n.tagClass">{{ n.tag }}</span>
              <div>
                <div class="todo-title">{{ n.title }}</div>
                <div class="todo-meta">{{ n.meta }}</div>
              </div>
            </div>
          </div>
        </div>
      </header>

      <div class="content">
        <router-view />
      </div>
    </div>
  </div>
</template>
