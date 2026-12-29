<script setup lang="ts">
import { computed, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { motion } from 'motion-v'
import { useUser } from '../composables/useUser'
import { useI18n } from '../composables/useI18n'
import { useShell, PERM } from '../composables/useShell'
import UserAvatar from '../components/UserAvatar.vue'
import IdentityBadge from '../components/IdentityBadge.vue'
import LangSwitch from '../components/LangSwitch.vue'
import NotificationBell from '../components/NotificationBell.vue'

const route = useRoute()
const router = useRouter()
const { user, userName, hasAnyPermission, loadMe } = useUser()
const { t, locale, syncLocaleFromServer } = useI18n()
const { canConsole, consoleHomePath } = useShell()

/** 菜单按功能权限裁剪：没有对应权限的入口不渲染（服务端仍独立鉴权） */
const mainMenus = computed(() =>
  [{ path: '/home', ico: '🏠', label: t('nav.home') }],
)

const sceneMenus = computed(() =>
  [
    { path: '/meeting', ico: '📝', label: t('nav.meeting'), permissions: ['meeting:read', 'meeting:manage'] },
    { path: '/knowledge', ico: '📚', label: t('nav.knowledge'), permissions: ['kb:read', 'kb:manage'] },
    { path: '/kb', ico: '🔍', label: t('nav.kb'), permissions: ['kb:read'] },
    { path: '/calendar', ico: '📅', label: t('nav.calendar'), permissions: ['schedule:read', 'work_item:read', 'schedule:manage', 'work_item:manage'] },
    { path: '/docs', ico: '📄', label: t('nav.docs'), permissions: ['document:read', 'document:upload', 'document:process'] },
    { path: '/tasks', ico: '🧭', label: t('nav.tasks'), permissions: ['task:read', 'task:manage'] },
  ].filter((m) => hasAnyPermission(m.permissions)),
)

/** 团队管理分组：仅租户管理者（具备用户/指标管理权限且非平台管理后台入口）可见 */
const teamMenus = computed(() => {
  if (canConsole.value) return []
  const list: Array<{ path: string; ico: string; label: string }> = []
  if (hasAnyPermission([PERM.userRead, PERM.userWrite])) {
    list.push({ path: '/tenant/users', ico: '👥', label: t('console.teamUsers') })
  }
  if (hasAnyPermission([PERM.metricsRead])) {
    list.push({ path: '/tenant/overview', ico: '📊', label: t('console.teamOverview') })
  }
  return list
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

function isActive(path: string) {
  return route.path === path
}

function go(path: string) {
  router.push(path)
}

function goProfile() {
  router.push('/profile')
}

function goConsole() {
  router.push(consoleHomePath())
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

onMounted(() => {
  void initUser()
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
        <div v-if="canConsole" class="nav-item console-return-item" :title="t('console.backToConsoleTip')" @click="goConsole">
          <span class="ico">⚙️</span>{{ t('console.backToConsole') }}
        </div>
        <div
          v-for="m in mainMenus"
          :key="m.path"
          class="nav-item"
          :class="{ active: isActive(m.path) }"
          @click="go(m.path)"
        >
          <motion.span
            v-if="isActive(m.path)"
            class="nav-pill"
            layout-id="office-nav-pill"
            :transition="{ type: 'spring', stiffness: 480, damping: 36 }"
          />
          <span class="ico">{{ m.ico }}</span><span class="nav-label">{{ m.label }}</span>
        </div>
        <div class="nav-group">{{ t('nav.sceneGroup') }}</div>
        <div
          v-for="m in sceneMenus"
          :key="m.path"
          class="nav-item"
          :class="{ active: isActive(m.path) }"
          @click="go(m.path)"
        >
          <motion.span
            v-if="isActive(m.path)"
            class="nav-pill"
            layout-id="office-nav-pill"
            :transition="{ type: 'spring', stiffness: 480, damping: 36 }"
          />
          <span class="ico">{{ m.ico }}</span><span class="nav-label">{{ m.label }}</span>
        </div>
        <template v-if="teamMenus.length">
          <div class="nav-group">{{ t('console.teamGroup') }}</div>
          <div
            v-for="m in teamMenus"
            :key="m.path"
            class="nav-item"
            :class="{ active: isActive(m.path) }"
            @click="go(m.path)"
          >
            <motion.span
              v-if="isActive(m.path)"
              class="nav-pill"
              layout-id="office-nav-pill"
              :transition="{ type: 'spring', stiffness: 480, damping: 36 }"
            />
            <span class="ico">{{ m.ico }}</span><span class="nav-label">{{ m.label }}</span>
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
        <LangSwitch />
        <NotificationBell />
        <IdentityBadge />
      </header>

      <div class="content">
        <!-- 会议纪要页保持存活：切换模块时上传录音、转写与纪要生成继续在后台进行 -->
        <router-view v-slot="{ Component }">
          <KeepAlive include="MeetingView">
            <component :is="Component" />
          </KeepAlive>
        </router-view>
      </div>
    </div>
  </div>
</template>
