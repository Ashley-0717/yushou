<script setup lang="ts">
import { LOCALES, useI18n, type Locale } from '../composables/useI18n'
import { toast } from '../composables/useToast'

const { t, locale, setLocale } = useI18n()

/** 顶栏语言切换：立即生效并静默同步到 5.7 个人偏好（仅传 language） */
async function switchLocale(next: Locale) {
  if (next === locale.value) return
  const synced = await setLocale(next, { syncRemote: true })
  toast(t(synced ? 'profile.langSwitched' : 'profile.langSaveFailed'))
}
</script>

<template>
  <div class="lang-switch" role="group" :aria-label="t('common.switchLanguage')" :title="t('common.switchLanguage')">
    <span class="lang-ico" aria-hidden="true">🌐</span>
    <button
      v-for="l in LOCALES"
      :key="l.value"
      type="button"
      class="lang-opt"
      :class="{ active: locale === l.value }"
      :aria-pressed="locale === l.value"
      @click.stop="switchLocale(l.value)"
    >
      {{ l.short }}
    </button>
  </div>
</template>
