<script setup lang="ts">
import { computed, ref, watch } from 'vue'

const props = withDefaults(
  defineProps<{
    name?: string
    url?: string
    size?: number
  }>(),
  { name: '', url: '', size: 34 },
)

const failed = ref(false)
watch(
  () => props.url,
  () => {
    failed.value = false
  },
)

const showImg = computed(() => !!props.url && !failed.value)
const initial = computed(() => {
  const n = (props.name || '').trim()
  return n ? n.slice(0, 1).toUpperCase() : '?'
})

const palette = [
  'linear-gradient(135deg,#2563eb,#7c3aed)',
  'linear-gradient(135deg,#0ea5e9,#2563eb)',
  'linear-gradient(135deg,#f59e0b,#ef4444)',
  'linear-gradient(135deg,#10b981,#0d9488)',
  'linear-gradient(135deg,#ec4899,#8b5cf6)',
  'linear-gradient(135deg,#f97316,#db2777)',
]

const bg = computed(() => {
  const s = props.name || '?'
  let hash = 0
  for (let i = 0; i < s.length; i += 1) hash = (hash * 31 + s.charCodeAt(i)) >>> 0
  return palette[hash % palette.length]
})

const style = computed(() => ({
  width: `${props.size}px`,
  height: `${props.size}px`,
  fontSize: `${Math.max(11, Math.round(props.size * 0.4))}px`,
  background: showImg.value ? 'var(--line-soft)' : bg.value,
}))
</script>

<template>
  <span class="user-avatar" :style="style" aria-hidden="true">
    <img v-if="showImg" :src="url" alt="" @error="failed = true" />
    <template v-else>{{ initial }}</template>
  </span>
</template>
