<script setup lang="ts">
import { computed } from 'vue'
import { useUser } from '../composables/useUser'
import { useI18n } from '../composables/useI18n'
import { primaryRoleLabel, roleLabels } from '../utils/labels'

const { user } = useUser()
const { t, locale } = useI18n()

const identityLabel = computed(() => primaryRoleLabel(user.value?.roles) || t('profile.noRole'))
const identityTooltip = computed(() => {
  const list = roleLabels(user.value?.roles)
  const sep = locale.value === 'en-US' ? ', ' : '、'
  return t('shell.identityTooltip', { roles: (list.length ? list : [t('profile.noRole')]).join(sep) })
})
</script>

<template>
  <div class="topbar-identity" role="status" :title="identityTooltip" :aria-label="identityTooltip">
    <svg
      class="topbar-identity-ico"
      viewBox="0 0 24 24"
      width="15"
      height="15"
      fill="none"
      stroke="currentColor"
      stroke-width="2"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
    >
      <path d="M12 3l7 3v5c0 4.5-2.9 7.9-7 9-4.1-1.1-7-4.5-7-9V6l7-3z" />
      <path d="M9 12l2 2 4-4" />
    </svg>
    <span class="topbar-identity-text">{{ identityLabel }}</span>
  </div>
</template>
