<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { api } from '../api/http'
import { useI18n } from '../composables/useI18n'
import { toast } from '../composables/useToast'

const router = useRouter()
const { t } = useI18n()

const open = ref(false)
const notifications = ref<any[]>([])
let timer: ReturnType<typeof setInterval> | null = null

const MESSAGE_TYPE_KEY: Record<string, string> = {
  TASK_PROGRESS: 'shell.msgTaskProgress',
  CONFIRM_REQUIRED: 'shell.msgConfirmRequired',
  TASK_SUCCEEDED: 'shell.msgTaskSucceeded',
  TASK_FAILED: 'shell.msgTaskFailed',
  REMINDER: 'shell.msgReminder',
  SYSTEM: 'shell.msgSystem',
}

async function loadNotifications() {
  try {
    const d = await api.get('/messages', { pageSize: 20 })
    notifications.value = (d?.list || []).map((n: any) => {
      const type = String(n.messageType || '')
      const scheduleConfirm = type === 'CONFIRM_REQUIRED' && n.bizType === 'SCHEDULE'
      return {
        tag: scheduleConfirm
          ? t('labels.confCalendarInvite')
          : (type && MESSAGE_TYPE_KEY[type] ? t(MESSAGE_TYPE_KEY[type]) : type) || t('shell.fallbackNotif'),
        tagClass: n.readStatus === 'UNREAD' ? 'tag-orange' : 'tag-gray',
        title: n.title || n.content || t('shell.fallbackNotif'),
        meta: `${n.content || n.bizType || t('shell.system')} · ${n.createdAt || ''}`,
        clickPath: (type === 'REMINDER' || type === 'CONFIRM_REQUIRED') && n.bizType === 'SCHEDULE' ? '/calendar' : '',
      }
    })
  } catch {
    notifications.value = []
  }
}

async function markAllRead() {
  try {
    const d = await api.put('/messages/read_flags', { readStatus: 'READ', markAll: true }, true)
    toast(t('shell.markedRead', { count: d?.updatedCount ?? 0 }))
    await loadNotifications()
  } catch {
    /* 拦截器已提示 */
  }
}

function toggle() {
  open.value = !open.value
  if (open.value) void loadNotifications()
}

function onItemClick(n: any) {
  if (!n?.clickPath) return
  open.value = false
  router.push(n.clickPath)
}

function close() {
  open.value = false
}

onMounted(() => {
  document.addEventListener('click', close)
  timer = setInterval(() => {
    if (document.hidden) return
    if (localStorage.getItem('yushou_token')) void loadNotifications()
  }, 5000)
})

onBeforeUnmount(() => {
  document.removeEventListener('click', close)
  if (timer) clearInterval(timer)
})
</script>

<template>
  <div style="display: contents" @click.stop>
    <button class="icon-btn" :title="t('shell.notifications')" :aria-label="t('shell.notifications')" @click.stop="toggle">
      🔔<span class="badge-dot"></span>
    </button>
    <div v-if="open" class="notif-panel" @click.stop>
      <div class="notif-head">
        {{ t('shell.notifications') }}
        <span class="more" style="cursor: pointer" @click.stop="markAllRead">{{ t('shell.markAllRead') }}</span>
      </div>
      <div class="notif-list">
        <div v-if="!notifications.length" class="empty-hint" style="padding: 20px 16px">{{ t('shell.noNotifications') }}</div>
        <div
          v-for="(n, i) in notifications"
          :key="i"
          class="todo-item"
          style="padding: 10px 16px"
          :style="n.clickPath ? 'cursor: pointer' : ''"
          @click="onItemClick(n)"
        >
          <span class="tag" :class="n.tagClass">{{ n.tag }}</span>
          <div>
            <div class="todo-title">{{ n.title }}</div>
            <div class="todo-meta">{{ n.meta }}</div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>
