<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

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
      return 'L1 公开'
    case 'L2':
      return 'L2 内部'
    case 'L3':
      return 'L3 敏感'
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
      return '解析中'
    case 'PARSED':
      return '已解析'
    case 'FAILED':
      return '解析失败'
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
      return '已索引'
    case 'INDEXING':
      return '索引中'
    case 'NOT_INDEXED':
      return '未索引'
    case 'FAILED':
      return '索引失败'
    case 'REMOVING':
      return '移除中'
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
      return '标题'
    case 'HEADING':
      return '小标题'
    case 'PARAGRAPH':
      return '正文'
    case 'TABLE':
      return '表格'
    case 'IMAGE':
      return '图片'
    case 'LIST':
      return '列表'
    default:
      return type || '文本'
  }
}

function fmtSize(bytes: number): string {
  if (!bytes || bytes <= 0) return '0 B'
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${bytes} B`
}

const parseErrorText = computed(() => {
  const pe = activeDetail.value?.parseError
  if (!pe) return ''
  if (typeof pe === 'string') return pe
  return String(pe.message || pe.errorMessage || pe.detail || JSON.stringify(pe))
})

const activeKbNames = computed(() => {
  const d = activeDetail.value
  if (!d) return '未关联知识库'
  if (!d.kbIds.length) return '未关联知识库'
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
    name: x?.name || x?.fileName || x?.title || '未命名文档',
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
  try {
    const [kbPage, meData] = await Promise.all([
      api.get('/knowledge_bases', { pageNum: 1, pageSize: 100 }),
      api.get('/auth/me').catch(() => null),
    ])
    kbOptions.value = (kbPage?.list || []).map((k: any) => ({
      kbId: String(k.kbId || ''),
      name: k.name || '未命名知识库',
      ownerId: String(k.ownerId || ''),
    }))
    const u = meData?.user || {}
    me.value = {
      userId: String(u.userId || ''),
      permissions: Array.isArray(u.permissions) ? u.permissions : [],
    }
  } catch {
    /* 知识库列表加载失败不阻塞文档页使用 */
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
    loadError.value = '文档列表加载失败，请稍后重试'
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
    toast('文件超过 200MB 上限，请压缩或拆分后再上传')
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
    toast(`上传成功：${d?.name || d?.documentId || file.name}（${parseLabel(d?.parseStatus || 'PARSING')}）`)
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
    toast('请先上传或选择一份文档')
    return
  }
  if (summaryForActive.value?.status === 'RUNNING') return
  const focus = rewrite.value.trim()
  if (focus.length > 500) {
    toast('摘要关注点不能超过 500 个字符')
    return
  }
  try {
    const r = await api.post(`/documents/${encodeURIComponent(d.documentId)}/summaries`, { focus: focus || undefined }, true)
    const taskId = String(r?.taskId || '')
    summaries.value[d.documentId] = { status: 'RUNNING', taskId, text: '', citations: [], error: '' }
    toast(`摘要任务已受理：${taskId || '已提交'}`)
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
      const t = await api.get(`/tasks/${encodeURIComponent(taskId)}`)
      const status = String(t?.status || '').toUpperCase()
      if (status === 'SUCCEEDED') {
        const refs = t?.outputRefs || {}
        const citations: Citation[] = Array.isArray(refs.citations) ? refs.citations : []
        summaries.value[documentId] = {
          status: 'DONE',
          taskId,
          text: String(refs.summary || t?.resultSummary || ''),
          citations,
          error: '',
        }
        return
      }
      if (['FAILED', 'CANCELLED', 'CANCELED', 'TIMEOUT'].includes(status)) {
        const err = t?.error || {}
        summaries.value[documentId] = {
          status: 'FAILED',
          taskId,
          text: '',
          citations: [],
          error: String(err.userTip || err.message || t?.resultSummary || '摘要生成失败，请稍后重试'),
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
      error: '任务执行时间较长，请稍后在「任务中心」查看结果',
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
      toast(`删除确认单已生成（${r.confirmationId}），请在 24 小时内到「日程管理 → 待我确认」确认`)
    } else {
      toast(`文档已删除：${target.name}`)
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
    toast('该文档没有可下载的文件')
    return
  }
  try {
    const r = await api.get(`/files/${encodeURIComponent(fileId)}/download_url`)
    const url = String(r?.downloadUrl || '')
    if (!url) {
      toast('未获取到下载链接')
      return
    }
    window.open(url, '_blank', 'noopener')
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
    <div class="card card-pad" style="margin-bottom: 16px">
      <div class="docs-upload-row">
        <div class="upload-zone docs-upload-zone" :class="{ 'is-disabled': uploading }" @click="!uploading && fileInput?.click()">
          <span style="font-size:calc(18px * var(--fs, 1))">📤</span> {{ uploading ? '上传中…' : '点击上传文档开始处理' }}
        </div>
        <input ref="fileInput" type="file" style="display: none" @change="onFileChange" />
        <div class="docs-upload-options">
          <div class="docs-opt">
            <label for="doc-sens">密级</label>
            <select id="doc-sens" v-model="sensitivity">
              <option value="L1">L1 公开</option>
              <option value="L2">L2 内部</option>
              <option value="L3">L3 敏感</option>
            </select>
          </div>
          <div class="docs-opt">
            <label for="doc-kb">同时加入知识库（选填）</label>
            <select id="doc-kb" v-model="uploadKbId">
              <option value="">不上传到知识库</option>
              <option v-for="k in manageableKbs" :key="k.kbId" :value="k.kbId">{{ k.name }}</option>
            </select>
          </div>
        </div>
      </div>
      <div class="docs-upload-hint">
        支持 PDF / Word / PPT / Excel / TXT / Markdown / 图片；单文件不超过 200MB；上传后异步解析，页面会自动刷新解析状态。
      </div>
    </div>

    <!-- 8.2 筛选与排序 -->
    <div class="card card-pad" style="margin-bottom: 16px">
      <div class="docs-filter-row">
        <input
          v-model="keyword"
          class="docs-input"
          placeholder="搜索文档名称"
          @keydown.enter.exact.prevent="search"
        />
        <select v-model="fileTypeFilter" class="docs-select" aria-label="按文件类型筛选" @change="search">
          <option value="">全部类型</option>
          <option value="PDF">PDF</option>
          <option value="DOCX">DOCX</option>
          <option value="DOC">DOC</option>
          <option value="PPTX">PPTX</option>
          <option value="PPT">PPT</option>
          <option value="XLSX">XLSX</option>
          <option value="XLS">XLS</option>
          <option value="TXT">TXT</option>
          <option value="MD">MD</option>
          <option value="IMAGE">图片</option>
        </select>
        <select v-model="parseStatusFilter" class="docs-select" aria-label="按解析状态筛选" @change="search">
          <option value="">全部解析状态</option>
          <option value="PARSING">解析中</option>
          <option value="PARSED">已解析</option>
          <option value="FAILED">解析失败</option>
        </select>
        <select v-model="sensitivityFilter" class="docs-select" aria-label="按密级筛选" @change="search">
          <option value="">全部密级</option>
          <option value="L1">L1 公开</option>
          <option value="L2">L2 内部</option>
          <option value="L3">L3 敏感</option>
        </select>
        <select v-model="kbFilter" class="docs-select" aria-label="按所属知识库筛选" @change="search">
          <option value="">全部知识库</option>
          <option v-for="k in kbOptions" :key="k.kbId" :value="k.kbId">{{ k.name }}</option>
        </select>
        <select v-model="sortBy" class="docs-select" aria-label="排序字段" @change="search">
          <option value="createdAt">按创建时间</option>
          <option value="updatedAt">按更新时间</option>
          <option value="name">按名称</option>
        </select>
        <select v-model="sortOrder" class="docs-select" aria-label="排序方向" @change="search">
          <option value="DESC">降序</option>
          <option value="ASC">升序</option>
        </select>
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="search">
          {{ loading ? '查询中…' : '搜索' }}
        </button>
        <button class="btn btn-ghost btn-sm" @click="resetFilters">重置</button>
      </div>
    </div>

    <div class="docs-layout docs-layout-wide">
      <div class="card" style="overflow: hidden; display: flex; flex-direction: column">
        <div class="docs-list-head">
          <span>我的文档（{{ total }}）</span>
          <button class="btn btn-ghost btn-sm" :disabled="loading" @click="load()">
            {{ loading ? '加载中…' : '↻ 刷新' }}
          </button>
        </div>
        <div v-if="!docs.length" class="empty-hint" style="padding: 24px 16px">
          {{ loading ? '正在加载文档…' : (loadError || (live ? '暂无符合条件的文档' : '文档加载失败，请稍后重试')) }}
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
              <span v-if="d.kbIds.length" class="tag tag-purple" style="margin-left: 4px">已入 {{ d.kbIds.length }} 个知识库</span>
            </div>
          </div>
        </div>
        <div class="docs-pager">
          <span class="docs-sub">第 {{ pageNum }} / {{ pages || 1 }} 页</span>
          <select v-model.number="pageSize" class="docs-select" aria-label="每页条数" @change="changePageSize">
            <option v-for="s in PAGE_SIZES" :key="s" :value="s">{{ s }} 条/页</option>
          </select>
          <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum <= 1" @click="goPage(pageNum - 1)">上一页</button>
          <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum >= pages" @click="goPage(pageNum + 1)">下一页</button>
        </div>
      </div>

      <div style="min-width: 0">
        <div class="card card-pad">
          <template v-if="activeDetail">
            <div class="docs-detail-head">
              <div class="card-title" style="margin-bottom: 0">{{ activeTitle }}</div>
              <div class="docs-detail-actions">
                <button class="btn btn-ghost btn-sm" :disabled="!activeDetail.fileId" @click="downloadDoc(activeDetail.fileId)">
                  ⬇ 下载原文件
                </button>
                <button class="btn btn-ghost btn-sm docs-danger" :disabled="deleting" @click="deleteTarget = activeDetail">
                  删除
                </button>
              </div>
            </div>

            <div class="docs-meta-grid">
              <div><span class="docs-meta-label">文档 ID</span><span class="docs-id">{{ activeDetail.documentId }}</span></div>
              <div>
                <span class="docs-meta-label">密级</span>
                <span class="tag" :class="sensClass(activeDetail.sensitivityLevel)">{{ sensLabel(activeDetail.sensitivityLevel) }}</span>
              </div>
              <div><span class="docs-meta-label">类型 / 大小</span>{{ activeDetail.fileType }} · {{ fmtSize(activeDetail.sizeBytes) }}</div>
              <div><span class="docs-meta-label">页数</span>{{ activeDetail.pageCount }} 页</div>
              <div><span class="docs-meta-label">切片数</span>{{ activeDetail.chunkCount }}</div>
              <div>
                <span class="docs-meta-label">解析状态</span>
                <span class="tag" :class="parseClass(activeDetail.parseStatus)">{{ parseLabel(activeDetail.parseStatus) }}</span>
              </div>
              <div>
                <span class="docs-meta-label">索引状态</span>
                <span class="tag" :class="indexClass(activeDetail.indexStatus)">{{ indexLabel(activeDetail.indexStatus) }}</span>
              </div>
              <div><span class="docs-meta-label">负责人</span>{{ activeDetail.ownerName }}</div>
              <div><span class="docs-meta-label">所属知识库</span>{{ activeKbNames }}</div>
              <div><span class="docs-meta-label">更新时间</span>{{ activeDetail.updatedAt || '—' }}</div>
              <div><span class="docs-meta-label">创建时间</span>{{ activeDetail.createdAt || '—' }}</div>
              <div><span class="docs-meta-label">版本号</span>{{ activeDetail.version }}</div>
            </div>

            <div v-if="parseErrorText" class="docs-warn" style="margin-bottom: 16px">解析失败原因：{{ parseErrorText }}</div>

            <!-- 8.5 解析结果 -->
            <div class="minutes-section">
              <h4>解析结果</h4>
              <div class="docs-parse-bar">
                <input
                  v-model="parsePageNo"
                  class="docs-input docs-input-sm"
                  placeholder="页码，如 1"
                  @keydown.enter.exact.prevent="loadParse"
                />
                <select v-model="parseBlockType" class="docs-select" aria-label="按块类型筛选" @change="loadParse">
                  <option value="">全部块类型</option>
                  <option value="TITLE">标题</option>
                  <option value="HEADING">小标题</option>
                  <option value="PARAGRAPH">正文</option>
                  <option value="TABLE">表格</option>
                  <option value="IMAGE">图片</option>
                  <option value="LIST">列表</option>
                </select>
                <button class="btn btn-ghost btn-sm" @click="loadParse">刷新解析结果</button>
                <span v-if="(activeDetail.parseStatus || '').toUpperCase() === 'PARSING'" class="tag tag-orange">解析中，自动刷新…</span>
              </div>

              <div v-if="parseResult" class="docs-parse-info">
                <span>解析器：{{ parseResult.parserVersion || '—' }}</span>
                <span>OCR：{{ parseResult.ocrUsed ? '已启用' : '未使用' }}</span>
                <span>总页数：{{ parseResult.pageCount }}</span>
                <span>耗时：{{ parseResult.elapsedMs }} ms</span>
                <span>块数：{{ parseResult.blocks?.length ?? 0 }}</span>
                <span>告警：{{ parseResult.warnings?.length ?? 0 }}</span>
              </div>

              <div v-if="parseResult?.warnings?.length" class="docs-warn" style="margin-bottom: 10px">
                <div v-for="(w, wi) in parseResult.warnings" :key="wi">
                  第 {{ w.pageNo ?? '—' }} 页：{{ w.message || '解析告警' }}
                </div>
              </div>

              <div v-if="!parseResult" class="empty-hint" style="padding: 18px 0">暂无解析结果</div>
              <div
                v-else-if="!parseResult.blocks?.length"
                class="empty-hint"
                style="padding: 18px 0"
              >
                {{ (parseResult.parseStatus || '').toUpperCase() === 'PARSING' ? '文档正在解析中，完成后会自动显示内容块' : '没有符合条件的解析内容块' }}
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
                  <div v-else class="docs-block-text">{{ b.text || '（无文本）' }}</div>
                </div>
              </div>
            </div>

            <!-- 8.6 生成文档摘要 -->
            <div class="minutes-section">
              <h4>AI 摘要</h4>
              <div class="rewrite-row">
                <input
                  v-model="rewrite"
                  class="chat-input"
                  placeholder="关注点（选填，≤500 字），例如：重点提取排期风险与负责人…"
                  @keydown.enter.exact.prevent="generate"
                />
                <button class="btn btn-primary btn-sm" :disabled="summaryForActive?.status === 'RUNNING'" @click="generate">
                  {{ summaryForActive?.status === 'RUNNING' ? '生成中…' : '生成摘要' }}
                </button>
              </div>
              <div v-if="summaryForActive" style="margin-top: 12px">
                <div v-if="summaryForActive.status === 'RUNNING'" class="empty-hint" style="text-align: left; padding: 10px 0">
                  正在生成摘要（任务 {{ summaryForActive.taskId || '—' }}），完成后自动显示…
                </div>
                <div v-else-if="summaryForActive.status === 'FAILED'" class="docs-warn">
                  {{ summaryForActive.error || '摘要生成失败，请稍后重试' }}
                </div>
                <template v-else>
                  <div class="minutes-text" style="white-space: pre-wrap">{{ summaryForActive.text || '（摘要内容为空）' }}</div>
                  <div v-if="summaryForActive.citations.length" style="margin-top: 10px">
                    <div class="docs-sub" style="margin-bottom: 4px">引用来源（{{ summaryForActive.citations.length }}）</div>
                    <div v-for="(c, ci) in summaryForActive.citations" :key="ci" class="source-card">
                      <div class="src-name">
                        <span class="cite">{{ c.index ?? ci + 1 }}</span>
                        {{ c.documentName || '文档' }}
                      </div>
                      <div class="src-meta">
                        P{{ c.pageNo ?? '—' }}
                        <span v-if="c.sectionPath"> · {{ c.sectionPath }}</span>
                      </div>
                      <div style="margin-top: 4px; color: var(--text-2)">{{ c.quote || '' }}</div>
                    </div>
                  </div>
                  <div class="docs-sub" style="margin-top: 8px">结果同时保留在「任务中心」任务 {{ summaryForActive.taskId }} 中</div>
                </template>
              </div>
            </div>
          </template>
          <div v-else class="empty-hint" style="padding: 48px 0">
            {{ activeTitle ? '正在加载文档详情…' : '请选择或上传一份文档，查看解析结果与 AI 摘要' }}
          </div>
        </div>
      </div>
    </div>

    <!-- 8.4 删除确认弹窗 -->
    <div v-if="deleteTarget" class="modal-mask" @click.self="deleting || (deleteTarget = null)">
      <div class="card card-pad modal-card">
        <div class="card-title" style="margin-bottom: 8px">删除文档 · {{ deleteTarget.name }}</div>
        <div class="kb-warn">
          删除不会立即执行：系统将生成一张 <b>DOCUMENT_DELETE</b> 删除确认单（24 小时内有效），<br />
          需到「日程管理 → 待我确认」中确认后才会真正删除文档及切片；若您之前在文档页有权限，确认前文档仍可正常查看。
        </div>
        <div class="empty-hint" style="text-align: left; padding: 8px 0 0">
          documentId：<code>{{ deleteTarget.documentId }}</code>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 16px">
          <button class="btn btn-ghost" :disabled="deleting" @click="deleteTarget = null">取消</button>
          <button class="btn btn-danger" :disabled="deleting" @click="confirmDelete">
            {{ deleting ? '提交中…' : '生成删除确认单' }}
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
