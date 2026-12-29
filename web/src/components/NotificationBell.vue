<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { AnimatePresence, motion } from 'motion-v'
import { api } from '../api/http'
import { useI18n } from '../composables/useI18n'
import { toast } from '../composables/useToast'

interface NotifItem {
  id: string
  tag: string
  tagClass: string
  title: string
  content: string
  meta: string
  time: string
  clickPath: string
}

const router = useRouter()
const { t } = useI18n()

const open = ref(false)
const notifications = ref<NotifItem[]>([])
/** 未读条数：只有大于 0 才显示小红点 */
const unreadCount = ref(0)
/** 当前正在展示的弹出消息 */
const activePopup = ref<NotifItem | null>(null)

/** 等待弹出的新消息队列（先到先弹） */
const popupQueue: NotifItem[] = []
/** 已经见过（首次加载时已存在或已经弹过）的消息 id，避免重复弹历史未读 */
const seenIds = new Set<string>()
let baselineReady = false

let timer: ReturnType<typeof setInterval> | null = null
let popupTimer: number | undefined
let gapTimer: number | undefined

const POLL_INTERVAL = 5000
const POPUP_DURATION = 4500
const POPUP_GAP = 350

const MESSAGE_TYPE_KEY: Record<string, string> = {
  TASK_PROGRESS: 'shell.msgTaskProgress',
  CONFIRM_REQUIRED: 'shell.msgConfirmRequired',
  TASK_SUCCEEDED: 'shell.msgTaskSucceeded',
  TASK_FAILED: 'shell.msgTaskFailed',
  REMINDER: 'shell.msgReminder',
  SYSTEM: 'shell.msgSystem',
}

function mapNotification(n: any): NotifItem {
  const type = String(n.messageType || '')
  const scheduleConfirm = type === 'CONFIRM_REQUIRED' && n.bizType === 'SCHEDULE'
  return {
    id: String(n.notificationId || `${n.title || ''}-${n.createdAt || ''}`),
    tag: scheduleConfirm
      ? t('labels.confCalendarInvite')
      : (type && MESSAGE_TYPE_KEY[type] ? t(MESSAGE_TYPE_KEY[type]) : type) || t('shell.fallbackNotif'),
    tagClass: n.readStatus === 'UNREAD' ? 'tag-orange' : 'tag-gray',
    title: n.title || n.content || t('shell.fallbackNotif'),
    content: n.content || '',
    meta: `${n.content || n.bizType || t('shell.system')} · ${n.createdAt || ''}`,
    time: n.createdAt || '',
    clickPath: (type === 'REMINDER' || type === 'CONFIRM_REQUIRED') && n.bizType === 'SCHEDULE' ? '/calendar' : '',
  }
}

/** 打开面板时加载最近消息（含已读） */
async function loadNotifications() {
  try {
    const d = await api.get('/messages', { pageSize: 20 })
    notifications.value = (d?.list || []).map(mapNotification)
  } catch {
    notifications.value = []
  }
}

/** 轮询未读消息：刷新未读数，并把新到的未读消息排队弹出 */
async function pollUnread() {
  try {
    const d = await api.get('/messages', { readStatus: 'UNREAD', pageSize: 20 })
    const list: NotifItem[] = (d?.list || []).map(mapNotification)
    unreadCount.value = Number(d?.total ?? list.length)
    if (!baselineReady) {
      // 首次加载只记下当前已有的未读，不把历史未读一次性弹出来
      list.forEach((n) => seenIds.add(n.id))
      baselineReady = true
      if (open.value) void loadNotifications()
      return
    }
    // 接口按时间倒序返回，新到的消息反转成从早到晚依次弹
    const fresh = list.filter((n) => !seenIds.has(n.id)).reverse()
    list.forEach((n) => seenIds.add(n.id))
    if (open.value) {
      // 面板开着时直接刷新列表，不再弹浮层
      void loadNotifications()
    } else if (fresh.length) {
      enqueuePopups(fresh)
    }
  } catch {
    /* 轮询失败静默处理，下个周期重试 */
  }
}

function enqueuePopups(items: NotifItem[]) {
  popupQueue.push(...items)
  if (!activePopup.value) showNextPopup()
}

function showNextPopup() {
  window.clearTimeout(popupTimer)
  window.clearTimeout(gapTimer)
  const next = popupQueue.shift()
  if (!next) {
    activePopup.value = null
    return
  }
  activePopup.value = next
  popupTimer = window.setTimeout(() => {
    activePopup.value = null
    gapTimer = window.setTimeout(showNextPopup, POPUP_GAP)
  }, POPUP_DURATION)
}

function dismissPopup() {
  window.clearTimeout(popupTimer)
  window.clearTimeout(gapTimer)
  activePopup.value = null
  showNextPopup()
}

function clearPopups() {
  popupQueue.length = 0
  window.clearTimeout(popupTimer)
  window.clearTimeout(gapTimer)
  activePopup.value = null
}

/** 点击弹出消息：有跳转目标就去对应页面，否则打开消息面板查阅 */
function onPopupClick() {
  const n = activePopup.value
  if (!n) return
  dismissPopup()
  if (n.clickPath) {
    open.value = false
    router.push(n.clickPath)
  } else {
    open.value = true
    void loadNotifications()
  }
}

async function markAllRead() {
  try {
    const d = await api.put('/messages/read_flags', { readStatus: 'READ', markAll: true }, true)
    toast(t('shell.markedRead', { count: d?.updatedCount ?? 0 }))
    unreadCount.value = 0
    clearPopups()
    await loadNotifications()
  } catch {
    /* 拦截器已提示 */
  }
}

function toggle() {
  open.value = !open.value
  if (open.value) {
    clearPopups()
    void loadNotifications()
  }
}

function onItemClick(n: NotifItem) {
  if (!n?.clickPath) return
  open.value = false
  router.push(n.clickPath)
}

function close() {
  open.value = false
}

onMounted(() => {
  document.addEventListener('click', close)
  if (localStorage.getItem('yushou_token')) void pollUnread()
  timer = setInterval(() => {
    if (document.hidden) return
    if (localStorage.getItem('yushou_token')) void pollUnread()
  }, POLL_INTERVAL)
})

onBeforeUnmount(() => {
  document.removeEventListener('click', close)
  if (timer) clearInterval(timer)
  clearPopups()
})
</script>

<template>
  <div style="display: contents" @click.stop>
    <button class="icon-btn" :title="t('shell.notifications')" :aria-label="t('shell.notifications')" @click.stop="toggle">
      🔔
      <motion.span
        v-if="unreadCount > 0"
        class="badge-dot"
        :initial="{ scale: 0 }"
        :animate="{ scale: 1 }"
        :transition="{ type: 'spring', stiffness: 600, damping: 15 }"
      ></motion.span>
    </button>
    <AnimatePresence>
      <motion.div
        v-if="open"
        key="notif-panel"
        class="notif-panel"
        @click.stop
        :initial="{ opacity: 0, y: -10, scale: 0.95 }"
        :animate="{ opacity: 1, y: 0, scale: 1 }"
        :exit="{ opacity: 0, y: -8, scale: 0.97 }"
        :transition="{ type: 'spring', stiffness: 460, damping: 30, mass: 0.8 }"
      >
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
      </motion.div>
    </AnimatePresence>

    <AnimatePresence>
      <motion.div
        v-if="activePopup && !open"
        key="notif-pop"
        class="notif-pop"
        role="status"
        @click.stop="onPopupClick"
        :initial="{ opacity: 0, y: -20, scale: 0.9 }"
        :animate="{ opacity: 1, y: 0, scale: 1 }"
        :exit="{ opacity: 0, y: -12, scale: 0.94 }"
        :transition="{ type: 'spring', stiffness: 420, damping: 22, mass: 0.85 }"
      >
        <div class="notif-pop-head">
          <span class="tag" :class="activePopup.tagClass">{{ activePopup.tag }}</span>
          <span class="notif-pop-time">{{ activePopup.time }}</span>
        </div>
        <div class="notif-pop-title">{{ activePopup.title }}</div>
        <div v-if="activePopup.content" class="notif-pop-body">{{ activePopup.content }}</div>
        <div class="notif-pop-hint">{{ t('shell.notifPopupHint') }}</div>
      </motion.div>
    </AnimatePresence>
  </div>
</template>
