<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { motion } from 'motion-v'
import { useUser } from '../../composables/useUser'
import { useI18n } from '../../composables/useI18n'
import { useShell, canAccessOffice } from '../../composables/useShell'
import { visibleConsoleMenus, CONSOLE_GROUPS } from './menu'
import IdentityBadge from '../../components/IdentityBadge.vue'
import LangSwitch from '../../components/LangSwitch.vue'
import NotificationBell from '../../components/NotificationBell.vue'
import UserAvatar from '../../components/UserAvatar.vue'

const route = useRoute()
const router = useRouter()
const { user, userName, tenant, loadMe } = useUser()
const { t, syncLocaleFromServer } = useI18n()
const { permissions, isDualShell, consoleHomePath, setLastConsole } = useShell()

const menus = computed(() => visibleConsoleMenus(permissions.value))
const officeVisible = computed(() => canAccessOffice(permissions.value))

const groups = computed(() =>
  CONSOLE_GROUPS.map((g) => ({
    key: g.key,
    label: t(g.labelKey),
    items: menus.value
      .filter((m) => m.groupKey === g.key)
      .map((m) => ({ path: m.path, ico: m.icon, label: t(m.labelKey) })),
  })).filter((g) => g.items.length),
)

const pageTitle = computed(() => {
  const key = route.meta.titleKey as string | undefined
  return key ? t(key) : (route.meta.title as string) || t('console.title')
})

const tenantName = computed(() => tenant.value?.name || user.value?.tenantName || '—')

function isActive(path: string) {
  return route.path === path
}

function go(path: string) {
  router.push(path)
}

function enterOffice() {
  router.push('/home')
}

function goAudit() {
  setLastConsole('audit')
  router.push('/audit/logs')
}

onMounted(async () => {
  try {
    await loadMe(true)
    await syncLocaleFromServer()
  } catch {
    /* 拦截器已处理登录失效 */
  }
})
</script>

<template>
  <div class="app">
    <aside class="sidebar sidebar-console">
      <div class="logo">
        <div class="logo-icon">御</div>
        <div style="min-width: 0">
          <div class="logo-name">{{ t('app.name') }}</div>
          <div class="logo-sub console-logo-sub">
            {{ t('console.subtitle') }}
            <span class="console-badge">{{ t('console.badge') }}</span>
          </div>
        </div>
      </div>

      <div v-if="isDualShell" class="shell-switch" role="tablist" :aria-label="t('console.shellSwitch')">
        <button type="button" class="shell-switch-btn active" role="tab" aria-selected="true" @click="go(consoleHomePath())">
          {{ t('console.platformTab') }}
        </button>
        <button type="button" class="shell-switch-btn" role="tab" aria-selected="false" @click="goAudit">
          {{ t('audit.tab') }}
        </button>
      </div>

      <nav class="nav">
        <template v-for="g in groups" :key="g.key">
          <div class="nav-group">{{ g.label }}</div>
          <div
            v-for="m in g.items"
            :key="m.path"
            class="nav-item"
            :class="{ active: isActive(m.path) }"
            @click="go(m.path)"
          >
            <motion.span
              v-if="isActive(m.path)"
              class="nav-pill"
              layout-id="console-nav-pill"
              :transition="{ type: 'spring', stiffness: 480, damping: 36 }"
            />
            <span class="ico">{{ m.ico }}</span><span class="nav-label">{{ m.label }}</span>
          </div>
        </template>
      </nav>

      <div v-if="officeVisible" class="console-office-wrap">
        <button type="button" class="console-office-btn" @click="enterOffice">
          <span aria-hidden="true">🏠</span>{{ t('console.enterOffice') }}
        </button>
      </div>

      <div class="user-card user-card-link" :class="{ active: isActive('/profile') }" :title="t('nav.profile')" @click="go('/profile')">
        <UserAvatar :name="userName" :url="user?.avatarUrl" :size="34" />
        <div style="min-width: 0">
          <div class="user-name">{{ userName || t('shell.notLoggedIn') }}</div>
          <div class="user-role">{{ t('shell.userCenterLink') }}</div>
        </div>
      </div>
    </aside>

    <div class="main">
      <header class="topbar">
        <div class="console-crumb">
          <span class="console-crumb-root">{{ t('console.title') }}</span>
          <span class="console-crumb-sep">/</span>
          <h1>{{ pageTitle }}</h1>
        </div>
        <div class="spacer"></div>
        <div class="tenant-chip" :title="t('console.tenantScopeTip')">
          <span class="tenant-chip-label">{{ t('console.currentTenant') }}</span>
          <span class="tenant-chip-name">{{ tenantName }}</span>
          <span class="tenant-chip-info" aria-hidden="true">ⓘ</span>
        </div>
        <LangSwitch />
        <NotificationBell />
        <IdentityBadge />
      </header>

      <div class="content console-content">
        <router-view />
      </div>
    </div>
  </div>
</template>
