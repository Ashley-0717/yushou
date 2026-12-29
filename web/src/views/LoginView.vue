<script setup lang="ts">
import { onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { LOCALES, useI18n, type Locale } from '../composables/useI18n'

const route = useRoute()
const router = useRouter()
const { t, locale, setLocale } = useI18n()

watch(
  locale,
  () => {
    document.title = `${t('nav.login')} · ${t('app.name')}`
  },
  { immediate: true },
)

/** 登录页切换语言：无登录态先仅作用于本机，登录后（syncLocaleFromServer）自动推送到个人偏好 */
async function switchLocale(next: Locale) {
  if (next === locale.value) return
  await setLocale(next, { syncRemote: false, markDirty: true })
}

onMounted(() => {
  const err = route.query.login_error as string | undefined
  const expired = route.query.reason === 'expired'
  if (err) {
    // 兼容尚未升级后端的环境：英文研发 reason 不直出登录页
    const tip = err.includes('user not provisioned in platform')
      ? t('login.errNotProvisioned')
      : err
    toast(tip)
  } else if (expired) {
    toast(t('login.errExpired'))
  }
  if (err || expired) {
    // 展示后仅清错误参数，保留 redirect 供重新登录后回到原页面
    const query = { ...route.query }
    delete query.login_error
    delete query.reason
    void router.replace({ query })
  }
})

function login() {
  // 后端 302 到飞书授权页；callback 成功后带 ?token= 跳回首页
  window.location.href = '/api/auth/feishu/login'
}
</script>

<template>
  <div class="login-page">
    <div class="login-lang" role="group" :aria-label="t('common.switchLanguage')">
      <button
        v-for="l in LOCALES"
        :key="l.value"
        type="button"
        class="login-lang-opt"
        :class="{ active: locale === l.value }"
        @click="switchLocale(l.value)"
      >
        {{ l.short }}
      </button>
    </div>
    <div class="login-card">
      <div class="login-logo">御</div>
      <div class="login-name">{{ t('app.name') }}</div>
      <div class="login-slogan">{{ t('login.slogan') }}</div>
      <button type="button" class="btn btn-primary login-btn" @click="login">
        <svg
          class="login-btn-ico"
          viewBox="0 0 24 24"
          width="16"
          height="16"
          fill="none"
          stroke="currentColor"
          stroke-width="2"
          stroke-linecap="round"
          stroke-linejoin="round"
          aria-hidden="true"
        >
          <path d="M9 15l6-6" />
          <path d="M11 6l1-1a4 4 0 0 1 6 6l-1 1" />
          <path d="M13 18l-1 1a4 4 0 0 1-6-6l1-1" />
        </svg>
        {{ t('login.button') }}
      </button>
      <div class="login-tip">{{ t('login.tip') }}</div>
    </div>
  </div>
</template>
