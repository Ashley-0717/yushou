<script setup lang="ts">
import { useRouter } from 'vue-router'
import { useI18n } from '../composables/useI18n'
import { useShell } from '../composables/useShell'

const router = useRouter()
const { t } = useI18n()
const { homePath } = useShell()

function backHome() {
  router.replace(homePath())
}
</script>

<template>
  <div class="forbidden-page">
    <div class="forbidden-card card card-pad">
      <div class="forbidden-code">403</div>
      <div class="forbidden-title">{{ t('forbidden.title') }}</div>
      <div class="forbidden-desc">{{ t('forbidden.desc') }}</div>
      <button type="button" class="btn btn-primary" @click="backHome">{{ t('forbidden.backHome') }}</button>
    </div>
  </div>
</template>
