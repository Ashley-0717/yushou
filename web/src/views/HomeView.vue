<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { motion } from 'motion-v'
import { toast } from '../composables/useToast'
import { useUser } from '../composables/useUser'
import { api } from '../api/http'
import { workStatusLabel } from '../utils/labels'
import { streamChat } from '../api/chat'
import { useI18n } from '../composables/useI18n'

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

const chatMessages = ref<{ role: 'user' | 'assistant'; content: string; time: string }[]>([])
const streaming = ref(false)
const modelLabel = ref('Qwen')
const chatScrollEl = ref<HTMLElement | null>(null)
const avatarChar = computed(() => (rawName.value || t('home.me')).slice(0, 1))

const recentTasks = ref<Array<{ taskId: string; name: string; scene: string; sceneClass: string; status: string; statusClass: string }>>([])

const todaySchedule = ref<Array<{ time: string; title: string; count: number; location: string }>>([])

const homeTodos = ref<Array<{ workItemId: string; title: string; due: string; status: string; rawStatus: string; version: number; toggling: boolean }>>([])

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

/** 截止时间简写：今天/明天显示“今天 18:00”，其余显示“12-30 10:00”（本地时区） */
function dueOf(v: string) {
  const d = parseGmt(v)
  if (!d) return v
  const now = new Date()
  const dayStart = (x: Date) => new Date(x.getFullYear(), x.getMonth(), x.getDate()).getTime()
  const diffDays = Math.round((dayStart(d) - dayStart(now)) / 86400000)
  const hm = `${pad2(d.getHours())}:${pad2(d.getMinutes())}`
  if (diffDays === 0) return `今天 ${hm}`
  if (diffDays === 1) return `明天 ${hm}`
  if (diffDays === -1) return `昨天 ${hm}`
  return `${pad2(d.getMonth() + 1)}-${pad2(d.getDate())} ${hm}`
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
  const pendingCount = workItems.pendingCount ?? pending.length

  heroCounts.meetings = schedules.length
  heroCounts.todos = pendingCount
  heroCounts.confirms = pending.length
  heroState.value = 'ready'

  recentTasks.value = recent.slice(0, 5).map((task: any) => ({
    taskId: task.taskId || '',
    name: task.title || task.name || '',
    scene: sceneLabel(task.scene || ''),
    sceneClass: sceneClass(task.scene || ''),
    status: taskStatusLabel(task.status || ''),
    statusClass: tagClass(task.status || ''),
  }))
  todaySchedule.value = schedules.slice(0, 5).map((item: any) => ({
    time: timeOf(item.startTime || ''),
    title: item.title || '',
    count: item.participantCount ?? 0,
    location: item.location || '',
  }))
  homeTodos.value = topItems.slice(0, 5).map((item: any) => ({
    workItemId: String(item.workItemId || ''),
    title: item.title || '',
    due: dueOf(item.dueTime || ''),
    status: workStatusLabel(item.status || ''),
    rawStatus: String(item.status || ''),
    version: Number(item.version ?? 0),
    toggling: false,
  }))
}

/** 工作台「我的待办」勾选：TODO/DOING ↔ DONE，成功后重新拉取概览刷新卡片与顶部计数 */
async function toggleTodo(todo: (typeof homeTodos.value)[number]) {
  if (!canManageWork.value || !todo.workItemId || todo.toggling) return
  const target = todo.rawStatus === 'DONE' || todo.rawStatus === 'CANCELLED' ? 'TODO' : 'DONE'
  todo.toggling = true
  try {
    await api.put(
      `/work_items/${encodeURIComponent(todo.workItemId)}/status`,
      { status: target, version: todo.version, comment: t('cal.toggleStatusComment') },
      true,
    )
    toast(target === 'DONE' ? t('cal.doneToast', { title: todo.title }) : t('cal.reopenedToast', { title: todo.title }))
    await loadOverview()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
    todo.toggling = false
  }
}

/** 切回页面或窗口重新聚焦时静默刷新，避免在别的标签页新建日程/待办后工作台还是旧数据 */
function refreshOverview() {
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

function nowTime() {
  const d = new Date()
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  return `${hh}:${mm}`
}

async function scrollChatBottom() {
  await nextTick()
  if (chatScrollEl.value) chatScrollEl.value.scrollTop = chatScrollEl.value.scrollHeight
}

/** 工作台直接对话：流式输出，不再跳转独立对话页 */
async function sendChat() {
  const text = homeInput.value.trim()
  if (!text || streaming.value) return
  homeInput.value = ''

  const history = chatMessages.value.slice(-20).map(m => ({
    role: m.role,
    content: m.content,
  }))
  chatMessages.value.push({ role: 'user', content: text, time: nowTime() })
  const idx = chatMessages.value.length
  chatMessages.value.push({ role: 'assistant', content: '', time: '' })
  streaming.value = true
  await scrollChatBottom()

  try {
    await streamChat(text, history, {
      onDelta: delta => {
        chatMessages.value[idx].content += delta
        void scrollChatBottom()
      },
      onDone: meta => {
        if (meta.model) {
          modelLabel.value = `Qwen · ${meta.model}${meta.fallback ? t('home.modelFallback') : ''}`
        }
      },
    })
    if (!chatMessages.value[idx].content) {
      chatMessages.value[idx].content = t('home.noReply')
    }
  } catch (e) {
    const message = (e as Error).message || t('home.chatFail')
    if (!chatMessages.value[idx].content) {
      chatMessages.value[idx].content = `（${message}）`
    }
    toast(message)
  } finally {
    chatMessages.value[idx].time = `${modelLabel.value} · ${nowTime()}`
    streaming.value = false
    await scrollChatBottom()
  }
}

function clearChat() {
  if (streaming.value) return
  chatMessages.value = []
}

onMounted(async () => {
  const name = localStorage.getItem('yushou_user')
  if (name) rawName.value = name
  try {
    await loadOverview()
  } catch {
    heroState.value = 'error'
  }
  window.addEventListener('focus', refreshOverview)
  document.addEventListener('visibilitychange', onVisibilityChange)
})

onBeforeUnmount(() => {
  window.removeEventListener('focus', refreshOverview)
  document.removeEventListener('visibilitychange', onVisibilityChange)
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

    <div v-if="chatMessages.length" class="card card-pad" style="margin-top: 12px">
      <div class="card-title">
        {{ t('home.chatTitle') }}
        <span style="font-size:calc(12px * var(--fs, 1)); font-weight: 400; color: var(--text-3)">{{ modelLabel }}</span>
        <span class="more" @click="clearChat">{{ t('home.clearChat') }}</span>
      </div>
      <div ref="chatScrollEl" class="chat-scroll" style="max-height: 420px; padding: 0 4px; max-width: none">
        <div
          v-for="(m, i) in chatMessages"
          :key="i"
          class="msg"
          :class="m.role === 'user' ? 'user' : 'ai'"
        >
          <div class="msg-avatar">{{ m.role === 'user' ? avatarChar : '御' }}</div>
          <div class="msg-body">
            <div class="msg-bubble" style="white-space: pre-wrap">{{ m.content || '…' }}</div>
            <div v-if="m.time" class="msg-meta">{{ m.time }}</div>
          </div>
        </div>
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
        <div class="card-title">{{ t('home.todayTitle') }}</div>
        <div v-if="!todaySchedule.length" class="empty-hint">{{ t('home.noToday') }}</div>
        <motion.div
          v-for="(s, idx) in todaySchedule"
          :key="`${s.time}-${idx}`"
          class="todo-item"
          :initial="{ opacity: 0, x: 10 }"
          :animate="{ opacity: 1, x: 0 }"
          :transition="{ type: 'spring', stiffness: 420, damping: 32, delay: 0.18 + idx * 0.05 }"
        >
          <div class="todo-time">{{ s.time }}</div>
          <div>
            <div class="todo-title">{{ s.title || t('home.defaultSchedule') }}</div>
            <div class="todo-meta">
              {{ t('home.scheduleMeta', { count: s.count, location: s.location || t('home.unspecified') }) }}
            </div>
          </div>
        </motion.div>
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
        <div v-if="!homeTodos.length" class="empty-hint">{{ t('home.noTodos') }}</div>
        <motion.div
          v-for="(todo, idx) in homeTodos"
          :key="`${todo.title}-${idx}`"
          class="todo-item"
          :initial="{ opacity: 0, x: 10 }"
          :animate="{ opacity: 1, x: 0 }"
          :transition="{ type: 'spring', stiffness: 420, damping: 32, delay: 0.25 + idx * 0.05 }"
        >
          <div
            class="todo-check"
            :class="{ done: todo.rawStatus === 'DONE' || todo.rawStatus === 'CANCELLED', disabled: !canManageWork || todo.toggling }"
            :title="canManageWork ? (todo.rawStatus === 'DONE' ? t('cal.reopen') : t('cal.markDone')) : ''"
            @click="toggleTodo(todo)"
          >
            {{ todo.rawStatus === 'DONE' ? '✓' : '' }}
          </div>
          <div style="flex: 1">
            <div class="todo-title">{{ todo.title }}</div>
            <div class="todo-meta">
              {{ t('home.todoMeta', { due: todo.due || t('home.noDue'), status: todo.status || t('home.inProgress') }) }}
            </div>
          </div>
        </motion.div>
      </motion.div>
    </div>
  </section>
</template>
