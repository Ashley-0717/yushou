<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'
import { t } from '../i18n'
import { triggerDownload } from '../utils/download'

interface DocRow {
  documentId: string
  name: string
  fileId: string
  fileType: string
  sizeBytes: number
  sensitivityLevel: string
  kbIds: string[]
  ownerName: string
  version: number
  updatedAt: string
  createdAt: string
  hasSummary: boolean
}
interface DocDetail extends DocRow {
  parseError?: Record<string, any> | null
  parseTaskId?: string
}
interface Citation {
  index?: number
  documentId?: string
  documentName?: string
  pageNo?: number
  sectionPath?: string
  quote?: string
}
interface AiSummaryState {
  status: 'IDLE' | 'RUNNING' | 'DONE' | 'FAILED'
  taskId: string
  text: string
  citations: Citation[]
  focus: string
  updatedAt: string
  error: string
}

const PAGE_SIZES = [10, 20, 50]
const MAX_UPLOAD_BYTES = 200 * 1024 * 1024
const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

const docs = ref<DocRow[]>([])
const loading = ref(false)
const loadError = ref('')
const live = ref(false)

// 8.2 列表筛选与分页
const keyword = ref('')
const fileTypeFilter = ref('')
const parseStatusFilter = ref('')
const sensitivityFilter = ref('')
const kbFilter = ref('')
const sortBy = ref('createdAt')
const sortOrder = ref('DESC')
const pageNum = ref(1)
const pageSize = ref(10)
const total = ref(0)
const pages = ref(0)

// 8.1 上传
const fileInput = ref<HTMLInputElement | null>(null)
const sensitivity = ref('L2')
const uploadKbId = ref('')
const uploading = ref(false)

// 知识库下拉（上传目标 + 列表筛选）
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

// 文档详情弹窗（基础信息 + AI 摘要页签；不展示解析结果）
const detailTarget = ref<DocRow | null>(null)
const detailData = ref<DocDetail | null>(null)
const detailLoading = ref(false)
const detailTab = ref<'basic' | 'summary'>('basic')
let detailSeq = 0

// 8.6 AI 摘要：按文档缓存生成状态与结果
const summaryFocus = ref('')
const summarySubmitting = ref(false)
const summaries = ref<Record<string, AiSummaryState>>({})

// 8.4 删除确认单（单条 / 批量共用）
const deleteTargets = ref<DocRow[]>([])
const deleting = ref(false)

const isBatchDelete = computed(() => deleteTargets.value.length > 1)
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

function fmtSize(bytes: number): string {
  if (!bytes || bytes <= 0) return '0 B'
  if (bytes >= 1024 * 1024 * 1024) return `${(bytes / 1024 / 1024 / 1024).toFixed(2)} GB`
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${bytes} B`
}

/** 后端时间为 UTC yyyy-MM-dd HH:mm:ss，页面直接展示到分钟 */
function fmtTime(value: string): string {
  const s = (value || '').replace('T', ' ').trim()
  if (!s) return '—'
  return s.length >= 16 ? s.slice(0, 16) : s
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
    kbIds: Array.isArray(x?.kbIds) ? x.kbIds.map(String) : [],
    ownerName: x?.ownerName || '—',
    version: Number(x?.version || 0),
    updatedAt: x?.updatedAt || '',
    createdAt: x?.createdAt || '',
    hasSummary: Boolean(x?.hasSummary),
  }
}

function toDetail(x: any): DocDetail {
  return {
    ...toRow(x),
    parseError: x?.parseError && typeof x.parseError === 'object' ? x.parseError : null,
    parseTaskId: String(x?.parseTaskId || ''),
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
  const ids = docs.value.map((d) => d.documentId).filter(Boolean)
  return ids.length > 0 && ids.every((id) => selectedIds.value.includes(id))
})

function toggleSelectAll(checked: boolean) {
  if (checked) {
    selectedIds.value = docs.value.map((d) => d.documentId).filter(Boolean)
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
  if (loading.value) return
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
    if (parseStatusFilter.value) params.parseStatus = parseStatusFilter.value
    if (sensitivityFilter.value) params.sensitivityLevel = sensitivityFilter.value
    if (kbFilter.value) params.kbId = kbFilter.value
    const d = await api.get('/documents', params)
    docs.value = (d?.list || []).map(toRow)
    total.value = Number(d?.total || 0)
    pages.value = Number(d?.pages || 0)
    live.value = true
    clearSelection()
  } catch {
    live.value = false
    docs.value = []
    total.value = 0
    pages.value = 0
    clearSelection()
    loadError.value = t('doc.listLoadFailed')
  } finally {
    loading.value = false
  }
}

function search() {
  pageNum.value = 1
  void load()
}

function resetFilters() {
  keyword.value = ''
  fileTypeFilter.value = ''
  parseStatusFilter.value = ''
  sensitivityFilter.value = ''
  kbFilter.value = ''
  sortBy.value = 'createdAt'
  sortOrder.value = 'DESC'
  pageNum.value = 1
  void load()
}

function goPage(p: number) {
  if (p < 1 || p > pages.value || p === pageNum.value || loading.value) return
  pageNum.value = p
  void load()
}

function changePageSize() {
  pageNum.value = 1
  void load()
}

/** 8.3 文档详情 GET /api/documents/{documentId}；同时回显 8.6 最新摘要 */
async function openDetail(row: DocRow) {
  if (!row.documentId) return
  detailTarget.value = row
  detailData.value = toDetail(row)
  detailLoading.value = true
  detailTab.value = 'basic'
  summaryFocus.value = summaries.value[row.documentId]?.focus || ''
  const seq = ++detailSeq
  void loadLatestSummary(row.documentId)
  try {
    const detail = await api.get(`/documents/${encodeURIComponent(row.documentId)}`)
    if (seq !== detailSeq) return
    detailData.value = toDetail(detail)
  } catch {
    /* 错误提示由请求拦截器统一给出，弹窗保留列表中的基础信息 */
  } finally {
    if (seq === detailSeq) detailLoading.value = false
  }
}

function closeDetail() {
  detailSeq++
  detailTarget.value = null
  detailData.value = null
  detailLoading.value = false
  detailTab.value = 'basic'
}

/** 8.6 最新摘要 GET /api/documents/{documentId}/summaries/latest */
async function loadLatestSummary(documentId: string) {
  const isRunning = () => summaries.value[documentId]?.status === 'RUNNING'
  if (!documentId || isRunning()) return
  try {
    const r = await api.get(`/documents/${encodeURIComponent(documentId)}/summaries/latest`)
    if (isRunning()) return
    if (r?.hasSummary) {
      const state: AiSummaryState = {
        status: 'DONE',
        taskId: String(r.taskId || ''),
        text: String(r.summary || ''),
        citations: Array.isArray(r.citations) ? r.citations : [],
        focus: String(r.focus || ''),
        updatedAt: String(r.updatedAt || ''),
        error: '',
      }
      summaries.value[documentId] = state
      if (detailTarget.value?.documentId === documentId) summaryFocus.value = state.focus
      const row = docs.value.find((d) => d.documentId === documentId)
      if (row) row.hasSummary = true
    } else if (!summaries.value[documentId]) {
      summaries.value[documentId] = {
        status: 'IDLE',
        taskId: '',
        text: '',
        citations: [],
        focus: '',
        updatedAt: '',
        error: '',
      }
    }
  } catch {
    /* 摘要回显失败不影响基础信息，静默降级为未生成 */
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
  if (summarySubmitting.value || summaries.value[documentId]?.status === 'RUNNING') return
  const focus = summaryFocus.value.trim()
  if (focus.length > 500) {
    toast(t('doc.focusTooLong'))
    return
  }
  summarySubmitting.value = true
  try {
    const r = await api.post(`/documents/${encodeURIComponent(documentId)}/summaries`, { focus: focus || undefined }, true)
    const taskId = String(r?.taskId || '')
    summaries.value[documentId] = {
      status: 'RUNNING',
      taskId,
      text: '',
      citations: [],
      focus,
      updatedAt: '',
      error: '',
    }
    toast(t('doc.summaryAccepted', { taskId: taskId || t('doc.submitted') }))
    if (taskId) void pollSummary(documentId, taskId, focus)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    summarySubmitting.value = false
  }
}

/** 轮询任务详情 GET /api/tasks/{taskId}，从 outputRefs.summary / outputRefs.citations 取结果 */
async function pollSummary(documentId: string, taskId: string, focus: string) {
  for (let i = 0; i < 60; i++) {
    await sleep(2000)
    const current = summaries.value[documentId]
    if (!current || current.taskId !== taskId || current.status !== 'RUNNING') return
    try {
      const task = await api.get(`/tasks/${encodeURIComponent(taskId)}`)
      const status = String(task?.status || '').toUpperCase()
      if (status === 'SUCCEEDED') {
        const refs = task?.outputRefs || {}
        const citations: Citation[] = Array.isArray(refs.citations) ? refs.citations : []
        summaries.value[documentId] = {
          status: 'DONE',
          taskId,
          text: String(refs.summary || task?.resultSummary || ''),
          citations,
          focus,
          updatedAt: String(task?.finishedAt || task?.updatedAt || ''),
          error: '',
        }
        const row = docs.value.find((d) => d.documentId === documentId)
        if (row) row.hasSummary = true
        return
      }
      if (['FAILED', 'CANCELLED', 'CANCELED', 'TIMEOUT'].includes(status)) {
        const err = task?.error || {}
        summaries.value[documentId] = {
          status: 'FAILED',
          taskId,
          text: '',
          citations: [],
          focus,
          updatedAt: '',
          error: String(err.userTip || err.message || task?.resultSummary || t('doc.summaryFailed')),
        }
        return
      }
    } catch {
      /* 单次轮询失败继续重试 */
    }
  }
  const current = summaries.value[documentId]
  if (current && current.taskId === taskId && current.status === 'RUNNING') {
    summaries.value[documentId] = {
      status: 'FAILED',
      taskId,
      text: '',
      citations: [],
      focus,
      updatedAt: '',
      error: t('doc.summaryTimeout'),
    }
  }
}

function openDeleteSingle(row: DocRow) {
  deleteTargets.value = [row]
}

function openDeleteSelected() {
  const picked = docs.value.filter((d) => isSelected(d.documentId))
  if (!picked.length) return
  deleteTargets.value = picked
}

/** 8.1 上传文档 POST /api/documents（multipart：file / name / sensitivityLevel / 可选 kbId） */
async function onFileChange(e: Event) {
  const target = e.target as HTMLInputElement
  const file = target.files?.[0]
  if (!file) return
  if (file.size > MAX_UPLOAD_BYTES) {
    toast(t('doc.tooLarge'))
    target.value = ''
    return
  }
  if (uploading.value) return
  uploading.value = true
  const form = new FormData()
  form.append('file', file)
  form.append('name', file.name)
  form.append('sensitivityLevel', sensitivity.value)
  if (uploadKbId.value) form.append('kbId', uploadKbId.value)
  try {
    const d = await api.upload('/documents', form, true)
    toast(t('doc.uploadSuccess', { name: d?.name || d?.documentId || file.name }))
  } catch {
    /* 错误提示由请求拦截器统一给出 */
    uploading.value = false
    target.value = ''
    return
  } finally {
    uploading.value = false
    target.value = ''
  }
  pageNum.value = 1
  await load()
}

/** 8.4 删除文档 DELETE /api/documents/{documentId}（返回 202 + DOCUMENT_DELETE 确认单，待日程管理「待我确认」确认） */
async function confirmDelete() {
  const targets = deleteTargets.value
  if (!targets.length || deleting.value) return
  deleting.value = true
  let accepted = 0
  let deleted = 0
  let failed = 0
  let singleConfirmId = ''
  for (const target of targets) {
    try {
      const r = await api.del(`/documents/${encodeURIComponent(target.documentId)}`, true)
      if (r?.confirmationId) {
        accepted += 1
        if (targets.length === 1) singleConfirmId = String(r.confirmationId)
      } else {
        deleted += 1
      }
    } catch {
      failed += 1
    }
  }
  deleting.value = false
  deleteTargets.value = []
  if (targets.length === 1 && !failed) {
    if (accepted) {
      toast(t('doc.deleteConfirmCreated', { id: singleConfirmId }))
    } else {
      toast(t('doc.deleted', { name: targets[0].name }))
    }
  } else {
    toast(t('doc.batchDeleteResult', { ok: accepted + deleted, fail: failed }))
  }
  if (docs.value.length === targets.length && pageNum.value > 1) pageNum.value -= 1
  await load()
  if (!docs.value.length && pageNum.value > 1) {
    pageNum.value -= 1
    await load()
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

onMounted(() => {
  void loadKbOptions()
  void load()
})
</script>

<template>
  <section class="page active">
    <!-- 8.1 上传：密级必填、可选直接加入知识库 -->
    <div v-if="canUpload" class="card card-pad" style="margin-bottom: 16px">
      <div class="docs-upload-row">
        <div class="upload-zone docs-upload-zone" :class="{ 'is-disabled': uploading }" @click="!uploading && fileInput?.click()">
          <span style="font-size:calc(18px * var(--fs, 1))">📤</span> {{ uploading ? t('doc.uploading') : t('doc.uploadZone') }}
        </div>
        <input ref="fileInput" type="file" style="display: none" @change="onFileChange" />
        <div class="docs-upload-options">
          <div class="docs-opt">
            <label for="doc-sens">{{ t('doc.sensitivity') }}</label>
            <select id="doc-sens" v-model="sensitivity">
              <option value="L1">{{ t('doc.sensL1') }}</option>
              <option value="L2">{{ t('doc.sensL2') }}</option>
              <option value="L3">{{ t('doc.sensL3') }}</option>
            </select>
          </div>
          <div class="docs-opt">
            <label for="doc-kb">{{ t('doc.addKbOptional') }}</label>
            <select id="doc-kb" v-model="uploadKbId">
              <option value="">{{ t('doc.noKbOption') }}</option>
              <option v-for="k in manageableKbs" :key="k.kbId" :value="k.kbId">{{ k.name }}</option>
            </select>
          </div>
        </div>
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
        <select v-model="parseStatusFilter" class="docs-select" :aria-label="t('doc.filterParseStatus')" @change="search">
          <option value="">{{ t('doc.allParseStatus') }}</option>
          <option value="PARSING">{{ t('doc.parseParsing') }}</option>
          <option value="PARSED">{{ t('doc.parseParsed') }}</option>
          <option value="FAILED">{{ t('doc.parseFailed') }}</option>
        </select>
        <select v-model="sensitivityFilter" class="docs-select" :aria-label="t('doc.filterSensitivity')" @change="search">
          <option value="">{{ t('doc.allSensitivity') }}</option>
          <option value="L1">{{ t('doc.sensL1') }}</option>
          <option value="L2">{{ t('doc.sensL2') }}</option>
          <option value="L3">{{ t('doc.sensL3') }}</option>
        </select>
        <select v-model="kbFilter" class="docs-select" :aria-label="t('doc.filterKb')" @change="search">
          <option value="">{{ t('doc.allKbs') }}</option>
          <option v-for="k in kbOptions" :key="k.kbId" :value="k.kbId">{{ k.name }}</option>
        </select>
        <select v-model="sortBy" class="docs-select" :aria-label="t('doc.sortField')" @change="search">
          <option value="createdAt">{{ t('doc.sortCreated') }}</option>
          <option value="updatedAt">{{ t('doc.sortUpdated') }}</option>
          <option value="name">{{ t('doc.sortName') }}</option>
        </select>
        <select v-model="sortOrder" class="docs-select" :aria-label="t('doc.sortOrder')" @change="search">
          <option value="DESC">{{ t('doc.desc') }}</option>
          <option value="ASC">{{ t('doc.asc') }}</option>
        </select>
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="search">
          {{ loading ? t('common.searching') : t('common.search') }}
        </button>
        <button class="btn btn-ghost btn-sm" @click="resetFilters">{{ t('doc.reset') }}</button>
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
            class="btn btn-ghost btn-sm docs-danger"
            :disabled="deleting"
            @click="openDeleteSelected"
          >
            {{ t('doc.batchDelete') }}
          </button>
          <button class="btn btn-ghost btn-sm" :disabled="loading" @click="load()">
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
            :disabled="!docs.length"
            :aria-label="t('doc.selectAll')"
            @change="onSelectAllChange"
          />
        </div>
        <div>{{ t('doc.colName') }}</div>
        <div>{{ t('doc.colSize') }}</div>
        <div>{{ t('doc.colTime') }}</div>
        <div class="doc-col-actions">{{ t('doc.colActions') }}</div>
      </div>

      <div v-if="!docs.length" class="empty-hint" style="padding: 36px 16px">
        {{ loading ? t('doc.loadingDocs') : (loadError || (live ? t('doc.empty') : t('doc.loadFailed'))) }}
      </div>

      <div
        v-for="d in docs"
        :key="d.documentId || d.name"
        class="doc-row"
        :class="{ selected: isSelected(d.documentId) }"
      >
        <div class="doc-col-check">
          <input
            v-if="canProcess"
            type="checkbox"
            :checked="isSelected(d.documentId)"
            :aria-label="t('doc.selectRow', { name: d.name })"
            @change="onRowCheckChange(d.documentId, $event)"
          />
        </div>
        <div class="doc-file">
          <span class="doc-file-ico" :class="`tone-${fileTone(d)}`">{{ fileBadge(d) }}</span>
          <div class="doc-file-info">
            <div class="doc-name-line">
              <span class="doc-name" :title="d.name">{{ d.name }}</span>
              <span v-if="d.hasSummary" class="summary-badge" :title="t('doc.hasSummaryTag')">✦ {{ t('doc.hasSummaryTag') }}</span>
            </div>
            <div class="doc-sub">
              {{ d.fileType }}
              <span v-if="d.kbIds.length"> · {{ t('doc.inKbs', { count: d.kbIds.length }) }}</span>
            </div>
          </div>
        </div>
        <div class="doc-col-size">{{ fmtSize(d.sizeBytes) }}</div>
        <div class="doc-col-time">{{ fmtTime(d.createdAt || d.updatedAt) }}</div>
        <div class="doc-actions">
          <button v-if="canRead" class="doc-link" @click="openDetail(d)">{{ t('doc.detail') }}</button>
          <button v-if="canRead" class="doc-link" :disabled="!d.fileId" @click="downloadDoc(d.fileId)">{{ t('doc.downloadShort') }}</button>
          <button v-if="canProcess" class="doc-link docs-danger" @click="openDeleteSingle(d)">{{ t('common.delete') }}</button>
        </div>
      </div>

      <div class="docs-pager">
        <span class="docs-sub">{{ t('doc.pageOf', { page: pageNum, pages: pages || 1 }) }}</span>
        <select v-model.number="pageSize" class="docs-select" :aria-label="t('doc.pageSizeAria')" @change="changePageSize">
          <option v-for="s in PAGE_SIZES" :key="s" :value="s">{{ t('doc.perPage', { n: s }) }}</option>
        </select>
        <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum <= 1" @click="goPage(pageNum - 1)">{{ t('doc.prevPage') }}</button>
        <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum >= pages" @click="goPage(pageNum + 1)">{{ t('doc.nextPage') }}</button>
      </div>
    </div>

    <!-- 文档详情弹窗：基础信息 + AI 摘要页签，不展示解析内容 -->
    <div v-if="detailTarget" class="modal-mask" @click.self="closeDetail">
      <div class="card card-pad modal-card detail-card">
        <div class="docs-detail-head">
          <div class="card-title" style="margin-bottom: 0">{{ t('doc.detailTitle') }}</div>
          <button class="doc-link" @click="closeDetail">{{ t('doc.close') }}</button>
        </div>
        <div class="detail-doc-name">
          <span class="doc-file-ico" :class="`tone-${fileTone(detailData || detailTarget)}`">{{ fileBadge(detailData || detailTarget) }}</span>
          <span>{{ (detailData || detailTarget).name }}</span>
        </div>

        <div class="detail-tabs" role="tablist">
          <button
            class="detail-tab"
            :class="{ active: detailTab === 'basic' }"
            role="tab"
            :aria-selected="detailTab === 'basic'"
            @click="detailTab = 'basic'"
          >
            {{ t('doc.tabBasic') }}
          </button>
          <button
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

        <template v-if="detailTab === 'basic'">
          <div v-if="detailLoading" class="empty-hint" style="padding: 20px 0">{{ t('doc.loadingDetail') }}</div>
          <div v-else-if="detailData" class="docs-meta-grid detail-meta-grid">
            <div><span class="docs-meta-label">{{ t('doc.docId') }}</span><span class="docs-id">{{ detailData.documentId }}</span></div>
            <div><span class="docs-meta-label">{{ t('doc.sensitivity') }}</span><span class="tag" :class="sensClass(detailData.sensitivityLevel)">{{ sensLabel(detailData.sensitivityLevel) }}</span></div>
            <div><span class="docs-meta-label">{{ t('doc.fileType') }}</span>{{ detailData.fileType }}</div>
            <div><span class="docs-meta-label">{{ t('doc.size') }}</span>{{ fmtSize(detailData.sizeBytes) }}</div>
            <div><span class="docs-meta-label">{{ t('doc.owner') }}</span>{{ detailData.ownerName }}</div>
            <div><span class="docs-meta-label">{{ t('doc.kb') }}</span>{{ detailKbNames }}</div>
            <div><span class="docs-meta-label">{{ t('doc.createdAt') }}</span>{{ fmtTime(detailData.createdAt) }}</div>
            <div><span class="docs-meta-label">{{ t('doc.updatedAt') }}</span>{{ fmtTime(detailData.updatedAt) }}</div>
            <div><span class="docs-meta-label">{{ t('doc.version') }}</span>{{ detailData.version }}</div>
          </div>
        </template>

        <div v-else class="summary-panel">
          <div class="rewrite-row summary-form">
            <input
              v-model="summaryFocus"
              class="chat-input"
              :maxlength="500"
              :placeholder="t('doc.focusPh')"
              :disabled="activeSummary?.status === 'RUNNING'"
              @keydown.enter.exact.prevent="generateSummary"
            />
            <button
              v-if="canProcess"
              class="btn btn-primary btn-sm"
              style="flex: none"
              :disabled="summarySubmitting || activeSummary?.status === 'RUNNING'"
              @click="generateSummary"
            >
              {{
                activeSummary?.status === 'RUNNING'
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

          <div v-if="!activeSummary || activeSummary.status === 'IDLE'" class="empty-hint" style="padding: 30px 0">
            {{ t('doc.summaryNoData') }}
          </div>
          <div
            v-else-if="activeSummary.status === 'RUNNING'"
            class="empty-hint"
            style="text-align: left; padding: 20px 0"
          >
            {{ t('doc.summaryRunning', { taskId: activeSummary.taskId || '—' }) }}
          </div>
          <div v-else-if="activeSummary.status === 'FAILED'" class="docs-warn" style="margin-top: 12px">
            {{ activeSummary.error || t('doc.summaryFailed') }}
          </div>
          <div v-else class="summary-result">
            <div class="minutes-text summary-text">{{ activeSummary.text || t('doc.summaryEmpty') }}</div>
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

        <div class="detail-footer">
          <button
            v-if="canRead && (detailData || detailTarget).fileId"
            class="btn btn-ghost btn-sm"
            @click="downloadDoc((detailData || detailTarget).fileId)"
          >
            {{ t('doc.downloadShort') }}
          </button>
          <button class="btn btn-ghost btn-sm" @click="closeDetail">{{ t('doc.close') }}</button>
        </div>
      </div>
    </div>

    <!-- 8.4 删除确认弹窗（单条 / 批量共用） -->
    <div v-if="deleteTargets.length" class="modal-mask" @click.self="deleting || (deleteTargets = [])">
      <div class="card card-pad modal-card">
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
          <button class="btn btn-ghost" :disabled="deleting" @click="deleteTargets = []">{{ t('common.cancel') }}</button>
          <button class="btn btn-danger" :disabled="deleting" @click="confirmDelete">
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
  gap: 14px;
  align-items: center;
  flex-wrap: wrap;
}
.docs-upload-zone {
  flex: 1;
  min-width: 240px;
  padding: 16px !important;
}
.docs-upload-zone.is-disabled {
  opacity: 0.6;
  cursor: wait;
}
.docs-upload-options {
  display: flex;
  gap: 12px;
  align-items: flex-end;
  flex-wrap: wrap;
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
  background: #fff;
  outline: none;
}
.docs-input {
  padding: 0 12px;
}
.docs-input:focus,
.docs-select:focus {
  border-color: var(--primary);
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
  background: #fafbfc;
  border-bottom: 1px solid var(--border);
}
.doc-row {
  min-height: 62px;
  border-bottom: 1px solid var(--border);
  text-align: left;
  transition: background 0.15s;
}
.doc-row:hover {
  background: #fafbfc;
}
.doc-row.selected {
  background: var(--primary-light);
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
  color: #fff;
  font-size:calc(10px * var(--fs, 1));
  font-weight: 700;
  letter-spacing: -0.2px;
  background: #64748b;
}
.tone-word {
  background: #2b7cd3;
}
.tone-excel {
  background: #217346;
}
.tone-ppt {
  background: #d24726;
}
.tone-pdf {
  background: #e0342f;
}
.tone-md {
  background: #7c3aed;
}
.tone-txt {
  background: #64748b;
}
.tone-image {
  background: #0d9488;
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
.docs-detail-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
}
.detail-doc-name {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size:calc(14px * var(--fs, 1));
  font-weight: 600;
  margin-bottom: 14px;
  word-break: break-all;
  text-align: left;
}
.docs-meta-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px 16px;
  font-size:calc(12.5px * var(--fs, 1));
  background: #fafbfc;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 12px 14px;
  margin-bottom: 16px;
  text-align: left;
}
.docs-meta-grid > div {
  min-width: 0;
  word-break: break-all;
}
.docs-meta-label {
  display: block;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  margin-bottom: 3px;
}
.detail-tabs {
  display: flex;
  align-items: center;
  gap: 4px;
  border-bottom: 1px solid var(--border);
  margin-bottom: 14px;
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
.summary-text {
  white-space: pre-wrap;
  word-break: break-word;
  background: #fafbfc;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 12px 14px;
  max-height: 320px;
  overflow-y: auto;
  text-align: left;
}
.summary-meta {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-top: 10px;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
}
.detail-meta-grid {
  grid-template-columns: repeat(2, minmax(0, 1fr));
  margin-bottom: 0;
}
.detail-footer {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 16px;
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
}
.detail-card {
  width: 700px;
}
.kb-warn {
  font-size:calc(12.5px * var(--fs, 1));
  color: var(--text-2);
  line-height:calc(1.8 * var(--lh, 1));
  background: var(--orange-bg);
  border: 1px solid #fde68a;
  border-radius: 8px;
  padding: 10px 12px;
  text-align: left;
}
.delete-list {
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--border);
  border-radius: 8px;
  background: #fafbfc;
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
  color: #fff;
}
.btn-danger:hover {
  background: #b91c1c;
}
@media (max-width: 900px) {
  .docs-table-head {
    display: none;
  }
  .doc-row {
    grid-template-columns: 28px minmax(0, 1fr) auto;
    row-gap: 6px;
    padding: 10px 14px;
  }
  .doc-col-size,
  .doc-col-time,
  .doc-col-actions {
    display: none;
  }
  .doc-actions {
    grid-column: 3;
    grid-row: 1;
  }
  .detail-meta-grid,
  .docs-meta-grid {
    grid-template-columns: 1fr;
  }
}
</style>
