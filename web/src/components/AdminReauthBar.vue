<script setup lang="ts">
import { useI18n } from '../composables/useI18n'
import { toast } from '../composables/useToast'
import { useReauth } from '../composables/useReauth'

const { t } = useI18n()
const { verified, remainingText, verifying, verify } = useReauth()

async function onVerify() {
  try {
    await verify()
    toast(t('admin.verifySuccess'))
  } catch (e: any) {
    toast(e?.message || t('reauth.incomplete'))
  }
}
</script>

<template>
  <div class="reauth-bar">
    <span v-if="verified" class="tag tag-green">{{ t('admin.reauthValid', { time: remainingText }) }}</span>
    <span v-else class="tag tag-gray">{{ t('admin.reauthNotDone') }}</span>
    <button
      type="button"
      class="btn btn-sm"
      :class="verified ? 'btn-ghost' : 'btn-primary'"
      :disabled="verifying"
      @click="onVerify"
    >
      {{ verifying ? t('reauth.waitingAuth') : verified ? t('admin.reverify') : t('admin.verifyBtn') }}
    </button>
    <span class="reauth-hint">{{ t('admin.reauthHint') }}</span>
  </div>
</template>
