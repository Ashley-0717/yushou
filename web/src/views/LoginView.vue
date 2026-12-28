<script setup lang="ts">
import { onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Connection } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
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
    ElMessage.error(tip)
  } else if (expired) {
    ElMessage.warning(t('login.errExpired'))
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
      <el-button type="primary" size="large" class="login-btn" @click="login">
        <el-icon style="margin-right: 6px"><Connection /></el-icon>
        {{ t('login.button') }}
      </el-button>
      <div class="login-tip">{{ t('login.tip') }}</div>
    </div>
  </div>
</template>
