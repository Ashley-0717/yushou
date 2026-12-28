<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import WorkItemDrawer from './WorkItemDrawer.vue'
import { toast } from '../../composables/useToast'
import { api } from '../../api/http'
import { formatGmtLocal, localInputToGmt } from '../../utils/date'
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
const showCreate = ref(false)
const showExtract = ref(false)
const newItem = reactive({ title: '', priority: 'MEDIUM', dueTime: '' })
const extractText = ref('')

async function loadConfirmations() {
  confirmLoading.value = true
  confirmError.value = false
  try {
    const d = await api.get('/confirmations', { status: 'PENDING', pageSize: 100 })
    confirmations.value = d?.list || []
  } catch {
    confirmError.value = true
    confirmations.value = []
  } finally {
    confirmLoading.value = false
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
  if (decision === 'REJECT' && !window.confirm(`确定拒绝「${label}」吗？`)) return
  decidingId.value = id
  try {
    await api.post(`/confirmations/${encodeURIComponent(id)}/decisions`, { decision, version: Number(c?.version ?? 0) }, true)
    toast(decision === 'APPROVE' ? '已批准，正在执行' : '已拒绝')
    await loadConfirmations()
    if (decision === 'APPROVE') {
      emit('calendar-changed')
      void loadWork()
    }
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
      { status: target, version: Number(w.version ?? 0), comment: '通过日程管理待办列表更新状态' },
      true,
    )
    toast(target === 'DONE' ? `已完成：${w.title}` : `已恢复：${w.title}`)
    await loadWork()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function createItem() {
  const title = newItem.title.trim()
  if (!title) return toast('请填写待办标题')
  try {
    const payload: Record<string, any> = { title, priority: newItem.priority }
    if (newItem.dueTime) payload.dueTime = localInputToGmt(newItem.dueTime)
    const d = await api.post('/work_items', payload, true)
    toast(`待办已创建${d?.workItemId ? `：${d.workItemId}` : ''}`)
    newItem.title = ''
    newItem.dueTime = ''
    showCreate.value = false
    await loadWork()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function extractItems() {
  if (!extractText.value.trim()) return toast('请填写待提取内容')
  try {
    const d = await api.post('/work_item_extractions', { sourceType: 'TEXT', text: extractText.value.trim() }, true)
    toast(`提取任务已受理${d?.taskId ? `：${d.taskId}` : ''}，可在任务中心查看结果`)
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

onMounted(() => {
  void loadAll()
})
</script>

<template>
  <div class="card card-pad reminder-panel">
    <div class="card-title">
      提醒与待确认
      <span class="more" @click="loadAll">{{ confirmLoading || workLoading ? '刷新中…' : '↻ 刷新' }}</span>
    </div>

    <div class="rem-tabs">
      <button type="button" class="rem-tab" :class="{ active: activeTab === 'confirm' }" @click="activeTab = 'confirm'">
        待我确认<span v-if="confirmations.length" class="rem-count">{{ confirmations.length }}</span>
      </button>
      <button type="button" class="rem-tab" :class="{ active: activeTab === 'work' }" @click="activeTab = 'work'">
        我的待办<span v-if="workItems.length" class="rem-count">{{ workItems.length }}</span>
      </button>
    </div>

    <!-- 待我确认 -->
    <div v-if="activeTab === 'confirm'" class="rem-body">
      <div v-if="confirmLoading && !confirmations.length" class="empty-hint" style="padding: 20px 0">加载中…</div>
      <div v-else-if="confirmError" class="rem-error">
        待确认事项加载失败
        <button class="btn btn-ghost btn-sm" @click="loadConfirmations">重试</button>
      </div>
      <div v-else-if="!confirmations.length" class="empty-hint" style="padding: 20px 0">暂无待确认事项</div>
      <template v-else>
        <div v-for="c in confirmations" :key="c.confirmationId" class="rem-item">
          <div class="rem-title">{{ c.title || confirmationTypeLabel(c.confirmationType) }}</div>
          <div class="rem-meta">
            <span class="tag tag-orange">{{ confirmationTypeLabel(c.confirmationType) }}</span>
            <span>过期 {{ c.expiresAt ? formatGmtLocal(c.expiresAt) : '—' }}</span>
          </div>
          <div v-if="c.payloadSummary || c.summary" class="rem-desc">{{ c.payloadSummary || c.summary }}</div>
          <div class="rem-actions">
            <button class="btn btn-primary btn-sm" :disabled="decidingId === String(c.confirmationId)" @click="decide(c, 'APPROVE')">
              {{ decidingId === String(c.confirmationId) ? '提交中…' : (c.confirmationType === 'CALENDAR_INVITE' ? '接受' : '批准') }}
            </button>
            <button class="btn btn-ghost btn-sm" :disabled="decidingId === String(c.confirmationId)" @click="decide(c, 'REJECT')">
              拒绝
            </button>
          </div>
        </div>
      </template>
      <div class="rem-footnote">日程创建 / 改期 / 取消、待办同步、纪要分发等均在此确认后生效。</div>
    </div>

    <!-- 我的待办 -->
    <div v-else class="rem-body">
      <div v-if="board?.summary" class="work-summary">
        <div>共 {{ board.summary.total ?? 0 }} 项 · 今日到期 {{ board.summary.dueTodayCount ?? 0 }} · 逾期 {{ board.summary.overdueCount ?? 0 }} · 本周完成 {{ board.summary.doneThisWeekCount ?? 0 }}</div>
      </div>
      <div class="work-actions">
        <button type="button" class="btn btn-primary btn-sm" @click="showCreate = !showCreate; showExtract = false">＋ 新建待办</button>
        <button type="button" class="btn btn-ghost btn-sm" @click="showExtract = !showExtract; showCreate = false">从内容提取</button>
      </div>

      <div v-if="showCreate" class="mini-form">
        <div class="form-item">
          <label>标题</label>
          <input v-model="newItem.title" maxlength="120" placeholder="待办标题" />
        </div>
        <div class="form-row" style="margin-bottom: 8px">
          <div class="form-item">
            <label>优先级</label>
            <select v-model="newItem.priority">
              <option value="LOW">低</option>
              <option value="MEDIUM">中</option>
              <option value="HIGH">高</option>
              <option value="URGENT">紧急</option>
            </select>
          </div>
          <div class="form-item">
            <label>截止时间</label>
            <input v-model="newItem.dueTime" type="datetime-local" />
          </div>
        </div>
        <div class="mini-form-actions">
          <button class="btn btn-primary btn-sm" @click="createItem">创建</button>
          <button class="btn btn-ghost btn-sm" @click="showCreate = false">取消</button>
        </div>
      </div>

      <div v-if="showExtract" class="mini-form">
        <div class="form-item">
          <label>粘贴会议纪要或对话文本，自动提取待办</label>
          <textarea v-model="extractText" class="chat-input" style="width: 100%; min-height: 54px; padding: 8px 10px" placeholder="粘贴文本内容…"></textarea>
        </div>
        <div class="mini-form-actions">
          <button class="btn btn-primary btn-sm" @click="extractItems">提取待办</button>
          <button class="btn btn-ghost btn-sm" @click="showExtract = false">取消</button>
        </div>
      </div>

      <div v-if="workLoading && !workItems.length" class="empty-hint" style="padding: 20px 0">加载中…</div>
      <div v-else-if="workError" class="rem-error">
        待办加载失败
        <button class="btn btn-ghost btn-sm" @click="loadWork">重试</button>
      </div>
      <div v-else-if="!workItems.length" class="empty-hint" style="padding: 20px 0">暂无待办</div>
      <template v-else>
        <div v-for="w in workItems" :key="w.workItemId" class="rem-work-item">
          <div
            class="todo-check"
            :class="{ done: w.status === 'DONE' || w.status === 'CANCELLED' }"
            :title="w.status === 'DONE' ? '重新打开' : '标记完成'"
            @click="toggleWork(w)"
          >
            {{ w.status === 'DONE' ? '✓' : '' }}
          </div>
          <div class="rem-work-main">
            <div class="rem-work-title" :class="{ done: w.status === 'DONE' }">{{ w.title || '未命名待办' }}</div>
            <div class="rem-work-meta">
              <span class="tag" :class="sourceTypeClass(w.sourceType)">{{ sourceTypeLabel(w.sourceType) }}</span>
              <span class="tag priority-tag" :class="priorityClass(w.priority)">{{ priorityLabel(w.priority) }}</span>
              <span class="tag" :class="workStatusClass(w.status)">{{ workStatusLabel(w.status) }}</span>
            </div>
            <div class="rem-work-meta">
              <span>截止 {{ w.dueTime ? formatGmtLocal(w.dueTime) : '待定' }}</span>
              <span>{{ workSyncLabel(w.syncStatus) }}</span>
            </div>
          </div>
          <button type="button" class="btn btn-ghost btn-sm" @click="activeWorkItemId = String(w.workItemId)">详情</button>
        </div>
      </template>
      <div class="rem-footnote">通知消息请在右上角 🔔 查看；待办同步飞书的确认单会出现在「待我确认」。</div>
    </div>

    <WorkItemDrawer
      v-if="activeWorkItemId"
      :work-item-id="activeWorkItemId"
      @close="activeWorkItemId = ''"
      @changed="onWorkItemChanged"
    />
  </div>
</template>
