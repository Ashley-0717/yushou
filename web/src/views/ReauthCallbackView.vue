<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { t } from '../i18n'

const status = ref(t('reauth.inProgress'))
const failed = ref(false)

onMounted(() => {
  const raw = window.location.hash.replace(/^#/, '')
  const params = new URLSearchParams(raw)
  const token = params.get('reauth_token') || ''
  const error = params.get('reauth_error') || ''
  const expiresIn = Number(params.get('expires_in') || '300')
  // 令牌不留在地址栏 / 历史记录中
  window.history.replaceState({}, '', window.location.pathname)

  const payload = token
    ? { source: 'yushou-reauth', token, expiresIn }
    : { source: 'yushou-reauth', error: error || t('reauth.notPassed') }

  if (window.opener && window.opener !== window) {
    window.opener.postMessage(payload, window.location.origin)
    failed.value = !token
    status.value = token ? t('reauth.doneClosing') : t('reauth.failedWith', { reason: error || t('reauth.unknownError') })
    window.setTimeout(() => {
      window.close()
    }, 400)
  } else {
    failed.value = !token
    status.value = token ? t('reauth.doneReturn') : t('reauth.failedWith', { reason: error || t('reauth.unknownError') })
  }
})
</script>

<template>
  <div class="reauth-page">
    <div class="card card-pad" style="max-width: 460px; width: 100%; text-align: center">
      <div class="card-title">{{ t('nav.reauth') }}</div>
      <p :style="{ color: failed ? 'var(--red)' : 'var(--text-2)', lineHeight: 1.8 }">{{ status }}</p>
      <p v-if="failed" class="empty-hint">{{ t('reauth.closeTip') }}</p>
    </div>
  </div>
</template>

<style scoped>
.reauth-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
}
</style>
