<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { motion } from 'motion-v'
import { toast } from '../composables/useToast'
import { useUser } from '../composables/useUser'
import { api } from '../api/http'
import { priorityClass, priorityLabel, workStatusLabel } from '../utils/labels'
import { useConversationChat, type ChatMessage } from '../composables/useConversationChat'
import { formatLocalTime } from '../utils/time'
import { useI18n } from '../composables/useI18n'
import ConfirmDialog from '../components/ConfirmDialog.vue'

const router = useRouter()
const { t } = useI18n()
const { hasPermission } = useUser()
/** 变更待办状态需 work_item:manage，无权限时勾选框置灰不可点 */
const canManageWork = computed(() => hasPermission('work_item:manage'))

const rawName = ref(localStorage.getItem('yushou_user') || '')
const userName = computed(() => rawName.value || t('home.defaultUser'))
const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return t('home.greetingDawn')
  if (h < 12) return t('home.greetingMorning')
  if (h < 14) return t('home.greetingNoon')
  if (h < 18) return t('home.greetingAfternoon')
  return t('home.greetingEvening')
})

const homeInput = ref('')
const heroState = ref<'loading' | 'ready' | 'error'>('loading')
const heroCounts = reactive({ meetings: 0, todos: 0, confirms: 0 })
const heroLine = computed(() => {
  if (heroState.value === 'loading') return t('home.loadingData')
  if (heroState.value === 'error') return t('home.loadError')
  return t('home.heroLine', heroCounts)
})

const chat = useConversationChat()
const chatMessages = chat.messages
const streaming = chat.streaming
const generating = chat.generating
const historyOpen = chat.historyOpen
const conversations = chat.conversations
const hasMore = chat.hasMore
const loadingOlder = chat.loadingOlder
const activeConversationId = chat.conversationId
const activeMessageId = chat.activeMessageId
const retryableKey = chat.retryableKey
const chatScrollEl = ref<HTMLElement | null>(null)
/** 待确认删除的历史会话（应用内确认弹窗，替代原生 confirm） */
const deleteTarget = ref<{ conversationId: string; title: string } | null>(null)
const avatarChar = computed(() => (rawName.value || t('home.me')).slice(0, 1))

const recentTasks = ref<Array<{ taskId: string; name: string; scene: string; sceneClass: string; status: string; statusClass: string }>>([])

interface HomeSchedule {
  scheduleId: string
  date: string
  startTime: string
  endTime: string
  time: string
  title: string
  count: number
  location: string
}

interface HomeTodo {
  workItemId: string
  title: string
  priority: string
  /** 截止时间，本地时区 yyyy-MM-dd HH:mm；没设截止为空串 */
  dueText: string
  status: string
  rawStatus: string
  version: number
  toggling: boolean
  /** 完成时间，本地时区 yyyy-MM-dd HH:mm；未完成为空串 */
  doneText: string
  optimistic?: boolean
}

const todaySchedule = ref<HomeSchedule[]>([])
const scheduleTotal = ref(0)
/** 每 30 秒刷新一次当前时间：用于区分日程「进行中 / 已结束」 */
const nowMs = ref(Date.now())
/** 今日日程展示顺序：未开始在前，其次进行中，已结束沉底；同档按开始时间先后 */
const STATE_RANK: Record<string, number> = { upcoming: 0, ongoing: 1, done: 2 }
const sortedSchedules = computed(() => {
  void nowMs.value
  return todaySchedule.value
    .slice()
    .sort((a, b) => {
      const diff = (STATE_RANK[scheduleState(a)] ?? 1) - (STATE_RANK[scheduleState(b)] ?? 1)
      if (diff !== 0) return diff
      return (parseGmt(a.startTime)?.getTime() ?? 0) - (parseGmt(b.startTime)?.getTime() ?? 0)
    })
})
const visibleSchedules = computed(() => sortedSchedules.value.slice(0, 7))
const homeTodos = ref<HomeTodo[]>([])
/** 今日已完成：与未完成合计固定 5 条，排在未完成下方，占剩余名额（最多 2 条） */
const homeDoneTodos = ref<HomeTodo[]>([])
const TODO_CARD_ROWS = 5
const scheduleMoreCount = computed(() => Math.max(0, scheduleTotal.value - visibleSchedules.value.length))
const todoMoreCount = computed(() => Math.max(0, heroCounts.todos - homeTodos.value.length))
let clockTimer: number | undefined

function tagClass(status: string) {
  if (['已完成', 'SUCCEEDED', 'SUCCESS'].includes(status)) return 'tag-green'
  if (['待确认', 'PENDING', 'WAITING'].includes(status)) return 'tag-orange'
  if (['失败', 'FAILED'].includes(status)) return 'tag-red'
  return 'tag-blue'
}

function sceneClass(scene: string) {
  const s = (scene || '').toUpperCase()
  if (s.includes('DOCUMENT')) return 'tag-purple'
  if (s.includes('SCHEDULE')) return 'tag-orange'
  if (s.includes('KNOWLEDGE')) return 'tag-green'
  if (s.includes('TASK')) return 'tag-red'
  return 'tag-blue'
}

const SCENE_LABEL_KEYS: Record<string, string> = {
  MEETING_MINUTES: 'tasks.sceneMeeting',
  DOCUMENT_PROCESSING: 'tasks.sceneDoc',
  SCHEDULE_MANAGEMENT: 'tasks.sceneSchedule',
  KNOWLEDGE_QA: 'tasks.sceneKb',
  TASK_COLLABORATION: 'tasks.sceneCollab',
  GENERAL: 'tasks.sceneGeneral',
}

const TASK_STATUS_LABEL_KEYS: Record<string, string> = {
  CREATED: 'tasks.statusCreated',
  PLANNING: 'tasks.statusPlanning',
  RUNNING: 'tasks.statusRunning',
  WAITING_CONFIRM: 'tasks.statusPending',
  PAUSED: 'tasks.statusPaused',
  SUCCEEDED: 'tasks.statusDone',
  FAILED: 'tasks.statusFailed',
  CANCELLED: 'tasks.statusCancelled',
}

function sceneLabel(scene: string) {
  const key = SCENE_LABEL_KEYS[String(scene || '').toUpperCase()]
  return key ? t(key) : scene || ''
}

function taskStatusLabel(status: string) {
  const key = TASK_STATUS_LABEL_KEYS[String(status || '').toUpperCase()]
  return key ? t(key) : status || ''
}

/** 接口时间为 UTC 字符串（yyyy-MM-dd HH:mm:ss），转成本地 Date */
function parseGmt(v: string): Date | null {
  if (!v) return null
  const m = /(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})(?::(\d{2}))?/.exec(v)
  if (!m) return null
  return new Date(Date.UTC(+m[1], +m[2] - 1, +m[3], +m[4], +m[5], +(m[6] || 0)))
}

function pad2(n: number) {
  return String(n).padStart(2, '0')
}

function timeOf(v: string) {
  const d = parseGmt(v)
  if (!d) return v ? v.slice(0, 5) : ''
  return `${pad2(d.getHours())}:${pad2(d.getMinutes())}`
}

/** 截止日期（本地时区，yyyy-MM-dd） */
function dateOf(v: string) {
  const d = parseGmt(v)
  if (!d) return ''
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
}

/** 本地日期时间 yyyy-MM-dd HH:mm */
function dateTimeOf(v: string) {
  const date = dateOf(v)
  if (!date) return ''
  return `${date} ${timeOf(v)}`
}

/** 今日日程状态：已结束 / 进行中 / 未开始（按本地时间对比） */
function scheduleState(s: { startTime: string; endTime: string }) {
  const start = parseGmt(s.startTime)?.getTime() ?? 0
  const end = parseGmt(s.endTime)?.getTime() ?? start
  const now = nowMs.value
  if (end && now >= end) return 'done'
  if (start && now >= start && (!end || now < end)) return 'ongoing'
  return 'upcoming'
}

/** 点击今日日程：跳到日历页对应日期的周视图并自动打开该日程详情 */
function openSchedule(s: HomeSchedule) {
  if (!s.scheduleId) return
  router.push({
    path: '/calendar',
    query: { view: 'week', date: s.date || dateOf(s.startTime), scheduleId: s.scheduleId },
  })
}

function mapTodo(item: any): HomeTodo {
  return {
    workItemId: String(item.workItemId || ''),
    title: item.title || '',
    priority: String(item.priority || ''),
    dueText: item.dueTime ? dateTimeOf(item.dueTime) : '',
    status: workStatusLabel(item.status || ''),
    rawStatus: String(item.status || ''),
    version: Number(item.version ?? 0),
    toggling: false,
    doneText: item.completedAt ? dateTimeOf(item.completedAt) : '',
  }
}

/** 本地当前时间 yyyy-MM-dd HH:mm，用于勾选完成时的乐观占位 */
function nowDateTime() {
  const d = new Date()
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${pad2(d.getHours())}:${pad2(d.getMinutes())}`
}

/** 工作台概览：始终以接口返回为准，空数组渲染空态 */
async function loadOverview() {
  const d = await api.get('/dashboard/overview')
  if (!d) return
  const schedules = Array.isArray(d.todaySchedules) ? d.todaySchedules : []
  const pending = Array.isArray(d.pendingConfirmations) ? d.pendingConfirmations : []
  const workItems = d.workItems || {}
  const recent = Array.isArray(d.recentTasks) ? d.recentTasks : []
  const topItems = Array.isArray(workItems.topItems) ? workItems.topItems : []
  const completedToday = Array.isArray(workItems.completedToday) ? workItems.completedToday : []
  const pendingCount = workItems.pendingCount ?? pending.length

  heroCounts.meetings = schedules.length
  heroCounts.todos = pendingCount
  heroCounts.confirms = pending.length
  heroState.value = 'ready'

  recentTasks.value = recent.slice(0, 7).map((task: any) => ({
    taskId: task.taskId || '',
    name: task.title || task.name || '',
    scene: sceneLabel(task.scene || ''),
    sceneClass: sceneClass(task.scene || ''),
    status: taskStatusLabel(task.status || ''),
    statusClass: tagClass(task.status || ''),
  }))
  scheduleTotal.value = schedules.length
  todaySchedule.value = schedules.map((item: any) => ({
    scheduleId: String(item.scheduleId || ''),
    date: dateOf(item.startTime || ''),
    startTime: item.startTime || '',
    endTime: item.endTime || '',
    time: timeOf(item.startTime || ''),
    title: item.title || '',
    count: item.participantCount ?? 0,
    location: item.location || '',
  }))
  // 未完成与今日已完成合计固定 5 条：已完成最多占 2 席，剩余名额给未完成（未完成优先、按后端排序取前几条）
  const doneShown = completedToday.slice(0, 2).map(mapTodo)
  homeDoneTodos.value = doneShown
  homeTodos.value = topItems.slice(0, Math.max(0, TODO_CARD_ROWS - doneShown.length)).map(mapTodo)
}

/** 未完成列表最多能放的行数：总行数减去已完成占用的行数 */
function openSlots(doneCount: number) {
  return Math.max(0, TODO_CARD_ROWS - doneCount)
}

/** 待办勾选（完成）：先乐观更新界面（移入下方已完成），再同步后端；失败回滚 */
async function completeTodo(todo: HomeTodo) {
  if (!canManageWork.value || !todo.workItemId || todo.toggling) return
  const fromIndex = homeTodos.value.findIndex(x => x.workItemId === todo.workItemId)
  if (fromIndex < 0) return
  const prevTodos = homeTodos.value.slice()
  const prevDone = homeDoneTodos.value.slice()
  const prevPending = heroCounts.todos
  const optimistic: HomeTodo = {
    ...todo,
    rawStatus: 'DONE',
    status: workStatusLabel('DONE'),
    toggling: true,
    doneText: nowDateTime(),
    optimistic: true,
  }
  // 已完成区最多 2 条，新勾掉的排最前；未完成区让出对应名额以保证合计 5 行
  const nextDone = [optimistic, ...homeDoneTodos.value].slice(0, 2)
  homeDoneTodos.value = nextDone
  homeTodos.value = homeTodos.value
    .filter(x => x.workItemId !== todo.workItemId)
    .slice(0, openSlots(nextDone.length))
  heroCounts.todos = Math.max(0, heroCounts.todos - 1)
  try {
    const updated = await api.put(
      `/work_items/${encodeURIComponent(todo.workItemId)}/status`,
      { status: 'DONE', version: todo.version, comment: t('cal.toggleStatusComment') },
      true,
    )
    if (updated && typeof updated.version === 'number') optimistic.version = updated.version
    if (updated && updated.completedAt) optimistic.doneText = dateTimeOf(updated.completedAt)
    optimistic.toggling = false
    toast(t('cal.doneToast', { title: todo.title }))
    loadOverview().catch(() => {
      /* 刷新失败时保留本地已完成展示，下次聚焦再同步 */
    })
  } catch {
    /* 失败回滚：放回原位置并恢复计数；错误提示由请求拦截器统一给出 */
    homeTodos.value = prevTodos
    homeDoneTodos.value = prevDone
    heroCounts.todos = prevPending
  }
}

/** 撤销完成：点一下已完成前面的绿色勾，恢复为未完成（DONE → TODO） */
async function reopenTodo(todo: HomeTodo) {
  if (!canManageWork.value || !todo.workItemId || todo.toggling) return
  const fromIndex = homeDoneTodos.value.findIndex(x => x.workItemId === todo.workItemId)
  if (fromIndex < 0) return
  const prevTodos = homeTodos.value.slice()
  const prevDone = homeDoneTodos.value.slice()
  const prevPending = heroCounts.todos
  const optimistic: HomeTodo = {
    ...todo,
    rawStatus: 'TODO',
    status: workStatusLabel('TODO'),
    toggling: true,
    doneText: '',
    optimistic: false,
  }
  const nextDone = homeDoneTodos.value.filter(x => x.workItemId !== todo.workItemId)
  homeDoneTodos.value = nextDone
  homeTodos.value = [...homeTodos.value, optimistic].slice(0, openSlots(nextDone.length))
  heroCounts.todos = prevPending + 1
  try {
    const updated = await api.put(
      `/work_items/${encodeURIComponent(todo.workItemId)}/status`,
      { status: 'TODO', version: todo.version, comment: t('cal.toggleStatusComment') },
      true,
    )
    if (updated && typeof updated.version === 'number') optimistic.version = updated.version
    optimistic.toggling = false
    toast(t('cal.reopenedToast', { title: todo.title }))
    loadOverview().catch(() => {
      /* 刷新失败时保留本地未完成展示，下次聚焦再同步 */
    })
  } catch {
    homeTodos.value = prevTodos
    homeDoneTodos.value = prevDone
    heroCounts.todos = prevPending
  }
}

/** 切回页面或窗口重新聚焦时静默刷新，避免在别的标签页新建日程/待办后工作台还是旧数据 */
function refreshOverview() {
  nowMs.value = Date.now()
  loadOverview().catch(() => {
    /* 静默刷新失败不覆盖当前展示 */
  })
}

function onVisibilityChange() {
  if (document.visibilityState === 'visible') refreshOverview()
}

function go(path: string) {
  router.push(path)
}

function scrollChatBottom() {
  void nextTick(() => {
    if (chatScrollEl.value) chatScrollEl.value.scrollTop = chatScrollEl.value.scrollHeight
  })
}

/** 消息数量变化或流式内容增长时滚到底部 */
watch(
  () => [chatMessages.value.length, chatMessages.value[chatMessages.value.length - 1]?.content?.length ?? 0],
  () => scrollChatBottom(),
)

/** 工作台直接对话：走 9.5 会话体系（发送 → 202 → SSE 跟随 → 终态回查兜底） */
async function sendChat() {
  const text = homeInput.value.trim()
  if (!text || streaming.value) return
  homeInput.value = ''
  const outcome = await chat.send(text)
  if (outcome === 'failed') {
    // 发送失败把内容还给输入框，便于重试；错误提示由拦截器统一给出
    if (!homeInput.value) homeInput.value = text
  }
  await nextTick()
  scrollChatBottom()
}

/** 新对话：生成中也可随时开始新对话；未完成的回答在后台继续，之后可在历史/知识问答页找到 */
function clearChat() {
  chat.newConversation()
}

function toggleHistory() {
  chat.toggleHistory()
}

function openHistory(cid: string) {
  void chat.openConversation(cid)
}

function askDeleteHistory(c: { conversationId: string; title?: string }) {
  if (!c?.conversationId) return
  deleteTarget.value = { conversationId: c.conversationId, title: c.title || t('home.newChat') }
}

function cancelDeleteHistory() {
  deleteTarget.value = null
}

function confirmDeleteHistory() {
  const target = deleteTarget.value
  deleteTarget.value = null
  if (target) void chat.removeConversation(target.conversationId)
}

async function stopGenerating() {
  await chat.stop()
}

async function retryMessage(m: ChatMessage) {
  const outcome = await chat.retry(m)
  if (outcome === 'busy') toast(t('home.sending'))
}

/** A1 澄清：用户点选候选场景后，带该场景重发原问题 */
async function chooseClarifyScene(m: ChatMessage, scene: string) {
  const outcome = await chat.chooseClarify(m, scene)
  if (outcome === 'busy') toast(t('home.sending'))
}

function likeMessage(m: ChatMessage) {
  void chat.feedback(m, 'LIKE')
}

function dislikeMessage(m: ChatMessage) {
  void chat.feedback(m, 'DISLIKE')
}

onMounted(async () => {
  const name = localStorage.getItem('yushou_user')
  if (name) rawName.value = name
  void chat.init()
  try {
    await loadOverview()
  } catch {
    heroState.value = 'error'
  }
  window.addEventListener('focus', refreshOverview)
  document.addEventListener('visibilitychange', onVisibilityChange)
  clockTimer = window.setInterval(() => {
    nowMs.value = Date.now()
  }, 30000)
})

onBeforeUnmount(() => {
  window.removeEventListener('focus', refreshOverview)
  document.removeEventListener('visibilitychange', onVisibilityChange)
  if (clockTimer) window.clearInterval(clockTimer)
  chat.dispose()
})
</script>

<template>
  <section class="page active">
    <motion.div
      class="home-hero"
      :initial="{ opacity: 0, y: 10 }"
      :animate="{ opacity: 1, y: 0 }"
      :transition="{ type: 'spring', stiffness: 300, damping: 28 }"
    >
      <h2>{{ greeting }}，{{ userName }}</h2>
      <p>{{ heroLine }}</p>
    </motion.div>

    <div class="card input-card">
      <textarea
        v-model="homeInput"
        :placeholder="t('home.inputPh')"
        @keydown.enter.exact.prevent="sendChat"
      ></textarea>
      <div class="input-tools">
        <div style="flex: 1"></div>
        <button class="btn btn-primary" :disabled="streaming" @click="sendChat">
          {{ streaming ? t('home.sending') : t('home.send') }}
        </button>
      </div>
    </div>

    <div v-if="chatMessages.length" class="card card-pad home-chat-card" style="margin-top: 12px">
      <div class="card-title home-chat-title">
        <span>{{ t('home.chatTitle') }}</span>
        <span class="home-chat-actions">
          <span class="more" @click="toggleHistory">{{ t('home.history') }}</span>
          <span class="more" @click="clearChat">{{ t('home.newChat') }}</span>
        </span>
      </div>

      <div v-if="historyOpen" class="home-history">
        <button
          v-for="c in conversations"
          :key="c.conversationId"
          type="button"
          class="home-history-item"
          :class="{ active: c.conversationId === activeConversationId }"
          @click="openHistory(c.conversationId)"
        >
          <span class="home-history-title">{{ c.title || t('home.newChat') }}</span>
          <span class="home-history-preview">{{ c.lastMessagePreview || t('home.emptyPreview') }}</span>
          <span class="home-history-time">{{ formatLocalTime(c.updatedAt) }}</span>
          <span class="home-history-del" :title="t('common.delete')" @click.stop="askDeleteHistory(c)">×</span>
        </button>
        <div v-if="!conversations.length" class="empty-hint">{{ t('home.noHistory') }}</div>
      </div>

      <div ref="chatScrollEl" class="chat-scroll home-chat-scroll">
        <div v-if="hasMore" class="home-older">
          <button type="button" class="btn btn-ghost home-older-btn" :disabled="loadingOlder" @click="chat.loadOlder()">
            {{ loadingOlder ? t('home.loadingOlder') : t('home.loadOlder') }}
          </button>
        </div>
        <div
          v-for="m in chatMessages"
          :key="m.key"
          class="msg"
          :class="m.role === 'user' ? 'user' : 'ai'"
        >
          <div class="msg-avatar">{{ m.role === 'user' ? avatarChar : '御' }}</div>
          <div class="msg-body">
            <div class="msg-bubble" style="white-space: pre-wrap">{{ m.content || (m.status === 'GENERATING' ? t('home.thinking') : '—') }}</div>

            <div v-if="m.role === 'assistant' && m.clarify?.candidates?.length" class="home-clarify-actions">
              <button
                v-for="scene in m.clarify.candidates"
                :key="scene"
                type="button"
                class="btn btn-ghost btn-sm home-clarify-btn"
                :disabled="streaming"
                @click="chooseClarifyScene(m, scene)"
              >
                {{ sceneLabel(scene) }}
              </button>
            </div>

            <div v-if="m.role === 'assistant' && m.citations.length" class="home-citations">
              <div class="home-citations-title">{{ t('home.sources') }}</div>
              <div v-for="(c, ci) in m.citations" :key="c.chunkId || `cite-${ci}`" class="home-citation">
                <span class="home-citation-index">[{{ c.index ?? ci + 1 }}]</span>
                <span class="home-citation-name">《{{ c.documentName || t('home.unknownDoc') }}》</span>
                <span v-if="c.pageNo !== null && c.pageNo !== undefined" class="home-citation-page">{{ t('home.pageNo', { page: c.pageNo }) }}</span>
                <div v-if="c.quote" class="home-citation-quote">{{ c.quote }}</div>
              </div>
            </div>

            <div class="home-chat-meta">
              <span v-if="m.time" class="msg-meta">{{ m.time }}</span>
              <span v-if="m.role === 'assistant' && m.messageId === activeMessageId" class="home-msg-state">{{ t('home.sending') }}</span>
              <template v-if="m.role === 'assistant' && m.messageId && m.status !== 'GENERATING'">
                <button
                  type="button"
                  class="home-msg-act"
                  :class="{ active: m.feedback.feedbackType === 'LIKE' }"
                  @click="likeMessage(m)"
                >{{ t('home.like') }}</button>
                <button
                  type="button"
                  class="home-msg-act"
                  :class="{ active: m.feedback.feedbackType === 'DISLIKE' }"
                  @click="dislikeMessage(m)"
                >{{ t('home.dislike') }}</button>
                <button
                  v-if="m.key === retryableKey"
                  type="button"
                  class="home-msg-act"
                  @click="retryMessage(m)"
                >{{ t('home.retry') }}</button>
              </template>
            </div>

            <div v-if="m.role === 'assistant' && m.status === 'FAILED' && m.errorTip" class="home-msg-error">{{ m.errorTip }}</div>
          </div>
        </div>
      </div>

      <div v-if="generating" class="home-stop-row">
        <button type="button" class="btn btn-ghost home-stop-btn" @click="stopGenerating">{{ t('home.stop') }}</button>
      </div>
    </div>

    <div class="home-grid">
      <motion.div
        class="card card-pad"
        :initial="{ opacity: 0, y: 18 }"
        :animate="{ opacity: 1, y: 0 }"
        :transition="{ type: 'spring', stiffness: 320, damping: 28, delay: 0.05 }"
      >
        <div class="card-title">
          {{ t('home.recentTitle') }}
          <span class="more" @click="go('/tasks')">{{ t('home.taskViewAll') }}</span>
        </div>
        <table v-if="recentTasks.length">
          <tr>
            <th>{{ t('home.thTask') }}</th>
            <th>{{ t('home.thScene') }}</th>
            <th>{{ t('home.thStatus') }}</th>
          </tr>
          <motion.tr
            v-for="(task, idx) in recentTasks"
            :key="`${task.name}-${idx}`"
            :initial="{ opacity: 0, y: 8 }"
            :animate="{ opacity: 1, y: 0 }"
            :transition="{ type: 'spring', stiffness: 420, damping: 32, delay: 0.12 + idx * 0.045 }"
            style="cursor: pointer"
            @click="task.taskId && go(`/tasks?taskId=${encodeURIComponent(task.taskId)}`)"
          >
            <td>{{ task.name || t('home.unnamedTask') }}</td>
            <td><span class="tag" :class="task.sceneClass">{{ task.scene || t('home.defaultScene') }}</span></td>
            <td><span class="tag" :class="task.statusClass">{{ task.status || t('home.inProgress') }}</span></td>
          </motion.tr>
        </table>
        <div v-else class="empty-hint">{{ t('home.noRecent') }}</div>
      </motion.div>

      <motion.div
        class="card card-pad"
        :initial="{ opacity: 0, y: 18 }"
        :animate="{ opacity: 1, y: 0 }"
        :transition="{ type: 'spring', stiffness: 320, damping: 28, delay: 0.12 }"
      >
        <div class="card-title">
          {{ t('home.todayTitle') }}
          <span class="more" @click="go('/calendar')">{{ t('home.calendarLink') }}</span>
        </div>
        <div v-if="!todaySchedule.length" class="empty-hint">{{ t('home.noToday') }}</div>
        <motion.div
          v-for="(s, idx) in visibleSchedules"
          :key="`${s.scheduleId || s.time}-${idx}`"
          class="todo-item clickable"
          :class="scheduleState(s)"
          role="button"
          tabindex="0"
          :title="t('home.scheduleViewDetail')"
          :initial="{ opacity: 0, x: 10 }"
          :animate="{ opacity: 1, x: 0 }"
          :transition="{ type: 'spring', stiffness: 420, damping: 32, delay: 0.18 + idx * 0.05 }"
          @click="openSchedule(s)"
          @keydown.enter.prevent="openSchedule(s)"
        >
          <div class="todo-time">{{ s.time }}</div>
          <div style="flex: 1; min-width: 0">
            <div class="todo-title">{{ s.title || t('home.defaultSchedule') }}</div>
            <div class="todo-meta">
              {{ t('home.scheduleMeta', { count: s.count, location: s.location || t('home.unspecified') }) }}
            </div>
          </div>
          <span v-if="scheduleState(s) === 'ongoing'" class="sch-state ongoing">{{ t('home.inProgress') }}</span>
          <span v-else-if="scheduleState(s) === 'upcoming'" class="sch-state upcoming">{{ t('home.notStarted') }}</span>
          <span v-else class="sch-state done">{{ t('cal.statusCompleted') }}</span>
          <span class="todo-chevron" aria-hidden="true">›</span>
        </motion.div>
        <div v-if="scheduleMoreCount > 0" class="home-more-note">
          {{ t('home.moreSchedules', { count: scheduleMoreCount }) }}
        </div>
      </motion.div>

      <motion.div
        class="card card-pad"
        :initial="{ opacity: 0, y: 18 }"
        :animate="{ opacity: 1, y: 0 }"
        :transition="{ type: 'spring', stiffness: 320, damping: 28, delay: 0.19 }"
      >
        <div class="card-title">
          {{ t('home.todoTitle') }}
          <span class="more" @click="go('/calendar')">{{ t('home.calendarLink') }}</span>
        </div>
        <!-- 未完成与今日已完成合计固定 5 行（每行等高），条数变化不改变卡片高度 -->
        <div class="todo-fixed-list">
          <div v-if="!homeTodos.length && !homeDoneTodos.length" class="empty-hint">{{ t('home.noTodos') }}</div>
          <motion.div
            v-for="(todo, idx) in homeTodos"
            :key="todo.workItemId || `${todo.title}-${idx}`"
            class="todo-item"
            :initial="{ opacity: 0, x: 10 }"
            :animate="{ opacity: 1, x: 0 }"
            :transition="{ type: 'spring', stiffness: 420, damping: 32, delay: 0.25 + idx * 0.05 }"
          >
            <div
              class="todo-check"
              :class="{ disabled: !canManageWork || todo.toggling }"
              :title="canManageWork ? t('cal.markDone') : ''"
              @click="completeTodo(todo)"
            ></div>
            <div style="flex: 1; min-width: 0">
              <div class="todo-title">{{ todo.title }}</div>
              <div class="todo-meta">
                <span class="tag priority-tag" :class="priorityClass(todo.priority)">{{ priorityLabel(todo.priority) }}</span>
                <span v-if="todo.dueText" class="todo-due">{{ t('home.duePrefix') }} {{ todo.dueText }}</span>
                <span v-else class="todo-due">{{ t('home.noDue') }}</span>
                <span v-if="todo.status" class="todo-status">{{ todo.status }}</span>
              </div>
            </div>
          </motion.div>
          <div
            v-for="(todo, idx) in homeDoneTodos"
            :key="todo.workItemId || `done-${idx}`"
            class="todo-item done-item"
          >
            <div
              class="todo-check done"
              :class="{ disabled: !canManageWork || todo.toggling }"
              :title="canManageWork ? t('cal.reopen') : ''"
              @click="reopenTodo(todo)"
            >✓</div>
            <div style="flex: 1; min-width: 0">
              <div class="done-title-row">
                <span class="todo-title">{{ todo.title }}</span>
                <span class="tag priority-tag" :class="priorityClass(todo.priority)">{{ priorityLabel(todo.priority) }}</span>
              </div>
              <div class="done-times">
                <span class="done-k">{{ t('home.dueLabel') }}</span>
                <span class="done-v">{{ todo.dueText || t('home.noDue') }}</span>
                <span class="done-k">{{ t('home.doneLabel') }}</span>
                <span class="done-v">{{ todo.doneText || '—' }}</span>
              </div>
            </div>
          </div>
        </div>
        <!-- 提示行固定占高，没有更多待办时只隐藏文字不塌陷 -->
        <div class="home-more-note todo-more-slot" :class="{ invisible: todoMoreCount <= 0 }">
          {{ t('home.moreTodos', { count: todoMoreCount }) }}
        </div>
      </motion.div>
    </div>
    <ConfirmDialog
      :open="!!deleteTarget"
      :title="t('home.deleteTitle')"
      :message="t('home.deleteConfirm', { title: deleteTarget?.title || '' })"
      :confirm-text="t('common.delete')"
      danger
      @confirm="confirmDeleteHistory"
      @cancel="cancelDeleteHistory"
    />
  </section>
</template>

<style scoped>
.home-chat-title {
  display: flex;
  align-items: center;
  gap: 10px;
}
.home-chat-actions {
  display: inline-flex;
  gap: 12px;
  margin-left: auto;
  font-size: calc(12px * var(--fs, 1));
}
.home-history {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 220px;
  overflow-y: auto;
  margin: 4px 0 10px;
  padding: 6px;
  border: 1px solid var(--border, #e5e7eb);
  border-radius: 10px;
  background: var(--bg-2, #fafafa);
}
.home-history-item {
  position: relative;
  display: grid;
  grid-template-columns: 1fr auto auto;
  grid-template-areas: 'title time del' 'preview preview preview';
  gap: 2px 8px;
  padding: 6px 8px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  text-align: left;
  cursor: pointer;
  color: inherit;
}
.home-history-item:hover {
  background: var(--hover, #f0f0f0);
}
.home-history-item.active {
  background: var(--active, #e8f0ff);
}
.home-history-title {
  grid-area: title;
  font-size: calc(13px * var(--fs, 1));
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.home-history-time {
  grid-area: time;
  font-size: calc(11px * var(--fs, 1));
  color: var(--text-3, #999);
  white-space: nowrap;
}
.home-history-del {
  grid-area: del;
  width: 16px;
  color: var(--text-3, #999);
  text-align: center;
  line-height: 16px;
}
.home-history-del:hover {
  color: var(--danger, #e5484d);
}
.home-history-preview {
  grid-area: preview;
  font-size: calc(12px * var(--fs, 1));
  color: var(--text-3, #999);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.home-chat-scroll {
  max-height: 420px;
  padding: 0 4px;
  max-width: none;
}
.home-older {
  display: flex;
  justify-content: center;
  padding: 4px 0;
}
.home-older-btn {
  font-size: calc(12px * var(--fs, 1));
  padding: 2px 10px;
}
.home-citations {
  margin-top: 6px;
  padding: 6px 8px;
  border-radius: 8px;
  background: var(--bg-2, #fafafa);
  border: 1px solid var(--border, #eee);
}
.home-citations-title {
  font-size: calc(12px * var(--fs, 1));
  font-weight: 600;
  color: var(--text-2, #666);
  margin-bottom: 4px;
}
.home-citation {
  font-size: calc(12px * var(--fs, 1));
  color: var(--text-2, #666);
  line-height: 1.5;
}
.home-citation-index {
  color: var(--primary, #2563eb);
  margin-right: 4px;
}
.home-citation-page {
  margin-left: 6px;
  color: var(--text-3, #999);
}
.home-citation-quote {
  color: var(--text-3, #999);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.home-chat-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 4px;
}
.home-msg-state {
  font-size: calc(11px * var(--fs, 1));
  color: var(--text-3, #999);
}
.home-msg-act {
  border: 1px solid var(--border, #e5e7eb);
  border-radius: 999px;
  background: transparent;
  color: var(--text-2, #666);
  font-size: calc(11px * var(--fs, 1));
  padding: 1px 8px;
  cursor: pointer;
}
.home-msg-act:hover {
  border-color: var(--primary, #2563eb);
  color: var(--primary, #2563eb);
}
.home-msg-act.active {
  background: var(--primary, #2563eb);
  border-color: var(--primary, #2563eb);
  color: #fff;
}
.home-clarify-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}
.home-clarify-btn {
  border: 1px solid var(--primary, #2563eb);
  color: var(--primary, #2563eb);
  background: var(--card, #fff);
}
.home-clarify-btn:hover:not(:disabled) {
  background: var(--primary-light, #eff6ff);
}
.home-msg-error {
  margin-top: 4px;
  font-size: calc(12px * var(--fs, 1));
  color: var(--danger, #e5484d);
}
.home-stop-row {
  display: flex;
  justify-content: center;
  margin-top: 8px;
}
.home-stop-btn {
  font-size: calc(12px * var(--fs, 1));
  padding: 3px 14px;
}
</style>
