<script setup lang="ts">
import { onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { useUser } from '../composables/useUser'
import { useI18n } from '../composables/useI18n'
import { useShell } from '../composables/useShell'
import IdentityBadge from '../components/IdentityBadge.vue'
import LangSwitch from '../components/LangSwitch.vue'

const router = useRouter()
const { loadMe } = useUser()
const { t, syncLocaleFromServer } = useI18n()
const { homePath } = useShell()

function backHome() {
  router.replace(homePath())
}

onMounted(async () => {
  try {
    await loadMe()
    await syncLocaleFromServer()
  } catch {
    /* 拦截器已处理登录失效 */
  }
})
</script>

<template>
  <div class="app profile-shell">
    <div class="main">
      <header class="topbar topbar-profile">
        <button type="button" class="profile-brand" @click="backHome">
          <span class="logo-icon profile-brand-ico">御</span>
          <span class="profile-brand-text">
            <span class="profile-brand-name">{{ t('app.name') }}</span>
            <span class="profile-brand-sub">{{ t('nav.profile') }}</span>
          </span>
        </button>
        <div class="spacer"></div>
        <button type="button" class="btn btn-ghost btn-sm" @click="backHome">
          ← {{ t('profile.backHome') }}
        </button>
        <LangSwitch />
        <IdentityBadge />
      </header>
      <div class="content profile-shell-content">
        <router-view />
      </div>
    </div>
  </div>
</template>
