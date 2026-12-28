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
  parseStatus: string
  indexStatus: string
  chunkCount: number
  pageCount: number
  kbIds: string[]
  ownerName: string
  version: number
  updatedAt: string
  createdAt: string
}
interface DocDetail extends DocRow {
  parseError?: Record<string, any> | null
  parseTaskId?: string
}
interface ParseBlock {
  blockId?: string
  blockType?: string
  pageNo?: number
  sectionPath?: string
  text?: string
  confidence?: string
  table?: string[][]
}
interface ParseWarning {
  pageNo?: number
  message?: string
}
interface ParseResult {
  documentId?: string
  parseStatus: string
  pageCount: number
  ocrUsed: boolean
  parserVersion: string
  blocks: ParseBlock[]
  warnings: ParseWarning[]
  elapsedMs: number
}
interface Citation {
  index?: number
  documentId?: string
  documentName?: string
  pageNo?: number
  sectionPath?: string
  quote?: string
}
interface SummaryState {
  status: 'RUNNING' | 'DONE' | 'FAILED'
  taskId: string
  text: string
  citations: Citation[]
  error: string
}

const PAGE_SIZES = [10, 20, 50]
const MAX_UPLOAD_BYTES = 200 * 1024 * 1024
const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

const docs = ref<DocRow[]>([])
const activeIndex = ref(-1)
const activeTitle = ref('')
const activeDetail = ref<DocDetail | null>(null)
const parseResult = ref<ParseResult | null>(null)
const parsePageNo = ref('')
const parseBlockType = ref('')

const loading = ref(false)
const loadError = ref('')
const live = ref(false)
let docSeq = 0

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

// 8.6 摘要（按文档缓存结果）
const rewrite = ref('')
const summaries = ref<Record<string, SummaryState>>({})
const summaryForActive = computed<SummaryState | null>(() => {
  const id = activeDetail.value?.documentId
  return id ? summaries.value[id] || null : null
})

// 8.4 删除确认单
const deleteTarget = ref<DocRow | null>(null)
const deleting = ref(false)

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

function parseLabel(status: string): string {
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

function parseClass(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'PARSED':
      return 'tag-green'
    case 'PARSING':
      return 'tag-orange'
    case 'FAILED':
      return 'tag-red'
    default:
      return 'tag-gray'
  }
}

function indexLabel(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'INDEXED':
      return t('doc.idxIndexed')
    case 'INDEXING':
      return t('doc.idxIndexing')
    case 'NOT_INDEXED':
      return t('doc.idxNotIndexed')
    case 'FAILED':
      return t('doc.idxFailed')
    case 'REMOVING':
      return t('doc.idxRemoving')
    default:
      return status || '—'
  }
}

function indexClass(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'INDEXED':
      return 'tag-green'
    case 'INDEXING':
      return 'tag-orange'
    case 'FAILED':
      return 'tag-red'
    default:
      return 'tag-gray'
  }
}

function blockTypeLabel(type: string): string {
  switch ((type || '').toUpperCase()) {
    case 'TITLE':
      return t('doc.blockTitle')
    case 'HEADING':
      return t('doc.blockHeading')
    case 'PARAGRAPH':
      return t('doc.blockParagraph')
    case 'TABLE':
      return t('doc.blockTable')
    case 'IMAGE':
      return t('doc.blockImage')
    case 'LIST':
      return t('doc.blockList')
    default:
      return type || t('doc.blockText')
  }
}

function fmtSize(bytes: number): string {
  if (!bytes || bytes <= 0) return '0 B'
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${bytes} B`
}

const parseErrorText = computed(() => {
  const detail = activeDetail.value
  const pe = detail?.parseError
  // 只有解析失败才展示原因；解析成功时后端 parse_error 为空对象 {}，不能当作错误文案
  if (!pe || detail?.parseStatus !== 'FAILED') return ''
  if (typeof pe === 'string') return pe === '{}' ? '' : pe
  const text = pe.message || pe.errorMessage || pe.userTip || pe.detail || ''
  if (text) return String(text)
  const rest = Object.values(pe).filter((v) => v !== '' && v !== null && v !== undefined)
  return rest.length ? JSON.stringify(rest.length === 1 ? rest[0] : pe) : ''
})

const activeKbNames = computed(() => {
  const d = activeDetail.value
  if (!d) return t('doc.noKb')
  if (!d.kbIds.length) return t('doc.noKb')
  return d.kbIds
    .map((id) => {
      const found = kbOptions.value.find((k) => k.kbId === id)
      return found ? found.name : id
    })
    .join('、')
})

function toRow(x: any): DocRow {
  return {
    documentId: String(x?.documentId || ''),
    name: x?.name || x?.fileName || x?.title || t('doc.unnamedDoc'),
    fileId: String(x?.fileId || ''),
    fileType: x?.fileType || x?.docType || '—',
    sizeBytes: Number(x?.sizeBytes || 0),
    sensitivityLevel: x?.sensitivityLevel || 'L2',
    parseStatus: x?.parseStatus || '',
    indexStatus: x?.indexStatus || '',
    chunkCount: Number(x?.chunkCount || 0),
    pageCount: Number(x?.pageCount || 0),
    kbIds: Array.isArray(x?.kbIds) ? x.kbIds.map(String) : [],
    ownerName: x?.ownerName || '—',
    version: Number(x?.version || 0),
    updatedAt: x?.updatedAt || '',
    createdAt: x?.createdAt || '',
  }
}

function toDetail(x: any): DocDetail {
  return {
    ...toRow(x),
    parseError: x?.parseError && typeof x.parseError === 'object' ? x.parseError : null,
    parseTaskId: String(x?.parseTaskId || ''),
  }
}

function patchRow(documentId: string, patch: Partial<DocRow>) {
  const row = docs.value.find((d) => d.documentId === documentId)
  if (row) Object.assign(row, patch)
}

function clearActive() {
  activeIndex.value = -1
  activeTitle.value = ''
  activeDetail.value = null
  parseResult.value = null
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
async function load(preferDocumentId?: string) {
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
    const list = d?.list || []
    docs.value = list.map(toRow)
    total.value = Number(d?.total || 0)
    pages.value = Number(d?.pages || 0)
    live.value = true
    if (!docs.value.length) {
      clearActive()
      return
    }
    let idx = 0
    if (preferDocumentId) {
      const found = docs.value.findIndex((x) => x.documentId === preferDocumentId)
      if (found >= 0) idx = found
    }
    await selectDoc(idx)
  } catch {
    live.value = false
    docs.value = []
    total.value = 0
    pages.value = 0
    clearActive()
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

/** 8.3 文档详情 + 8.5 解析结果 */
async function selectDoc(i: number) {
  const row = docs.value[i]
  if (!row) return
  activeIndex.value = i
  activeTitle.value = row.name
  activeDetail.value = null
  parseResult.value = null
  parsePageNo.value = ''
  parseBlockType.value = ''
  if (!row.documentId) return
  const seq = ++docSeq
  try {
    const detail = await api.get(`/documents/${encodeURIComponent(row.documentId)}`)
    if (seq !== docSeq) return
    activeDetail.value = toDetail(detail)
    activeTitle.value = activeDetail.value.name
    patchRow(row.documentId, {
      parseStatus: activeDetail.value.parseStatus,
      indexStatus: activeDetail.value.indexStatus,
      chunkCount: activeDetail.value.chunkCount,
      pageCount: activeDetail.value.pageCount,
    })
    await loadParse()
    if (seq !== docSeq) return
    if ((activeDetail.value?.parseStatus || '').toUpperCase() === 'PARSING') {
      void pollParse(row.documentId, seq)
    }
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 8.5 解析结果 GET /api/documents/{documentId}/parse_result（支持 pageNo / blockType 筛选） */
async function loadParse() {
  const detail = activeDetail.value
  if (!detail) {
    parseResult.value = null
    return
  }
  const docId = detail.documentId
  const params: Record<string, any> = {}
  const pageRaw = parsePageNo.value.trim()
  if (pageRaw) {
    const n = Number(pageRaw)
    if (Number.isInteger(n) && n > 0) params.pageNo = n
  }
  if (parseBlockType.value) params.blockType = parseBlockType.value
  try {
    const r = await api.get(`/documents/${encodeURIComponent(docId)}/parse_result`, params)
    if (activeDetail.value?.documentId !== docId) return
    parseResult.value = r || null
  } catch {
    if (activeDetail.value?.documentId === docId) parseResult.value = null
  }
}

/** 解析中时轮询详情，直到状态离开 PARSING（最多约 60 秒） */
async function pollParse(docId: string, seq: number) {
  for (let i = 0; i < 40; i++) {
    await sleep(1500)
    if (seq !== docSeq || activeDetail.value?.documentId !== docId) return
    try {
      const d = await api.get(`/documents/${encodeURIComponent(docId)}`)
      if (seq !== docSeq || activeDetail.value?.documentId !== docId) return
      activeDetail.value = toDetail(d)
      patchRow(docId, {
        parseStatus: activeDetail.value.parseStatus,
        indexStatus: activeDetail.value.indexStatus,
        chunkCount: activeDetail.value.chunkCount,
        pageCount: activeDetail.value.pageCount,
      })
      if ((activeDetail.value.parseStatus || '').toUpperCase() !== 'PARSING') {
        await loadParse()
        return
      }
    } catch {
      /* 单次轮询失败继续重试 */
    }
  }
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
  let uploadedId = ''
  try {
    const d = await api.upload('/documents', form, true)
    uploadedId = String(d?.documentId || d?.id || '')
    toast(t('doc.uploadSuccess', { name: d?.name || d?.documentId || file.name, status: parseLabel(d?.parseStatus || 'PARSING') }))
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
  await load(uploadedId || undefined)
}

/** 8.6 生成文档摘要 POST /api/documents/{documentId}/summaries（202，随后轮询任务详情） */
async function generate() {
  const d = activeDetail.value
  if (!d?.documentId) {
    toast(t('doc.selectFirst'))
    return
  }
  if (summaryForActive.value?.status === 'RUNNING') return
  const focus = rewrite.value.trim()
  if (focus.length > 500) {
    toast(t('doc.focusTooLong'))
    return
  }
  try {
    const r = await api.post(`/documents/${encodeURIComponent(d.documentId)}/summaries`, { focus: focus || undefined }, true)
    const taskId = String(r?.taskId || '')
    summaries.value[d.documentId] = { status: 'RUNNING', taskId, text: '', citations: [], error: '' }
    toast(t('doc.summaryAccepted', { taskId: taskId || t('doc.submitted') }))
    if (taskId) void pollSummary(d.documentId, taskId)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 轮询任务详情 GET /api/tasks/{taskId}，从 outputRefs.summary / outputRefs.citations 取结果 */
async function pollSummary(documentId: string, taskId: string) {
  for (let i = 0; i < 60; i++) {
    await sleep(2000)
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
          error: '',
        }
        return
      }
      if (['FAILED', 'CANCELLED', 'CANCELED', 'TIMEOUT'].includes(status)) {
        const err = task?.error || {}
        summaries.value[documentId] = {
          status: 'FAILED',
          taskId,
          text: '',
          citations: [],
          error: String(err.userTip || err.message || task?.resultSummary || t('doc.summaryFailed')),
        }
        return
      }
    } catch {
      /* 单次轮询失败继续重试 */
    }
  }
  if (summaries.value[documentId]?.status === 'RUNNING') {
    summaries.value[documentId] = {
      status: 'FAILED',
      taskId,
      text: '',
      citations: [],
      error: t('doc.summaryTimeout'),
    }
  }
}

/** 8.4 删除文档 DELETE /api/documents/{documentId}（返回 202 + DOCUMENT_DELETE 确认单，待日程管理「待我确认」确认） */
async function confirmDelete() {
  const target = deleteTarget.value
  if (!target || deleting.value) return
  deleting.value = true
  try {
    const r = await api.del(`/documents/${encodeURIComponent(target.documentId)}`, true)
    if (r?.confirmationId) {
      toast(t('doc.deleteConfirmCreated', { id: r.confirmationId }))
    } else {
      toast(t('doc.deleted', { name: target.name }))
    }
    deleteTarget.value = null
    if (docs.value.length === 1 && pageNum.value > 1) pageNum.value -= 1
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    deleting.value = false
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

    <div class="docs-layout docs-layout-wide">
      <div class="card" style="overflow: hidden; display: flex; flex-direction: column">
        <div class="docs-list-head">
          <span>{{ t('doc.myDocs', { count: total }) }}</span>
          <button class="btn btn-ghost btn-sm" :disabled="loading" @click="load()">
            {{ loading ? t('common.loading') : t('common.refresh') }}
          </button>
        </div>
        <div v-if="!docs.length" class="empty-hint" style="padding: 24px 16px">
          {{ loading ? t('doc.loadingDocs') : (loadError || (live ? t('doc.empty') : t('doc.loadFailed'))) }}
        </div>
        <div
          v-for="(d, i) in docs"
          :key="d.documentId || d.name"
          class="doc-item"
          :class="{ active: activeIndex === i }"
          @click="selectDoc(i)"
        >
          <div class="doc-ico">📄</div>
          <div style="min-width: 0; flex: 1">
            <div class="doc-name">{{ d.name }}</div>
            <div class="doc-meta">
              {{ d.fileType }} · {{ fmtSize(d.sizeBytes) }}
              <span class="tag" :class="sensClass(d.sensitivityLevel)" style="margin-left: 4px">{{ d.sensitivityLevel }}</span>
            </div>
            <div class="doc-meta">
              <span class="tag" :class="parseClass(d.parseStatus)">{{ parseLabel(d.parseStatus) }}</span>
              <span v-if="d.kbIds.length" class="tag tag-purple" style="margin-left: 4px">{{ t('doc.inKbs', { count: d.kbIds.length }) }}</span>
            </div>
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

      <div style="min-width: 0">
        <div class="card card-pad">
          <template v-if="activeDetail">
            <div class="docs-detail-head">
              <div class="card-title" style="margin-bottom: 0">{{ activeTitle }}</div>
              <div class="docs-detail-actions">
                <button v-if="canRead" class="btn btn-ghost btn-sm" :disabled="!activeDetail.fileId" @click="downloadDoc(activeDetail.fileId)">
                  {{ t('doc.download') }}
                </button>
                <button v-if="canProcess" class="btn btn-ghost btn-sm docs-danger" :disabled="deleting" @click="deleteTarget = activeDetail">
                  {{ t('common.delete') }}
                </button>
              </div>
            </div>

            <div class="docs-meta-grid">
              <div><span class="docs-meta-label">{{ t('doc.docId') }}</span><span class="docs-id">{{ activeDetail.documentId }}</span></div>
              <div>
                <span class="docs-meta-label">{{ t('doc.sensitivity') }}</span>
                <span class="tag" :class="sensClass(activeDetail.sensitivityLevel)">{{ sensLabel(activeDetail.sensitivityLevel) }}</span>
              </div>
              <div><span class="docs-meta-label">{{ t('doc.typeSize') }}</span>{{ activeDetail.fileType }} · {{ fmtSize(activeDetail.sizeBytes) }}</div>
              <div><span class="docs-meta-label">{{ t('doc.pages') }}</span>{{ t('doc.pagesCount', { count: activeDetail.pageCount }) }}</div>
              <div><span class="docs-meta-label">{{ t('doc.chunks') }}</span>{{ activeDetail.chunkCount }}</div>
              <div>
                <span class="docs-meta-label">{{ t('doc.parseStatus') }}</span>
                <span class="tag" :class="parseClass(activeDetail.parseStatus)">{{ parseLabel(activeDetail.parseStatus) }}</span>
              </div>
              <div>
                <span class="docs-meta-label">{{ t('doc.indexStatus') }}</span>
                <span class="tag" :class="indexClass(activeDetail.indexStatus)">{{ indexLabel(activeDetail.indexStatus) }}</span>
              </div>
              <div><span class="docs-meta-label">{{ t('doc.owner') }}</span>{{ activeDetail.ownerName }}</div>
              <div><span class="docs-meta-label">{{ t('doc.kb') }}</span>{{ activeKbNames }}</div>
              <div><span class="docs-meta-label">{{ t('doc.updatedAt') }}</span>{{ activeDetail.updatedAt || '—' }}</div>
              <div><span class="docs-meta-label">{{ t('doc.createdAt') }}</span>{{ activeDetail.createdAt || '—' }}</div>
              <div><span class="docs-meta-label">{{ t('doc.version') }}</span>{{ activeDetail.version }}</div>
            </div>

            <div v-if="parseErrorText" class="docs-warn" style="margin-bottom: 16px">{{ t('doc.parseErrorReason', { reason: parseErrorText }) }}</div>

            <!-- 8.5 解析结果 -->
            <div class="minutes-section">
              <h4>{{ t('doc.parseResult') }}</h4>
              <div class="docs-parse-bar">
                <input
                  v-model="parsePageNo"
                  class="docs-input docs-input-sm"
                  :placeholder="t('doc.pageNoPh')"
                  @keydown.enter.exact.prevent="loadParse"
                />
                <select v-model="parseBlockType" class="docs-select" :aria-label="t('doc.filterBlockType')" @change="loadParse">
                  <option value="">{{ t('doc.allBlockTypes') }}</option>
                  <option value="TITLE">{{ t('doc.blockTitle') }}</option>
                  <option value="HEADING">{{ t('doc.blockHeading') }}</option>
                  <option value="PARAGRAPH">{{ t('doc.blockParagraph') }}</option>
                  <option value="TABLE">{{ t('doc.blockTable') }}</option>
                  <option value="IMAGE">{{ t('doc.imageType') }}</option>
                  <option value="LIST">{{ t('doc.blockList') }}</option>
                </select>
                <button class="btn btn-ghost btn-sm" @click="loadParse">{{ t('doc.refreshParse') }}</button>
                <span v-if="(activeDetail.parseStatus || '').toUpperCase() === 'PARSING'" class="tag tag-orange">{{ t('doc.parsingAuto') }}</span>
              </div>

              <div v-if="parseResult" class="docs-parse-info">
                <span>{{ t('doc.parser', { v: parseResult.parserVersion || '—' }) }}</span>
                <span>{{ t('doc.ocr', { v: parseResult.ocrUsed ? t('doc.ocrOn') : t('doc.ocrOff') }) }}</span>
                <span>{{ t('doc.totalPages', { n: parseResult.pageCount }) }}</span>
                <span>{{ t('doc.elapsed', { n: parseResult.elapsedMs }) }}</span>
                <span>{{ t('doc.blockCount', { n: parseResult.blocks?.length ?? 0 }) }}</span>
                <span>{{ t('doc.warningCount', { n: parseResult.warnings?.length ?? 0 }) }}</span>
              </div>

              <div v-if="parseResult?.warnings?.length" class="docs-warn" style="margin-bottom: 10px">
                <div v-for="(w, wi) in parseResult.warnings" :key="wi">
                  {{ t('doc.pageWarning', { page: w.pageNo ?? '—', message: w.message || t('doc.warningDefault') }) }}
                </div>
              </div>

              <div v-if="!parseResult" class="empty-hint" style="padding: 18px 0">{{ t('doc.noParseResult') }}</div>
              <div
                v-else-if="!parseResult.blocks?.length"
                class="empty-hint"
                style="padding: 18px 0"
              >
                {{ (parseResult.parseStatus || '').toUpperCase() === 'PARSING' ? t('doc.parsingBlocks') : t('doc.noBlocks') }}
              </div>
              <div v-else class="docs-block-list">
                <div v-for="(b, bi) in parseResult.blocks" :key="b.blockId || bi" class="docs-block">
                  <div class="docs-block-head">
                    <span class="tag" :class="b.blockType === 'TABLE' ? 'tag-purple' : 'tag-blue'">{{ blockTypeLabel(b.blockType || '') }}</span>
                    <span class="docs-sub">P{{ b.pageNo ?? '—' }}</span>
                    <span v-if="b.sectionPath" class="docs-sub">{{ b.sectionPath }}</span>
                  </div>
                  <table v-if="b.blockType === 'TABLE' && b.table?.length" class="docs-table-block">
                    <tr v-for="(row, ri) in b.table" :key="ri">
                      <td v-for="(cell, ci) in row" :key="ci">{{ cell }}</td>
                    </tr>
                  </table>
                  <div v-else class="docs-block-text">{{ b.text || t('doc.noText') }}</div>
                </div>
              </div>
            </div>

            <!-- 8.6 生成文档摘要 -->
            <div v-if="canProcess" class="minutes-section">
              <h4>{{ t('doc.aiSummary') }}</h4>
              <div class="rewrite-row">
                <input
                  v-model="rewrite"
                  class="chat-input"
                  :placeholder="t('doc.focusPh')"
                  @keydown.enter.exact.prevent="generate"
                />
                <button class="btn btn-primary btn-sm" :disabled="summaryForActive?.status === 'RUNNING'" @click="generate">
                  {{ summaryForActive?.status === 'RUNNING' ? t('doc.generating') : t('doc.generate') }}
                </button>
              </div>
              <div v-if="summaryForActive" style="margin-top: 12px">
                <div v-if="summaryForActive.status === 'RUNNING'" class="empty-hint" style="text-align: left; padding: 10px 0">
                  {{ t('doc.summaryRunning', { taskId: summaryForActive.taskId || '—' }) }}
                </div>
                <div v-else-if="summaryForActive.status === 'FAILED'" class="docs-warn">
                  {{ summaryForActive.error || t('doc.summaryFailed') }}
                </div>
                <template v-else>
                  <div class="minutes-text" style="white-space: pre-wrap">{{ summaryForActive.text || t('doc.summaryEmpty') }}</div>
                  <div v-if="summaryForActive.citations.length" style="margin-top: 10px">
                    <div class="docs-sub" style="margin-bottom: 4px">{{ t('kb.citations', { count: summaryForActive.citations.length }) }}</div>
                    <div v-for="(c, ci) in summaryForActive.citations" :key="ci" class="source-card">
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
                  <div class="docs-sub" style="margin-top: 8px">{{ t('doc.summaryTaskNote', { taskId: summaryForActive.taskId }) }}</div>
                </template>
              </div>
            </div>
          </template>
          <div v-else class="empty-hint" style="padding: 48px 0">
            {{ activeTitle ? t('doc.loadingDetail') : t('doc.selectHint') }}
          </div>
        </div>
      </div>
    </div>

    <!-- 8.4 删除确认弹窗 -->
    <div v-if="deleteTarget" class="modal-mask" @click.self="deleting || (deleteTarget = null)">
      <div class="card card-pad modal-card">
        <div class="card-title" style="margin-bottom: 8px">{{ t('doc.deleteTitle', { name: deleteTarget.name }) }}</div>
        <div class="kb-warn">
          <span v-html="t('doc.deleteWarnHtml')"></span>
        </div>
        <div class="empty-hint" style="text-align: left; padding: 8px 0 0">
          documentId：<code>{{ deleteTarget.documentId }}</code>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 16px">
          <button class="btn btn-ghost" :disabled="deleting" @click="deleteTarget = null">{{ t('common.cancel') }}</button>
          <button class="btn btn-danger" :disabled="deleting" @click="confirmDelete">
            {{ deleting ? t('common.submitting') : t('doc.createDeleteConfirm') }}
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
.docs-input-sm {
  width: 110px;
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
.docs-layout-wide {
  grid-template-columns: 360px 1fr !important;
}
.docs-list-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 14px;
  border-bottom: 1px solid var(--border);
  font-size:calc(13px * var(--fs, 1));
  font-weight: 600;
}
.docs-pager {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 10px 12px;
  border-top: 1px solid var(--border);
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
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.docs-detail-actions {
  margin-left: auto;
  display: flex;
  gap: 8px;
}
.docs-danger {
  color: var(--red);
}
.docs-danger:hover {
  border-color: var(--red);
  color: var(--red);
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
.docs-warn {
  font-size:calc(12.5px * var(--fs, 1));
  color: var(--text-2);
  line-height:calc(1.8 * var(--lh, 1));
  background: var(--red-bg);
  border: 1px solid #fee2e2;
  border-radius: 8px;
  padding: 10px 12px;
  text-align: left;
}
.docs-parse-bar {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.docs-parse-info {
  display: flex;
  gap: 14px;
  flex-wrap: wrap;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-2);
  background: #fafbfc;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 8px 12px;
  margin-bottom: 10px;
}
.docs-block-list {
  max-height: 360px;
  overflow-y: auto;
  border: 1px solid var(--border);
  border-radius: 8px;
}
.docs-block {
  padding: 10px 12px;
  border-bottom: 1px solid #f3f4f6;
  text-align: left;
}
.docs-block:last-child {
  border-bottom: none;
}
.docs-block-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}
.docs-block-text {
  font-size:calc(13px * var(--fs, 1));
  line-height:calc(1.7 * var(--lh, 1));
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--text);
}
.docs-table-block {
  font-size:calc(12px * var(--fs, 1));
}
.docs-table-block td {
  padding: 6px 8px;
  border: 1px solid var(--border);
  vertical-align: top;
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
.btn-danger {
  background: var(--red);
  color: #fff;
}
.btn-danger:hover {
  background: #b91c1c;
}
@media (max-width: 1100px) {
  .docs-layout-wide {
    grid-template-columns: 1fr !important;
  }
}
</style>
