<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { api } from '../api/http'
import { streamChat } from '../api/chat'
import { useI18n } from '../composables/useI18n'
import { useUser } from '../composables/useUser'

const router = useRouter()
const { t } = useI18n()
const { hasAnyPermission } = useUser()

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
const loading = ref(false)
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

const stats = ref([
  { ico: '📅', bg: 'var(--primary-light)', num: '0', labelKey: 'home.statSchedules' },
  { ico: '⏳', bg: 'var(--orange-bg)', num: '0', labelKey: 'home.statTodos' },
  { ico: '🤖', bg: 'var(--purple-bg)', num: '0', labelKey: 'home.statTasks' },
  { ico: '✋', bg: 'var(--red-bg)', num: '0', labelKey: 'home.statConfirm' },
])

const sceneStyle: Record<string, { path: string; ico: string; bg: string }> = {
  MEETING_MINUTES: { path: '/meeting', ico: '📝', bg: 'var(--primary-light)' },
  DOCUMENT_PROCESSING: { path: '/docs', ico: '📄', bg: 'var(--purple-bg)' },
  SCHEDULE_MANAGEMENT: { path: '/calendar', ico: '📅', bg: 'var(--orange-bg)' },
  KNOWLEDGE_QA: { path: '/kb', ico: '🔍', bg: 'var(--green-bg)' },
  TASK_COLLABORATION: { path: '/tasks', ico: '✅', bg: 'var(--red-bg)' },
}

const scenes = ref<Array<{ path: string; ico: string; bg: string; name: string; desc: string }>>([])

const recentTasks = ref<Array<{ taskId: string; name: string; scene: string; sceneClass: string; status: string; statusClass: string }>>([])

const todaySchedule = ref<Array<{ time: string; title: string; count: number; location: string }>>([])

const homeTodos = ref<Array<{ title: string; due: string; status: string }>>([])

interface HomeChip {
  ico: string
  path: string
  /** 后端 quickScenes 返回的场景名（原样展示） */
  label?: string
  /** 默认快捷入口的文案键（随语言切换） */
  labelKey?: string
}

const chips = ref<HomeChip[]>([
  { ico: '📝', labelKey: 'home.chipMeeting', path: '/meeting' },
  { ico: '🔍', labelKey: 'home.chipKb', path: '/kb' },
  { ico: '📅', labelKey: 'home.chipSchedule', path: '/calendar' },
  { ico: '📄', labelKey: 'home.chipDocs', path: '/docs' },
  { ico: '📅', labelKey: 'home.chipCalendar', path: '/calendar' },
])

/** 页面访问所需权限（与侧栏菜单口径一致）：无权限的快捷入口/场景卡片不展示 */
const ROUTE_PERMISSIONS: Record<string, string[]> = {
  '/tasks': ['task:read'],
  '/meeting': ['meeting:read', 'meeting:manage'],
  '/knowledge': ['kb:read', 'kb:manage'],
  '/kb': ['kb:read'],
  '/calendar': ['schedule:read', 'work_item:read'],
  '/docs': ['document:read', 'document:upload', 'document:process'],
}
function canVisit(path: string): boolean {
  const need = ROUTE_PERMISSIONS[path]
  return !need || hasAnyPermission(need)
}
const visibleChips = computed(() => chips.value.filter((c) => canVisit(c.path)))
const visibleScenes = computed(() => scenes.value.filter((s) => canVisit(s.path)))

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

function timeOf(v: string) {
  if (!v) return ''
  const m = /T(\d{2}):(\d{2})/.exec(v) || /(\d{2}):(\d{2})/.exec(v)
  return m ? `${m[1]}:${m[2]}` : v.slice(0, 5)
}

/** 工作台概览：始终以接口返回为准，空数组渲染空态 */
async function loadOverview() {
  const d = await api.get('/dashboard/overview')
  if (!d) return
  const schedules = Array.isArray(d.todaySchedules) ? d.todaySchedules : []
  const pending = Array.isArray(d.pendingConfirmations) ? d.pendingConfirmations : []
  const workItems = d.workItems || {}
  const recent = Array.isArray(d.recentTasks) ? d.recentTasks : []
  const quick = Array.isArray(d.quickScenes) ? d.quickScenes : []
  const topItems = Array.isArray(workItems.topItems) ? workItems.topItems : []
  const pendingCount = workItems.pendingCount ?? pending.length

  stats.value[0].num = String(schedules.length)
  stats.value[1].num = String(pendingCount)
  stats.value[2].num = String(recent.filter((task: any) => !['已完成', 'SUCCEEDED', 'SUCCESS'].includes(task.status)).length)
  stats.value[3].num = String(pending.length)
  heroCounts.meetings = schedules.length
  heroCounts.todos = pendingCount
  heroCounts.confirms = pending.length
  heroState.value = 'ready'

  recentTasks.value = recent.slice(0, 5).map((task: any) => ({
    taskId: task.taskId || '',
    name: task.title || task.name || '',
    scene: task.scene || '',
    sceneClass: sceneClass(task.scene || ''),
    status: task.status || '',
    statusClass: tagClass(task.status || ''),
  }))
  todaySchedule.value = schedules.slice(0, 5).map((item: any) => ({
    time: timeOf(item.startTime || ''),
    title: item.title || '',
    count: item.participantCount ?? 0,
    location: item.location || '',
  }))
  homeTodos.value = topItems.slice(0, 5).map((item: any) => ({
    title: item.title || '',
    due: item.dueTime || '',
    status: item.status || '',
  }))
  if (quick.length) {
    chips.value = quick.filter((q: any) => q.enabled !== false).map((q: any) => ({
      ico: sceneStyle[q.scene]?.ico || '✨',
      label: q.name,
      path: sceneStyle[q.scene]?.path || '/',
    }))
  }
}

/** 场景入口与模板推荐：空数组渲染空态 */
async function loadScenes() {
  const d = await api.get('/dashboard/scenes')
  if (!Array.isArray(d)) return
  scenes.value = d.map((s: any) => ({
    path: sceneStyle[s.scene]?.path || '/',
    ico: sceneStyle[s.scene]?.ico || '✨',
    bg: sceneStyle[s.scene]?.bg || 'var(--primary-light)',
    name: s.name,
    desc: s.description || '',
  }))
}

async function refresh() {
  if (loading.value) return
  loading.value = true
  try {
    const name = localStorage.getItem('yushou_user')
    if (name) rawName.value = name
    await Promise.all([loadOverview(), loadScenes()])
    toast(t('home.refreshed'))
  } catch {
    heroState.value = 'error'
    toast(t('home.refreshFail'))
  } finally {
    loading.value = false
  }
}

/** 点击「全部 →」刷新办公场景 */
async function showScenes() {
  try {
    await loadScenes()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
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

onMounted(refresh)
</script>

<template>
  <section class="page active">
    <div class="home-hero">
      <h2>{{ greeting }}，{{ userName }}</h2>
      <p>{{ heroLine }}</p>
      <div style="margin-top: 8px">
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="refresh">
          {{ loading ? t('home.refreshing') : t('home.refresh') }}
        </button>
      </div>
    </div>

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

    <div class="quick-chips">
      <div v-for="(c, idx) in visibleChips" :key="`${c.path}-${idx}`" class="chip" @click="go(c.path)">
        {{ c.ico }} {{ c.label || (c.labelKey ? t(c.labelKey) : '') }}
      </div>
    </div>

    <div class="grid grid-4" style="margin-top: 16px">
      <div v-for="s in stats" :key="s.labelKey" class="card stat-card">
        <div class="stat-ico" :style="{ background: s.bg }">{{ s.ico }}</div>
        <div class="stat-num">{{ s.num }}</div>
        <div class="stat-label">{{ t(s.labelKey) }}</div>
      </div>
    </div>

    <div class="home-grid">
      <div>
        <div class="grid grid-2">
          <div class="card card-pad">
            <div class="card-title">
              {{ t('home.sceneTitle') }}
              <span class="more" style="cursor: pointer" @click="showScenes">{{ t('home.viewAll') }}</span>
            </div>
            <div v-if="!visibleScenes.length" class="empty-hint">{{ t('home.noScenes') }}</div>
            <div v-else class="scene-grid" style="grid-template-columns: repeat(2, 1fr)">
              <div
                v-for="(s, idx) in visibleScenes"
                :key="`${s.path}-${idx}`"
                class="scene-card card"
                @click="go(s.path)"
              >
                <div class="scene-ico" :style="{ background: s.bg }">{{ s.ico }}</div>
                <div class="scene-name">{{ s.name }}</div>
                <div class="scene-desc">{{ s.desc }}</div>
              </div>
            </div>
          </div>

          <div class="card card-pad">
            <div class="card-title">
              {{ t('home.recentTitle') }}
              <span class="more" @click="go('/tasks')">{{ t('home.taskCenter') }}</span>
            </div>
            <table v-if="recentTasks.length">
              <tr>
                <th>{{ t('home.thTask') }}</th>
                <th>{{ t('home.thScene') }}</th>
                <th>{{ t('home.thStatus') }}</th>
              </tr>
              <tr
                v-for="(task, idx) in recentTasks"
                :key="`${task.name}-${idx}`"
                style="cursor: pointer"
                @click="task.taskId && go(`/tasks?taskId=${encodeURIComponent(task.taskId)}`)"
              >
                <td>{{ task.name || t('home.unnamedTask') }}</td>
                <td><span class="tag" :class="task.sceneClass">{{ task.scene || t('home.defaultScene') }}</span></td>
                <td><span class="tag" :class="task.statusClass">{{ task.status || t('home.inProgress') }}</span></td>
              </tr>
            </table>
            <div v-else class="empty-hint">{{ t('home.noRecent') }}</div>
          </div>
        </div>
      </div>

      <div>
        <div class="card card-pad" style="margin-bottom: 16px">
          <div class="card-title">{{ t('home.todayTitle') }}</div>
          <div v-if="!todaySchedule.length" class="empty-hint">{{ t('home.noToday') }}</div>
          <div v-for="(s, idx) in todaySchedule" :key="`${s.time}-${idx}`" class="todo-item">
            <div class="todo-time">{{ s.time }}</div>
            <div>
              <div class="todo-title">{{ s.title || t('home.defaultSchedule') }}</div>
              <div class="todo-meta">
                {{ t('home.scheduleMeta', { count: s.count, location: s.location || t('home.unspecified') }) }}
              </div>
            </div>
          </div>
        </div>

        <div class="card card-pad">
          <div class="card-title">
            {{ t('home.todoTitle') }}
            <span class="more" @click="go('/calendar')">{{ t('home.calendarLink') }}</span>
          </div>
          <div v-if="!homeTodos.length" class="empty-hint">{{ t('home.noTodos') }}</div>
          <div v-for="(todo, idx) in homeTodos" :key="`${todo.title}-${idx}`" class="todo-item">
            <div class="todo-check"></div>
            <div style="flex: 1">
              <div class="todo-title">{{ todo.title }}</div>
              <div class="todo-meta">
                {{ t('home.todoMeta', { due: todo.due || t('home.noDue'), status: todo.status || t('home.inProgress') }) }}
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>
