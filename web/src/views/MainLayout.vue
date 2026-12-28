<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { useUser } from '../composables/useUser'
import UserAvatar from '../components/UserAvatar.vue'
import { api } from '../api/http'

const route = useRoute()
const router = useRouter()
const { user, userName, canManageUsers, loadMe } = useUser()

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
]

const pageTitle = computed(() => (route.meta.title as string) || '工作台')

const notifOpen = ref(false)
const notifications = ref<any[]>([])

function isActive(path: string) {
  return route.path === path
}

function go(path: string) {
  notifOpen.value = false
  router.push(path)
}

function goProfile() {
  notifOpen.value = false
  router.push('/profile')
}

/** 5.4 当前用户：顶栏/侧栏头像与姓名使用后端真实身份 */
async function initUser() {
  try {
    await loadMe(true)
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

function toggleNotif() {
  notifOpen.value = !notifOpen.value
  if (notifOpen.value) void loadNotifications()
}

function closePanels() {
  notifOpen.value = false
}

onMounted(() => {
  document.addEventListener('click', closePanels)
  void initUser()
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
      <div class="user-card user-card-link" :class="{ active: isActive('/profile') }" title="进入用户中心" @click="goProfile">
        <UserAvatar :name="userName" :url="user?.avatarUrl" :size="34" />
        <div style="min-width: 0">
          <div class="user-name">{{ userName || '未登录' }}</div>
          <div class="user-role">用户中心 ›</div>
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
        <button class="topbar-avatar-btn" title="用户中心" @click.stop="goProfile">
          <UserAvatar :name="userName" :url="user?.avatarUrl" :size="32" />
        </button>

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
