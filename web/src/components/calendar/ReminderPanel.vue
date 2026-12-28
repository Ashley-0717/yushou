<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import WorkItemDrawer from './WorkItemDrawer.vue'
import { useUser } from '../../composables/useUser'
import { toast } from '../../composables/useToast'
import { api } from '../../api/http'
import { t } from '../../i18n'
import { formatGmtDate, formatGmtLocal, localToGmt } from '../../utils/date'
import {
  confirmationTypeLabel,
  priorityClass,
  priorityLabel,
  sourceTypeClass,
  sourceTypeLabel,
  workStatusClass,
  workStatusLabel,
  workSyncLabel,
} from '../../utils/labels'

const emit = defineEmits<{
  (e: 'calendar-changed'): void
  (e: 'work-items-changed', items: any[]): void
}>()

const { hasPermission } = useUser()
/** 创建/提取/变更状态待办需 work_item:manage，无权限不展示对应操作 */
const canManageWork = computed(() => hasPermission('work_item:manage'))

type PanelTab = 'confirm' | 'work'
const activeTab = ref<PanelTab>('confirm')

const confirmations = ref<any[]>([])
const confirmLoading = ref(false)
const confirmError = ref(false)
const decidingId = ref('')

const workItems = ref<any[]>([])
const board = ref<any>(null)
const workLoading = ref(false)
const workError = ref(false)

const activeWorkItemId = ref('')
const showExtract = ref(false)
const newItem = reactive({ title: '', description: '', priority: 'MEDIUM', dueTime: '' })
const extractText = ref('')

/** 待确认列表签名（用于轮询时检测新增/变更，联动刷新日历） */
let confirmSig = ''
let pollTimer: number | undefined

function confirmListSignature(list: any[]): string {
  return list
    .map((c) => `${c?.confirmationId || ''}:${c?.status || ''}:${c?.version ?? ''}`)
    .join('|')
}

async function loadConfirmations(silent = false) {
  if (!silent) {
    confirmLoading.value = true
    confirmError.value = false
  }
  try {
    const d = await api.get('/confirmations', { status: 'PENDING', pageSize: 100 }, silent ? { silent: true } : undefined)
    const list = d?.list || []
    const sig = confirmListSignature(list)
    const changed = confirmSig !== '' && sig !== confirmSig
    confirmations.value = list
    confirmError.value = false
    confirmSig = sig
    // 轮询发现新邀请/状态变化时，通知日历刷新邀请的「未确认」标识
    if (changed && silent) emit('calendar-changed')
  } catch {
    if (!silent) {
      confirmError.value = true
      confirmations.value = []
    }
  } finally {
    if (!silent) confirmLoading.value = false
  }
}

async function loadWork() {
  workLoading.value = true
  workError.value = false
  try {
    const [wi, bo] = await Promise.all([
      api.get('/work_items', { view: 'mine', pageSize: 100 }),
      api.get('/work_items/board', { view: 'mine' }),
    ])
    workItems.value = wi?.list || []
    board.value = bo || null
    emit('work-items-changed', workItems.value)
  } catch {
    workError.value = true
    workItems.value = []
    board.value = null
    emit('work-items-changed', [])
  } finally {
    workLoading.value = false
  }
}

async function loadAll() {
  await Promise.all([loadConfirmations(), loadWork()])
}

function openTab(tab: PanelTab) {
  activeTab.value = tab
}

/** 批准 / 拒绝确认单（乐观锁：必须回传列表实时 version） */
async function decide(c: any, decision: 'APPROVE' | 'REJECT') {
  const id = String(c?.confirmationId || '')
  if (!id || decidingId.value) return
  const label = c?.title || confirmationTypeLabel(c?.confirmationType)
  if (decision === 'REJECT' && !window.confirm(t('cal.rejectConfirm', { label }))) return
  decidingId.value = id
  try {
    await api.post(`/confirmations/${encodeURIComponent(id)}/decisions`, { decision, version: Number(c?.version ?? 0) }, true)
    toast(decision === 'APPROVE' ? t('cal.approvedRunning') : t('cal.rejected'))
    await loadConfirmations()
    emit('calendar-changed')
    if (decision === 'APPROVE') void loadWork()
  } catch {
    /* 版本冲突 A0430 / 已过期等由拦截器提示 */
  } finally {
    decidingId.value = ''
  }
}

/** 勾选待办：TODO/DOING → DONE，DONE/CANCELLED → TODO */
async function toggleWork(w: any) {
  const target = w.status === 'DONE' || w.status === 'CANCELLED' ? 'TODO' : 'DONE'
  try {
    await api.put(
      `/work_items/${w.workItemId}/status`,
      { status: target, version: Number(w.version ?? 0), comment: t('cal.toggleStatusComment') },
      true,
    )
    toast(target === 'DONE' ? t('cal.doneToast', { title: w.title }) : t('cal.reopenedToast', { title: w.title }))
    await loadWork()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function createItem() {
  const title = newItem.title.trim()
  if (!title) return toast(t('cal.titleRequired'))
  try {
    const payload: Record<string, any> = { title, priority: newItem.priority }
    if (newItem.description.trim()) payload.description = newItem.description.trim()
    if (newItem.dueTime) payload.dueTime = localToGmt(newItem.dueTime, '23:59')
    const d = await api.post('/work_items', payload, true)
    toast(t('cal.itemCreated', { suffix: d?.workItemId ? t('common.withId', { id: d.workItemId }) : '' }))
    newItem.title = ''
    newItem.description = ''
    newItem.dueTime = ''
    await loadWork()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function extractItems() {
  if (!extractText.value.trim()) return toast(t('cal.extractRequired'))
  try {
    const d = await api.post('/work_item_extractions', { sourceType: 'TEXT', text: extractText.value.trim() }, true)
    toast(t('cal.extractAccepted', { suffix: d?.taskId ? t('common.withId', { id: d.taskId }) : '' }))
    extractText.value = ''
    showExtract.value = false
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function onWorkItemChanged() {
  await Promise.all([loadWork(), loadConfirmations()])
}

defineExpose({ refresh: loadAll, openTab })

function onVisibilityChange() {
  if (!document.hidden) void loadConfirmations(true)
}

onMounted(() => {
  void loadAll()
  // 每 5 秒静默拉取一次待确认，被邀请人无需手动刷新即可收到日程邀请
  pollTimer = window.setInterval(() => {
    if (document.hidden) return
    void loadConfirmations(true)
  }, 5000)
  document.addEventListener('visibilitychange', onVisibilityChange)
})

onBeforeUnmount(() => {
  if (pollTimer) window.clearInterval(pollTimer)
  document.removeEventListener('visibilitychange', onVisibilityChange)
})
</script>

<template>
  <div class="card card-pad reminder-panel">
    <div class="card-title">
      {{ t('cal.remTitle') }}
      <span class="more" @click="loadAll">{{ confirmLoading || workLoading ? t('common.refreshing') : t('common.refresh') }}</span>
    </div>

    <div class="rem-tabs">
      <button type="button" class="rem-tab" :class="{ active: activeTab === 'confirm' }" @click="activeTab = 'confirm'">
        {{ t('cal.tabConfirm') }}<span v-if="confirmations.length" class="rem-count">{{ confirmations.length }}</span>
      </button>
      <button type="button" class="rem-tab" :class="{ active: activeTab === 'work' }" @click="activeTab = 'work'">
        {{ t('cal.tabMine') }}<span v-if="workItems.length" class="rem-count">{{ workItems.length }}</span>
      </button>
    </div>

    <!-- 待我确认 -->
    <div v-if="activeTab === 'confirm'" class="rem-body">
      <div v-if="confirmLoading && !confirmations.length" class="empty-hint" style="padding: 20px 0">{{ t('common.loading') }}</div>
      <div v-else-if="confirmError" class="rem-error">
        {{ t('cal.confirmLoadFailed') }}
        <button class="btn btn-ghost btn-sm" @click="loadConfirmations()">{{ t('common.retry') }}</button>
      </div>
      <div v-else-if="!confirmations.length" class="empty-hint" style="padding: 20px 0">{{ t('cal.noConfirmations') }}</div>
      <template v-else>
        <div v-for="c in confirmations" :key="c.confirmationId" class="rem-item">
          <div class="rem-title">{{ c.title || confirmationTypeLabel(c.confirmationType) }}</div>
          <div class="rem-meta">
            <span class="tag tag-orange">{{ confirmationTypeLabel(c.confirmationType) }}</span>
            <span>{{ t('cal.expiresAt', { time: c.expiresAt ? formatGmtLocal(c.expiresAt) : '—' }) }}</span>
          </div>
          <div v-if="c.payloadSummary || c.summary" class="rem-desc">{{ c.payloadSummary || c.summary }}</div>
          <div class="rem-actions">
            <button class="btn btn-primary btn-sm" :disabled="decidingId === String(c.confirmationId)" @click="decide(c, 'APPROVE')">
              {{ decidingId === String(c.confirmationId) ? t('common.submitting') : (c.confirmationType === 'CALENDAR_INVITE' ? t('cal.accept') : t('cal.approve')) }}
            </button>
            <button class="btn btn-ghost btn-sm" :disabled="decidingId === String(c.confirmationId)" @click="decide(c, 'REJECT')">
              {{ t('cal.reject') }}
            </button>
          </div>
        </div>
      </template>
      <div class="rem-footnote">{{ t('cal.confirmFootnote') }}</div>
    </div>

    <!-- 我的待办 -->
    <div v-else class="rem-body">
      <div v-if="board?.summary" class="work-summary">
        <div>{{ t('cal.summaryLine', { total: board.summary.total ?? 0, today: board.summary.dueTodayCount ?? 0, overdue: board.summary.overdueCount ?? 0, weekDone: board.summary.doneThisWeekCount ?? 0 }) }}</div>
      </div>
      <div v-if="canManageWork" class="work-actions">
        <button type="button" class="btn btn-ghost btn-sm" @click="showExtract = !showExtract">{{ t('cal.extractFrom') }}</button>
      </div>

      <!-- 添加待办：固定展示 -->
      <div v-if="canManageWork" class="mini-form add-todo-form">
        <div class="form-item">
          <label>{{ t('common.title') }}</label>
          <input v-model="newItem.title" maxlength="120" :placeholder="t('cal.todoTitlePh')" @keyup.enter="createItem" />
        </div>
        <div class="form-item">
          <label>{{ t('common.description') }} <span class="tag priority-tag" :class="priorityClass(newItem.priority)">{{ priorityLabel(newItem.priority) }}</span></label>
          <input v-model="newItem.description" maxlength="2000" :placeholder="t('cal.todoDescPh')" />
        </div>
        <div class="form-row" style="margin-bottom: 8px">
          <div class="form-item">
            <label>{{ t('common.priority') }}</label>
            <select v-model="newItem.priority">
              <option value="LOW">{{ t('labels.priLow') }}</option>
              <option value="MEDIUM">{{ t('labels.priMedium') }}</option>
              <option value="HIGH">{{ t('labels.priHigh') }}</option>
              <option value="URGENT">{{ t('labels.priUrgent') }}</option>
            </select>
          </div>
          <div class="form-item">
            <label>{{ t('cal.dueDateLabel') }}</label>
            <input v-model="newItem.dueTime" type="date" />
          </div>
        </div>
        <div class="mini-form-actions">
          <button class="btn btn-primary btn-sm" @click="createItem">{{ t('cal.addTodoBtn') }}</button>
        </div>
      </div>

      <div v-if="showExtract" class="mini-form">
        <div class="form-item">
          <label>{{ t('cal.extractLabel') }}</label>
          <textarea v-model="extractText" class="chat-input" style="width: 100%; min-height: 54px; padding: 8px 10px" :placeholder="t('cal.extractPh')"></textarea>
        </div>
        <div class="mini-form-actions">
          <button class="btn btn-primary btn-sm" @click="extractItems">{{ t('cal.extractBtn') }}</button>
          <button class="btn btn-ghost btn-sm" @click="showExtract = false">{{ t('common.cancel') }}</button>
        </div>
      </div>

      <div v-if="workLoading && !workItems.length" class="empty-hint" style="padding: 20px 0">{{ t('common.loading') }}</div>
      <div v-else-if="workError" class="rem-error">
        {{ t('cal.workLoadFailed') }}
        <button class="btn btn-ghost btn-sm" @click="loadWork">{{ t('common.retry') }}</button>
      </div>
      <div v-else-if="!workItems.length" class="empty-hint" style="padding: 20px 0">{{ t('cal.noTodos') }}</div>
      <template v-else>
        <div class="rem-sub-title">{{ t('cal.myTodosTitle') }}<span v-if="workItems.length" class="rem-sub-count">{{ workItems.length }}</span></div>
        <div v-for="w in workItems" :key="w.workItemId" class="rem-work-item" :class="priorityClass(w.priority)">
          <div
            class="todo-check"
            :class="{ done: w.status === 'DONE' || w.status === 'CANCELLED' }"
            :title="canManageWork ? (w.status === 'DONE' ? t('cal.reopen') : t('cal.markDone')) : ''"
            @click="canManageWork && toggleWork(w)"
          >
            {{ w.status === 'DONE' ? '✓' : '' }}
          </div>
          <div class="rem-work-main rem-work-clickable" @click="activeWorkItemId = String(w.workItemId)">
            <div class="rem-work-title" :class="{ done: w.status === 'DONE' }">{{ w.title || t('cal.unnamedTodo') }}</div>
            <div class="rem-work-meta">
              <span class="tag" :class="sourceTypeClass(w.sourceType)">{{ sourceTypeLabel(w.sourceType) }}</span>
              <span class="tag priority-tag" :class="priorityClass(w.priority)">{{ priorityLabel(w.priority) }}</span>
              <span class="tag" :class="workStatusClass(w.status)">{{ workStatusLabel(w.status) }}</span>
            </div>
            <div class="rem-work-meta">
              <span>{{ t('cal.duePrefix', { time: w.dueTime ? formatGmtDate(w.dueTime) : t('cal.tbd') }) }}</span>
              <span>{{ workSyncLabel(w.syncStatus) }}</span>
            </div>
          </div>
          <button type="button" class="btn btn-ghost btn-sm" @click="activeWorkItemId = String(w.workItemId)">{{ t('cal.details') }}</button>
        </div>
      </template>
      <div class="rem-footnote">{{ t('cal.remFootnote') }}</div>
    </div>

    <WorkItemDrawer
      v-if="activeWorkItemId"
      :work-item-id="activeWorkItemId"
      @close="activeWorkItemId = ''"
      @changed="onWorkItemChanged"
    />
  </div>
</template>
