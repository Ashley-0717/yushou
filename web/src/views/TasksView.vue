<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { AnimatePresence, motion } from 'motion-v'
import { api } from '../api/http'
import { toast } from '../composables/useToast'
import { useI18n } from '../composables/useI18n'
import { formatGmtLocal } from '../utils/date'

const { t } = useI18n()
const route = useRoute()
const router = useRouter()

const SCENES = [
  { value: 'DOCUMENT_PROCESSING', key: 'tasks.sceneDoc' },
  { value: 'MEETING_MINUTES', key: 'tasks.sceneMeeting' },
  { value: 'SCHEDULE_MANAGEMENT', key: 'tasks.sceneSchedule' },
  { value: 'TASK_COLLABORATION', key: 'tasks.sceneCollab' },
]

/** 历史任务仍按原场景文案展示（知识问答已改由对话模块独立记录，不再作为新建选项） */
const SCENE_LABELS: Record<string, string> = {
  KNOWLEDGE_QA: 'tasks.sceneKb',
  DOCUMENT_PROCESSING: 'tasks.sceneDoc',
  MEETING_MINUTES: 'tasks.sceneMeeting',
  SCHEDULE_MANAGEMENT: 'tasks.sceneSchedule',
  TASK_COLLABORATION: 'tasks.sceneCollab',
}

const activeFilter = ref('ALL')
const keyword = ref('')
const loading = ref(false)
const live = ref(false)

const filters = computed(() => [
  { key: 'ALL', label: t('tasks.filterAll'), status: '' },
  { key: 'RUNNING', label: t('tasks.filterRunning'), status: 'RUNNING' },
  { key: 'WAITING_CONFIRM', label: t('tasks.filterPending'), status: 'WAITING_CONFIRM' },
  { key: 'PAUSED', label: t('tasks.filterPaused'), status: 'PAUSED' },
  { key: 'SUCCEEDED', label: t('tasks.filterDone'), status: 'SUCCEEDED' },
  { key: 'FAILED', label: t('tasks.filterFailed'), status: 'FAILED' },
  { key: 'CANCELLED', label: t('tasks.filterCancelled'), status: 'CANCELLED' },
])

interface TaskRow {
  taskId: string
  name: string
  scene: string
  sceneLabel: string
  sceneClass: string
  status: string
  statusLabel: string
  statusClass: string
  progress: number
  currentStep: string
  duration: string
  created: string
}

interface TaskDetail {
  taskId: string
  scene: string
  title: string
  status: string
  conversationId?: string
  sourceMessageId?: string
  input?: Record<string, any>
  resultSummary?: string
  outputRefs?: Record<string, any>
  error?: Record<string, any>
  agentCodes?: string[]
  progress?: number
  currentStepCode?: string
  takenOverFlag?: boolean
  takenOverByName?: string
  takenOverAt?: string
  elapsedMs?: number
  createdAt?: string
  updatedAt?: string
  finishedAt?: string
}

interface TaskStep {
  stepId: string
  taskId: string
  stepCode: string
  stepName: string
  seq: number
  status: string
  agentCode: string
  confirmationId?: string
  toolNames?: string[]
  inputSummary?: string
  outputSummary?: string
  errorCode?: string
  errorMessage?: string
  startedAt?: string
  finishedAt?: string
  elapsedMs?: number
}

interface TaskEventItem {
  eventSeq: string
  eventType: string
  title: string
  detailSummary: string
  status: string
  occurredAt: string
}

interface ActionState {
  action: 'PAUSE' | 'RESUME' | 'CANCEL' | 'RETRY' | 'TAKEOVER'
  reason: string
  submitting: boolean
}

interface ConfirmationItem {
  confirmationId: string
  title: string
  summary: string
  status: string
  version: number
  expiresAt: string
}

const tasks = ref<TaskRow[]>([])

const activeTaskId = ref('')
const detailOpen = computed(() => !!activeTaskId.value)
const detail = ref<TaskDetail | null>(null)
const steps = ref<TaskStep[]>([])
const events = ref<TaskEventItem[]>([])
const detailLoading = ref(false)
const streamLive = ref(false)
const detailError = ref('')

const actionState = ref<ActionState | null>(null)
const pendingConfirmation = ref<ConfirmationItem | null>(null)
const confirmComment = ref('')
const confirmSubmitting = ref(false)

const createOpen = ref(false)
const createForm = reactive({
  scene: 'DOCUMENT_PROCESSING',
  title: '',
  text: '',
  docIds: '',
  submitting: false,
})

let streamAbort: AbortController | null = null
let pollTimer: number | undefined
let refreshTimer: number | undefined
let sseBuffer = ''
let refreshScheduled = false

function sceneLabel(scene: string): string {
  const s = String(scene || '').toUpperCase()
  const key = SCENE_LABELS[s]
  return key ? t(key) : s || t('tasks.defaultScene')
}

function sceneClass(scene: string) {
  const s = (scene || '').toUpperCase()
  if (s.includes('DOCUMENT')) return 'tag-purple'
  if (s.includes('SCHEDULE')) return 'tag-orange'
  if (s.includes('KNOWLEDGE')) return 'tag-green'
  if (s.includes('TASK')) return 'tag-red'
  return 'tag-blue'
}

function statusLabel(status: string): string {
  switch (String(status || '').toUpperCase()) {
    case 'CREATED':
      return t('tasks.statusCreated')
    case 'PLANNING':
      return t('tasks.statusPlanning')
    case 'RUNNING':
      return t('tasks.statusRunning')
    case 'WAITING_CONFIRM':
      return t('tasks.statusPending')
    case 'PAUSED':
      return t('tasks.statusPaused')
    case 'SUCCEEDED':
      return t('tasks.statusDone')
    case 'FAILED':
      return t('tasks.statusFailed')
    case 'CANCELLED':
      return t('tasks.statusCancelled')
    default:
      return status || '—'
  }
}

function statusClass(status: string): string {
  switch (String(status || '').toUpperCase()) {
    case 'SUCCEEDED':
      return 'tag-green'
    case 'FAILED':
      return 'tag-red'
    case 'WAITING_CONFIRM':
      return 'tag-orange'
    case 'PAUSED':
      return 'tag-gray'
    case 'CANCELLED':
      return 'tag-gray'
    case 'RUNNING':
    case 'PLANNING':
    case 'CREATED':
      return 'tag-blue'
    default:
      return 'tag-gray'
  }
}

function isTerminal(status?: string) {
  return ['SUCCEEDED', 'FAILED', 'CANCELLED'].includes(String(status || '').toUpperCase())
}

function sceneOf(status?: string) {
  return String(status || '').toUpperCase()
}

function durationText(ms?: number): string {
  if (!ms || ms <= 0) return '—'
  if (ms < 1000) return `${ms} ms`
  if (ms < 60_000) return t('tasks.seconds', { n: (ms / 1000).toFixed(1) })
  const min = Math.floor(ms / 60_000)
  const sec = Math.round((ms % 60_000) / 1000)
  return `${min}m ${sec}s`
}

/** 任务列表：筛选与关键字都走后端查询参数 */
async function load() {
  if (loading.value) return
  loading.value = true
  try {
    const params: Record<string, any> = { pageSize: 50 }
    const filter = filters.value.find((f) => f.key === activeFilter.value)
    if (filter?.status) params.status = filter.status
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    const d = await api.get('/tasks', params)
    live.value = true
    const list = Array.isArray(d?.list) ? d.list : []
    tasks.value = list.map((row: any) => ({
      taskId: String(row.taskId || row.id || ''),
      name: row.title || row.name || t('tasks.unnamed'),
      scene: row.scene || '',
      sceneLabel: sceneLabel(row.scene),
      sceneClass: sceneClass(row.scene),
      status: String(row.status || ''),
      statusLabel: statusLabel(row.status),
      statusClass: statusClass(row.status),
      progress: Number(row.progress || 0),
      currentStep: row.currentStepCode || '',
      duration: durationText(Number(row.elapsedMs || 0)),
      created: formatGmtLocal(row.createdAt || ''),
    }))
  } catch {
    live.value = false
    tasks.value = []
  } finally {
    loading.value = false
  }
}

async function setFilter(key: string) {
  activeFilter.value = key
  await load()
}

// ------------------------------------------------------------------ 详情抽屉 + SSE

function stopStream() {
  if (streamAbort) {
    streamAbort.abort()
    streamAbort = null
  }
  if (pollTimer) {
    window.clearInterval(pollTimer)
    pollTimer = undefined
  }
  if (refreshTimer) {
    window.clearTimeout(refreshTimer)
    refreshTimer = undefined
  }
  refreshScheduled = false
  streamLive.value = false
}

function scheduleDetailRefresh() {
  if (refreshScheduled) return
  refreshScheduled = true
  refreshTimer = window.setTimeout(() => {
    refreshScheduled = false
    void refreshDetail(false)
  }, 180)
}

function startPolling(taskId: string) {
  if (pollTimer) window.clearInterval(pollTimer)
  pollTimer = window.setInterval(() => {
    if (activeTaskId.value !== taskId) return
    void refreshDetail(true)
  }, 1500)
}

function handleSseBlock(raw: string) {
  const lines = raw.split(/\r?\n/)
  let data = ''
  for (const line of lines) {
    if (line.startsWith('data:')) {
      data += line.slice(5).trim()
    }
  }
  if (!data) return
  try {
    const payload = JSON.parse(data)
    if (payload?.status && ['SUCCEEDED', 'FAILED', 'CANCELLED', 'WAITING_CONFIRM'].includes(String(payload.status))) {
      void refreshDetail(true)
      return
    }
  } catch {
    /* 忽略非 JSON 数据 */
  }
  scheduleDetailRefresh()
}

async function startStream(taskId: string) {
  stopStream()
  const token = localStorage.getItem('yushou_token')
  const controller = new AbortController()
  streamAbort = controller
  sseBuffer = ''
  try {
    const res = await fetch(`/api/tasks/${taskId}/stream`, {
      headers: {
        Accept: 'text/event-stream',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      signal: controller.signal,
    })
    if (!res.ok || !res.body) throw new Error(`stream status ${res.status}`)
    streamLive.value = true
    const reader = res.body.getReader()
    const decoder = new TextDecoder('utf-8')
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      sseBuffer += decoder.decode(value, { stream: true })
      let idx = sseBuffer.indexOf('\n\n')
      while (idx >= 0) {
        const block = sseBuffer.slice(0, idx)
        sseBuffer = sseBuffer.slice(idx + 2)
        handleSseBlock(block)
        idx = sseBuffer.indexOf('\n\n')
      }
    }
    if (activeTaskId.value === taskId && !isTerminal(detail.value?.status)) {
      streamLive.value = false
      startPolling(taskId)
    }
  } catch (e: any) {
    if (e?.name === 'AbortError') return
    if (activeTaskId.value === taskId) {
      streamLive.value = false
      startPolling(taskId)
    }
  }
}

async function refreshDetail(withLoading = false) {
  const taskId = activeTaskId.value
  if (!taskId) return
  if (withLoading && !detail.value) detailLoading.value = true
  try {
    const [d, st, ev] = await Promise.all([
      api.get(`/tasks/${taskId}`, undefined, { silent: !!detail.value }),
      api.get(`/tasks/${taskId}/steps`, undefined, { silent: !!detail.value }),
      api.get(`/tasks/${taskId}/events`, { limit: 200 }, { silent: !!detail.value }),
    ])
    if (activeTaskId.value !== taskId) return
    detail.value = d
    steps.value = Array.isArray(st) ? st : []
    events.value = Array.isArray(ev?.events) ? ev.events : []
    detailError.value = ''
    void syncPendingConfirmation(String(d?.status || ''))
    if (isTerminal(d?.status)) {
      stopStream()
      void load()
    }
  } catch (e: any) {
    if (activeTaskId.value === taskId && !detail.value) {
      detailError.value = e?.message || t('tasks.loadFailed')
    }
  } finally {
    if (activeTaskId.value === taskId) detailLoading.value = false
  }
}

async function openDetail(taskId: string) {
  if (!taskId) return
  stopStream()
  activeTaskId.value = taskId
  detail.value = null
  steps.value = []
  events.value = []
  detailError.value = ''
  detailLoading.value = true
  await refreshDetail(true)
  const openedStatus = (detail.value as TaskDetail | null)?.status
  if (activeTaskId.value === taskId && !isTerminal(openedStatus)) {
    void startStream(taskId)
  }
}

function closeDetail() {
  stopStream()
  activeTaskId.value = ''
  detail.value = null
  steps.value = []
  events.value = []
  actionState.value = null
  pendingConfirmation.value = null
  confirmComment.value = ''
  if (route.query.taskId) {
    void router.replace({ path: '/tasks', query: {} })
  }
}

async function reloadCurrent() {
  await load()
  if (activeTaskId.value) {
    await refreshDetail(false)
    if (!isTerminal(detail.value?.status) && !streamLive.value && !pollTimer) {
      void startStream(activeTaskId.value)
    }
  }
}

/** 任务处于待确认状态时加载关联确认单，供详情抽屉直接审批 */
async function syncPendingConfirmation(taskStatus: string) {
  const taskId = activeTaskId.value
  if (!taskId || taskStatus.toUpperCase() !== 'WAITING_CONFIRM') {
    pendingConfirmation.value = null
    return
  }
  const confirmStep = [...steps.value].reverse().find((step) => step.confirmationId)
  const confirmationId = confirmStep?.confirmationId || ''
  if (!confirmationId) return
  if (
    pendingConfirmation.value?.confirmationId === confirmationId &&
    pendingConfirmation.value?.status === 'PENDING'
  ) {
    return
  }
  try {
    const c = await api.get<ConfirmationItem>(
      `/confirmations/${encodeURIComponent(confirmationId)}`,
      undefined,
      { silent: true },
    )
    if (activeTaskId.value !== taskId) return
    pendingConfirmation.value = c && c.status === 'PENDING' ? c : null
  } catch {
    if (activeTaskId.value === taskId) pendingConfirmation.value = null
  }
}

async function decideConfirmation(decision: 'APPROVE' | 'REJECT') {
  const current = pendingConfirmation.value
  if (!current || confirmSubmitting.value) return
  confirmSubmitting.value = true
  try {
    await api.post(
      `/confirmations/${encodeURIComponent(current.confirmationId)}/decisions`,
      { decision, comment: confirmComment.value.trim(), version: current.version },
      true,
    )
    toast(decision === 'APPROVE' ? t('tasks.confirmApproved') : t('tasks.confirmRejected'))
    confirmComment.value = ''
    pendingConfirmation.value = null
    await reloadCurrent()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    confirmSubmitting.value = false
  }
}

// ------------------------------------------------------------------ 新建任务

function openCreate() {
  createForm.scene = 'DOCUMENT_PROCESSING'
  createForm.title = ''
  createForm.text = ''
  createForm.docIds = ''
  createForm.submitting = false
  createOpen.value = true
}

async function submitCreate() {
  if (createForm.submitting) return
  const text = createForm.text.trim()
  if (!text) {
    toast(t('tasks.createInputRequired'))
    return
  }
  createForm.submitting = true
  try {
    const input: Record<string, any> = { text }
    if (createForm.scene === 'DOCUMENT_PROCESSING' && createForm.docIds.trim()) {
      input.parameters = {
        documentIds: createForm.docIds
          .split(/[,，\s]+/)
          .map((item) => item.trim())
          .filter(Boolean),
      }
    }
    const res = await api.post(
      '/tasks',
      {
        scene: createForm.scene,
        title: createForm.title.trim() || undefined,
        input,
      },
      true,
    )
    createOpen.value = false
    toast(t('tasks.createSuccess'))
    await load()
    if (res?.taskId) void openDetail(String(res.taskId))
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    createForm.submitting = false
  }
}

// ------------------------------------------------------------------ 状态操作与接管

const actionTitle = computed(() => {
  const a = actionState.value?.action
  if (!a) return ''
  const map: Record<string, string> = {
    PAUSE: t('tasks.actionPause'),
    RESUME: t('tasks.actionResume'),
    CANCEL: t('tasks.actionCancel'),
    RETRY: t('tasks.actionRetry'),
    TAKEOVER: t('tasks.actionTakeover'),
  }
  return map[a] || ''
})

function openAction(action: ActionState['action']) {
  if (!activeTaskId.value) return
  actionState.value = { action, reason: '', submitting: false }
}

async function confirmAction() {
  const state = actionState.value
  const taskId = activeTaskId.value
  if (!state || !taskId || state.submitting) return
  state.submitting = true
  try {
    const reason = state.reason.trim()
    if (state.action === 'TAKEOVER') {
      await api.post(`/tasks/${taskId}/takeovers`, { reason }, true)
      toast(t('tasks.actTakeoverSuccess'))
    } else {
      const targetMap: Record<string, string> = {
        PAUSE: 'PAUSED',
        RESUME: 'RUNNING',
        CANCEL: 'CANCELLED',
        RETRY: 'PLANNING',
      }
      await api.post(
        `/tasks/${taskId}/status_transitions`,
        { targetStatus: targetMap[state.action], reason },
        true,
      )
      const toastMap: Record<string, string> = {
        PAUSE: t('tasks.actPauseSuccess'),
        RESUME: t('tasks.actResumeSuccess'),
        CANCEL: t('tasks.actCancelSuccess'),
        RETRY: t('tasks.actRetrySuccess'),
      }
      toast(toastMap[state.action])
    }
    actionState.value = null
    await reloadCurrent()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    state.submitting = false
  }
}

function canPause() {
  return sceneOf(detail.value?.status) === 'RUNNING'
}
function canResume() {
  return sceneOf(detail.value?.status) === 'PAUSED' && !detail.value?.takenOverFlag
}
function canRetry() {
  return sceneOf(detail.value?.status) === 'FAILED' && !detail.value?.takenOverFlag
}
function canCancel() {
  const s = sceneOf(detail.value?.status)
  return !!s && s !== 'SUCCEEDED' && s !== 'CANCELLED' && s !== 'FAILED'
}
function canTakeover() {
  const s = sceneOf(detail.value?.status)
  return ['RUNNING', 'WAITING_CONFIRM', 'PAUSED'].includes(s) && !detail.value?.takenOverFlag
}

const statusHint = computed(() => {
  const s = sceneOf(detail.value?.status)
  if (!s) return ''
  if (detail.value?.takenOverFlag) return t('tasks.takenOverHint')
  switch (s) {
    case 'RUNNING':
      return t('tasks.actionRunningHint')
    case 'WAITING_CONFIRM': {
      const confirmStep = [...steps.value].reverse().find((step) => step.confirmationId)
      return confirmStep?.confirmationId
        ? t('tasks.confirmationHint', { id: confirmStep.confirmationId })
        : t('tasks.waitingHint')
    }
    case 'PAUSED':
      return t('tasks.pausedHint')
    case 'FAILED':
      return t('tasks.failedHint')
    case 'SUCCEEDED':
    case 'CANCELLED':
      return t('tasks.terminalHint')
    default:
      return ''
  }
})

const errorText = computed(() => {
  const err = detail.value?.error
  if (!err || typeof err !== 'object') return ''
  const msg = err.userTip || err.errorMessage || ''
  return String(msg || '')
})

const citations = computed<any[]>(() => {
  const raw = detail.value?.outputRefs?.citations
  return Array.isArray(raw) ? raw : []
})

const suggestedItems = computed<any[]>(() => {
  const raw = detail.value?.outputRefs?.suggestedWorkItems
  return Array.isArray(raw) ? raw : []
})

const scheduleDraft = computed<Record<string, any> | null>(() => {
  const raw = detail.value?.outputRefs?.scheduleDraft
  return raw && typeof raw === 'object' && !Array.isArray(raw) ? raw : null
})

const skippedRefKeys = new Set(['approved', 'taskId', 'executedAt'])

const extraRefs = computed(() => {
  const refs: Record<string, any> = detail.value?.outputRefs || {}
  const skip = new Set(['answer', 'summary', 'citations', 'suggestedWorkItems', 'scheduleDraft', 'scene', 'answerMode', 'note', 'conversationId', 'confirmationId'])
  const out: Record<string, any> = {}
  for (const key of Object.keys(refs)) {
    if (skip.has(key)) continue
    if (skippedRefKeys.has(key)) continue
    const val = refs[key]
    if (val === '' || val === null || val === undefined) continue
    out[key] = val
  }
  return out
})

function stepStatusLabel(status: string) {
  return statusLabel(status)
}

onMounted(async () => {
  await load()
  const qid = String(route.query.taskId || '')
  if (qid) void openDetail(qid)
})

onUnmounted(() => {
  stopStream()
})
</script>

<template>
  <section class="page active">
    <div class="card card-pad">
      <div class="card-title" style="justify-content: space-between; flex-wrap: wrap; gap: 8px">
        <span>{{ t('nav.tasks') }}</span>
        <div style="display: flex; gap: 8px">
          <button class="btn btn-primary btn-sm" @click="openCreate">＋ {{ t('tasks.newTask') }}</button>
          <button class="btn btn-ghost btn-sm" :disabled="loading" @click="load">
            {{ loading ? t('common.refreshing') : t('common.refresh') }}
          </button>
        </div>
      </div>
      <div style="display: flex; gap: 8px; margin-bottom: 16px; align-items: center; flex-wrap: wrap">
        <button
          v-for="f in filters"
          :key="f.key"
          class="btn btn-sm"
          :class="activeFilter === f.key ? 'btn-primary' : 'btn-ghost'"
          @click="setFilter(f.key)"
        >
          {{ f.label }}
        </button>
        <div style="flex: 1"></div>
        <input
          v-model="keyword"
          class="chat-input"
          style="width: 200px; height: 32px"
          :placeholder="t('tasks.searchPlaceholder')"
          @keydown.enter.exact.prevent="load"
        />
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="load">
          {{ loading ? t('tasks.searching') : t('tasks.search') }}
        </button>
      </div>

      <table>
        <tr>
          <th>{{ t('tasks.thTask') }}</th>
          <th>{{ t('tasks.thScene') }}</th>
          <th>{{ t('tasks.thStatus') }}</th>
          <th>{{ t('tasks.thProgress') }}</th>
          <th>{{ t('tasks.thDuration') }}</th>
          <th>{{ t('tasks.thCreated') }}</th>
          <th>{{ t('tasks.thAction') }}</th>
        </tr>
        <tr v-if="!loading && !tasks.length">
          <td colspan="7" style="text-align: center; color: var(--text-3); padding: 28px 0">
            {{ live ? t('tasks.empty') : t('tasks.loadFailed') }}
          </td>
        </tr>
        <AnimatePresence>
          <motion.tr
            v-for="(task, idx) in tasks"
            :key="task.taskId"
            layout
            :initial="{ opacity: 0, y: 8 }"
            :animate="{ opacity: 1, y: 0 }"
            :exit="{ opacity: 0, x: -28 }"
            :transition="{ type: 'spring', stiffness: 420, damping: 34, delay: Math.min(idx * 0.03, 0.18) }"
            style="cursor: pointer"
            @click="openDetail(task.taskId)"
          >
            <td>
              <b>{{ task.name }}</b><br />
              <span style="font-size:calc(11.5px * var(--fs, 1)); color: var(--text-3)">{{ task.taskId }}</span>
            </td>
            <td><span class="tag" :class="task.sceneClass">{{ task.sceneLabel }}</span></td>
            <td><span class="tag" :class="task.statusClass">{{ task.statusLabel }}</span></td>
            <td style="min-width: 92px">
              <div class="task-progress">
                <div class="task-progress-bar" :style="{ width: `${task.progress || 0}%` }"></div>
              </div>
              <span style="font-size: calc(11.5px * var(--fs, 1)); color: var(--text-3)">{{ task.progress || 0 }}%</span>
            </td>
            <td>{{ task.duration }}</td>
            <td>{{ task.created }}</td>
            <td>
              <button class="btn btn-ghost btn-sm" @click.stop="openDetail(task.taskId)">
                {{ t('tasks.viewDetail') }}
              </button>
            </td>
          </motion.tr>
        </AnimatePresence>
      </table>
    </div>

    <!-- 详情抽屉 -->
    <AnimatePresence>
      <motion.div
        v-if="detailOpen"
        key="task-drawer"
        class="drawer-mask"
        :initial="{ opacity: 0 }"
        :animate="{ opacity: 1 }"
        :exit="{ opacity: 0 }"
        :transition="{ duration: 0.2 }"
        @click.self="closeDetail"
      >
        <motion.div
          class="drawer-panel"
          style="width: 660px"
          role="dialog"
          aria-modal="true"
          :initial="{ x: 96 }"
          :animate="{ x: 0 }"
          :exit="{ x: 96 }"
          :transition="{ type: 'spring', stiffness: 340, damping: 34, mass: 0.9 }"
        >
        <div class="drawer-head">
          <div class="drawer-title">
            {{ detail?.title || t('tasks.detailTitle') }}
            <span v-if="detail" class="tag" :class="statusClass(detail.status)" style="margin-left: 8px">
              {{ statusLabel(detail.status) }}
            </span>
          </div>
          <button class="modal-close" :aria-label="t('common.close')" @click="closeDetail">×</button>
        </div>
        <div class="drawer-body">
          <div v-if="detailLoading && !detail" class="empty-hint">{{ t('common.loading') }}</div>
          <div v-else-if="detailError && !detail" class="empty-hint">{{ detailError }}</div>
          <template v-else-if="detail">
            <!-- 状态提示与操作 -->
            <div class="task-hint">
              <span>{{ statusHint }}</span>
              <span v-if="!isTerminal(detail.status)" class="task-live" :class="{ off: !streamLive }">
                {{ streamLive ? t('tasks.detailLive') : t('tasks.detailOffline') }}
              </span>
            </div>
            <div class="task-actions">
              <button v-if="canPause()" class="btn btn-ghost btn-sm" @click="openAction('PAUSE')">
                {{ t('tasks.actionPause') }}
              </button>
              <button v-if="canResume()" class="btn btn-primary btn-sm" @click="openAction('RESUME')">
                {{ t('tasks.actionResume') }}
              </button>
              <button v-if="canRetry()" class="btn btn-primary btn-sm" @click="openAction('RETRY')">
                {{ t('tasks.actionRetry') }}
              </button>
              <button v-if="canTakeover()" class="btn btn-ghost btn-sm" @click="openAction('TAKEOVER')">
                {{ t('tasks.actionTakeover') }}
              </button>
              <button v-if="canCancel()" class="btn btn-danger-ghost btn-sm" @click="openAction('CANCEL')">
                {{ t('tasks.actionCancel') }}
              </button>
            </div>

            <div v-if="pendingConfirmation" class="task-confirm-card">
              <div class="task-confirm-title">{{ t('tasks.confirmTitle') }}</div>
              <div class="task-confirm-summary">{{ pendingConfirmation.summary || pendingConfirmation.title }}</div>
              <div v-if="pendingConfirmation.expiresAt" class="task-confirm-expire">
                {{ t('tasks.confirmExpires') }}：{{ formatGmtLocal(pendingConfirmation.expiresAt) }}
              </div>
              <textarea
                v-model="confirmComment"
                class="task-textarea"
                rows="2"
                :placeholder="t('tasks.confirmCommentPh')"
              ></textarea>
              <div class="task-confirm-actions">
                <button
                  class="btn btn-primary btn-sm"
                  :disabled="confirmSubmitting"
                  @click="decideConfirmation('APPROVE')"
                >
                  {{ t('tasks.confirmApprove') }}
                </button>
                <button
                  class="btn btn-danger-ghost btn-sm"
                  :disabled="confirmSubmitting"
                  @click="decideConfirmation('REJECT')"
                >
                  {{ t('tasks.confirmReject') }}
                </button>
              </div>
            </div>

            <!-- 基本信息 -->
            <div class="drawer-section-title">{{ t('tasks.detailInfo') }}</div>
            <div class="task-kv">
              <div><span>{{ t('tasks.thTask') }}</span><b>{{ detail.taskId }}</b></div>
              <div><span>{{ t('tasks.detailScene') }}</span><b><span class="tag" :class="sceneClass(detail.scene)">{{ sceneLabel(detail.scene) }}</span></b></div>
              <div><span>{{ t('tasks.detailProgress') }}</span><b>{{ detail.progress ?? 0 }}%</b></div>
              <div><span>{{ t('tasks.detailCurrentStep') }}</span><b>{{ detail.currentStepCode || '—' }}</b></div>
              <div><span>{{ t('tasks.thDuration') }}</span><b>{{ durationText(detail.elapsedMs) }}</b></div>
              <div><span>{{ t('tasks.detailCreatedAt') }}</span><b>{{ formatGmtLocal(detail.createdAt) || '—' }}</b></div>
              <div><span>{{ t('tasks.detailUpdatedAt') }}</span><b>{{ formatGmtLocal(detail.updatedAt) || '—' }}</b></div>
              <div><span>{{ t('tasks.detailFinishedAt') }}</span><b>{{ formatGmtLocal(detail.finishedAt) || '—' }}</b></div>
            </div>
            <div v-if="detail.takenOverFlag" class="task-taken-over">
              {{ t('tasks.detailTakenOver', { name: detail.takenOverByName || '—', time: formatGmtLocal(detail.takenOverAt) || '—' }) }}
            </div>

            <!-- 执行结果 -->
            <div class="drawer-section-title">{{ t('tasks.detailResult') }}</div>
            <div v-if="errorText" class="task-error">
              <b>{{ t('tasks.detailError') }}：</b>{{ errorText }}
            </div>
            <pre v-if="detail.resultSummary" class="task-result">{{ detail.resultSummary }}</pre>
            <div v-else class="empty-hint" style="padding: 12px 0">{{ t('tasks.detailNoResult') }}</div>

            <template v-if="citations.length">
              <div class="drawer-section-title">{{ t('tasks.detailCitations') }}</div>
              <div v-for="(c, idx) in citations" :key="idx" class="task-citation">
                <div class="task-citation-head">
                  <b>[{{ c.index ?? idx + 1 }}] {{ c.documentName || '—' }}</b>
                  <span v-if="c.pageNo">第 {{ c.pageNo }} 页</span>
                  <span v-if="c.sectionPath">{{ c.sectionPath }}</span>
                </div>
                <div class="task-citation-quote">{{ c.quote }}</div>
              </div>
            </template>

            <template v-if="suggestedItems.length">
              <div class="drawer-section-title">{{ t('tasks.detailSuggested') }}</div>
              <div v-for="(item, idx) in suggestedItems" :key="idx" class="task-work-item">
                <div class="task-work-title">
                  <b>{{ item.title || '—' }}</b>
                  <span v-if="item.priority" class="tag tag-orange">{{ item.priority }}</span>
                </div>
                <div v-if="item.description" class="task-work-desc">{{ item.description }}</div>
                <div class="task-work-meta">
                  <span v-if="item.ownerName">{{ t('tasks.detailOwner') }}：{{ item.ownerName }}</span>
                  <span v-if="item.dueTime">{{ t('tasks.detailDue') }}：{{ item.dueTime }}</span>
                </div>
              </div>
            </template>

            <template v-if="scheduleDraft">
              <div class="drawer-section-title">{{ t('tasks.detailScheduleDraft') }}</div>
              <pre class="task-result">{{ JSON.stringify(scheduleDraft, null, 2) }}</pre>
            </template>

            <details v-if="Object.keys(extraRefs).length" class="task-extra-refs">
              <summary>{{ t('tasks.detailOutputRefs') }}</summary>
              <pre class="task-result">{{ JSON.stringify(extraRefs, null, 2) }}</pre>
            </details>

            <!-- 步骤 -->
            <div class="drawer-section-title">
              {{ t('tasks.detailSteps') }}
              <span class="task-count">{{ steps.length }}</span>
            </div>
            <div v-if="!steps.length" class="empty-hint" style="padding: 10px 0">{{ t('tasks.detailNoSteps') }}</div>
            <div v-for="step in steps" :key="step.stepId" class="task-step">
              <div class="task-step-head">
                <span class="task-step-seq">{{ t('tasks.stepSeq', { seq: step.seq }) }}</span>
                <b>{{ step.stepName || step.stepCode }}</b>
                <span class="tag" :class="statusClass(step.status)">{{ stepStatusLabel(step.status) }}</span>
                <span class="task-step-meta">{{ step.agentCode }}</span>
                <span class="task-step-meta">{{ durationText(step.elapsedMs) }}</span>
              </div>
              <div v-if="step.inputSummary" class="task-step-line">{{ t('tasks.detailInput') }}：{{ step.inputSummary }}</div>
              <div v-if="step.outputSummary" class="task-step-line">{{ t('tasks.detailOutput') }}：{{ step.outputSummary }}</div>
              <div v-if="step.errorMessage" class="task-step-line task-step-error">{{ step.errorMessage }}</div>
              <div class="task-step-times">
                <span v-if="step.startedAt">{{ t('tasks.stepStarted') }} {{ formatGmtLocal(step.startedAt) }}</span>
                <span v-if="step.finishedAt">{{ t('tasks.stepFinished') }} {{ formatGmtLocal(step.finishedAt) }}</span>
                <span v-if="step.confirmationId">{{ t('tasks.confirmNo') }} {{ step.confirmationId }}</span>
              </div>
            </div>

            <!-- 事件时间线 -->
            <div class="drawer-section-title">
              {{ t('tasks.detailEvents') }}
              <span class="task-count">{{ events.length }}</span>
            </div>
            <div v-if="!events.length" class="empty-hint" style="padding: 10px 0">{{ t('tasks.detailNoEvents') }}</div>
            <div v-for="ev in events" :key="ev.eventSeq" class="task-event">
              <div class="task-event-dot" :class="statusClass(ev.status)"></div>
              <div class="task-event-body">
                <div class="task-event-title">
                  <b>{{ ev.title }}</b>
                  <span class="task-event-time">{{ formatGmtLocal(ev.occurredAt) }}</span>
                </div>
                <div v-if="ev.detailSummary" class="task-event-detail">{{ ev.detailSummary }}</div>
              </div>
            </div>
          </template>
        </div>
        </motion.div>
      </motion.div>
    </AnimatePresence>

    <!-- 新建任务弹窗 -->
    <div v-if="createOpen" class="modal-mask" @click.self="createOpen = false">
      <div class="modal-card" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('tasks.createTitle') }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="createOpen = false">×</button>
        </div>
        <div class="modal-body">
          <div class="form-item">
            <label>{{ t('tasks.createScene') }} *</label>
            <select v-model="createForm.scene">
              <option v-for="s in SCENES" :key="s.value" :value="s.value">{{ t(s.key) }}</option>
            </select>
          </div>
          <div class="form-item">
            <label>{{ t('tasks.createTitleLabel') }}</label>
            <input v-model="createForm.title" :placeholder="t('tasks.createTitlePh')" maxlength="100" />
          </div>
          <div class="form-item">
            <label>{{ t('tasks.createInputLabel') }} *</label>
            <textarea
              v-model="createForm.text"
              class="task-textarea"
              rows="5"
              :placeholder="t('tasks.createInputPh')"
            ></textarea>
          </div>
          <div v-if="createForm.scene === 'DOCUMENT_PROCESSING'" class="form-item">
            <label>{{ t('tasks.createDocIdsLabel') }}</label>
            <input v-model="createForm.docIds" :placeholder="t('tasks.createDocIdsPh')" />
          </div>
          <div class="task-create-hint">{{ t('tasks.createHint') }}</div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="createForm.submitting" @click="createOpen = false">
            {{ t('common.cancel') }}
          </button>
          <button type="button" class="btn btn-primary" :disabled="createForm.submitting" @click="submitCreate">
            {{ createForm.submitting ? t('tasks.createSubmitting') : t('tasks.createSubmit') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 状态操作确认弹窗 -->
    <div v-if="actionState" class="modal-mask" @click.self="actionState = null">
      <div class="modal-card" role="dialog" aria-modal="true" style="width: 440px">
        <div class="modal-head">
          <div class="modal-title">{{ actionTitle }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="actionState = null">×</button>
        </div>
        <div class="modal-body">
          <div class="form-item">
            <label>{{ t('tasks.actionReasonLabel') }}</label>
            <input v-model="actionState.reason" :placeholder="t('tasks.actionReasonPh')" maxlength="200" />
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="actionState.submitting" @click="actionState = null">
            {{ t('common.cancel') }}
          </button>
          <button type="button" class="btn btn-primary" :disabled="actionState.submitting" @click="confirmAction">
            {{ actionState.submitting ? t('common.submitting') : t('common.confirm') }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.task-progress {
  width: 72px;
  height: 6px;
  border-radius: 999px;
  background: var(--line-soft);
  overflow: hidden;
  margin-bottom: 4px;
}
.task-progress-bar {
  height: 100%;
  border-radius: 999px;
  background: var(--primary);
}
.task-hint {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--primary-light);
  color: var(--primary);
  font-size: calc(12.5px * var(--fs, 1));
  margin-bottom: 10px;
  flex-wrap: wrap;
}
.task-live {
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--green);
}
.task-live.off {
  color: var(--text-3);
}
.task-actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}
.task-confirm-card {
  margin: 10px 0;
  padding: 12px;
  border: 1px solid var(--orange);
  border-radius: 8px;
  background: var(--orange-bg);
  font-size: calc(12.5px * var(--fs, 1));
}
.task-confirm-title {
  font-weight: 600;
  color: var(--orange);
  margin-bottom: 6px;
}
.task-confirm-summary {
  color: var(--text);
  line-height: calc(1.6 * var(--lh, 1));
  word-break: break-word;
  white-space: pre-wrap;
  margin-bottom: 6px;
}
.task-confirm-expire {
  color: var(--text-3);
  margin-bottom: 8px;
}
.task-confirm-actions {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}
.task-kv {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px 16px;
  font-size: calc(12.5px * var(--fs, 1));
}
.task-kv > div {
  display: flex;
  gap: 8px;
  align-items: baseline;
  min-width: 0;
}
.task-kv span {
  color: var(--text-3);
  flex-shrink: 0;
}
.task-kv b {
  font-weight: 500;
  word-break: break-all;
}
.task-taken-over {
  margin-top: 8px;
  font-size: calc(12.5px * var(--fs, 1));
  color: var(--orange);
  background: var(--orange-bg);
  border-radius: 8px;
  padding: 8px 10px;
}
.task-error {
  margin-bottom: 8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--red-bg);
  color: var(--red);
  font-size: calc(12.5px * var(--fs, 1));
  word-break: break-word;
}
.task-result {
  margin: 0 0 8px;
  padding: 12px;
  border-radius: 8px;
  background: var(--surface-sunken);
  border: 1px solid var(--border);
  font-family: inherit;
  font-size: calc(12.5px * var(--fs, 1));
  line-height: calc(1.7 * var(--lh, 1));
  white-space: pre-wrap;
  word-break: break-word;
  max-height: 280px;
  overflow-y: auto;
}
.task-citation,
.task-work-item,
.task-step,
.task-event {
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 10px 12px;
  margin-bottom: 8px;
  font-size: calc(12.5px * var(--fs, 1));
  background: var(--card);
}
.task-citation-head {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  color: var(--text-2);
}
.task-citation-head b {
  color: var(--text);
}
.task-citation-quote {
  margin-top: 6px;
  color: var(--text-2);
  line-height: calc(1.6 * var(--lh, 1));
  word-break: break-word;
}
.task-work-title {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
.task-work-desc {
  margin-top: 4px;
  color: var(--text-2);
}
.task-work-meta {
  margin-top: 4px;
  display: flex;
  gap: 12px;
  color: var(--text-3);
  flex-wrap: wrap;
}
.task-extra-refs {
  margin: 8px 0;
  font-size: calc(12.5px * var(--fs, 1));
}
.task-extra-refs summary {
  cursor: pointer;
  color: var(--primary);
  margin-bottom: 6px;
}
.task-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  background: var(--line-soft);
  color: var(--text-2);
  font-size: calc(11px * var(--fs, 1));
  font-weight: 500;
}
.task-step-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.task-step-seq {
  color: var(--text-3);
  font-size: calc(11.5px * var(--fs, 1));
}
.task-step-meta {
  color: var(--text-3);
  font-size: calc(11.5px * var(--fs, 1));
}
.task-step-line {
  margin-top: 4px;
  color: var(--text-2);
  word-break: break-word;
}
.task-step-error {
  color: var(--red);
}
.task-step-times {
  margin-top: 4px;
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
  color: var(--text-3);
  font-size: calc(11.5px * var(--fs, 1));
}
.task-event {
  display: flex;
  gap: 10px;
  align-items: flex-start;
}
.task-event-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  margin-top: 6px;
  flex-shrink: 0;
  background: var(--line-medium);
}
.task-event-dot.tag-green {
  background: var(--green);
}
.task-event-dot.tag-red {
  background: var(--red);
}
.task-event-dot.tag-orange {
  background: var(--orange);
}
.task-event-dot.tag-blue {
  background: var(--primary);
}
.task-event-body {
  flex: 1;
  min-width: 0;
}
.task-event-title {
  display: flex;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.task-event-time {
  color: var(--text-3);
  font-size: calc(11.5px * var(--fs, 1));
}
.task-event-detail {
  margin-top: 2px;
  color: var(--text-2);
  word-break: break-word;
}
.task-textarea {
  width: 100%;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 8px 10px;
  font-size: calc(13px * var(--fs, 1));
  resize: vertical;
  outline: none;
  font-family: inherit;
}
.task-textarea:focus {
  border-color: var(--primary);
}
.task-create-hint {
  font-size: calc(12px * var(--fs, 1));
  color: var(--text-3);
  line-height: calc(1.6 * var(--lh, 1));
}
</style>
