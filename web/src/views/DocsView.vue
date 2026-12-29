<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'
import { t } from '../i18n'
import { triggerDownload } from '../utils/download'
import { formatLocalTime } from '../utils/time'

interface DocRow {
  documentId: string
  name: string
  fileId: string
  fileType: string
  sizeBytes: number
  sensitivityLevel: string
  parseStatus: string
  indexStatus: string
  chunkCount: number
  pageCount: number
  kbIds: string[]
  ownerName: string
  version: number
  updatedAt: string
  createdAt: string
  hasSummary: boolean
  summaryGenerating: boolean
  deletePending: boolean
}
interface Citation {
  index?: number
  documentId?: string
  documentName?: string
  pageNo?: number
  sectionPath?: string
  quote?: string
}
type SummaryStatus = 'IDLE' | 'RUNNING' | 'DONE' | 'FAILED' | 'TIMEOUT' | 'LOAD_FAILED'
interface AiSummaryState {
  status: SummaryStatus
  taskId: string
  text: string
  citations: Citation[]
  focus: string
  updatedAt: string
  error: string
}
interface PollHandle {
  taskId: string
  cancelled: boolean
  timer: ReturnType<typeof setTimeout> | null
  wake: (() => void) | null
}

const PAGE_SIZES = [10, 20, 50]
const MAX_UPLOAD_BYTES = 200 * 1024 * 1024
const ACCEPT = '.pdf,.doc,.docx,.ppt,.pptx,.xls,.xlsx,.txt,.md,.png,.jpg,.jpeg,.webp'
const ALLOWED_EXT = ['pdf', 'doc', 'docx', 'ppt', 'pptx', 'xls', 'xlsx', 'txt', 'md', 'png', 'jpg', 'jpeg', 'webp']
const POLL_INITIAL_MS = 1500
const POLL_MAX_MS = 5000
const POLL_DEADLINE_MS = 5 * 60 * 1000

const docs = ref<DocRow[]>([])
const loading = ref(false)
const loadError = ref('')
const live = ref(false)
let listSeq = 0

// 8.2 列表筛选与分页
const keyword = ref('')
const fileTypeFilter = ref('')
const sensitivityFilter = ref('')
const sortBy = ref<'createdAt' | 'updatedAt' | 'name'>('createdAt')
const sortOrder = ref<'ASC' | 'DESC'>('DESC')
const pageNum = ref(1)
const pageSize = ref(10)
const total = ref(0)
const pages = ref(0)

// 8.1 上传：先选择文件并显示在表单最前，填写名称/密级/知识库后点击「上传」才提交
const fileInput = ref<HTMLInputElement | null>(null)
const pendingFile = ref<File | null>(null)
const sensitivity = ref('L2')
const uploadKbId = ref('')
const uploadName = ref('')
const uploading = ref(false)
const uploadPercent = ref(0)
const dragOver = ref(false)
const highlightId = ref('')
let highlightTimer: ReturnType<typeof setTimeout> | null = null

// 知识库下拉（上传目标）
const kbOptions = ref<{ kbId: string; name: string; ownerId: string }[]>([])
const me = ref<{ userId: string; permissions: string[] }>({ userId: '', permissions: [] })
const canUpload = computed(() => me.value.permissions.includes('document:upload'))
const canRead = computed(() => me.value.permissions.includes('document:read'))
const canProcess = computed(() => me.value.permissions.includes('document:process'))
const manageableKbs = computed(() => {
  const canManage = me.value.permissions.includes('kb:manage')
  return kbOptions.value.filter((k) => canManage || k.ownerId === me.value.userId)
})

// 勾选与批量操作
const selectedIds = ref<string[]>([])

// 文档详情弹窗（基础信息 + AI 摘要页签；不展示解析内容）
const detailTarget = ref<DocRow | null>(null)
const detailData = computed<DocRow | null>(() => detailTarget.value)
const detailTab = ref<'basic' | 'summary'>('basic')
const detailCard = ref<HTMLElement | null>(null)

// 8.6 AI 摘要：按文档缓存生成状态与结果
const summaryFocus = ref('')
const summarySubmitting = ref(false)
const summaries = ref<Record<string, AiSummaryState>>({})
const pollHandles = new Map<string, PollHandle>()

// 8.4 删除确认单（单条 / 批量共用）
const deleteTargets = ref<DocRow[]>([])
const deleting = ref(false)
const deleteCard = ref<HTMLElement | null>(null)

const isBatchDelete = computed(() => deleteTargets.value.length > 1)
const isDetailSummaryRunning = computed(() => activeSummary.value?.status === 'RUNNING')
const selectableDocs = computed(() => docs.value.filter((d) => d.documentId && !d.deletePending))
const activeSummary = computed<AiSummaryState | null>(() => {
  const id = detailTarget.value?.documentId
  return id ? summaries.value[id] || null : null
})
const detailKbNames = computed(() => {
  const d = detailData.value
  if (!d || !d.kbIds.length) return t('doc.noKb')
  return d.kbIds
    .map((id) => kbOptions.value.find((k) => k.kbId === id)?.name || id)
    .join('、')
})

function sensLabel(level: string): string {
  switch ((level || '').toUpperCase()) {
    case 'L1':
      return t('doc.sensL1')
    case 'L2':
      return t('doc.sensL2')
    case 'L3':
      return t('doc.sensL3')
    default:
      return level || '—'
  }
}

function sensClass(level: string): string {
  switch ((level || '').toUpperCase()) {
    case 'L1':
      return 'tag-green'
    case 'L3':
      return 'tag-red'
    default:
      return 'tag-blue'
  }
}

function parseStatusLabel(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'PARSING':
      return t('doc.parseParsing')
    case 'PARSED':
      return t('doc.parseParsed')
    case 'FAILED':
      return t('doc.parseFailed')
    default:
      return status || '—'
  }
}

function indexStatusLabel(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'INDEXED':
      return t('doc.idxIndexed')
    case 'INDEXING':
      return t('doc.idxIndexing')
    case 'NOT_INDEXED':
      return t('doc.idxNotIndexed')
    case 'INDEX_FAILED':
    case 'FAILED':
      return t('doc.idxFailed')
    case 'REMOVING':
      return t('doc.idxRemoving')
    default:
      return status || '—'
  }
}

/** 状态色：ok 完成 / run 进行中 / err 失败 / warn 过渡 / idle 未开始 */
function parseTone(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'PARSED':
      return 'ok'
    case 'PARSING':
      return 'run'
    case 'FAILED':
      return 'err'
    default:
      return 'idle'
  }
}

function indexTone(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'INDEXED':
      return 'ok'
    case 'INDEXING':
      return 'run'
    case 'INDEX_FAILED':
    case 'FAILED':
      return 'err'
    case 'REMOVING':
      return 'warn'
    default:
      return 'idle'
  }
}

/** 待上传文件徽章：按扩展名映射到与文档列表一致的文件图标风格 */
function extOf(name: string): string {
  return (name.split('.').pop() || '').toLowerCase()
}

function pendingTone(file: File | null): string {
  const ext = file ? extOf(file.name) : ''
  if (ext === 'doc' || ext === 'docx') return 'word'
  if (ext === 'xls' || ext === 'xlsx' || ext === 'csv') return 'excel'
  if (ext === 'ppt' || ext === 'pptx') return 'ppt'
  if (ext === 'pdf') return 'pdf'
  if (ext === 'md') return 'md'
  if (ext === 'txt') return 'txt'
  if (['png', 'jpg', 'jpeg', 'webp'].includes(ext)) return 'image'
  return 'other'
}

function pendingBadge(file: File | null): string {
  switch (pendingTone(file)) {
    case 'word':
      return 'W'
    case 'excel':
      return 'X'
    case 'ppt':
      return 'P'
    case 'pdf':
      return 'PDF'
    case 'md':
      return 'MD'
    case 'txt':
      return 'TXT'
    case 'image':
      return 'IMG'
    default:
      return 'DOC'
  }
}

/** 复制文本（优先 Clipboard API，失败回退 textarea） */
async function copyText(text: string): Promise<boolean> {
  if (!text) return false
  try {
    await navigator.clipboard.writeText(text)
    return true
  } catch {
    const ta = document.createElement('textarea')
    ta.value = text
    ta.style.position = 'fixed'
    ta.style.opacity = '0'
    document.body.appendChild(ta)
    ta.select()
    try {
      return document.execCommand('copy')
    } catch {
      return false
    } finally {
      ta.remove()
    }
  }
}

function fmtSize(bytes: number): string {
  if (!bytes || bytes <= 0) return '0 B'
  if (bytes >= 1024 * 1024 * 1024) return `${(bytes / 1024 / 1024 / 1024).toFixed(2)} GB`
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${bytes} B`
}

/** 后端时间为 UTC，统一转换为浏览器本地时区展示到分钟 */
function fmtTime(value: string): string {
  return formatLocalTime(value)
}

function fileTone(row: DocRow): string {
  const type = (row.fileType || '').toUpperCase()
  if (type === 'DOC' || type === 'DOCX') return 'word'
  if (type === 'XLS' || type === 'XLSX' || type === 'CSV') return 'excel'
  if (type === 'PPT' || type === 'PPTX') return 'ppt'
  if (type === 'PDF') return 'pdf'
  if (type === 'MD') return 'md'
  if (type === 'TXT') return 'txt'
  if (type === 'IMAGE' || type === 'PNG' || type === 'JPG' || type === 'JPEG' || type === 'WEBP') return 'image'
  return 'other'
}

function fileBadge(row: DocRow): string {
  switch (fileTone(row)) {
    case 'word':
      return 'W'
    case 'excel':
      return 'X'
    case 'ppt':
      return 'P'
    case 'pdf':
      return 'PDF'
    case 'md':
      return 'MD'
    case 'txt':
      return 'TXT'
    case 'image':
      return 'IMG'
    default:
      return 'DOC'
  }
}

function toRow(x: any): DocRow {
  return {
    documentId: String(x?.documentId || ''),
    name: x?.name || x?.fileName || x?.title || t('doc.unnamedDoc'),
    fileId: String(x?.fileId || ''),
    fileType: x?.fileType || x?.docType || '—',
    sizeBytes: Number(x?.sizeBytes || 0),
    sensitivityLevel: x?.sensitivityLevel || 'L2',
    parseStatus: String(x?.parseStatus || ''),
    indexStatus: String(x?.indexStatus || ''),
    chunkCount: Number(x?.chunkCount || 0),
    pageCount: Number(x?.pageCount || 0),
    kbIds: Array.isArray(x?.kbIds) ? x.kbIds.map(String) : [],
    ownerName: x?.ownerName || '—',
    version: Number(x?.version || 0),
    updatedAt: x?.updatedAt || '',
    createdAt: x?.createdAt || '',
    hasSummary: Boolean(x?.hasSummary),
    summaryGenerating: Boolean(x?.summaryGenerating),
    deletePending: Boolean(x?.deletePending),
  }
}

function clearSelection() {
  selectedIds.value = []
}

function isSelected(documentId: string): boolean {
  return selectedIds.value.includes(documentId)
}

function toggleSelect(documentId: string, checked: boolean) {
  if (!documentId) return
  if (checked) {
    if (!isSelected(documentId)) selectedIds.value = [...selectedIds.value, documentId]
  } else {
    selectedIds.value = selectedIds.value.filter((id) => id !== documentId)
  }
}

const allSelectedOnPage = computed(() => {
  const ids = selectableDocs.value.map((d) => d.documentId)
  return ids.length > 0 && ids.every((id) => selectedIds.value.includes(id))
})

function toggleSelectAll(checked: boolean) {
  if (checked) {
    selectedIds.value = selectableDocs.value.map((d) => d.documentId)
  } else {
    clearSelection()
  }
}

function onSelectAllChange(e: Event) {
  toggleSelectAll((e.target as HTMLInputElement).checked)
}

function onRowCheckChange(documentId: string, e: Event) {
  toggleSelect(documentId, (e.target as HTMLInputElement).checked)
}

async function loadKbOptions() {
  // 两个请求相互独立：知识库列表失败（如缺少 kb:read）不能连带 me 权限一起丢失
  const [kbRes, meRes] = await Promise.allSettled([
    api.get('/knowledge_bases', { pageNum: 1, pageSize: 100 }),
    api.get('/auth/me'),
  ])
  if (kbRes.status === 'fulfilled') {
    const kbPage = kbRes.value
    kbOptions.value = (kbPage?.list || []).map((k: any) => ({
      kbId: String(k.kbId || ''),
      name: k.name || t('kb.unnamedKb'),
      ownerId: String(k.ownerId || ''),
    }))
  }
  if (meRes.status === 'fulfilled') {
    const u = meRes.value?.user || {}
    me.value = {
      userId: String(u.userId || ''),
      permissions: Array.isArray(u.permissions) ? u.permissions : [],
    }
  }
}

/** 8.2 查询我的文档 GET /api/documents（关键字/类型/解析/密级/知识库筛选 + 分页排序） */
async function load() {
  // 请求序号：新请求总是覆盖旧请求，避免加载中触发的搜索/翻页被静默丢弃
  const seq = ++listSeq
  loading.value = true
  loadError.value = ''
  try {
    const params: Record<string, any> = {
      pageNum: pageNum.value,
      pageSize: pageSize.value,
      sortBy: sortBy.value,
      sortOrder: sortOrder.value,
    }
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    if (fileTypeFilter.value) params.fileType = fileTypeFilter.value
    if (sensitivityFilter.value) params.sensitivityLevel = sensitivityFilter.value
    const d = await api.get('/documents', params)
    if (seq !== listSeq) return
    docs.value = (d?.list || []).map(toRow)
    total.value = Number(d?.total || 0)
    pages.value = Number(d?.pages || 0)
    const respPage = Number(d?.pageNum || 0)
    if (respPage > 0 && respPage !== pageNum.value) pageNum.value = respPage
    live.value = true
    clearSelection()
  } catch {
    if (seq !== listSeq) return
    live.value = false
    docs.value = []
    total.value = 0
    pages.value = 0
    clearSelection()
    loadError.value = t('doc.listLoadFailed')
  } finally {
    if (seq === listSeq) loading.value = false
  }
}

function search() {
  pageNum.value = 1
  void load()
}

function resetFilters() {
  keyword.value = ''
  fileTypeFilter.value = ''
  sensitivityFilter.value = ''
  sortBy.value = 'createdAt'
  sortOrder.value = 'DESC'
  pageNum.value = 1
  void load()
}

function goPage(p: number) {
  if (p < 1 || p > pages.value || p === pageNum.value) return
  pageNum.value = p
  void load()
}

function changePageSize() {
  pageNum.value = 1
  void load()
}

function toggleSort(field: 'createdAt' | 'name') {
  if (sortBy.value === field) {
    sortOrder.value = sortOrder.value === 'ASC' ? 'DESC' : 'ASC'
  } else {
    sortBy.value = field
    sortOrder.value = field === 'name' ? 'ASC' : 'DESC'
  }
  search()
}

/** 下拉切换排序字段时重置该字段的常见方向（名称升序，时间倒序） */
function changeSortField() {
  sortOrder.value = sortBy.value === 'name' ? 'ASC' : 'DESC'
  search()
}

function sortIndicator(field: string): string {
  if (sortBy.value !== field) return '↕'
  return sortOrder.value === 'ASC' ? '▲' : '▼'
}

// ------------------------------------------------------------------ 文档详情与摘要

function emptyState(status: SummaryStatus = 'IDLE', extra?: Partial<AiSummaryState>): AiSummaryState {
  return {
    status,
    taskId: '',
    text: '',
    citations: [],
    focus: '',
    updatedAt: '',
    error: '',
    ...(extra || {}),
  }
}

function stopPolling(documentId: string) {
  const handle = pollHandles.get(documentId)
  if (!handle) return
  handle.cancelled = true
  if (handle.timer) clearTimeout(handle.timer)
  if (handle.wake) handle.wake()
  pollHandles.delete(documentId)
}

function waitPoll(handle: PollHandle, ms: number): Promise<void> {
  return new Promise((resolve) => {
    if (handle.cancelled) {
      resolve()
      return
    }
    handle.wake = resolve
    handle.timer = setTimeout(() => {
      handle.wake = null
      resolve()
    }, ms)
  })
}

/** 8.6 最新摘要 GET /api/documents/{documentId}/summaries/latest；失败时置为可重试错误态 */
async function fetchLatestSummary(documentId: string, focusOverride?: string): Promise<boolean> {
  try {
    const r = await api.get(`/documents/${encodeURIComponent(documentId)}/summaries/latest`)
    applyLatest(documentId, r, focusOverride)
    return true
  } catch {
    const cur = summaries.value[documentId]
    if (!cur || cur.status === 'IDLE') {
      summaries.value[documentId] = emptyState('LOAD_FAILED', { error: t('doc.summaryLoadFailed') })
    }
    return false
  }
}

function applyTaskSuccess(documentId: string, taskId: string, focus: string, task: any) {
  const refs = task?.outputRefs || {}
  const state = emptyState('DONE', {
    taskId,
    text: String(refs.summary || task?.resultSummary || ''),
    citations: Array.isArray(refs.citations) ? refs.citations : [],
    focus,
    updatedAt: String(task?.finishedAt || task?.updatedAt || ''),
  })
  summaries.value[documentId] = state
  const row = docs.value.find((d) => d.documentId === documentId)
  if (row) {
    row.hasSummary = Boolean(state.text)
    row.summaryGenerating = false
  }
}

function applyLatest(documentId: string, r: any, focusOverride?: string) {
  const has = Boolean(r?.hasSummary)
  const generatingTaskId = Boolean(r?.generating) ? String(r?.generatingTaskId || '') : ''
  const prev = summaries.value[documentId]
  const row = docs.value.find((d) => d.documentId === documentId)
  if (generatingTaskId) {
    const state = emptyState('RUNNING', {
      taskId: generatingTaskId,
      text: has ? String(r?.summary || '') : '',
      citations: has && Array.isArray(r?.citations) ? r.citations : [],
      focus: focusOverride !== undefined ? focusOverride : String(prev?.focus || r?.focus || ''),
      updatedAt: String(r?.updatedAt || ''),
    })
    summaries.value[documentId] = state
    if (detailTarget.value?.documentId === documentId) summaryFocus.value = state.focus
    if (row) {
      row.hasSummary = has
      row.summaryGenerating = true
    }
    void pollSummary(documentId, generatingTaskId, state.focus)
    return
  }
  if (has) {
    const state = emptyState('DONE', {
      taskId: String(r?.taskId || ''),
      text: String(r?.summary || ''),
      citations: Array.isArray(r?.citations) ? r.citations : [],
      focus: String(r?.focus || ''),
      updatedAt: String(r?.updatedAt || ''),
    })
    summaries.value[documentId] = state
    if (detailTarget.value?.documentId === documentId) summaryFocus.value = state.focus
    if (row) {
      row.hasSummary = true
      row.summaryGenerating = false
    }
    return
  }
  if (row) {
    row.hasSummary = false
    row.summaryGenerating = false
  }
  if (prev && prev.status === 'FAILED') return
  if (prev && prev.status === 'TIMEOUT') {
    summaries.value[documentId] = emptyState('FAILED', {
      taskId: prev.taskId,
      focus: prev.focus,
      error: t('doc.summaryFailed'),
    })
    return
  }
  summaries.value[documentId] = emptyState('IDLE', {
    focus: focusOverride !== undefined ? focusOverride : String(prev?.focus || ''),
  })
}

async function loadLatestSummary(documentId: string, opts?: { force?: boolean }) {
  if (!documentId) return
  const cur = summaries.value[documentId]
  if (cur?.status === 'RUNNING' && !opts?.force) {
    if (cur.taskId && !pollHandles.has(documentId)) void pollSummary(documentId, cur.taskId, cur.focus)
    return
  }
  await fetchLatestSummary(documentId)
}

function openDetail(row: DocRow) {
  if (!row.documentId) return
  detailTarget.value = row
  detailTab.value = 'basic'
  summaryFocus.value = summaries.value[row.documentId]?.focus || ''
  const id = row.documentId
  const cached = summaries.value[id]
  if (cached?.status === 'RUNNING') {
    if (cached.taskId && !pollHandles.has(id)) void pollSummary(id, cached.taskId, cached.focus)
  } else if (row.hasSummary || row.summaryGenerating || cached) {
    void loadLatestSummary(id)
  } else {
    summaries.value[id] = emptyState('IDLE')
  }
  nextTick(() => detailCard.value?.focus())
}

function closeDetail() {
  const id = detailTarget.value?.documentId
  // 关闭弹窗时暂停轮询，重新打开会从缓存/服务端状态继续，避免后台无意义轮询
  if (id) stopPolling(id)
  detailTarget.value = null
  detailTab.value = 'basic'
}

/** 轮询任务详情 GET /api/tasks/{taskId}：退避重试、超时区分失败、结束以服务端最新摘要为准 */
async function pollSummary(documentId: string, taskId: string, focus: string) {
  if (!taskId) return
  const existing = pollHandles.get(documentId)
  if (existing && existing.taskId === taskId && !existing.cancelled) return
  stopPolling(documentId)
  const handle: PollHandle = { taskId, cancelled: false, timer: null, wake: null }
  pollHandles.set(documentId, handle)
  const deadline = Date.now() + POLL_DEADLINE_MS
  let delay = POLL_INITIAL_MS
  try {
    while (!handle.cancelled && Date.now() < deadline) {
      await waitPoll(handle, delay)
      if (handle.cancelled) return
      const current = summaries.value[documentId]
      if (!current || current.taskId !== taskId || current.status !== 'RUNNING') return
      try {
        const task = await api.get(`/tasks/${encodeURIComponent(taskId)}`)
        if (handle.cancelled) return
        const status = String(task?.status || '').toUpperCase()
        if (status === 'SUCCEEDED') {
          const applied = await fetchLatestSummary(documentId, focus)
          if (!applied) applyTaskSuccess(documentId, taskId, focus, task)
          return
        }
        if (['FAILED', 'CANCELLED', 'CANCELED', 'TIMEOUT'].includes(status)) {
          const err = task?.error || {}
          summaries.value[documentId] = emptyState('FAILED', {
            taskId,
            focus,
            error: String(err.userTip || err.message || task?.resultSummary || t('doc.summaryFailed')),
          })
          const row = docs.value.find((d) => d.documentId === documentId)
          if (row) row.summaryGenerating = false
          return
        }
      } catch {
        /* 单次轮询失败继续退避重试 */
      }
      delay = Math.min(POLL_MAX_MS, Math.round(delay * 1.4))
    }
    if (handle.cancelled) return
    const current = summaries.value[documentId]
    if (current && current.taskId === taskId && current.status === 'RUNNING') {
      summaries.value[documentId] = emptyState('TIMEOUT', {
        taskId,
        focus,
        text: current.text,
        citations: current.citations,
        updatedAt: current.updatedAt,
        error: t('doc.summaryStillRunning'),
      })
    }
  } finally {
    if (pollHandles.get(documentId) === handle) pollHandles.delete(documentId)
  }
}

/** 8.6 生成文档摘要 POST /api/documents/{documentId}/summaries（202，随后轮询任务详情） */
async function generateSummary() {
  const target = detailTarget.value
  if (!target?.documentId) {
    toast(t('doc.selectFirst'))
    return
  }
  const documentId = target.documentId
  if (summarySubmitting.value || activeSummary.value?.status === 'RUNNING') return
  const focus = summaryFocus.value.trim()
  if (focus.length > 500) {
    toast(t('doc.focusTooLong'))
    return
  }
  summarySubmitting.value = true
  try {
    const r = await api.post(`/documents/${encodeURIComponent(documentId)}/summaries`, { focus: focus || undefined }, true)
    const taskId = String(r?.taskId || '')
    summaries.value[documentId] = emptyState('RUNNING', { taskId, focus })
    const row = docs.value.find((d) => d.documentId === documentId)
    if (row) row.summaryGenerating = true
    toast(t('doc.summaryAccepted', { taskId: taskId || t('doc.submitted') }))
    if (taskId) void pollSummary(documentId, taskId, focus)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    summarySubmitting.value = false
  }
}

function refreshSummary() {
  const id = detailTarget.value?.documentId
  if (!id) return
  void loadLatestSummary(id, { force: true })
}

async function copySummary() {
  const text = activeSummary.value?.text || ''
  if (!text) return
  const ok = await copyText(text)
  toast(ok ? t('common.copied') : t('doc.copyFailed'))
}

async function copyDetailId() {
  const id = detailData.value?.documentId || ''
  if (!id) return
  const ok = await copyText(id)
  toast(ok ? t('doc.idCopied') : t('doc.copyFailed'))
}

function exportSummary() {
  const state = activeSummary.value
  if (!state?.text) return
  const baseName = (detailTarget.value?.name || detailTarget.value?.documentId || 'summary')
    .replace(/[\\/:*?"<>|]/g, '_')
  const blob = new Blob([state.text], { type: 'text/plain;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `${baseName}-摘要.txt`
  a.style.display = 'none'
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

// ------------------------------------------------------------------ 删除

function openDeleteSingle(row: DocRow) {
  if (row.deletePending) return
  deleteTargets.value = [row]
  nextTick(() => deleteCard.value?.focus())
}

function openDeleteSelected() {
  const picked = docs.value.filter((d) => isSelected(d.documentId) && !d.deletePending)
  if (!picked.length) {
    toast(t('doc.batchDeleteNone'))
    return
  }
  deleteTargets.value = picked
  nextTick(() => deleteCard.value?.focus())
}

function closeDeleteModal() {
  if (deleting.value) return
  deleteTargets.value = []
}

/** 8.4 删除文档：单条走 DELETE /{id}，批量走 POST /batch_deletions（汇总为一张确认单），均待「待我确认」确认 */
async function confirmDelete() {
  const targets = deleteTargets.value
  if (!targets.length || deleting.value) return
  deleting.value = true
  let done = false
  try {
    if (targets.length === 1) {
      const target = targets[0]
      const r = await api.del(`/documents/${encodeURIComponent(target.documentId)}`, true)
      if (r?.confirmationId) {
        toast(t('doc.deleteConfirmCreated', { id: r.confirmationId }))
      } else {
        toast(t('doc.deleted', { name: target.name }))
      }
    } else {
      const r = await api.post(
        '/documents/batch_deletions',
        { documentIds: targets.map((d) => d.documentId) },
        true,
      )
      const included = Array.isArray(r?.documentIds) ? r.documentIds.length : targets.length
      const skipped = Array.isArray(r?.skippedDocumentIds) ? r.skippedDocumentIds.length : 0
      if (skipped > 0) {
        toast(t('doc.batchDeleteSkipped', { id: r?.confirmationId || '', n: included, skipped }))
      } else {
        toast(t('doc.batchDeleteConfirmCreated', { id: r?.confirmationId || '', n: included }))
      }
    }
    done = true
  } catch {
    /* 错误提示由请求拦截器统一给出；弹窗保留便于重试 */
  } finally {
    deleting.value = false
  }
  if (!done) return
  deleteTargets.value = []
  if (docs.value.length <= targets.length && pageNum.value > 1) pageNum.value -= 1
  await load()
}

// ------------------------------------------------------------------ 上传

/** 8.1 上传文档 POST /api/documents（multipart：file / name / sensitivityLevel / 可选 kbId） */
function pickFile() {
  if (uploading.value) return
  fileInput.value?.click()
}

function onFileChange(e: Event) {
  const target = e.target as HTMLInputElement
  const file = target.files?.[0]
  target.value = ''
  selectFile(file)
}

function onDragOver() {
  if (!uploading.value) dragOver.value = true
}

function onDragLeave() {
  dragOver.value = false
}

function onDrop(e: DragEvent) {
  dragOver.value = false
  if (uploading.value) return
  selectFile(e.dataTransfer?.files?.[0])
}

/** 选择/拖入文件仅暂存并展示在表单最前，不自动上传；点击「上传」按钮才提交 */
function selectFile(file: File | null | undefined) {
  if (!file || uploading.value) return
  const ext = extOf(file.name)
  if (!ALLOWED_EXT.includes(ext)) {
    toast(t('doc.unsupportedType'))
    return
  }
  if (file.size > MAX_UPLOAD_BYTES) {
    toast(t('doc.tooLarge'))
    return
  }
  pendingFile.value = file
  uploadName.value = ''
  uploadPercent.value = 0
}

function clearPendingFile() {
  if (uploading.value) return
  pendingFile.value = null
  uploadName.value = ''
  uploadPercent.value = 0
}

async function submitUpload() {
  const file = pendingFile.value
  if (!file || uploading.value) return
  await uploadFile(file)
}

async function uploadFile(file: File) {
  uploading.value = true
  uploadPercent.value = 0
  const form = new FormData()
  const customName = uploadName.value.trim()
  form.append('file', file)
  form.append('name', customName || file.name)
  form.append('sensitivityLevel', sensitivity.value)
  if (uploadKbId.value) form.append('kbId', uploadKbId.value)
  let uploadedId = ''
  try {
    const d = await api.upload('/documents', form, true, (p) => {
      uploadPercent.value = p
    })
    uploadedId = String(d?.documentId || '')
    toast(t('doc.uploadSuccess', { name: d?.name || uploadedId || file.name }))
    uploadName.value = ''
    pendingFile.value = null
  } catch {
    /* 错误提示由请求拦截器统一给出；失败保留已选文件与表单，便于直接重试 */
    return
  } finally {
    uploading.value = false
    uploadPercent.value = 0
  }
  // 上传成功后清空筛选并回到第一页，确保新文档在列表中可见
  keyword.value = ''
  fileTypeFilter.value = ''
  sensitivityFilter.value = ''
  sortBy.value = 'createdAt'
  sortOrder.value = 'DESC'
  pageNum.value = 1
  await load()
  if (uploadedId) {
    highlightId.value = uploadedId
    if (highlightTimer) clearTimeout(highlightTimer)
    highlightTimer = setTimeout(() => {
      highlightId.value = ''
      highlightTimer = null
    }, 4000)
  }
}

/** 原文件下载：GET /api/files/{fileId}/download_url 获取 10 分钟有效的短链 */
async function downloadDoc(fileId: string) {
  if (!fileId) {
    toast(t('doc.noFile'))
    return
  }
  try {
    const r = await api.get(`/files/${encodeURIComponent(fileId)}/download_url`)
    const url = String(r?.downloadUrl || '')
    if (!url) {
      toast(t('doc.noDownloadUrl'))
      return
    }
    triggerDownload(url)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  if (deleteTargets.value.length) {
    closeDeleteModal()
    return
  }
  if (detailTarget.value) closeDetail()
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  void loadKbOptions()
  void load()
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  for (const id of Array.from(pollHandles.keys())) stopPolling(id)
  if (highlightTimer) clearTimeout(highlightTimer)
})
</script>

<template>
  <section class="page active">
    <!-- 8.1 上传：先选文档并展示在表单最前，填写名称/密级/知识库后点击「上传」才提交 -->
    <div v-if="canUpload" class="card card-pad docs-upload-card">
      <div class="docs-upload-row">
        <div
          class="docs-pick"
          :class="{ 'is-dragover': dragOver, 'has-file': !!pendingFile, 'is-disabled': uploading }"
          @dragover.prevent="onDragOver"
          @dragleave.prevent="onDragLeave"
          @drop.prevent="onDrop"
        >
          <input
            ref="fileInput"
            type="file"
            class="docs-file-native"
            :accept="ACCEPT"
            @change="onFileChange"
          />
          <template v-if="pendingFile">
            <span class="doc-file-ico pick-ico" :class="`tone-${pendingTone(pendingFile)}`">{{ pendingBadge(pendingFile) }}</span>
            <span class="pick-name" :title="pendingFile.name">{{ pendingFile.name }}</span>
            <span class="pick-size">{{ fmtSize(pendingFile.size) }}</span>
            <button type="button" class="pick-act" :disabled="uploading" @click="pickFile">
              {{ t('doc.reselectFile') }}
            </button>
            <button
              v-if="!uploading"
              type="button"
              class="pick-act pick-x"
              :aria-label="t('doc.removeFile')"
              :title="t('doc.removeFile')"
              @click="clearPendingFile"
            >
              ×
            </button>
          </template>
          <button v-else type="button" class="docs-pick-btn" :disabled="uploading" @click="pickFile">
            <span class="pick-plus" aria-hidden="true">＋</span>
            <span class="pick-hint">{{ dragOver ? t('doc.dropHere') : t('doc.uploadZone') }}</span>
          </button>
        </div>
        <div class="docs-opt docs-opt-name">
          <label for="doc-name">{{ t('doc.nameLabel') }}</label>
          <input
            id="doc-name"
            v-model="uploadName"
            class="docs-input docs-name-input"
            :maxlength="128"
            :placeholder="t('doc.uploadNamePh')"
            :disabled="uploading"
          />
        </div>
        <div class="docs-opt">
          <label for="doc-sens">{{ t('doc.sensitivity') }}</label>
          <select id="doc-sens" v-model="sensitivity" :disabled="uploading">
            <option value="L1">{{ t('doc.sensL1') }}</option>
            <option value="L2">{{ t('doc.sensL2') }}</option>
            <option value="L3">{{ t('doc.sensL3') }}</option>
          </select>
        </div>
        <div class="docs-opt">
          <label for="doc-kb">{{ t('doc.addKbOptional') }}</label>
          <select id="doc-kb" v-model="uploadKbId" :disabled="uploading">
            <option value="">{{ t('doc.noKbOption') }}</option>
            <option v-for="k in manageableKbs" :key="k.kbId" :value="k.kbId">{{ k.name }}</option>
          </select>
        </div>
        <button
          type="button"
          class="btn btn-primary docs-upload-btn"
          :disabled="!pendingFile || uploading"
          @click="submitUpload"
        >
          {{
            uploading
              ? (uploadPercent > 0 ? `${t('doc.uploading')} ${uploadPercent}%` : t('doc.uploading'))
              : t('doc.uploadBtn')
          }}
        </button>
      </div>
      <div v-if="uploading" class="upload-progress" aria-hidden="true">
        <div class="upload-progress-bar" :style="{ width: `${uploadPercent}%` }"></div>
      </div>
      <div class="docs-upload-hint">
        {{ t('doc.uploadHint') }}
      </div>
    </div>

    <!-- 8.2 筛选与排序 -->
    <div class="card card-pad" style="margin-bottom: 16px">
      <div class="docs-filter-row">
        <input
          v-model="keyword"
          class="docs-input"
          :placeholder="t('doc.searchNamePh')"
          @keydown.enter.exact.prevent="search"
        />
        <select v-model="fileTypeFilter" class="docs-select" :aria-label="t('doc.filterFileType')" @change="search">
          <option value="">{{ t('doc.allTypes') }}</option>
          <option value="PDF">PDF</option>
          <option value="DOCX">DOCX</option>
          <option value="DOC">DOC</option>
          <option value="PPTX">PPTX</option>
          <option value="PPT">PPT</option>
          <option value="XLSX">XLSX</option>
          <option value="XLS">XLS</option>
          <option value="TXT">TXT</option>
          <option value="MD">MD</option>
          <option value="IMAGE">{{ t('doc.imageType') }}</option>
        </select>
        <select v-model="sensitivityFilter" class="docs-select" :aria-label="t('doc.filterSensitivity')" @change="search">
          <option value="">{{ t('doc.allSensitivity') }}</option>
          <option value="L1">{{ t('doc.sensL1') }}</option>
          <option value="L2">{{ t('doc.sensL2') }}</option>
          <option value="L3">{{ t('doc.sensL3') }}</option>
        </select>
        <select v-model="sortBy" class="docs-select" :aria-label="t('doc.sortField')" @change="changeSortField">
          <option value="createdAt">{{ t('doc.sortCreated') }}</option>
          <option value="updatedAt">{{ t('doc.sortUpdated') }}</option>
          <option value="name">{{ t('doc.sortName') }}</option>
        </select>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="search">
          {{ loading ? t('common.searching') : t('common.search') }}
        </button>
        <button type="button" class="btn btn-ghost btn-sm" @click="resetFilters">{{ t('doc.reset') }}</button>
      </div>
    </div>

    <!-- 我的文档：仅保留文件列表 -->
    <div class="card docs-card">
      <div class="docs-list-head">
        <span>{{ t('doc.myDocs', { count: total }) }}</span>
        <div class="docs-list-tools">
          <span v-if="selectedIds.length" class="docs-selected">{{ t('doc.selectedCount', { n: selectedIds.length }) }}</span>
          <button
            v-if="canProcess && selectedIds.length"
            type="button"
            class="btn btn-ghost btn-sm docs-danger"
            :disabled="deleting"
            @click="openDeleteSelected"
          >
            {{ t('doc.batchDelete') }}
          </button>
          <button type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="load()">
            {{ loading ? t('common.loading') : t('common.refresh') }}
          </button>
        </div>
      </div>

      <div class="docs-table-head">
        <div class="doc-col-check">
          <input
            v-if="canProcess"
            type="checkbox"
            :checked="allSelectedOnPage"
            :disabled="!selectableDocs.length"
            :aria-label="t('doc.selectAll')"
            @change="onSelectAllChange"
          />
        </div>
        <div>
          <button type="button" class="th-sort" :class="{ active: sortBy === 'name' }" @click="toggleSort('name')">
            {{ t('doc.colName') }} <span class="th-arrow" aria-hidden="true">{{ sortIndicator('name') }}</span>
          </button>
        </div>
        <div>{{ t('doc.colSize') }}</div>
        <div>
          <button type="button" class="th-sort" :class="{ active: sortBy === 'createdAt' }" @click="toggleSort('createdAt')">
            {{ t('doc.colTime') }} <span class="th-arrow" aria-hidden="true">{{ sortIndicator('createdAt') }}</span>
          </button>
        </div>
        <div class="doc-col-actions">{{ t('doc.colActions') }}</div>
      </div>

      <div v-if="!docs.length" class="empty-hint" style="padding: 36px 16px">
        {{ loading ? t('doc.loadingDocs') : (loadError || (live ? t('doc.empty') : t('doc.loadFailed'))) }}
      </div>

      <div
        v-for="d in docs"
        :key="d.documentId || d.name"
        class="doc-row"
        :class="{ selected: isSelected(d.documentId), 'just-uploaded': highlightId === d.documentId }"
      >
        <div class="doc-col-check">
          <input
            v-if="canProcess"
            type="checkbox"
            :checked="isSelected(d.documentId)"
            :disabled="d.deletePending"
            :title="d.deletePending ? t('doc.deletePendingTag') : ''"
            :aria-label="t('doc.selectRow', { name: d.name })"
            @change="onRowCheckChange(d.documentId, $event)"
          />
        </div>
        <div class="doc-file">
          <span class="doc-file-ico" :class="`tone-${fileTone(d)}`">{{ fileBadge(d) }}</span>
          <div class="doc-file-info">
            <div class="doc-name-line">
              <span class="doc-name" :title="d.name">{{ d.name }}</span>
              <span v-if="d.summaryGenerating" class="summary-badge is-generating">✦ {{ t('doc.summaryGeneratingTag') }}</span>
              <span v-else-if="d.hasSummary" class="summary-badge" :title="t('doc.hasSummaryTag')">✦ {{ t('doc.hasSummaryTag') }}</span>
              <span v-if="d.deletePending" class="summary-badge is-pending">{{ t('doc.deletePendingTag') }}</span>
            </div>
            <div class="doc-sub">
              {{ d.fileType }} · {{ sensLabel(d.sensitivityLevel) }}
              <span v-if="d.kbIds.length"> · {{ t('doc.inKbs', { count: d.kbIds.length }) }}</span>
            </div>
          </div>
        </div>
        <div class="doc-col-size">{{ fmtSize(d.sizeBytes) }}</div>
        <div class="doc-col-time">{{ fmtTime(d.createdAt || d.updatedAt) }}</div>
        <div class="doc-actions">
          <button v-if="canRead" type="button" class="doc-link" @click="openDetail(d)">{{ t('doc.detail') }}</button>
          <button v-if="canRead" type="button" class="doc-link" :disabled="!d.fileId" @click="downloadDoc(d.fileId)">{{ t('doc.downloadShort') }}</button>
          <button
            v-if="canProcess"
            type="button"
            class="doc-link docs-danger"
            :disabled="d.deletePending"
            :title="d.deletePending ? t('doc.deletePendingTag') : ''"
            @click="openDeleteSingle(d)"
          >
            {{ t('common.delete') }}
          </button>
        </div>
      </div>

      <div class="docs-pager">
        <span class="docs-sub">{{ t('doc.pageOf', { page: pageNum, pages: pages || 1 }) }}</span>
        <select v-model.number="pageSize" class="docs-select" :aria-label="t('doc.pageSizeAria')" @change="changePageSize">
          <option v-for="s in PAGE_SIZES" :key="s" :value="s">{{ t('doc.perPage', { n: s }) }}</option>
        </select>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading || pageNum <= 1" @click="goPage(pageNum - 1)">{{ t('doc.prevPage') }}</button>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading || pageNum >= pages" @click="goPage(pageNum + 1)">{{ t('doc.nextPage') }}</button>
      </div>
    </div>

    <!-- 文档详情弹窗：基础信息 + AI 摘要页签，不展示解析内容 -->
    <div v-if="detailTarget" class="modal-mask" @click.self="closeDetail">
      <div
        ref="detailCard"
        class="card card-pad modal-card detail-card"
        role="dialog"
        aria-modal="true"
        :aria-label="t('doc.detailTitle')"
        tabindex="-1"
      >
        <div class="detail-head">
          <div class="detail-head-title">{{ t('doc.detailTitle') }}</div>
          <button
            type="button"
            class="detail-x"
            :aria-label="t('doc.close')"
            :title="t('doc.close')"
            @click="closeDetail"
          >
            <svg viewBox="0 0 16 16" width="14" height="14" aria-hidden="true">
              <path d="M3.5 3.5l9 9M12.5 3.5l-9 9" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" />
            </svg>
          </button>
        </div>

        <div class="detail-hero">
          <span class="doc-file-ico detail-hero-ico" :class="`tone-${fileTone(detailData || detailTarget)}`">
            {{ fileBadge(detailData || detailTarget) }}
          </span>
          <div class="detail-hero-main">
            <div class="detail-hero-name" :title="(detailData || detailTarget).name">{{ (detailData || detailTarget).name }}</div>
            <div class="detail-hero-tags">
              <span class="hero-chip">{{ (detailData || detailTarget).fileType }}</span>
              <span class="hero-chip">{{ fmtSize((detailData || detailTarget).sizeBytes) }}</span>
              <span class="tag" :class="sensClass((detailData || detailTarget).sensitivityLevel)">
                {{ sensLabel((detailData || detailTarget).sensitivityLevel) }}
              </span>
            </div>
          </div>
        </div>

        <div class="detail-tabs" role="tablist">
          <button
            type="button"
            class="detail-tab"
            :class="{ active: detailTab === 'basic' }"
            role="tab"
            :aria-selected="detailTab === 'basic'"
            @click="detailTab = 'basic'"
          >
            {{ t('doc.tabBasic') }}
          </button>
          <button
            type="button"
            class="detail-tab"
            :class="{ active: detailTab === 'summary' }"
            role="tab"
            :aria-selected="detailTab === 'summary'"
            @click="detailTab = 'summary'"
          >
            {{ t('doc.tabSummary') }}
            <span v-if="activeSummary?.status === 'DONE'" class="tab-dot" aria-hidden="true"></span>
          </button>
        </div>

        <div class="detail-body">
        <template v-if="detailTab === 'basic'">
          <div v-if="detailData" class="detail-groups">
            <section class="detail-group">
              <div class="detail-group-title">{{ t('doc.detailGroupBasic') }}</div>
              <div class="detail-info-grid">
                <div class="detail-info">
                  <span>{{ t('doc.fileType') }}</span>
                  <b>{{ detailData.fileType }}</b>
                </div>
                <div class="detail-info">
                  <span>{{ t('doc.size') }}</span>
                  <b>{{ fmtSize(detailData.sizeBytes) }}</b>
                </div>
                <div class="detail-info">
                  <span>{{ t('doc.owner') }}</span>
                  <b>{{ detailData.ownerName }}</b>
                </div>
                <div class="detail-info">
                  <span>{{ t('doc.kb') }}</span>
                  <b>{{ detailKbNames }}</b>
                </div>
                <div class="detail-info">
                  <span>{{ t('doc.createdAt') }}</span>
                  <b>{{ fmtTime(detailData.createdAt) }}</b>
                </div>
                <div class="detail-info">
                  <span>{{ t('doc.updatedAt') }}</span>
                  <b>{{ fmtTime(detailData.updatedAt) }}</b>
                </div>
              </div>
            </section>
            <section class="detail-group">
              <div class="detail-group-title">{{ t('doc.detailGroupStatus') }}</div>
              <div class="detail-info-grid">
                <div class="detail-info">
                  <span>{{ t('doc.parseStatus') }}</span>
                  <b class="status-text" :class="`is-${parseTone(detailData.parseStatus)}`">{{ parseStatusLabel(detailData.parseStatus) }}</b>
                </div>
                <div class="detail-info">
                  <span>{{ t('doc.indexStatus') }}</span>
                  <b class="status-text" :class="`is-${indexTone(detailData.indexStatus)}`">{{ indexStatusLabel(detailData.indexStatus) }}</b>
                </div>
                <div class="detail-info">
                  <span>{{ t('doc.pages') }}</span>
                  <b>{{ t('doc.pagesCount', { count: detailData.pageCount || 0 }) }}</b>
                </div>
                <div class="detail-info">
                  <span>{{ t('doc.chunks') }}</span>
                  <b>{{ detailData.chunkCount || 0 }}</b>
                </div>
                <div class="detail-info">
                  <span>{{ t('doc.version') }}</span>
                  <b>v{{ detailData.version }}</b>
                </div>
                <div class="detail-info detail-info-id">
                  <span>{{ t('doc.docId') }}</span>
                  <b class="docs-id">
                    <span>{{ detailData.documentId }}</span>
                    <button type="button" class="id-copy" @click="copyDetailId">{{ t('doc.copyId') }}</button>
                  </b>
                </div>
              </div>
            </section>
          </div>
        </template>

        <div v-else class="summary-panel">
          <div class="rewrite-row summary-form">
            <input
              v-model="summaryFocus"
              class="chat-input"
              :maxlength="500"
              :placeholder="t('doc.focusPh')"
              :disabled="isDetailSummaryRunning"
              @keydown.enter.exact.prevent="generateSummary"
            />
            <button
              v-if="canProcess"
              type="button"
              class="btn btn-primary btn-sm"
              style="flex: none"
              :disabled="summarySubmitting || isDetailSummaryRunning"
              @click="generateSummary"
            >
              {{
                isDetailSummaryRunning
                  ? t('doc.generating')
                  : activeSummary?.status === 'DONE'
                    ? t('doc.regenerate')
                    : t('doc.generate')
              }}
            </button>
          </div>
          <div v-if="!canProcess" class="docs-sub" style="margin-top: 8px; text-align: left">
            {{ t('doc.summaryNoPermission') }}
          </div>

          <div v-if="activeSummary?.status === 'LOAD_FAILED'" class="docs-warn summary-warn">
            <span>{{ activeSummary.error || t('doc.summaryLoadFailed') }}</span>
            <button type="button" class="btn btn-ghost btn-sm" @click="refreshSummary">{{ t('common.retry') }}</button>
          </div>
          <div v-else-if="!activeSummary || activeSummary.status === 'IDLE'" class="empty-hint" style="padding: 30px 0">
            {{ t('doc.summaryNoData') }}
          </div>
          <div
            v-else-if="activeSummary.status === 'RUNNING'"
            class="empty-hint"
            style="text-align: left; padding: 20px 0"
          >
            {{ t('doc.summaryRunning', { taskId: activeSummary.taskId || '—' }) }}
          </div>
          <div v-else-if="activeSummary.status === 'TIMEOUT'" class="docs-warn summary-warn">
            <span>{{ activeSummary.error || t('doc.summaryStillRunning') }}</span>
            <button type="button" class="btn btn-ghost btn-sm" @click="refreshSummary">{{ t('doc.refreshSummary') }}</button>
          </div>
          <div v-else-if="activeSummary.status === 'FAILED'" class="docs-warn summary-warn">
            <span>{{ activeSummary.error || t('doc.summaryFailed') }}</span>
          </div>
          <div v-else class="summary-result">
            <div class="minutes-text summary-text">{{ activeSummary.text || t('doc.summaryEmpty') }}</div>
            <div v-if="activeSummary.text" class="summary-actions">
              <button type="button" class="btn btn-ghost btn-sm" @click="copySummary">{{ t('doc.copySummary') }}</button>
              <button type="button" class="btn btn-ghost btn-sm" @click="exportSummary">{{ t('doc.exportSummary') }}</button>
            </div>
            <div v-if="activeSummary.citations.length" style="margin-top: 12px">
              <div class="docs-sub" style="margin-bottom: 4px; text-align: left">
                {{ t('kb.citations', { count: activeSummary.citations.length }) }}
              </div>
              <div v-for="(c, ci) in activeSummary.citations" :key="ci" class="source-card">
                <div class="src-name">
                  <span class="cite">{{ c.index ?? ci + 1 }}</span>
                  {{ c.documentName || t('kb.document') }}
                </div>
                <div class="src-meta">
                  P{{ c.pageNo ?? '—' }}
                  <span v-if="c.sectionPath"> · {{ c.sectionPath }}</span>
                </div>
                <div style="margin-top: 4px; color: var(--text-2)">{{ c.quote || '' }}</div>
              </div>
            </div>
            <div class="summary-meta">
              <span v-if="activeSummary.updatedAt">{{ t('doc.summaryUpdatedAt', { time: fmtTime(activeSummary.updatedAt) }) }}</span>
              <span v-if="activeSummary.taskId">{{ t('doc.summaryTaskNote', { taskId: activeSummary.taskId }) }}</span>
            </div>
          </div>
        </div>
        </div>

        <div class="detail-footer">
          <button
            v-if="canRead && detailData && detailData.fileId"
            type="button"
            class="btn btn-ghost btn-sm"
            @click="downloadDoc(detailData.fileId)"
          >
            {{ t('doc.downloadShort') }}
          </button>
          <button type="button" class="btn btn-ghost btn-sm" @click="closeDetail">{{ t('doc.close') }}</button>
        </div>
      </div>
    </div>

    <!-- 8.4 删除确认弹窗（单条 / 批量共用） -->
    <div v-if="deleteTargets.length" class="modal-mask" @click.self="closeDeleteModal">
      <div
        ref="deleteCard"
        class="card card-pad modal-card"
        role="dialog"
        aria-modal="true"
        :aria-label="isBatchDelete ? t('doc.batchDeleteTitle', { n: deleteTargets.length }) : t('doc.deleteTitle', { name: deleteTargets[0].name })"
        tabindex="-1"
      >
        <div class="card-title" style="margin-bottom: 8px">
          {{ isBatchDelete ? t('doc.batchDeleteTitle', { n: deleteTargets.length }) : t('doc.deleteTitle', { name: deleteTargets[0].name }) }}
        </div>
        <div class="kb-warn">
          <span v-html="t('doc.deleteWarnHtml')"></span>
        </div>
        <div v-if="!isBatchDelete" class="empty-hint" style="text-align: left; padding: 8px 0 0">
          documentId：<code>{{ deleteTargets[0].documentId }}</code>
        </div>
        <div v-else class="delete-list">
          <div v-for="d in deleteTargets.slice(0, 8)" :key="d.documentId" class="delete-list-item">· {{ d.name }}</div>
          <div v-if="deleteTargets.length > 8" class="docs-sub">… {{ t('doc.moreItems', { n: deleteTargets.length - 8 }) }}</div>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 16px">
          <button type="button" class="btn btn-ghost" :disabled="deleting" @click="closeDeleteModal">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-danger" :disabled="deleting" @click="confirmDelete">
            {{
              deleting
                ? t('common.submitting')
                : isBatchDelete
                  ? t('doc.createDeleteConfirmBatch', { n: deleteTargets.length })
                  : t('doc.createDeleteConfirm')
            }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.docs-upload-row {
  display: flex;
  gap: 10px;
  align-items: flex-end;
  flex-wrap: wrap;
}
.docs-pick {
  flex: 1 1 300px;
  min-width: 240px;
  height: 32px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 10px;
  border: 1px dashed var(--line-medium);
  border-radius: 8px;
  background: var(--surface-soft);
  color: var(--text-2);
  transition: border-color 0.15s, background 0.15s, color 0.15s;
}
.docs-pick.is-dragover {
  border-color: var(--primary);
  background: var(--primary-light);
  color: var(--primary);
}
.docs-pick.has-file {
  border-style: solid;
  border-color: var(--border);
  background: var(--card);
  color: var(--text-1);
}
.docs-pick.is-disabled {
  opacity: 0.65;
}
.docs-file-native {
  display: none;
}
.docs-pick-btn {
  flex: 1;
  height: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 0;
  border: none;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: calc(12.5px * var(--fs, 1));
  text-align: left;
  cursor: pointer;
}
.docs-pick-btn:disabled {
  cursor: wait;
}
.docs-pick-btn:hover .pick-hint {
  color: var(--primary);
}
.pick-plus {
  flex: none;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  background: var(--primary-light);
  color: var(--primary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  font-size: calc(11px * var(--fs, 1));
  font-weight: 600;
  line-height: 1;
}
.pick-ico {
  width: 22px;
  height: 22px;
  border-radius: 6px;
  font-size: calc(9px * var(--fs, 1));
}
.pick-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
  font-size: calc(12.5px * var(--fs, 1));
  font-weight: 500;
}
.pick-size {
  flex: none;
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  white-space: nowrap;
}
.pick-act {
  flex: none;
  border: none;
  background: transparent;
  padding: 2px 4px;
  border-radius: 6px;
  color: var(--primary);
  font-size: calc(12px * var(--fs, 1));
  cursor: pointer;
  line-height: 1.2;
}
.pick-act:hover:not(:disabled) {
  background: var(--primary-light);
}
.pick-act:disabled {
  color: var(--text-3);
  cursor: not-allowed;
}
.pick-x {
  color: var(--text-3);
  font-size: calc(15px * var(--fs, 1));
  padding: 0 5px;
}
.pick-x:hover {
  color: var(--red);
  background: var(--red-bg);
}
.pick-hint {
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.upload-progress {
  margin: 10px 0 0;
  height: 4px;
  width: 100%;
  border-radius: 999px;
  background: var(--border);
  overflow: hidden;
}
.upload-progress-bar {
  height: 100%;
  background: var(--primary);
  border-radius: 999px;
  transition: width 0.2s ease;
}
.docs-upload-btn {
  flex: none;
  height: 32px;
  min-width: 84px;
  padding: 0 18px;
  font-size: calc(12.5px * var(--fs, 1));
}
.docs-upload-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.docs-opt {
  display: flex;
  flex-direction: column;
  gap: 4px;
  text-align: left;
}
.docs-opt label {
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
}
.docs-opt select,
.docs-select,
.docs-input {
  height: 32px;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 0 8px;
  font-size:calc(12.5px * var(--fs, 1));
  background: var(--card);
  outline: none;
}
.docs-input {
  padding: 0 12px;
}
.docs-name-input {
  width: 190px;
}
.docs-input:focus,
.docs-select:focus {
  border-color: var(--primary);
}
.docs-input:disabled {
  background: var(--surface-sunken);
  color: var(--text-3);
}
.docs-upload-hint {
  margin-top: 10px;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  text-align: left;
}
.docs-filter-row {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
.docs-filter-row .docs-input {
  width: 180px;
}
.docs-card {
  overflow: hidden;
}
.docs-list-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 12px 14px;
  border-bottom: 1px solid var(--border);
  font-size:calc(13px * var(--fs, 1));
  font-weight: 600;
}
.docs-list-tools {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 400;
}
.docs-selected {
  font-size:calc(12px * var(--fs, 1));
  color: var(--text-3);
}
.docs-table-head,
.doc-row {
  display: grid;
  grid-template-columns: 36px minmax(0, 1fr) 110px 160px 190px;
  align-items: center;
  gap: 8px;
  padding: 0 14px;
}
.docs-table-head {
  height: 38px;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  background: var(--surface-soft);
  border-bottom: 1px solid var(--border);
}
.th-sort {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  border: none;
  background: transparent;
  padding: 0;
  font: inherit;
  color: inherit;
  cursor: pointer;
}
.th-sort:hover,
.th-sort.active {
  color: var(--primary);
}
.th-arrow {
  font-size:calc(10px * var(--fs, 1));
  opacity: 0.75;
}
.doc-row {
  min-height: 62px;
  border-bottom: 1px solid var(--border);
  text-align: left;
  transition: background 0.15s;
}
.doc-row:hover {
  background: var(--surface-soft);
}
.doc-row.selected {
  background: var(--primary-light);
}
.doc-row.just-uploaded {
  background: var(--primary-light);
  box-shadow: inset 3px 0 0 var(--primary);
}
.doc-col-check {
  display: flex;
  align-items: center;
  justify-content: center;
}
.doc-col-check input {
  width: 15px;
  height: 15px;
  cursor: pointer;
}
.doc-col-check input:disabled {
  cursor: not-allowed;
}
.doc-file {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.doc-file-info {
  min-width: 0;
}
.doc-file-ico {
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: 7px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--text-inverse);
  font-size:calc(10px * var(--fs, 1));
  font-weight: 700;
  letter-spacing: -0.2px;
  background: var(--muted);
}
.tone-word {
  background: var(--tone-word);
}
.tone-excel {
  background: var(--tone-excel);
}
.tone-ppt {
  background: var(--tone-ppt);
}
.tone-pdf {
  background: var(--tone-pdf);
}
.tone-md {
  background: var(--tone-md);
}
.tone-txt {
  background: var(--muted);
}
.tone-image {
  background: var(--tone-image);
}
.doc-name-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.doc-name {
  font-size:calc(13px * var(--fs, 1));
  font-weight: 500;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  min-width: 0;
  flex: 0 1 auto;
}
.summary-badge {
  flex: none;
  font-size:calc(10.5px * var(--fs, 1));
  line-height: 1;
  padding: 3px 6px;
  border-radius: 999px;
  color: var(--primary);
  background: var(--primary-light);
  white-space: nowrap;
}
.summary-badge.is-generating {
  color: var(--primary-dark);
  background: var(--primary-light);
}
.summary-badge.is-pending {
  color: var(--orange-dark);
  background: var(--orange-bg);
}
.doc-sub {
  margin-top: 2px;
  font-size:calc(11px * var(--fs, 1));
  color: var(--text-3);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.doc-col-size,
.doc-col-time {
  font-size:calc(12px * var(--fs, 1));
  color: var(--text-2);
  white-space: nowrap;
}
.doc-col-actions {
  text-align: right;
}
.doc-actions {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 12px;
  white-space: nowrap;
}
.doc-link {
  border: none;
  background: transparent;
  padding: 2px 0;
  font-size:calc(12.5px * var(--fs, 1));
  color: var(--primary);
  cursor: pointer;
}
.doc-link:hover {
  text-decoration: underline;
}
.doc-link:disabled {
  color: var(--text-3);
  cursor: not-allowed;
  text-decoration: none;
}
.docs-danger {
  color: var(--red);
}
.docs-danger:hover {
  border-color: var(--red);
  color: var(--red);
}
.doc-link.docs-danger {
  border-color: transparent;
}
.docs-pager {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 10px 12px;
  flex-wrap: wrap;
}
.docs-sub {
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
}
.docs-id {
  font-size:calc(11px * var(--fs, 1));
  color: var(--text-3);
  font-family: monospace;
  word-break: break-all;
}
.detail-card.card-pad {
  padding: 0;
}
.detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 16px 20px 0;
}
.detail-head-title {
  font-size: calc(14px * var(--fs, 1));
  font-weight: 600;
  color: var(--text-1);
}
.detail-x {
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--text-3);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}
.detail-x:hover {
  background: var(--surface-hover);
  color: var(--text-1);
}
.detail-hero {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 12px 20px 0;
  padding: 12px 14px;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: linear-gradient(135deg, var(--surface-sunken) 0%, var(--surface-hover) 100%);
  text-align: left;
}
.detail-hero-ico {
  width: 42px;
  height: 42px;
  border-radius: 10px;
  font-size: calc(12px * var(--fs, 1));
}
.detail-hero-main {
  min-width: 0;
  flex: 1;
}
.detail-hero-name {
  font-size: calc(15px * var(--fs, 1));
  font-weight: 600;
  color: var(--text-1);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.detail-hero-tags {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 6px;
}
.hero-chip {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--card);
  border: 1px solid var(--border);
  font-size: calc(11px * var(--fs, 1));
  color: var(--text-2);
  white-space: nowrap;
}
.detail-tabs {
  display: flex;
  align-items: center;
  gap: 4px;
  margin: 8px 20px 0;
  border-bottom: 1px solid var(--border);
}
.detail-tab {
  position: relative;
  border: none;
  background: transparent;
  padding: 8px 12px;
  font-size:calc(13px * var(--fs, 1));
  color: var(--text-2);
  cursor: pointer;
  border-bottom: 2px solid transparent;
  margin-bottom: -1px;
}
.detail-tab:hover {
  color: var(--primary);
}
.detail-tab.active {
  color: var(--primary);
  font-weight: 600;
  border-bottom-color: var(--primary);
}
.tab-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--primary);
  margin-left: 4px;
  vertical-align: middle;
}
.summary-panel {
  min-height: 220px;
  text-align: left;
}
.summary-form .chat-input {
  flex: 1;
  min-width: 0;
}
.docs-warn {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size:calc(12.5px * var(--fs, 1));
  color: var(--red);
  background: var(--red-bg);
  border: 1px solid var(--red-border);
  border-radius: 8px;
  padding: 10px 12px;
  text-align: left;
}
.summary-warn {
  margin-top: 12px;
}
.summary-text {
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--surface-soft);
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 12px 14px;
  max-height: 320px;
  overflow-y: auto;
  text-align: left;
}
.summary-actions {
  display: flex;
  gap: 8px;
  margin-top: 8px;
  flex-wrap: wrap;
}
.summary-meta {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-top: 10px;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
}
.detail-body {
  padding: 14px 20px 2px;
}
.detail-groups {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.detail-group-title {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 8px;
  font-size: calc(12px * var(--fs, 1));
  font-weight: 600;
  color: var(--text-2);
  text-align: left;
}
.detail-group-title::before {
  content: '';
  width: 3px;
  height: 12px;
  border-radius: 2px;
  background: var(--primary);
}
.detail-info-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.detail-info {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
  padding: 9px 12px;
  border-radius: 8px;
  background: var(--surface-sunken);
  border: 1px solid var(--line-soft);
  text-align: left;
}
.detail-info > span {
  flex: none;
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  line-height: 1.4;
  white-space: nowrap;
}
.detail-info > b {
  margin-left: auto;
  min-width: 0;
  font-size: calc(12.5px * var(--fs, 1));
  font-weight: 500;
  color: var(--text-1);
  line-height: 1.45;
  text-align: right;
  word-break: break-word;
}
.detail-info-id {
  grid-column: span 2;
}
.detail-info .docs-id {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-2);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  word-break: break-all;
}
.id-copy {
  flex: none;
  border: 1px solid var(--border);
  background: var(--card);
  color: var(--text-2);
  border-radius: 6px;
  padding: 2px 8px;
  font-size: calc(11px * var(--fs, 1));
  cursor: pointer;
  transition: color 0.15s, border-color 0.15s;
}
.id-copy:hover {
  color: var(--primary);
  border-color: var(--primary);
}
.status-text {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}
.status-text::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
  flex: none;
}
.status-text.is-ok {
  color: var(--green-dark);
}
.status-text.is-run {
  color: var(--primary-dark);
}
.status-text.is-err {
  color: var(--red);
}
.status-text.is-warn {
  color: var(--orange-dark);
}
.status-text.is-idle {
  color: var(--text-3);
}
.detail-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 16px;
  padding: 12px 20px;
  border-top: 1px solid var(--border);
  background: var(--surface-soft);
}
.modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 2000;
  padding: 20px;
}
.modal-card {
  width: 520px;
  max-width: 100%;
  max-height: 85vh;
  overflow: auto;
  outline: none;
}
.detail-card {
  width: 680px;
}
.kb-warn {
  font-size:calc(12.5px * var(--fs, 1));
  color: var(--text-2);
  line-height:calc(1.8 * var(--lh, 1));
  background: var(--orange-bg);
  border: 1px solid var(--orange-border);
  border-radius: 8px;
  padding: 10px 12px;
  text-align: left;
}
.delete-list {
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: var(--surface-soft);
  text-align: left;
  font-size:calc(12.5px * var(--fs, 1));
  max-height: 160px;
  overflow: auto;
}
.delete-list-item {
  line-height:calc(1.8 * var(--lh, 1));
  word-break: break-all;
}
.btn-danger {
  background: var(--red);
  color: var(--text-inverse);
}
.btn-danger:hover {
  background: var(--red-dark);
}
@media (max-width: 900px) {
  .docs-table-head {
    display: none;
  }
  .doc-row {
    grid-template-columns: 28px minmax(0, 1fr);
    row-gap: 6px;
    padding: 10px 14px;
  }
  .doc-col-size,
  .doc-col-time,
  .doc-col-actions {
    display: none;
  }
  .doc-actions {
    grid-column: 2;
    grid-row: 2;
    justify-content: flex-start;
    flex-wrap: wrap;
    gap: 10px 14px;
  }
  .detail-info-grid {
    grid-template-columns: 1fr;
  }
  .detail-info-id {
    grid-column: auto;
  }
  .detail-head,
  .detail-footer {
    padding-left: 16px;
    padding-right: 16px;
  }
  .detail-hero,
  .detail-tabs {
    margin-left: 16px;
    margin-right: 16px;
  }
  .detail-body {
    padding-left: 16px;
    padding-right: 16px;
  }
}
</style>
