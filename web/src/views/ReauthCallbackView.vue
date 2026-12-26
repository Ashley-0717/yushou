<script setup lang="ts">
import { onMounted, ref } from 'vue'

const status = ref('正在完成二次验证…')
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
    : { source: 'yushou-reauth', error: error || '二次验证未通过' }

  if (window.opener && window.opener !== window) {
    window.opener.postMessage(payload, window.location.origin)
    failed.value = !token
    status.value = token ? '二次验证完成，正在关闭窗口…' : `二次验证失败：${error || '未知错误'}`
    window.setTimeout(() => {
      window.close()
    }, 400)
  } else {
    failed.value = !token
    status.value = token ? '二次验证已完成，请返回管理页面继续操作。' : `二次验证失败：${error || '未知错误'}`
  }
})
</script>

<template>
  <div class="reauth-page">
    <div class="card card-pad" style="max-width: 460px; width: 100%; text-align: center">
      <div class="card-title">二次验证</div>
      <p :style="{ color: failed ? '#dc2626' : 'var(--text-2)', lineHeight: 1.8 }">{{ status }}</p>
      <p v-if="failed" class="empty-hint">请关闭本窗口，回到管理页面重新发起二次验证。</p>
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
