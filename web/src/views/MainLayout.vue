<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { useUser } from '../composables/useUser'
import UserAvatar from '../components/UserAvatar.vue'
import { api } from '../api/http'
import { LOCALES, useI18n, type Locale } from '../composables/useI18n'
import { primaryRoleLabel, roleLabels } from '../utils/labels'

const route = useRoute()
const router = useRouter()
const { user, userName, canManageUsers, hasAnyPermission, loadMe } = useUser()
const { t, locale, setLocale, syncLocaleFromServer } = useI18n()

/** 菜单按功能权限裁剪：没有对应权限的入口不渲染（服务端仍独立鉴权） */
const mainMenus = computed(() =>
  [
    { path: '/', ico: '🏠', label: t('nav.home'), permissions: [] as string[] },
    { path: '/tasks', ico: '📋', label: t('nav.tasks'), permissions: ['task:read'] },
  ].filter((m) => !m.permissions.length || hasAnyPermission(m.permissions)),
)

const sceneMenus = computed(() =>
  [
    { path: '/meeting', ico: '📝', label: t('nav.meeting'), permissions: ['meeting:read', 'meeting:manage'] },
    { path: '/knowledge', ico: '📚', label: t('nav.knowledge'), permissions: ['kb:read', 'kb:manage'] },
    { path: '/kb', ico: '🔍', label: t('nav.kb'), permissions: ['kb:read'] },
    { path: '/calendar', ico: '📅', label: t('nav.calendar'), permissions: ['schedule:read', 'work_item:read'] },
    { path: '/docs', ico: '📄', label: t('nav.docs'), permissions: ['document:read', 'document:upload', 'document:process'] },
  ].filter((m) => hasAnyPermission(m.permissions)),
)

/** 顶栏身份徽标：主身份取权限最高角色，悬停展示全部角色 */
const identityLabel = computed(() => primaryRoleLabel(user.value?.roles) || t('profile.noRole'))
const identityTooltip = computed(() => {
  const list = roleLabels(user.value?.roles)
  const sep = locale.value === 'en-US' ? ', ' : '、'
  return t('shell.identityTooltip', { roles: (list.length ? list : [t('profile.noRole')]).join(sep) })
})

const pageTitle = computed(() => {
  const key = route.meta.titleKey as string | undefined
  return key ? t(key) : (route.meta.title as string) || t('nav.home')
})

watch(
  [pageTitle, locale],
  () => {
    document.title = `${pageTitle.value} · ${t('app.name')}`
  },
  { immediate: true },
)

/** 顶栏语言切换：立即生效并静默同步到 5.7 个人偏好（仅传 language） */
async function switchLocale(next: Locale) {
  if (next === locale.value) return
  const synced = await setLocale(next, { syncRemote: true })
  toast(t(synced ? 'profile.langSwitched' : 'profile.langSaveFailed'))
}

const notifOpen = ref(false)
const notifications = ref<any[]>([])
let notifTimer: ReturnType<typeof setInterval> | null = null

const MESSAGE_TYPE_KEY: Record<string, string> = {
  TASK_PROGRESS: 'shell.msgTaskProgress',
  CONFIRM_REQUIRED: 'shell.msgConfirmRequired',
  TASK_SUCCEEDED: 'shell.msgTaskSucceeded',
  TASK_FAILED: 'shell.msgTaskFailed',
  REMINDER: 'shell.msgReminder',
  SYSTEM: 'shell.msgSystem',
}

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
    await syncLocaleFromServer()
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
    notifications.value = (d?.list || []).map((n: any) => {
      const type = String(n.messageType || '')
      const scheduleConfirm = type === 'CONFIRM_REQUIRED' && n.bizType === 'SCHEDULE'
      return {
        tag: scheduleConfirm ? t('labels.confCalendarInvite') : ((type && MESSAGE_TYPE_KEY[type] ? t(MESSAGE_TYPE_KEY[type]) : type) || t('shell.fallbackNotif')),
        tagClass: n.readStatus === 'UNREAD' ? 'tag-orange' : 'tag-gray',
        title: n.title || n.content || t('shell.fallbackNotif'),
        meta: `${n.content || n.bizType || t('shell.system')} · ${n.createdAt || ''}`,
        clickPath: (type === 'REMINDER' || type === 'CONFIRM_REQUIRED') && n.bizType === 'SCHEDULE' ? '/calendar' : '',
      }
    })
  } catch {
    notifications.value = []
  }
}

/** 6.4 更新通知阅读状态（写操作需 Idempotency-Key） */
async function markAllRead() {
  try {
    const d = await api.put('/messages/read_flags', { readStatus: 'READ', markAll: true }, true)
    toast(t('shell.markedRead', { count: d?.updatedCount ?? 0 }))
    await loadNotifications()
  } catch {
    /* 拦截器已提示 */
  }
}

function toggleNotif() {
  notifOpen.value = !notifOpen.value
  if (notifOpen.value) void loadNotifications()
}

function onNotifClick(n: any) {
  if (!n?.clickPath) return
  notifOpen.value = false
  router.push(n.clickPath)
}

function closePanels() {
  notifOpen.value = false
}

onMounted(() => {
  document.addEventListener('click', closePanels)
  void initUser()
  // 定时刷新消息通知（每 5 秒），日程提醒、日程邀请等新消息无需刷新页面即可出现
  notifTimer = setInterval(() => {
    if (document.hidden) return
    if (localStorage.getItem('yushou_token')) void loadNotifications()
  }, 5000)
})
onBeforeUnmount(() => {
  document.removeEventListener('click', closePanels)
  if (notifTimer) clearInterval(notifTimer)
})
</script>

<template>
  <div class="app">
    <!-- Sidebar -->
    <aside class="sidebar">
      <div class="logo">
        <div class="logo-icon">御</div>
        <div>
          <div class="logo-name">{{ t('app.name') }}</div>
          <div class="logo-sub">{{ t('app.subtitle') }}</div>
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
        <div class="nav-group">{{ t('nav.sceneGroup') }}</div>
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
          <div class="nav-group">{{ t('nav.adminGroup') }}</div>
          <div
            class="nav-item"
            :class="{ active: isActive('/admin/users') }"
            @click="go('/admin/users')"
          >
            <span class="ico">👥</span>{{ t('nav.adminUsers') }}
          </div>
        </template>
      </nav>
      <div class="user-card user-card-link" :class="{ active: isActive('/profile') }" :title="t('nav.profile')" @click="goProfile">
        <UserAvatar :name="userName" :url="user?.avatarUrl" :size="34" />
        <div style="min-width: 0">
          <div class="user-name">{{ userName || t('shell.notLoggedIn') }}</div>
          <div class="user-role">{{ t('shell.userCenterLink') }}</div>
        </div>
      </div>
    </aside>

    <!-- Main -->
    <div class="main">
      <header class="topbar">
        <h1>{{ pageTitle }}</h1>
        <div class="spacer"></div>
        <div class="lang-switch" role="group" :aria-label="t('common.switchLanguage')" :title="t('common.switchLanguage')">
          <span class="lang-ico" aria-hidden="true">🌐</span>
          <button
            v-for="l in LOCALES"
            :key="l.value"
            type="button"
            class="lang-opt"
            :class="{ active: locale === l.value }"
            :aria-pressed="locale === l.value"
            @click.stop="switchLocale(l.value)"
          >
            {{ l.short }}
          </button>
        </div>
        <button class="icon-btn" :title="t('shell.notifications')" @click.stop="toggleNotif">
          🔔<span class="badge-dot"></span>
        </button>
        <div class="topbar-identity" role="status" :title="identityTooltip" :aria-label="identityTooltip">
          <svg
            class="topbar-identity-ico"
            viewBox="0 0 24 24"
            width="15"
            height="15"
            fill="none"
            stroke="currentColor"
            stroke-width="2"
            stroke-linecap="round"
            stroke-linejoin="round"
            aria-hidden="true"
          >
            <path d="M12 3l7 3v5c0 4.5-2.9 7.9-7 9-4.1-1.1-7-4.5-7-9V6l7-3z" />
            <path d="M9 12l2 2 4-4" />
          </svg>
          <span class="topbar-identity-text">{{ identityLabel }}</span>
        </div>

        <div v-if="notifOpen" class="notif-panel" @click.stop>
          <div class="notif-head">
            {{ t('shell.notifications') }}
            <span class="more" style="cursor: pointer" @click.stop="markAllRead">{{ t('shell.markAllRead') }}</span>
          </div>
          <div class="notif-list">
            <div v-if="!notifications.length" class="empty-hint" style="padding: 20px 16px">{{ t('shell.noNotifications') }}</div>
            <div
              v-for="(n, i) in notifications"
              :key="i"
              class="todo-item"
              style="padding: 10px 16px"
              :style="n.clickPath ? 'cursor: pointer' : ''"
              @click="onNotifClick(n)"
            >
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
