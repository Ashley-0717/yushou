<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUser } from '../../composables/useUser'
import { useI18n } from '../../composables/useI18n'
import { useShell } from '../../composables/useShell'
import { auditStatus } from '../../composables/useAuditStatus'
import IdentityBadge from '../../components/IdentityBadge.vue'
import LangSwitch from '../../components/LangSwitch.vue'
import UserAvatar from '../../components/UserAvatar.vue'

const route = useRoute()
const router = useRouter()
const { user, userName, loadMe } = useUser()
const { t, syncLocaleFromServer } = useI18n()
const { isDualShell, consoleHomePath, setLastConsole } = useShell()

const logsActive = computed(() => route.path === '/audit/logs')

const lastQueryText = computed(() =>
  auditStatus.lastQueryAt ? t('audit.lastQuery', { time: auditStatus.lastQueryAt }) : t('audit.notQueried'),
)

function goConsole() {
  setLastConsole('platform')
  router.push(consoleHomePath())
}

function go(path: string) {
  router.push(path)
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
    <aside class="sidebar sidebar-audit">
      <div class="logo">
        <div class="logo-icon">御</div>
        <div style="min-width: 0">
          <div class="logo-name">{{ t('app.name') }}</div>
          <div class="logo-sub console-logo-sub">
            {{ t('audit.subtitle') }}
            <span class="console-badge audit-badge">{{ t('audit.readonlyBadge') }}</span>
          </div>
        </div>
      </div>

      <div v-if="isDualShell" class="shell-switch" role="tablist" :aria-label="t('console.shellSwitch')">
        <button type="button" class="shell-switch-btn" role="tab" aria-selected="false" @click="goConsole">
          {{ t('console.platformTab') }}
        </button>
        <button type="button" class="shell-switch-btn active" role="tab" aria-selected="true" @click="go('/audit/logs')">
          {{ t('audit.tab') }}
        </button>
      </div>

      <nav class="nav">
        <div class="nav-group">{{ t('audit.navGroup') }}</div>
        <div class="nav-item" :class="{ active: logsActive }" @click="go('/audit/logs')">
          <span class="ico">📜</span>{{ t('audit.logs') }}
        </div>
      </nav>

      <div class="user-card user-card-link" :class="{ active: route.path === '/profile' }" :title="t('nav.profile')" @click="go('/profile')">
        <UserAvatar :name="userName" :url="user?.avatarUrl" :size="34" />
        <div style="min-width: 0">
          <div class="user-name">{{ userName || t('shell.notLoggedIn') }}</div>
          <div class="user-role">{{ t('shell.userCenterLink') }}</div>
        </div>
      </div>
    </aside>

    <div class="main">
      <header class="topbar topbar-audit">
        <div class="console-crumb">
          <h1>{{ t('audit.consoleTitle') }}</h1>
          <span class="audit-readonly-pill">{{ t('audit.readonlyBadge') }}</span>
        </div>
        <div class="spacer"></div>
        <span class="audit-last-query">{{ lastQueryText }}</span>
        <LangSwitch />
        <IdentityBadge />
      </header>

      <div class="content console-content">
        <router-view />
      </div>
    </div>
  </div>
</template>
