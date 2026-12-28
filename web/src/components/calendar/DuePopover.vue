<script setup lang="ts">
import { computed } from 'vue'
import { t } from '../../i18n'
import { formatGmtLocal } from '../../utils/date'
import {
  priorityClass,
  priorityLabel,
  sourceTypeClass,
  sourceTypeLabel,
  workStatusClass,
  workStatusLabel,
  workSyncLabel,
} from '../../utils/labels'

const props = defineProps<{
  date: string
  items: any[]
  x: number
  y: number
}>()

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'detail', workItemId: string): void
}>()

const sorted = computed(() =>
  [...props.items].sort((a, b) => String(a.dueTime || '').localeCompare(String(b.dueTime || ''))),
)

const popStyle = computed(() => {
  const W = 400
  const vw = typeof window !== 'undefined' ? window.innerWidth : 1280
  const vh = typeof window !== 'undefined' ? window.innerHeight : 800
  const left = Math.min(Math.max(12, props.x), Math.max(12, vw - W - 12))
  const top = Math.min(Math.max(12, props.y), Math.max(12, vh - 300))
  return {
    left: `${left}px`,
    top: `${top}px`,
    width: `${W}px`,
    maxHeight: `${Math.max(240, vh - top - 16)}px`,
  }
})
</script>

<template>
  <div class="sched-pop card due-pop" :style="popStyle" @click.stop>
    <div class="pop-head">
      <div style="min-width: 0">
        <div class="pop-title">{{ t('cal.duePopoverTitle', { date }) }}</div>
        <div class="pop-tags">
          <span class="tag tag-orange">{{ t('cal.duePopoverCount', { count: sorted.length }) }}</span>
        </div>
      </div>
      <button type="button" class="pop-close" :aria-label="t('common.close')" @click="emit('close')">✕</button>
    </div>
    <div class="pop-scroll">
      <div v-if="!sorted.length" class="empty-hint due-empty">{{ t('cal.duePopoverEmpty') }}</div>
      <div v-else class="due-list">
        <div v-for="w in sorted" :key="w.workItemId" class="due-item">
          <div class="due-item-head">
            <div class="due-item-title" :class="{ done: w.status === 'DONE' || w.status === 'CANCELLED' }">
              {{ w.title || t('cal.unnamedTodo') }}
            </div>
            <span class="tag" :class="workStatusClass(w.status)">{{ workStatusLabel(w.status) }}</span>
          </div>
          <div class="due-item-tags">
            <span class="tag priority-tag" :class="priorityClass(w.priority)">{{ priorityLabel(w.priority) }}</span>
            <span class="tag" :class="sourceTypeClass(w.sourceType)">{{ sourceTypeLabel(w.sourceType) }}</span>
            <span class="tag tag-gray">{{ workSyncLabel(w.syncStatus) }}</span>
          </div>
          <div class="due-item-meta">
            <span>{{ t('cal.duePrefix', { time: w.dueTime ? formatGmtLocal(w.dueTime) : t('cal.tbd') }) }}</span>
            <span v-if="w.ownerName">{{ t('cal.owner', { name: w.ownerName }) }}</span>
          </div>
          <div v-if="w.description" class="due-item-desc">{{ w.description }}</div>
          <div class="due-item-actions">
            <button type="button" class="link-btn" @click="emit('detail', String(w.workItemId))">
              {{ t('cal.viewDetail') }} →
            </button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.due-empty{padding:14px 0;text-align:center}
.due-list{display:flex;flex-direction:column;gap:10px}
.due-item{padding:10px 12px;border:1px solid var(--border);border-radius:10px;background:var(--bg)}
.due-item-head{display:flex;align-items:flex-start;gap:8px;justify-content:space-between}
.due-item-title{font-size:calc(13px * var(--fs, 1));font-weight:500;line-height:calc(1.5 * var(--lh, 1));color:var(--text);word-break:break-word}
.due-item-title.done{text-decoration:line-through;color:var(--text-3)}
.due-item-tags{display:flex;gap:6px;flex-wrap:wrap;margin-top:6px}
.due-item-meta{display:flex;flex-wrap:wrap;gap:10px;margin-top:6px;font-size:calc(11.5px * var(--fs, 1));color:var(--text-3)}
.due-item-desc{margin-top:6px;font-size:calc(12px * var(--fs, 1));line-height:calc(1.6 * var(--lh, 1));color:var(--text-2);white-space:pre-wrap;word-break:break-word}
.due-item-actions{margin-top:6px;display:flex;justify-content:flex-end}
</style>
