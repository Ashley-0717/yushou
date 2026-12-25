<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { api, apiLog } from '../api/http'

const route = useRoute()
const router = useRouter()

const mainMenus = [
  { path: '/', ico: '🏠', label: '工作台' },
  { path: '/chat', ico: '💬', label: '对话任务' },
  { path: '/tasks', ico: '📋', label: '任务中心' },
]

const sceneMenus = [
  { path: '/meeting', ico: '📝', label: '会议纪要' },
  { path: '/kb', ico: '🔍', label: '知识问答' },
  { path: '/calendar', ico: '📅', label: '日程管理' },
  { path: '/docs', ico: '📄', label: '文档处理' },
  { path: '/todo', ico: '✅', label: '待办提醒' },
]

const pageTitle = computed(() => (route.meta.title as string) || '工作台')
const userName = ref(localStorage.getItem('yushou_user') || '')
const avatarChar = computed(() => (userName.value ? userName.value.slice(0, 1) : '?'))
const canManageUsers = ref(false)
const live = ref(false)

const notifOpen = ref(false)
const logOpen = ref(false)
const notifications = ref<any[]>([
  { tag: '待确认', tagClass: 'tag-orange', title: '「客户回访会议」纪要待确认发送', meta: '会议纪要Agent · 10分钟前' },
  { tag: '进度', tagClass: 'tag-blue', title: '「Q4 产品方案」文档解析完成', meta: '文档处理Agent · 1小时前' },
  { tag: '异常', tagClass: 'tag-red', title: '「供应商对账」任务执行失败', meta: '任务规划Agent · 昨天' },
  { tag: '完成', tagClass: 'tag-green', title: '「周报撰写」已生成初稿', meta: '文档处理Agent · 昨天' },
])

function isActive(path: string) {
  return route.path === path
}

function go(path: string) {
  notifOpen.value = false
  logOpen.value = false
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
    live.value = true
  } catch {
    live.value = false
    if (!localStorage.getItem('yushou_token')) {
      router.replace('/login')
    }
  }
}

/** 6.3 通知列表 */
async function loadNotifications() {
  try {
    const d = await api.get('/messages', { pageSize: 20 })
    if (d?.list?.length) {
      notifications.value = d.list.map((n: any) => ({
        tag: n.messageType || '通知',
        tagClass: n.readStatus === 'UNREAD' ? 'tag-orange' : 'tag-gray',
        title: n.title || n.content || '通知',
        meta: `${n.bizType || '系统'} · ${n.createdAt || ''}`,
      }))
    }
  } catch {
    // 保留原型数据，错误已由拦截器提示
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
  logOpen.value = false
  if (notifOpen.value) void loadNotifications()
}

function toggleLog() {
  logOpen.value = !logOpen.value
  notifOpen.value = false
}

function closePanels() {
  notifOpen.value = false
  logOpen.value = false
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
          <div class="user-role" style="cursor: pointer" title="调用 POST /api/auth/logout" @click.stop="logout">
            {{ live ? '点击退出登录' : '未连接后端 · 点击退出登录' }}
          </div>
        </div>
      </div>
    </aside>

    <!-- Main -->
    <div class="main">
      <header class="topbar">
        <h1>{{ pageTitle }}</h1>
        <div class="spacer"></div>
        <!-- 联调状态徽标：任意页面点击发起的请求都会显示在这里 -->
        <button class="icon-btn" title="接口联调日志" @click.stop="toggleLog">
          🔌<span v-if="apiLog.last" class="badge-dot" :style="{ background: apiLog.last.code === '00000' ? '#16a34a' : '#dc2626' }"></span>
        </button>
        <div v-if="apiLog.last" style="font-size: 11px; color: var(--text-3); margin-right: 4px; white-space: nowrap">
          {{ apiLog.last.code }} · {{ apiLog.last.ms }}ms
        </div>
        <div class="search-box" @click="toast('搜索功能（原型演示）')">🔍 搜索任务、文档、知识…</div>
        <button class="icon-btn" title="消息通知" @click.stop="toggleNotif">
          🔔<span class="badge-dot"></span>
        </button>
        <button class="icon-btn" title="设置" @click="toast('设置（原型演示）')">⚙️</button>
        <div class="avatar avatar-sm">{{ avatarChar }}</div>

        <div v-if="notifOpen" class="notif-panel" @click.stop>
          <div class="notif-head">
            消息通知
            <span class="more" style="cursor: pointer" @click.stop="markAllRead">全部标为已读 →</span>
          </div>
          <div class="notif-list">
            <div v-for="(n, i) in notifications" :key="i" class="todo-item" style="padding: 10px 16px">
              <span class="tag" :class="n.tagClass">{{ n.tag }}</span>
              <div>
                <div class="todo-title">{{ n.title }}</div>
                <div class="todo-meta">{{ n.meta }}</div>
              </div>
            </div>
          </div>
        </div>

        <div v-if="logOpen" class="notif-panel" @click.stop>
          <div class="notif-head">
            接口联调日志（共 {{ apiLog.total }} 次）
            <span class="more" style="cursor: pointer" @click.stop="apiLog.entries = []">清空 →</span>
          </div>
          <div class="notif-list">
            <div v-for="(e, i) in apiLog.entries" :key="i" class="todo-item" style="padding: 8px 16px">
              <span class="tag" :class="e.code === '00000' ? 'tag-green' : 'tag-red'">{{ e.code }}</span>
              <div>
                <div class="todo-title">{{ e.method }} {{ e.path }}</div>
                <div class="todo-meta">{{ e.time }} · {{ e.ms }}ms · {{ e.message }}</div>
              </div>
            </div>
            <div v-if="!apiLog.entries.length" style="padding: 16px; font-size: 12px; color: var(--text-3)">
              暂无请求，点击页面上的按钮即可发起真实接口调用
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
