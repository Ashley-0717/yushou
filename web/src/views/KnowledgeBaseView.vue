<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import MultiSelectDropdown from '../components/MultiSelectDropdown.vue'
import { api } from '../api/http'
import { useReauth } from '../composables/useReauth'
import { t } from '../i18n'
import { triggerDownload } from '../utils/download'
import { formatLocalTime } from '../utils/time'

interface KbAcl {
  scope?: string
  deptIds?: string[]
  roleCodes?: string[]
  userIds?: string[]
}
interface KbRow {
  kbId: string
  name: string
  description: string
  aclScope: string
  sensitivityLevel: string
  enabled: boolean
  ownerId: string
  ownerName: string
  documentCount: number
  chunkCount: number
  embeddingModel: string
  indexStatus: string
  indexVersion: number
  version: number
  createdAt: string
  updatedAt: string
}
interface AclDetail {
  scope: string
  deptIds: string[]
  roleCodes: string[]
  userIds: string[]
}
interface KbDetail {
  kbId: string
  name: string
  description: string
  acl: AclDetail
  sensitivityLevel: string
  enabled: boolean
  ownerId: string
  ownerName: string
  documentCount: number
  chunkCount: number
  embeddingModel: string
  indexStatus: string
  indexVersion: number
  version: number
  createdAt: string
  updatedAt: string
  indexInfo: { status: string; indexVersion: number; lastIndexedAt: string; failedReason?: string } | null
}
interface KbDocRow {
  documentId: string
  name: string
  fileId: string
  fileType: string
  sizeBytes: number
  sensitivityLevel: string
  parseStatus: string
  indexStatus: string
  chunkCount: number
  updatedAt: string
  createdAt: string
}
interface MyDocRow {
  documentId: string
  name: string
  fileType: string
  parseStatus: string
  sensitivityLevel: string
  sizeBytes: number
}
interface AclOptions {
  departments: { deptId: string; name: string }[]
  roles: { code: string; name: string }[]
  members: { userId: string; name: string }[]
}

const PAGE_SIZES = [10, 20, 50]
const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

const rows = ref<KbRow[]>([])
const loading = ref(false)
const loadError = ref('')
const live = ref(false)

const keyword = ref('')
const sensitivityFilter = ref('')
const enabledFilter = ref('')
const pageNum = ref(1)
const pageSize = ref(10)
const total = ref(0)
const pages = ref(0)

const me = ref<{ userId: string; roles: string[]; permissions: string[] }>({ userId: '', roles: [], permissions: [] })
const canManage = computed(() => me.value.permissions.includes('kb:manage'))

// 可见范围（ACL）下拉选项：部门 / 角色 / 在职成员，来自 GET /api/knowledge_bases/acl_options
const aclOptions = ref<AclOptions>({ departments: [], roles: [], members: [] })
const aclOptionsLoading = ref(false)
const aclOptionsLoaded = ref(false)
const deptOptions = computed(() => aclOptions.value.departments.map((d) => ({ value: d.deptId, label: d.name || d.deptId })))
const roleOptions = computed(() => aclOptions.value.roles.map((r) => ({ value: r.code, label: r.name || r.code })))
const memberOptions = computed(() => aclOptions.value.members.map((m) => ({ value: m.userId, label: m.name || m.userId })))
const deptNameById = computed(() => new Map(aclOptions.value.departments.map((d) => [d.deptId, d.name])))
const roleNameByCode = computed(() => new Map(aclOptions.value.roles.map((r) => [r.code, r.name])))
const memberNameById = computed(() => new Map(aclOptions.value.members.map((m) => [m.userId, m.name])))

async function loadAclOptions() {
  if (aclOptionsLoading.value) return
  aclOptionsLoading.value = true
  try {
    const d = await api.get('/knowledge_bases/acl_options')
    aclOptions.value = {
      departments: (Array.isArray(d?.departments) ? d.departments : [])
        .map((x: any) => ({ deptId: String(x?.deptId || ''), name: String(x?.name || '') }))
        .filter((x: { deptId: string }) => x.deptId),
      roles: (Array.isArray(d?.roles) ? d.roles : [])
        .map((x: any) => ({ code: String(x?.code || ''), name: String(x?.name || '') }))
        .filter((x: { code: string }) => x.code),
      members: (Array.isArray(d?.members) ? d.members : [])
        .map((x: any) => ({ userId: String(x?.userId || ''), name: String(x?.name || '') }))
        .filter((x: { userId: string }) => x.userId),
    }
    aclOptionsLoaded.value = true
  } catch {
    /* 选项加载失败时保留旧数据，页面下拉显示为空并提示 */
  } finally {
    aclOptionsLoading.value = false
  }
}

function ensureAclOptions() {
  if (!aclOptionsLoaded.value) void loadAclOptions()
}

/**
 * 管理/删除限定在可见范围内（本人 / ACL / 公开）：列表只返回当前用户可见的知识库，
 * 因此非 owner 的 kb:manage 持有者可管理列表中可见的知识库；最终由服务端二次校验。
 */
function canDelete(row: KbRow): boolean {
  return row.ownerId === me.value.userId || canManage.value
}

// ------------------------------------------------------------------ 7.2 新建
const showCreate = ref(false)
const creating = ref(false)
const form = ref({
  name: '',
  description: '',
  sensitivityLevel: 'L2',
  scope: 'ALL',
  deptIds: [] as string[],
  roleCodes: [] as string[],
  userIds: [] as string[],
  enabled: true,
})

// ------------------------------------------------------------------ 7.5 删除
const deleteTarget = ref<KbRow | null>(null)
const deleting = ref(false)
const { verifying, verify, reset: resetReauth } = useReauth()

// ------------------------------------------------------------------ 7.3 详情与管理
const detailOpen = ref(false)
const detailLoading = ref(false)
const detail = ref<KbDetail | null>(null)
const detailKbId = ref('')
let pollSeq = 0

const canManageDetail = computed(() => {
  const d = detail.value
  if (!d) return false
  return canManage.value || d.ownerId === me.value.userId
})

const detailAclText = computed(() => {
  const d = detail.value
  if (!d) return '—'
  const a = d.acl
  if (a.scope === 'DEPT') {
    const names = a.deptIds.map((id) => deptNameById.value.get(id) || id)
    return t('kbmanage.aclDept', { names: names.join('、') || '—' })
  }
  if (a.scope === 'ROLE') {
    const names = a.roleCodes.map((code) => roleNameByCode.value.get(code) || code)
    return t('kbmanage.aclRole', { names: names.join('、') || '—' })
  }
  if (a.scope === 'USER') {
    const names = a.userIds.map((id) => memberNameById.value.get(id) || id)
    return t('kbmanage.aclUser', { names: names.join('、') || '—' })
  }
  return aclLabel(a.scope)
})

// 7.6 库内文档
const kbDocs = ref<KbDocRow[]>([])
const docsLoading = ref(false)
const docsError = ref('')
const docKeyword = ref('')
const docParseStatus = ref('')
const docIndexStatus = ref('')
const docPageNum = ref(1)
const docPageSize = ref(10)
const docTotal = ref(0)
const docPages = ref(0)

// 7.4 编辑
const showEdit = ref(false)
const editing = ref(false)
const editForm = ref({
  name: '',
  description: '',
  sensitivityLevel: 'L2',
  scope: 'ALL',
  deptIds: [] as string[],
  roleCodes: [] as string[],
  userIds: [] as string[],
  enabled: true,
})

// 7.7 添加文档
const showAddDocs = ref(false)
const addDocsLoading = ref(false)
const addDocsKeyword = ref('')
const myDocs = ref<MyDocRow[]>([])
const existingKbDocIds = ref<Set<string>>(new Set())
const selectedDocIds = ref<string[]>([])
const addingDocs = ref(false)
// 弹窗内暂存本地文件：与「我的文档」一致，先选文件、设密级，点「添加文档」才真正上传并加入知识库
const ADD_LOCAL_MAX_BYTES = 200 * 1024 * 1024
const ADD_LOCAL_ACCEPT = '.pdf,.doc,.docx,.ppt,.pptx,.xls,.xlsx,.txt,.md,.png,.jpg,.jpeg,.webp'
const ADD_LOCAL_ALLOWED_EXT = ['pdf', 'doc', 'docx', 'ppt', 'pptx', 'xls', 'xlsx', 'txt', 'md', 'png', 'jpg', 'jpeg', 'webp']
const addLocalInput = ref<HTMLInputElement | null>(null)
const addLocalFile = ref<File | null>(null)
const addLocalSensitivity = ref('L2')
const addLocalPercent = ref(0)
const addLocalDragOver = ref(false)

// 7.8 移除文档
const removeTarget = ref<KbDocRow | null>(null)
const removing = ref(false)

// 编辑库内文档（名称 / 密级）
const docEditTarget = ref<KbDocRow | null>(null)
const docEditLoading = ref(false)
const docEditSaving = ref(false)
const docEditForm = ref({ name: '', sensitivityLevel: 'L2', version: 0 })

// 7.9 重新整理知识库（原「重建索引」，对用户隐藏索引/向量等技术术语）
const showReindex = ref(false)
const reindexReason = ref('')
const reindexing = ref(false)
/** 失败提示里的原始技术原因默认折叠 */
const reindexFailDetailOpen = ref(false)
/** 详情头「更多」维护菜单 */
const moreOpen = ref(false)
const moreRef = ref<HTMLElement | null>(null)

function toggleMore() {
  moreOpen.value = !moreOpen.value
}

function onDocClick(e: MouseEvent) {
  if (!moreOpen.value) return
  if (moreRef.value && !moreRef.value.contains(e.target as Node)) moreOpen.value = false
}

function aclLabel(scope: string): string {
  switch ((scope || '').toUpperCase()) {
    case 'ALL':
      return t('kbmanage.aclAll')
    case 'DEPT':
      return t('kbmanage.aclDeptShort')
    case 'ROLE':
      return t('kbmanage.aclRoleShort')
    case 'USER':
      return t('kbmanage.aclUserShort')
    default:
      return scope || '—'
  }
}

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

function indexLabel(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'READY':
      return t('kbmanage.idxReady')
    case 'REBUILDING':
      return t('kbmanage.idxRebuilding')
    case 'FAILED':
      return t('kbmanage.idxFailed')
    default:
      return status || '—'
  }
}

function indexClass(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'READY':
      return 'tag-green'
    case 'REBUILDING':
      return 'tag-orange'
    case 'FAILED':
      return 'tag-red'
    default:
      return 'tag-gray'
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

function docIndexLabel(status: string): string {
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

function docIndexClass(status: string): string {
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

function fmtSize(bytes: number): string {
  if (!bytes || bytes <= 0) return '0 B'
  if (bytes >= 1024 * 1024) return `${(bytes / 1024 / 1024).toFixed(1)} MB`
  if (bytes >= 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${bytes} B`
}

function toRow(x: any): KbRow {
  const acl: KbAcl = x?.acl || {}
  return {
    kbId: String(x?.kbId || ''),
    name: x?.name || t('kb.unnamedKb'),
    description: x?.description || '',
    aclScope: acl.scope || 'ALL',
    sensitivityLevel: x?.sensitivityLevel || 'L2',
    enabled: x?.enabled !== false,
    ownerId: String(x?.ownerId || ''),
    ownerName: x?.ownerName || '—',
    documentCount: Number(x?.documentCount || 0),
    chunkCount: Number(x?.chunkCount || 0),
    embeddingModel: x?.embeddingModel || '',
    indexStatus: x?.indexStatus || 'READY',
    indexVersion: Number(x?.indexVersion || 0),
    version: Number(x?.version || 0),
    createdAt: x?.createdAt || '',
    updatedAt: x?.updatedAt || '',
  }
}

function toDetail(x: any): KbDetail {
  const aclIn = x?.acl || {}
  const acl: AclDetail = {
    scope: aclIn.scope || 'ALL',
    deptIds: Array.isArray(aclIn.deptIds) ? aclIn.deptIds.map(String) : [],
    roleCodes: Array.isArray(aclIn.roleCodes) ? aclIn.roleCodes.map(String) : [],
    userIds: Array.isArray(aclIn.userIds) ? aclIn.userIds.map(String) : [],
  }
  const info = x?.indexInfo
  return {
    kbId: String(x?.kbId || ''),
    name: x?.name || t('kb.unnamedKb'),
    description: x?.description || '',
    acl,
    sensitivityLevel: x?.sensitivityLevel || 'L2',
    enabled: x?.enabled !== false,
    ownerId: String(x?.ownerId || ''),
    ownerName: x?.ownerName || '—',
    documentCount: Number(x?.documentCount || 0),
    chunkCount: Number(x?.chunkCount || 0),
    embeddingModel: x?.embeddingModel || '',
    indexStatus: x?.indexStatus || info?.status || 'READY',
    indexVersion: Number(x?.indexVersion ?? info?.indexVersion ?? 0),
    version: Number(x?.version || 0),
    createdAt: x?.createdAt || '',
    updatedAt: x?.updatedAt || '',
    indexInfo: info
      ? {
          status: info.status || 'READY',
          indexVersion: Number(info.indexVersion || 0),
          lastIndexedAt: info.lastIndexedAt || '',
          failedReason: info.failedReason || '',
        }
      : null,
  }
}

function toKbDoc(x: any): KbDocRow {
  return {
    documentId: String(x?.documentId || ''),
    name: x?.name || t('doc.unnamedDoc'),
    fileId: String(x?.fileId || ''),
    fileType: x?.fileType || '—',
    sizeBytes: Number(x?.sizeBytes || 0),
    sensitivityLevel: x?.sensitivityLevel || 'L2',
    parseStatus: x?.parseStatus || '',
    indexStatus: x?.indexStatus || '',
    chunkCount: Number(x?.chunkCount || 0),
    updatedAt: x?.updatedAt || '',
    createdAt: x?.createdAt || '',
  }
}

/** 7.1 知识库列表：关键字、密级、启用状态、分页均走后端查询参数 */
async function load() {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const params: Record<string, any> = { pageNum: pageNum.value, pageSize: pageSize.value }
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    if (sensitivityFilter.value) params.sensitivityLevel = sensitivityFilter.value
    if (enabledFilter.value !== '') params.enabled = enabledFilter.value === 'true'
    const d = await api.get('/knowledge_bases', params)
    const list = d?.list || []
    rows.value = list.map(toRow)
    total.value = Number(d?.total || 0)
    pages.value = Number(d?.pages || 0)
    live.value = true
  } catch {
    live.value = false
    rows.value = []
    total.value = 0
    pages.value = 0
    loadError.value = t('kbmanage.listLoadFailed')
  } finally {
    loading.value = false
  }
}

async function loadMe() {
  try {
    const d = await api.get('/auth/me')
    const u = d?.user || {}
    me.value = {
      userId: String(u.userId || ''),
      roles: Array.isArray(u.roles) ? u.roles : [],
      permissions: Array.isArray(u.permissions) ? u.permissions : [],
    }
  } catch {
    /* 错误提示由请求拦截器统一给出；无法确认权限时隐藏写操作按钮 */
  }
}

function search() {
  pageNum.value = 1
  void load()
}

function resetFilters() {
  keyword.value = ''
  sensitivityFilter.value = ''
  enabledFilter.value = ''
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

/** 构造并校验 ACL 请求体：范围非法或缺明细时 toast 提示并返回 null */
function buildAcl(scope: string, deptIds: string[], roleCodes: string[], userIds: string[]): KbAcl | null {
  const acl: KbAcl = { scope }
  if (scope === 'DEPT') {
    const ids = deptIds.map((v) => v.trim()).filter(Boolean)
    if (!ids.length) {
      toast(t('kbmanage.deptRequired'))
      return null
    }
    acl.deptIds = ids
  } else if (scope === 'ROLE') {
    const codes = roleCodes.map((v) => v.trim()).filter(Boolean)
    if (!codes.length) {
      toast(t('kbmanage.roleRequired'))
      return null
    }
    acl.roleCodes = codes
  } else if (scope === 'USER') {
    const ids = userIds.map((v) => v.trim()).filter(Boolean)
    if (!ids.length) {
      toast(t('kbmanage.userRequired'))
      return null
    }
    acl.userIds = ids
  }
  return acl
}

function openCreate() {
  ensureAclOptions()
  form.value = {
    name: '',
    description: '',
    sensitivityLevel: 'L2',
    scope: 'ALL',
    deptIds: [],
    roleCodes: [],
    userIds: [],
    enabled: true,
  }
  showCreate.value = true
}

/** 7.2 创建知识库：POST /api/knowledge_bases（需 kb:manage + Idempotency-Key） */
async function submitCreate() {
  if (creating.value) return
  const name = form.value.name.trim()
  const description = form.value.description.trim()
  if (!name) {
    toast(t('kbmanage.nameRequired'))
    return
  }
  if (name.length > 64) {
    toast(t('kbmanage.nameTooLong'))
    return
  }
  if (description.length > 500) {
    toast(t('kbmanage.descTooLong'))
    return
  }
  const acl = buildAcl(form.value.scope, form.value.deptIds, form.value.roleCodes, form.value.userIds)
  if (!acl) return
  creating.value = true
  try {
    await api.post(
      '/knowledge_bases',
      {
        name,
        description,
        sensitivityLevel: form.value.sensitivityLevel,
        acl,
        enabled: form.value.enabled,
      },
      true,
    )
    toast(t('kbmanage.created', { name }))
    showCreate.value = false
    pageNum.value = 1
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    creating.value = false
  }
}

// ------------------------------------------------------------------ 7.3 详情

async function openDetail(kbId: string) {
  pollSeq += 1
  kbDocsPollGen += 1
  kbDocsPolling = false
  detailOpen.value = true
  detailKbId.value = kbId
  detail.value = null
  docsError.value = ''
  moreOpen.value = false
  reindexFailDetailOpen.value = false
  kbDocs.value = []
  docKeyword.value = ''
  docParseStatus.value = ''
  docIndexStatus.value = ''
  docPageNum.value = 1
  await Promise.all([loadDetail(), loadKbDocs()])
  const current = detail.value as KbDetail | null
  if (current?.indexStatus === 'REBUILDING') {
    void pollReindex()
  }
  ensureKbDocsPolling()
}

function closeDetail() {
  pollSeq += 1
  kbDocsPollGen += 1
  kbDocsPolling = false
  detailOpen.value = false
}

/** 7.3 查询知识库详情 GET /api/knowledge_bases/{kbId} */
async function loadDetail() {
  const kbId = detailKbId.value
  if (!kbId) return
  detailLoading.value = true
  try {
    const d = await api.get(`/knowledge_bases/${encodeURIComponent(kbId)}`)
    if (detailKbId.value !== kbId) return
    detail.value = toDetail(d)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    if (detailKbId.value === kbId) detailLoading.value = false
  }
}

/** 7.6 查询知识库内文档 GET /api/knowledge_bases/{kbId}/documents */
async function loadKbDocs() {
  const kbId = detailKbId.value
  if (!kbId || docsLoading.value) return
  docsLoading.value = true
  docsError.value = ''
  try {
    const params: Record<string, any> = { pageNum: docPageNum.value, pageSize: docPageSize.value }
    if (docKeyword.value.trim()) params.keyword = docKeyword.value.trim()
    if (docParseStatus.value) params.parseStatus = docParseStatus.value
    if (docIndexStatus.value) params.indexStatus = docIndexStatus.value
    const d = await api.get(`/knowledge_bases/${encodeURIComponent(kbId)}/documents`, params)
    if (detailKbId.value !== kbId) return
    kbDocs.value = (d?.list || []).map(toKbDoc)
    docTotal.value = Number(d?.total || 0)
    docPages.value = Number(d?.pages || 0)
  } catch {
    kbDocs.value = []
    docTotal.value = 0
    docPages.value = 0
    docsError.value = t('kbmanage.docsLoadFailed')
  } finally {
    docsLoading.value = false
  }
  // 列表里还有「解析中 / 整理中」的文档时，自动轮询刷新直到全部完成
  ensureKbDocsPolling()
}

/** 库内文档自动刷新：上传或加入文档后，解析/整理完成前按 2.5 秒轮询，无需退出重进 */
let kbDocsPollGen = 0
let kbDocsPolling = false

function hasPendingKbDocs(): boolean {
  return kbDocs.value.some((d) => {
    const p = (d.parseStatus || '').toUpperCase()
    const i = (d.indexStatus || '').toUpperCase()
    return p === 'PARSING' || i === 'INDEXING' || i === 'NOT_INDEXED'
  })
}

function ensureKbDocsPolling() {
  if (kbDocsPolling || !detailOpen.value || !hasPendingKbDocs()) return
  kbDocsPolling = true
  const gen = kbDocsPollGen
  const kbId = detailKbId.value
  void (async () => {
    try {
      for (let i = 0; i < 120; i++) {
        await sleep(2500)
        if (gen !== kbDocsPollGen || !detailOpen.value || detailKbId.value !== kbId) return
        await Promise.all([loadKbDocs(), loadDetail()])
        if (gen !== kbDocsPollGen || !detailOpen.value || detailKbId.value !== kbId) return
        if (!hasPendingKbDocs()) return
      }
    } finally {
      if (gen === kbDocsPollGen) kbDocsPolling = false
    }
  })()
}

function searchDocs() {
  docPageNum.value = 1
  void loadKbDocs()
}

function resetDocFilters() {
  docKeyword.value = ''
  docParseStatus.value = ''
  docIndexStatus.value = ''
  docPageNum.value = 1
  void loadKbDocs()
}

function goDocPage(p: number) {
  if (p < 1 || p > docPages.value || p === docPageNum.value) return
  docPageNum.value = p
  void loadKbDocs()
}

function changeDocPageSize() {
  docPageNum.value = 1
  void loadKbDocs()
}

/** 知识库内文档下载：可见知识库内的文档均可下载；L3 敏感文档由后端返回脱敏副本 */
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

// ------------------------------------------------------------------ 7.4 编辑

function openEdit() {
  const d = detail.value
  if (!d) return
  ensureAclOptions()
  editForm.value = {
    name: d.name,
    description: d.description,
    sensitivityLevel: d.sensitivityLevel,
    scope: d.acl.scope,
    deptIds: [...d.acl.deptIds],
    roleCodes: [...d.acl.roleCodes],
    userIds: [...d.acl.userIds],
    enabled: d.enabled,
  }
  showEdit.value = true
}

/** 7.4 修改知识库 PUT /api/knowledge_bases/{kbId}（需 kb:manage/owner + version 乐观锁） */
async function submitEdit() {
  const d = detail.value
  if (!d || editing.value) return
  const name = editForm.value.name.trim()
  const description = editForm.value.description.trim()
  if (!name) {
    toast(t('kbmanage.nameRequired'))
    return
  }
  if (name.length > 64) {
    toast(t('kbmanage.nameTooLong'))
    return
  }
  if (description.length > 500) {
    toast(t('kbmanage.descTooLong'))
    return
  }
  const acl = buildAcl(editForm.value.scope, editForm.value.deptIds, editForm.value.roleCodes, editForm.value.userIds)
  if (!acl) return
  editing.value = true
  try {
    await api.put(
      `/knowledge_bases/${encodeURIComponent(d.kbId)}`,
      {
        name,
        description,
        sensitivityLevel: editForm.value.sensitivityLevel,
        acl,
        enabled: editForm.value.enabled,
        version: d.version,
      },
      true,
    )
    toast(t('kbmanage.updated'))
    showEdit.value = false
    await Promise.all([loadDetail(), load()])
  } catch {
    // 版本冲突（A0430）等失败时重新拉取最新详情，便于用户基于新版本重试
    await loadDetail()
  } finally {
    editing.value = false
  }
}

// ------------------------------------------------------------------ 7.7 添加文档

async function openAddDocs() {
  selectedDocIds.value = []
  addDocsKeyword.value = ''
  addLocalFile.value = null
  addLocalPercent.value = 0
  addLocalDragOver.value = false
  showAddDocs.value = true
  await Promise.all([loadMyDocs(), loadExistingKbDocs()])
}

/** 弹窗内选择本地文件：与「我的文档」一致的类型/大小校验 */
function extOfLocal(fileName: string): string {
  const i = fileName.lastIndexOf('.')
  return i >= 0 ? fileName.slice(i + 1).toLowerCase() : ''
}

function addLocalTone(file: File): string {
  const ext = extOfLocal(file.name)
  if (ext === 'doc' || ext === 'docx') return 'word'
  if (ext === 'xls' || ext === 'xlsx') return 'excel'
  if (ext === 'ppt' || ext === 'pptx') return 'ppt'
  if (ext === 'pdf') return 'pdf'
  if (ext === 'md') return 'md'
  if (ext === 'txt') return 'txt'
  if (['png', 'jpg', 'jpeg', 'webp'].includes(ext)) return 'image'
  return 'other'
}

function addLocalBadge(file: File): string {
  switch (addLocalTone(file)) {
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

function pickAddLocalFile() {
  if (addingDocs.value) return
  addLocalInput.value?.click()
}

/** 选择/拖入文件仅暂存并展示在工具条下方，不自动上传；点「添加文档」才正式提交 */
function selectAddLocalFile(file: File | null | undefined) {
  if (!file || addingDocs.value) return
  const ext = extOfLocal(file.name)
  if (!ADD_LOCAL_ALLOWED_EXT.includes(ext)) {
    toast(t('doc.unsupportedType'))
    return
  }
  if (file.size > ADD_LOCAL_MAX_BYTES) {
    toast(t('doc.tooLarge'))
    return
  }
  addLocalFile.value = file
  addLocalSensitivity.value = detail.value?.sensitivityLevel || 'L2'
  addLocalPercent.value = 0
}

function clearAddLocalFile() {
  if (addingDocs.value) return
  addLocalFile.value = null
  addLocalPercent.value = 0
}

function onAddLocalFileChange(e: Event) {
  const target = e.target as HTMLInputElement
  const file = target.files?.[0]
  target.value = ''
  selectAddLocalFile(file)
}

function onAddLocalDragOver() {
  if (!addingDocs.value) addLocalDragOver.value = true
}

function onAddLocalDragLeave() {
  addLocalDragOver.value = false
}

function onAddLocalDrop(e: DragEvent) {
  addLocalDragOver.value = false
  if (addingDocs.value) return
  selectAddLocalFile(e.dataTransfer?.files?.[0])
}

/** 8.1 上传暂存的本地文件（带 kbId 加入当前知识库），由 submitAddDocs 统一触发 */
async function uploadStagedFileToKb(file: File): Promise<void> {
  const kbId = detailKbId.value
  if (!kbId) return
  const form = new FormData()
  form.append('file', file)
  form.append('name', file.name)
  form.append('sensitivityLevel', addLocalSensitivity.value || detail.value?.sensitivityLevel || 'L2')
  form.append('kbId', kbId)
  const d = await api.upload('/documents', form, true, (p: number) => {
    addLocalPercent.value = p
  })
  toast(t('kbmanage.uploadedToKb', { name: d?.name || file.name }))
}

/** 当前知识库已有文档（最多取 100 条用于标记「已在库中」，重复添加时后端会忽略） */
async function loadExistingKbDocs() {
  const kbId = detailKbId.value
  try {
    const d = await api.get(`/knowledge_bases/${encodeURIComponent(kbId)}/documents`, { pageNum: 1, pageSize: 100 })
    existingKbDocIds.value = new Set<string>((d?.list || []).map((x: any) => String(x.documentId || '')))
  } catch {
    existingKbDocIds.value = new Set<string>()
  }
}

async function loadMyDocs() {
  if (addDocsLoading.value) return
  addDocsLoading.value = true
  try {
    const params: Record<string, any> = { pageNum: 1, pageSize: 100, sortBy: 'updatedAt', sortOrder: 'DESC' }
    if (addDocsKeyword.value.trim()) params.keyword = addDocsKeyword.value.trim()
    const d = await api.get('/documents', params)
    myDocs.value = (d?.list || [])
      .map((x: any) => ({
        documentId: String(x?.documentId || ''),
        name: x?.name || t('doc.unnamedDoc'),
        fileType: x?.fileType || '—',
        parseStatus: x?.parseStatus || '',
        sensitivityLevel: x?.sensitivityLevel || 'L2',
        sizeBytes: Number(x?.sizeBytes || 0),
      }))
      .filter((x: MyDocRow) => !!x.documentId)
  } catch {
    myDocs.value = []
  } finally {
    addDocsLoading.value = false
  }
}

function toggleDocSelection(docId: string) {
  if (existingKbDocIds.value.has(docId)) return
  const idx = selectedDocIds.value.indexOf(docId)
  if (idx >= 0) {
    selectedDocIds.value.splice(idx, 1)
    return
  }
  if (selectedDocIds.value.length >= 50) {
    toast(t('kbmanage.maxAddDocs'))
    return
  }
  selectedDocIds.value.push(docId)
}

/** 7.7 向知识库添加文档 POST /api/knowledge_bases/{kbId}/documents（202，返回 taskId）
 *  同时支持弹窗内暂存的本地文件：带 kbId 走 8.1 上传，成功后自动加入当前知识库 */
async function submitAddDocs() {
  if (addingDocs.value) return
  const docIds = [...selectedDocIds.value]
  const file = addLocalFile.value
  if (!docIds.length && !file) {
    toast(t('kbmanage.selectDocsFirst'))
    return
  }
  addingDocs.value = true
  addLocalPercent.value = 0
  let allOk = true
  try {
    if (docIds.length) {
      try {
        const r = await api.post(
          `/knowledge_bases/${encodeURIComponent(detailKbId.value)}/documents`,
          { documentIds: docIds },
          true,
        )
        toast(t('kbmanage.addedDocs', { count: r?.documentIds?.length ?? docIds.length, taskId: r?.taskId || '—' }))
        selectedDocIds.value = []
      } catch {
        allOk = false
      }
    }
    if (file && allOk) {
      try {
        await uploadStagedFileToKb(file)
        addLocalFile.value = null
      } catch {
        allOk = false
      }
    }
  } finally {
    addingDocs.value = false
    addLocalPercent.value = 0
  }
  await Promise.all([loadExistingKbDocs(), loadMyDocs(), loadKbDocs(), loadDetail(), load()])
  if (allOk) showAddDocs.value = false
}

// ------------------------------------------------------------------ 7.8 移除文档

/** 7.8 从知识库移除文档 DELETE /api/knowledge_bases/{kbId}/documents/{documentId} */
async function confirmRemove() {
  const target = removeTarget.value
  if (!target || removing.value) return
  removing.value = true
  try {
    await api.del(
      `/knowledge_bases/${encodeURIComponent(detailKbId.value)}/documents/${encodeURIComponent(target.documentId)}`,
      true,
    )
    toast(t('kbmanage.removedDoc', { name: target.name }))
    removeTarget.value = null
    if (kbDocs.value.length === 1 && docPageNum.value > 1) docPageNum.value -= 1
    await Promise.all([loadDetail(), loadKbDocs(), load()])
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    removing.value = false
  }
}

// ------------------------------------------------------------------ 8.3.1 编辑库内文档（名称 / 密级）

/** 打开编辑弹窗：先读取文档详情拿到最新 name/sensitivityLevel/version（乐观锁） */
async function openEditDoc(d: KbDocRow) {
  if (!canManageDetail.value || docEditLoading.value) return
  docEditTarget.value = d
  docEditLoading.value = true
  docEditForm.value = { name: d.name, sensitivityLevel: d.sensitivityLevel || 'L2', version: 0 }
  try {
    const latest = await api.get(`/documents/${encodeURIComponent(d.documentId)}`)
    if (docEditTarget.value?.documentId !== d.documentId) return
    docEditForm.value = {
      name: latest?.name || d.name,
      sensitivityLevel: latest?.sensitivityLevel || d.sensitivityLevel || 'L2',
      version: Number(latest?.version || 0),
    }
  } catch {
    docEditTarget.value = null
  } finally {
    docEditLoading.value = false
  }
}

function closeEditDoc() {
  if (docEditSaving.value) return
  docEditTarget.value = null
}

/** 8.3.1 修改文档信息 PUT /api/documents/{documentId}（名称/密级，version 乐观锁） */
async function submitEditDoc() {
  const d = docEditTarget.value
  if (!d || docEditSaving.value || docEditLoading.value) return
  const name = docEditForm.value.name.trim()
  if (!name) {
    toast(t('kbmanage.docNameRequired'))
    return
  }
  if (name.length > 255) {
    toast(t('kbmanage.docNameTooLong'))
    return
  }
  docEditSaving.value = true
  try {
    await api.put(
      `/documents/${encodeURIComponent(d.documentId)}`,
      { name, sensitivityLevel: docEditForm.value.sensitivityLevel, version: docEditForm.value.version },
      true,
      undefined,
      { silent: true },
    )
    toast(t('kbmanage.editDocDone'))
    docEditTarget.value = null
    await Promise.all([loadKbDocs(), loadDetail()])
  } catch (err: any) {
    const code = err?.response?.data?.errorCode
    if (code === 'A0430') {
      toast(t('kbmanage.editDocConflict'))
      // 版本冲突：拉取最新文档内容回填表单，便于基于新版本重试
      try {
        const latest = await api.get(`/documents/${encodeURIComponent(d.documentId)}`, undefined, { silent: true })
        docEditForm.value = {
          name: latest?.name || docEditForm.value.name,
          sensitivityLevel: latest?.sensitivityLevel || docEditForm.value.sensitivityLevel,
          version: Number(latest?.version || 0),
        }
      } catch {
        /* 保留当前输入 */
      }
      await loadKbDocs()
    } else {
      toast(err?.response?.data?.userTip || err?.response?.data?.errorMessage || t('http.requestFailed'))
    }
  } finally {
    docEditSaving.value = false
  }
}

// ------------------------------------------------------------------ 7.9 重建索引

function openReindex() {
  reindexReason.value = ''
  moreOpen.value = false
  showReindex.value = true
}

/** 7.9 重新整理知识库 POST /api/knowledge_bases/{kbId}/reindex_jobs（202/PENDING，异步执行）
 *  静默请求：409 冲突等错误用面向普通用户的文案提示，不展示后端英文技术信息 */
async function submitReindex() {
  if (reindexing.value) return
  const reason = reindexReason.value.trim()
  if (reason.length > 200) {
    toast(t('kbmanage.reasonTooLong'))
    return
  }
  reindexing.value = true
  try {
    await api.post(
      `/knowledge_bases/${encodeURIComponent(detailKbId.value)}/reindex_jobs`,
      { reason },
      true,
      undefined,
      { silent: true },
    )
    toast(t('kbmanage.reindexSubmitted'))
    showReindex.value = false
    await loadDetail()
    void pollReindex()
    await load()
  } catch (err: any) {
    const status = err?.response?.status
    const code = err?.response?.data?.errorCode
    await loadDetail()
    if (status === 409 || code === 'A0430' || detail.value?.indexStatus === 'REBUILDING') {
      showReindex.value = false
      toast(t('kbmanage.reindexConflict'))
      void pollReindex()
    } else {
      toast(t('kbmanage.reindexSubmitFailed'))
    }
  } finally {
    reindexing.value = false
  }
}

/** 轮询详情直到整理状态离开 REBUILDING（最多约 90 秒） */
async function pollReindex() {
  const seq = ++pollSeq
  for (let i = 0; i < 60; i++) {
    await sleep(1500)
    if (seq !== pollSeq || !detailOpen.value) return
    await loadDetail()
    if (!detail.value || detail.value.indexStatus !== 'REBUILDING') {
      await Promise.all([loadKbDocs(), load()])
      ensureKbDocsPolling()
      if (detail.value?.indexStatus === 'FAILED') {
        reindexFailDetailOpen.value = false
        toast(t('kbmanage.reindexFailed'))
      } else {
        toast(t('kbmanage.reindexDone'))
      }
      return
    }
  }
}

// ------------------------------------------------------------------ 7.5 删除

function askDelete(row: KbRow) {
  deleteTarget.value = row
}

/** 7.5 删除知识库：DELETE /api/knowledge_bases/{kbId}（需创建人本人/知识库管理员/管理者/平台管理员 + X-Reauth-Token） */
async function confirmDelete() {
  const target = deleteTarget.value
  if (!target || deleting.value) return
  deleting.value = true
  let reauthToken = ''
  try {
    reauthToken = await verify()
  } catch (e: any) {
    toast(e?.message || t('reauth.incomplete'))
    deleting.value = false
    return
  }
  try {
    await api.del(`/knowledge_bases/${encodeURIComponent(target.kbId)}`, true, {
      'X-Reauth-Token': reauthToken,
    })
    toast(t('kbmanage.deleteDone', { name: target.name }))
    deleteTarget.value = null
    if (detailOpen.value && detailKbId.value === target.kbId) closeDetail()
    if (rows.value.length === 1 && pageNum.value > 1) pageNum.value -= 1
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    resetReauth()
    deleting.value = false
  }
}

onMounted(() => {
  void loadMe()
  void load()
  void loadAclOptions()
  document.addEventListener('click', onDocClick)
})

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick)
})
</script>

<template>
  <section class="page active">
    <div class="card card-pad">
      <div class="card-title">
        {{ t('kbmanage.title') }}
        <span class="more" style="cursor: pointer" @click="load">{{ t('common.refresh') }}</span>
      </div>

      <!-- 筛选：关键字 / 密级 / 启用状态，全部走后端查询参数 -->
      <div class="kb-toolbar">
        <input
          v-model="keyword"
          class="kb-input"
          :placeholder="t('kbmanage.searchPh')"
          @keydown.enter.exact.prevent="search"
        />
        <select v-model="sensitivityFilter" class="kb-select" :aria-label="t('kbmanage.filterSensAria')" @change="search">
          <option value="">{{ t('doc.allSensitivity') }}</option>
          <option value="L1">{{ t('doc.sensL1') }}</option>
          <option value="L2">{{ t('doc.sensL2') }}</option>
          <option value="L3">{{ t('doc.sensL3') }}</option>
        </select>
        <select v-model="enabledFilter" class="kb-select" :aria-label="t('kbmanage.filterEnabledAria')" @change="search">
          <option value="">{{ t('kbmanage.allStatus') }}</option>
          <option value="true">{{ t('kbmanage.enabledYes') }}</option>
          <option value="false">{{ t('kbmanage.enabledNo') }}</option>
        </select>
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="search">
          {{ loading ? t('kbmanage.querying') : t('common.search') }}
        </button>
        <button class="btn btn-ghost btn-sm" @click="resetFilters">{{ t('doc.reset') }}</button>
        <div class="kb-spacer"></div>
        <button v-if="canManage" class="btn btn-primary btn-sm" @click="openCreate">{{ t('kbmanage.newBtn') }}</button>
      </div>

      <table>
        <tr>
          <th>{{ t('kbmanage.thKb') }}</th>
          <th>{{ t('doc.sensitivity') }}</th>
          <th>{{ t('kbmanage.aclLabel') }}</th>
          <th>{{ t('kbmanage.docsChunksLabel') }}</th>
          <th>{{ t('kbmanage.thIndex') }}</th>
          <th>{{ t('kbmanage.thStatus') }}</th>
          <th>{{ t('doc.owner') }}</th>
          <th>{{ t('doc.updatedAt') }}</th>
          <th>{{ t('tasks.thAction') }}</th>
        </tr>
        <tr v-if="!loading && !rows.length">
          <td colspan="9" style="text-align: center; color: var(--text-3); padding: 28px 0">
            {{ loadError || (live ? t('kbmanage.emptyList') : t('kbmanage.loadFailed')) }}
          </td>
        </tr>
        <tr v-for="r in rows" :key="r.kbId">
          <td>
            <b class="kb-link" @click="openDetail(r.kbId)">{{ r.name }}</b>
            <br />
            <span class="kb-sub">{{ r.description || t('kbmanage.noDesc') }}</span>
            <br />
            <span class="kb-id">{{ r.kbId }}</span>
          </td>
          <td><span class="tag" :class="sensClass(r.sensitivityLevel)">{{ sensLabel(r.sensitivityLevel) }}</span></td>
          <td>{{ aclLabel(r.aclScope) }}</td>
          <td>{{ t('kbmanage.docsChunks', { docs: r.documentCount, chunks: r.chunkCount }) }}</td>
          <td>
            <span class="tag" :class="indexClass(r.indexStatus)">{{ indexLabel(r.indexStatus) }}</span>
            <span class="kb-sub" style="margin-left: 4px">v{{ r.indexVersion }}</span>
          </td>
          <td>
            <span class="tag" :class="r.enabled ? 'tag-green' : 'tag-gray'">{{ r.enabled ? t('kbmanage.enabledOn') : t('kbmanage.enabledOff') }}</span>
          </td>
          <td>{{ r.ownerName }}</td>
          <td>{{ r.updatedAt ? formatLocalTime(r.updatedAt) : '—' }}</td>
          <td>
            <div style="display: flex; gap: 6px; flex-wrap: wrap">
              <button class="btn btn-ghost btn-sm" @click="openDetail(r.kbId)">{{ t('kbmanage.detailBtn') }}</button>
              <button
                v-if="canDelete(r)"
                class="btn btn-ghost btn-sm kb-danger"
                :disabled="deleting"
                @click="askDelete(r)"
              >
                {{ t('common.delete') }}
              </button>
            </div>
          </td>
        </tr>
      </table>

      <div class="kb-pager">
        <span class="kb-sub">{{ t('kbmanage.totalKbs', { total, page: pageNum, pages: pages || 1 }) }}</span>
        <div class="kb-spacer"></div>
        <select v-model.number="pageSize" class="kb-select" :aria-label="t('doc.pageSizeAria')" @change="changePageSize">
          <option v-for="s in PAGE_SIZES" :key="s" :value="s">{{ t('doc.perPage', { n: s }) }}</option>
        </select>
        <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum <= 1" @click="goPage(pageNum - 1)">
          {{ t('doc.prevPage') }}
        </button>
        <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum >= pages" @click="goPage(pageNum + 1)">
          {{ t('doc.nextPage') }}
        </button>
      </div>
    </div>

    <!-- 新建知识库弹窗：POST /api/knowledge_bases（需 kb:manage + Idempotency-Key） -->
    <div v-if="showCreate" class="modal-mask kb-modal-mask" role="dialog" aria-modal="true" @click.self="showCreate = false">
      <div class="card modal-card kb-modal">
        <div class="kb-modal-head">
          <div class="kb-modal-title-row">
            <div class="kb-modal-title">{{ t('kbmanage.createTitle') }}</div>
            <button type="button" class="kb-modal-close" :aria-label="t('common.close')" @click="showCreate = false">×</button>
          </div>
          <div class="kb-modal-hint" v-html="t('kbmanage.createHintHtml')"></div>
        </div>
        <div class="kb-modal-body">
          <div class="form-item kb-field">
            <div class="kb-field-head">
              <label for="kb-name">{{ t('kbmanage.nameLabel') }} <span class="kb-required">*</span></label>
              <span class="kb-counter">{{ form.name.length }} / 64</span>
            </div>
            <input id="kb-name" v-model="form.name" maxlength="64" :placeholder="t('kbmanage.namePh')" />
          </div>
          <div class="form-item kb-field">
            <div class="kb-field-head">
              <label for="kb-desc">{{ t('common.description') }}</label>
              <span class="kb-counter">{{ form.description.length }} / 500</span>
            </div>
            <textarea id="kb-desc" v-model="form.description" maxlength="500" rows="3" :placeholder="t('kbmanage.descPh')"></textarea>
          </div>
          <div class="kb-form-grid">
            <div class="form-item kb-field">
              <div class="kb-field-head">
                <label for="kb-sens">{{ t('doc.sensitivity') }} <span class="kb-required">*</span></label>
              </div>
              <select id="kb-sens" v-model="form.sensitivityLevel">
                <option value="L1">{{ t('doc.sensL1') }}</option>
                <option value="L2">{{ t('doc.sensL2') }}</option>
                <option value="L3">{{ t('doc.sensL3') }}</option>
              </select>
            </div>
            <div class="form-item kb-field">
              <div class="kb-field-head">
                <label for="kb-scope">{{ t('kbmanage.aclLabel') }} <span class="kb-required">*</span></label>
              </div>
              <select id="kb-scope" v-model="form.scope">
                <option value="ALL">{{ t('kbmanage.aclAll') }}</option>
                <option value="DEPT">{{ t('kbmanage.aclDeptShort') }}</option>
                <option value="ROLE">{{ t('kbmanage.aclRoleShort') }}</option>
                <option value="USER">{{ t('kbmanage.aclUserShort') }}</option>
              </select>
            </div>
          </div>
          <div v-if="form.scope === 'DEPT'" class="form-item kb-field">
            <div class="kb-field-head">
              <label>{{ t('kbmanage.deptSelectLabel') }} <span class="kb-required">*</span></label>
              <span v-if="form.deptIds.length" class="kb-counter">{{ t('kbmanage.selectedN', { n: form.deptIds.length }) }}</span>
            </div>
            <MultiSelectDropdown
              v-model="form.deptIds"
              :options="deptOptions"
              :placeholder="t('kbmanage.deptSelectPh')"
              :search-placeholder="t('kbmanage.deptSearchPh')"
              :empty-text="t('kbmanage.aclOptionsEmpty')"
            />
            <div class="kb-field-hint">{{ t('kbmanage.deptIdsHint') }}</div>
          </div>
          <div v-if="form.scope === 'ROLE'" class="form-item kb-field">
            <div class="kb-field-head">
              <label>{{ t('kbmanage.roleSelectLabel') }} <span class="kb-required">*</span></label>
              <span v-if="form.roleCodes.length" class="kb-counter">{{ t('kbmanage.selectedN', { n: form.roleCodes.length }) }}</span>
            </div>
            <MultiSelectDropdown
              v-model="form.roleCodes"
              :options="roleOptions"
              :placeholder="t('kbmanage.roleSelectPh')"
              :search-placeholder="t('kbmanage.roleSearchPh')"
              :empty-text="t('kbmanage.aclOptionsEmpty')"
            />
            <div class="kb-field-hint">{{ t('kbmanage.roleCodesHint') }}</div>
          </div>
          <div v-if="form.scope === 'USER'" class="form-item kb-field">
            <div class="kb-field-head">
              <label>{{ t('kbmanage.userSelectLabel') }} <span class="kb-required">*</span></label>
              <span v-if="form.userIds.length" class="kb-counter">{{ t('kbmanage.selectedN', { n: form.userIds.length }) }}</span>
            </div>
            <MultiSelectDropdown
              v-model="form.userIds"
              :options="memberOptions"
              :placeholder="t('kbmanage.userSelectPh')"
              :search-placeholder="t('kbmanage.userSearchPh')"
              :empty-text="t('kbmanage.aclOptionsEmpty')"
            />
            <div class="kb-field-hint">{{ t('kbmanage.userIdsHint') }}</div>
          </div>
          <label class="kb-check-card">
            <input v-model="form.enabled" type="checkbox" />
            <span>{{ t('kbmanage.enableOnCreate') }}</span>
          </label>
        </div>
        <div class="kb-modal-foot">
          <button class="btn btn-ghost" :disabled="creating" @click="showCreate = false">{{ t('common.cancel') }}</button>
          <button class="btn btn-primary" :disabled="creating" @click="submitCreate">
            {{ creating ? t('common.creating') : t('common.create') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 知识库详情与管理弹窗 -->
    <div v-if="detailOpen" class="modal-mask kb-modal-mask" role="dialog" aria-modal="true" @click.self="closeDetail">
      <div class="card modal-card kb-detail-modal">
        <div class="kb-detail-head">
          <div class="kb-detail-title-row">
            <div class="kb-detail-title-group">
              <div class="kb-detail-title">{{ detail?.name || t('kbmanage.detailTitle') }}</div>
              <span
                v-if="detail && (detail.indexStatus || '').toUpperCase() !== 'READY'"
                class="tag"
                :class="indexClass(detail.indexStatus)"
              >{{ indexLabel(detail.indexStatus) }}</span>
            </div>
            <button type="button" class="kb-modal-close" :aria-label="t('common.close')" @click="closeDetail">×</button>
          </div>
          <div v-if="detail" class="kb-detail-bar">
            <div class="kb-detail-actions">
              <button v-if="canManageDetail" class="btn btn-ghost btn-sm" @click="openEdit">{{ t('common.edit') }}</button>
              <button v-if="canManageDetail" class="btn btn-primary btn-sm" @click="openAddDocs">{{ t('kbmanage.addDocsBtn') }}</button>
              <span v-if="canManageDetail && detail.indexStatus === 'REBUILDING'" class="kb-index-busy">
                <span class="kb-spinner" aria-hidden="true"></span>{{ t('kbmanage.reindexing') }}
              </span>
              <div v-if="canManageDetail" ref="moreRef" class="kb-more" @click.stop>
                <button
                  type="button"
                  class="btn btn-ghost btn-sm kb-more-btn"
                  :aria-expanded="moreOpen"
                  aria-haspopup="menu"
                  @click="toggleMore"
                >
                  {{ t('kbmanage.moreActions') }}
                  <span class="kb-more-caret" :class="{ 'is-open': moreOpen }" aria-hidden="true">▾</span>
                </button>
                <div v-if="moreOpen" class="kb-more-menu" role="menu">
                  <div class="kb-more-group">{{ t('kbmanage.moreGroupMaintain') }}</div>
                  <button
                    type="button"
                    class="kb-more-item"
                    role="menuitem"
                    :disabled="detail.indexStatus === 'REBUILDING'"
                    @click="openReindex"
                  >
                    <span class="kb-more-item-title">{{ t('kbmanage.reindexBtn') }}</span>
                    <span class="kb-more-item-desc">{{ t('kbmanage.reindexTip') }}</span>
                  </button>
                </div>
              </div>
            </div>
            <span class="kb-detail-updated">{{ t('kbmanage.lastUpdated', { time: detail.updatedAt ? formatLocalTime(detail.updatedAt) : '—' }) }}</span>
          </div>
        </div>

        <div v-if="detailLoading && !detail" class="empty-hint kb-detail-loading">{{ t('kbmanage.loadingDetail') }}</div>

        <div v-if="detail" class="kb-detail-body">
          <div v-if="detail.indexStatus === 'REBUILDING'" class="kb-warn kb-detail-warn kb-index-banner">
            <span class="kb-spinner" aria-hidden="true"></span>
            <span>{{ t('kbmanage.reindexWait') }}</span>
          </div>
          <div v-if="detail.indexStatus === 'FAILED'" class="kb-warn kb-detail-warn kb-index-fail">
            <div class="kb-index-fail-row">
              <span class="kb-index-fail-text">{{ t('kbmanage.reindexFailedFriendly') }}</span>
              <div class="kb-index-fail-acts">
                <button type="button" class="btn btn-ghost btn-sm" @click="openReindex">
                  {{ t('kbmanage.reindexRetry') }}
                </button>
                <button
                  v-if="detail.indexInfo?.failedReason"
                  type="button"
                  class="btn btn-ghost btn-sm"
                  :aria-expanded="reindexFailDetailOpen"
                  @click="reindexFailDetailOpen = !reindexFailDetailOpen"
                >
                  {{ reindexFailDetailOpen ? t('kbmanage.reindexFailedHide') : t('kbmanage.reindexFailedDetail') }}
                </button>
              </div>
            </div>
            <div v-if="reindexFailDetailOpen && detail.indexInfo?.failedReason" class="kb-index-fail-reason">
              {{ detail.indexInfo.failedReason }}
            </div>
          </div>

          <div class="kb-detail-grid">
            <div class="kb-detail-item">
              <span class="kb-detail-label">{{ t('kbmanage.kbIdLabel') }}</span>
              <span class="kb-id kb-detail-mono">{{ detail.kbId }}</span>
            </div>
            <div class="kb-detail-item">
              <span class="kb-detail-label">{{ t('doc.sensitivity') }}</span>
              <span class="tag" :class="sensClass(detail.sensitivityLevel)">{{ sensLabel(detail.sensitivityLevel) }}</span>
            </div>
            <div class="kb-detail-item">
              <span class="kb-detail-label">{{ t('kbmanage.enabledStatusLabel') }}</span>
              <span class="tag" :class="detail.enabled ? 'tag-green' : 'tag-gray'">{{ detail.enabled ? t('kbmanage.enabledOn') : t('kbmanage.enabledOff') }}</span>
            </div>
            <div class="kb-detail-item">
              <span class="kb-detail-label">{{ t('doc.owner') }}</span>
              <span class="kb-detail-value">{{ detail.ownerName || '—' }}</span>
            </div>
            <div class="kb-detail-item">
              <span class="kb-detail-label">{{ t('kbmanage.aclLabel') }}</span>
              <span class="kb-detail-value">{{ detailAclText }}</span>
            </div>
            <div class="kb-detail-item">
              <span class="kb-detail-label">{{ t('kbmanage.docCountLabel') }}</span>
              <span class="kb-detail-value">{{ detail.documentCount }}</span>
            </div>
            <div class="kb-detail-item">
              <span class="kb-detail-label">{{ t('doc.createdAt') }}</span>
              <span class="kb-detail-value">{{ detail.createdAt ? formatLocalTime(detail.createdAt) : '—' }}</span>
            </div>
            <div class="kb-detail-item kb-detail-item-wide">
              <span class="kb-detail-label">{{ t('common.description') }}</span>
              <span class="kb-detail-value kb-detail-desc">{{ detail.description || t('kbmanage.noDesc') }}</span>
            </div>
          </div>

          <div class="kb-detail-docs-head">
            <div class="kb-section-title">{{ t('kbmanage.kbDocsTitle', { count: docTotal }) }}</div>
          </div>
          <div class="kb-detail-toolbar">
            <input
              v-model="docKeyword"
              class="kb-input kb-detail-search"
              :placeholder="t('doc.searchNamePh')"
              @keydown.enter.exact.prevent="searchDocs"
            />
            <select v-model="docParseStatus" class="kb-select" :aria-label="t('doc.filterParseStatus')" @change="searchDocs">
              <option value="">{{ t('doc.allParseStatus') }}</option>
              <option value="PARSING">{{ t('doc.parseParsing') }}</option>
              <option value="PARSED">{{ t('doc.parseParsed') }}</option>
              <option value="FAILED">{{ t('doc.parseFailed') }}</option>
            </select>
            <select v-model="docIndexStatus" class="kb-select" :aria-label="t('kbmanage.filterIndexAria')" @change="searchDocs">
              <option value="">{{ t('kbmanage.allIndexStatus') }}</option>
              <option value="NOT_INDEXED">{{ t('doc.idxNotIndexed') }}</option>
              <option value="INDEXING">{{ t('doc.idxIndexing') }}</option>
              <option value="INDEXED">{{ t('doc.idxIndexed') }}</option>
              <option value="FAILED">{{ t('doc.idxFailed') }}</option>
              <option value="REMOVING">{{ t('doc.idxRemoving') }}</option>
            </select>
            <button class="btn btn-ghost btn-sm" :disabled="docsLoading" @click="searchDocs">
              {{ docsLoading ? t('kbmanage.querying') : t('common.search') }}
            </button>
            <button class="btn btn-ghost btn-sm" @click="resetDocFilters">{{ t('doc.reset') }}</button>
          </div>

          <div class="kb-docs-table-wrap">
            <table class="kb-docs-table">
              <thead>
                <tr>
                  <th>{{ t('kbmanage.thDoc') }}</th>
                  <th>{{ t('kbmanage.thTypeSens') }}</th>
                  <th>{{ t('kbmanage.thParse') }}</th>
                  <th>{{ t('kbmanage.thIndex') }}</th>
                  <th>{{ t('doc.updatedAt') }}</th>
                  <th>{{ t('tasks.thAction') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-if="!docsLoading && !kbDocs.length">
                  <td colspan="6" class="kb-docs-empty">{{ docsError || t('kbmanage.docsEmpty') }}</td>
                </tr>
                <tr v-for="d in kbDocs" :key="d.documentId">
                  <td>
                    <div class="kb-doc-name">{{ d.name }}</div>
                    <div class="kb-id">{{ d.documentId }}</div>
                  </td>
                  <td>
                    <div class="kb-doc-type">{{ d.fileType }} · {{ fmtSize(d.sizeBytes) }}</div>
                    <span class="tag" :class="sensClass(d.sensitivityLevel)">{{ sensLabel(d.sensitivityLevel) }}</span>
                  </td>
                  <td><span class="tag" :class="parseClass(d.parseStatus)">{{ parseLabel(d.parseStatus) }}</span></td>
                  <td><span class="tag" :class="docIndexClass(d.indexStatus)">{{ docIndexLabel(d.indexStatus) }}</span></td>
                  <td class="kb-doc-time">{{ d.updatedAt ? formatLocalTime(d.updatedAt) : '—' }}</td>
                  <td class="kb-doc-actions">
                    <div class="kb-row-actions">
                      <button class="btn btn-ghost btn-sm" :disabled="!d.fileId" @click="downloadDoc(d.fileId)">
                        {{ t('kbmanage.downloadDoc') }}
                      </button>
                      <button
                        v-if="canManageDetail"
                        class="btn btn-ghost btn-sm"
                        :disabled="docEditLoading"
                        @click="openEditDoc(d)"
                      >
                        {{ t('common.edit') }}
                      </button>
                      <button
                        v-if="canManageDetail"
                        class="btn btn-ghost btn-sm kb-danger"
                        :disabled="removing"
                        @click="removeTarget = d"
                      >
                        {{ t('kb.remove') }}
                      </button>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <div class="kb-pager kb-detail-pager">
            <span class="kb-sub">{{ t('kbmanage.docPager', { total: docTotal, page: docPageNum, pages: docPages || 1 }) }}</span>
            <div class="kb-spacer"></div>
            <select v-model.number="docPageSize" class="kb-select" :aria-label="t('kbmanage.docPageSizeAria')" @change="changeDocPageSize">
              <option v-for="s in PAGE_SIZES" :key="s" :value="s">{{ t('doc.perPage', { n: s }) }}</option>
            </select>
            <button class="btn btn-ghost btn-sm" :disabled="docsLoading || docPageNum <= 1" @click="goDocPage(docPageNum - 1)">
              {{ t('doc.prevPage') }}
            </button>
            <button class="btn btn-ghost btn-sm" :disabled="docsLoading || docPageNum >= docPages" @click="goDocPage(docPageNum + 1)">
              {{ t('doc.nextPage') }}
            </button>
          </div>
        </div>
      </div>
    </div>

    <!-- 7.4 编辑知识库弹窗 -->
    <div v-if="showEdit && detail" class="modal-mask kb-modal-mask" role="dialog" aria-modal="true" @click.self="editing || (showEdit = false)">
      <div class="card modal-card kb-modal">
        <div class="kb-modal-head">
          <div class="kb-modal-title-row">
            <div class="kb-modal-title">{{ t('kbmanage.editTitle', { name: detail.name }) }}</div>
            <button type="button" class="kb-modal-close" :aria-label="t('common.close')" :disabled="editing" @click="showEdit = false">×</button>
          </div>
        </div>
        <div class="kb-modal-body">
          <div class="form-item kb-field">
            <div class="kb-field-head">
              <label for="kb-edit-name">{{ t('kbmanage.nameLabel') }} <span class="kb-required">*</span></label>
              <span class="kb-counter">{{ editForm.name.length }} / 64</span>
            </div>
            <input id="kb-edit-name" v-model="editForm.name" maxlength="64" :placeholder="t('kbmanage.kbNamePh')" />
          </div>
          <div class="form-item kb-field">
            <div class="kb-field-head">
              <label for="kb-edit-desc">{{ t('common.description') }}</label>
              <span class="kb-counter">{{ editForm.description.length }} / 500</span>
            </div>
            <textarea id="kb-edit-desc" v-model="editForm.description" maxlength="500" rows="3" :placeholder="t('kbmanage.descPh')"></textarea>
          </div>
          <div class="kb-form-grid">
            <div class="form-item kb-field">
              <div class="kb-field-head">
                <label for="kb-edit-sens">{{ t('doc.sensitivity') }} <span class="kb-required">*</span></label>
              </div>
              <select id="kb-edit-sens" v-model="editForm.sensitivityLevel">
                <option value="L1">{{ t('doc.sensL1') }}</option>
                <option value="L2">{{ t('doc.sensL2') }}</option>
                <option value="L3">{{ t('doc.sensL3') }}</option>
              </select>
            </div>
            <div class="form-item kb-field">
              <div class="kb-field-head">
                <label for="kb-edit-scope">{{ t('kbmanage.aclLabel') }} <span class="kb-required">*</span></label>
              </div>
              <select id="kb-edit-scope" v-model="editForm.scope">
                <option value="ALL">{{ t('kbmanage.aclAll') }}</option>
                <option value="DEPT">{{ t('kbmanage.aclDeptShort') }}</option>
                <option value="ROLE">{{ t('kbmanage.aclRoleShort') }}</option>
                <option value="USER">{{ t('kbmanage.aclUserShort') }}</option>
              </select>
            </div>
          </div>
          <div v-if="editForm.scope === 'DEPT'" class="form-item kb-field">
            <div class="kb-field-head">
              <label>{{ t('kbmanage.deptSelectLabel') }} <span class="kb-required">*</span></label>
              <span v-if="editForm.deptIds.length" class="kb-counter">{{ t('kbmanage.selectedN', { n: editForm.deptIds.length }) }}</span>
            </div>
            <MultiSelectDropdown
              v-model="editForm.deptIds"
              :options="deptOptions"
              :placeholder="t('kbmanage.deptSelectPh')"
              :search-placeholder="t('kbmanage.deptSearchPh')"
              :empty-text="t('kbmanage.aclOptionsEmpty')"
            />
            <div class="kb-field-hint">{{ t('kbmanage.deptIdsHint') }}</div>
          </div>
          <div v-if="editForm.scope === 'ROLE'" class="form-item kb-field">
            <div class="kb-field-head">
              <label>{{ t('kbmanage.roleSelectLabel') }} <span class="kb-required">*</span></label>
              <span v-if="editForm.roleCodes.length" class="kb-counter">{{ t('kbmanage.selectedN', { n: editForm.roleCodes.length }) }}</span>
            </div>
            <MultiSelectDropdown
              v-model="editForm.roleCodes"
              :options="roleOptions"
              :placeholder="t('kbmanage.roleSelectPh')"
              :search-placeholder="t('kbmanage.roleSearchPh')"
              :empty-text="t('kbmanage.aclOptionsEmpty')"
            />
            <div class="kb-field-hint">{{ t('kbmanage.roleCodesHint') }}</div>
          </div>
          <div v-if="editForm.scope === 'USER'" class="form-item kb-field">
            <div class="kb-field-head">
              <label>{{ t('kbmanage.userSelectLabel') }} <span class="kb-required">*</span></label>
              <span v-if="editForm.userIds.length" class="kb-counter">{{ t('kbmanage.selectedN', { n: editForm.userIds.length }) }}</span>
            </div>
            <MultiSelectDropdown
              v-model="editForm.userIds"
              :options="memberOptions"
              :placeholder="t('kbmanage.userSelectPh')"
              :search-placeholder="t('kbmanage.userSearchPh')"
              :empty-text="t('kbmanage.aclOptionsEmpty')"
            />
            <div class="kb-field-hint">{{ t('kbmanage.userIdsHint') }}</div>
          </div>
          <label class="kb-check-card">
            <input v-model="editForm.enabled" type="checkbox" />
            <span>{{ t('kbmanage.enableOnEdit') }}</span>
          </label>
          <div class="kb-modal-note">{{ t('kbmanage.optimisticNote', { version: detail.version }) }}</div>
        </div>
        <div class="kb-modal-foot">
          <button class="btn btn-ghost" :disabled="editing" @click="showEdit = false">{{ t('common.cancel') }}</button>
          <button class="btn btn-primary" :disabled="editing" @click="submitEdit">
            {{ editing ? t('common.saving') : t('common.save') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 7.7 添加文档弹窗：从我的文档勾选，或选择本地文件并设置密级后，点「添加文档」统一提交 -->
    <div
      v-if="showAddDocs"
      class="modal-mask kb-modal-mask"
      role="dialog"
      aria-modal="true"
      @click.self="addingDocs || (showAddDocs = false)"
    >
      <div class="card modal-card kb-modal kb-add-modal">
        <div class="kb-modal-head">
          <div class="kb-modal-title-row">
            <div class="kb-modal-title">{{ t('kbmanage.addDocsTitle', { name: detail?.name || '' }) }}</div>
            <button
              type="button"
              class="kb-modal-close"
              :aria-label="t('common.close')"
              :disabled="addingDocs"
              @click="showAddDocs = false"
            >
              ×
            </button>
          </div>
          <div class="kb-modal-hint">{{ t('kbmanage.addDocsHint') }}</div>
        </div>
        <div class="kb-modal-body kb-add-body">
          <div class="kb-add-toolbar">
            <div class="kb-add-search">
              <input
                v-model="addDocsKeyword"
                class="kb-input"
                :placeholder="t('kbmanage.addDocsSearchPh')"
                :disabled="addingDocs"
                @keydown.enter.exact.prevent="loadMyDocs"
              />
              <button class="btn btn-ghost kb-add-search-btn" :disabled="addDocsLoading || addingDocs" @click="loadMyDocs">
                {{ addDocsLoading ? t('kbmanage.querying') : t('common.search') }}
              </button>
            </div>
          </div>
          <div class="kb-add-pickrow">
            <div
              class="kb-add-pick"
              :class="{ 'is-dragover': addLocalDragOver, 'is-staged': !!addLocalFile, 'is-disabled': addingDocs }"
              @dragover.prevent="onAddLocalDragOver"
              @dragleave.prevent="onAddLocalDragLeave"
              @drop.prevent="onAddLocalDrop"
            >
              <input
                ref="addLocalInput"
                type="file"
                class="kb-file-native"
                :accept="ADD_LOCAL_ACCEPT"
                @change="onAddLocalFileChange"
              />
              <template v-if="addLocalFile">
                <span class="kb-local-ico" :class="`tone-${addLocalTone(addLocalFile)}`">{{ addLocalBadge(addLocalFile) }}</span>
                <span class="kb-local-name" :title="addLocalFile.name">{{ addLocalFile.name }}</span>
                <span class="kb-local-meta">
                  {{
                    addingDocs && addLocalPercent > 0
                      ? `${t('kbmanage.uploadingLocal')} ${addLocalPercent}%`
                      : fmtSize(addLocalFile.size)
                  }}
                </span>
                <button type="button" class="kb-local-act" :disabled="addingDocs" @click="pickAddLocalFile">
                  {{ t('doc.reselectFile') }}
                </button>
                <button
                  v-if="!addingDocs"
                  type="button"
                  class="kb-local-x"
                  :aria-label="t('doc.removeFile')"
                  :title="t('doc.removeFile')"
                  @click="clearAddLocalFile"
                >
                  ×
                </button>
              </template>
              <button v-else type="button" class="kb-upload-btn" :disabled="addingDocs" @click="pickAddLocalFile">
                <span class="kb-upload-plus" aria-hidden="true">＋</span>
                <span class="kb-upload-text">
                  {{ addLocalDragOver ? t('kbmanage.uploadLocalDrop') : t('kbmanage.uploadLocal') }}
                </span>
              </button>
            </div>
            <div v-if="addLocalFile" class="kb-add-sens">
              <label for="kb-add-sens-sel">{{ t('doc.sensitivity') }}</label>
              <select id="kb-add-sens-sel" v-model="addLocalSensitivity" :disabled="addingDocs">
                <option value="L1">{{ t('doc.sensL1') }}</option>
                <option value="L2">{{ t('doc.sensL2') }}</option>
                <option value="L3">{{ t('doc.sensL3') }}</option>
              </select>
            </div>
          </div>
          <div class="kb-add-listhead">
            <span class="kb-add-listtitle">{{ t('kbmanage.pickableDocs') }}</span>
            <span class="kb-add-count">{{ t('kbmanage.selectedCount', { count: selectedDocIds.length }) }}</span>
          </div>
          <div class="kb-pick-list">
            <div v-if="addDocsLoading && !myDocs.length" class="kb-pick-empty">{{ t('kbmanage.querying') }}</div>
            <div v-else-if="!addDocsLoading && !myDocs.length" class="kb-pick-empty">
              {{ t('kbmanage.noMyDocs') }}
            </div>
            <label
              v-for="m in myDocs"
              :key="m.documentId"
              class="kb-pick-row"
              :class="{ 'is-disabled': existingKbDocIds.has(m.documentId), 'is-checked': selectedDocIds.includes(m.documentId) }"
            >
              <input
                type="checkbox"
                :checked="existingKbDocIds.has(m.documentId) || selectedDocIds.includes(m.documentId)"
                :disabled="existingKbDocIds.has(m.documentId) || addingDocs"
                @change="toggleDocSelection(m.documentId)"
              />
              <div class="kb-pick-main">
                <div class="kb-pick-name" :title="m.name">{{ m.name }}</div>
                <div class="kb-pick-meta">
                  <span class="kb-pick-type">{{ m.fileType }}</span>
                  <span>{{ fmtSize(m.sizeBytes) }}</span>
                  <span>{{ parseLabel(m.parseStatus) }}</span>
                </div>
              </div>
              <span v-if="existingKbDocIds.has(m.documentId)" class="tag tag-gray">{{ t('kbmanage.alreadyInKb') }}</span>
            </label>
          </div>
        </div>
        <div class="kb-modal-foot kb-add-foot">
          <span class="kb-add-foottip">{{ t('kbmanage.addDocsFootTip') }}</span>
          <button class="btn btn-ghost" :disabled="addingDocs" @click="showAddDocs = false">
            {{ t('common.cancel') }}
          </button>
          <button
            class="btn btn-primary"
            :disabled="addingDocs || (!selectedDocIds.length && !addLocalFile)"
            @click="submitAddDocs"
          >
            {{
              addingDocs
                ? (addLocalFile && addLocalPercent > 0
                  ? `${t('kbmanage.uploadingLocal')} ${addLocalPercent}%`
                  : t('kbmanage.addingDocs'))
                : (addLocalFile
                  ? t('kbmanage.addDocsConfirm', { count: selectedDocIds.length + 1 })
                  : t('kbmanage.addSelected', { count: selectedDocIds.length }))
            }}
          </button>
        </div>
      </div>
    </div>

    <!-- 7.8 移除文档确认弹窗 -->
    <div v-if="removeTarget" class="modal-mask" @click.self="removing || (removeTarget = null)">
      <div class="card card-pad modal-card" style="width: 460px">
        <div class="card-title" style="margin-bottom: 8px">{{ t('kbmanage.removeTitle') }}</div>
        <div class="kb-warn" v-html="t('kbmanage.removeWarnHtml')"></div>
        <div class="empty-hint" style="text-align: left; padding: 8px 0 0">
          {{ t('kbmanage.docLabel') }}<code>{{ removeTarget.name }}</code>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 16px">
          <button class="btn btn-ghost" :disabled="removing" @click="removeTarget = null">{{ t('common.cancel') }}</button>
          <button class="btn btn-danger" :disabled="removing" @click="confirmRemove">
            {{ removing ? t('common.removing') : t('kbmanage.confirmRemove') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 编辑库内文档弹窗：修改名称与密级（PUT /api/documents/{documentId}） -->
    <div
      v-if="docEditTarget"
      class="modal-mask kb-modal-mask"
      role="dialog"
      aria-modal="true"
      @click.self="closeEditDoc"
    >
      <div class="card modal-card kb-modal kb-doc-edit-modal">
        <div class="kb-modal-head">
          <div class="kb-modal-title-row">
            <div class="kb-modal-title">{{ t('kbmanage.editDocTitle') }}</div>
            <button
              type="button"
              class="kb-modal-close"
              :aria-label="t('common.close')"
              :disabled="docEditSaving"
              @click="closeEditDoc"
            >
              ×
            </button>
          </div>
        </div>
        <div class="kb-modal-body">
          <div v-if="docEditLoading" class="kb-pick-empty">{{ t('kbmanage.querying') }}</div>
          <template v-else>
            <div class="form-item kb-field">
              <div class="kb-field-head">
                <label for="kb-doc-edit-name">{{ t('doc.nameLabel') }} <span class="kb-required">*</span></label>
                <span class="kb-counter">{{ docEditForm.name.length }} / 255</span>
              </div>
              <input
                id="kb-doc-edit-name"
                v-model="docEditForm.name"
                maxlength="255"
                :placeholder="t('kbmanage.docNamePh')"
                :disabled="docEditSaving"
              />
            </div>
            <div class="form-item kb-field">
              <div class="kb-field-head">
                <label for="kb-doc-edit-sens">{{ t('doc.sensitivity') }} <span class="kb-required">*</span></label>
              </div>
              <select id="kb-doc-edit-sens" v-model="docEditForm.sensitivityLevel" :disabled="docEditSaving">
                <option value="L1">{{ t('doc.sensL1') }}</option>
                <option value="L2">{{ t('doc.sensL2') }}</option>
                <option value="L3">{{ t('doc.sensL3') }}</option>
              </select>
            </div>
          </template>
        </div>
        <div class="kb-modal-foot">
          <button class="btn btn-ghost" :disabled="docEditSaving" @click="closeEditDoc">{{ t('common.cancel') }}</button>
          <button class="btn btn-primary" :disabled="docEditSaving || docEditLoading" @click="submitEditDoc">
            {{ docEditSaving ? t('common.saving') : t('common.save') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 7.9 重新整理知识库弹窗 -->
    <div
      v-if="showReindex"
      class="modal-mask kb-modal-mask"
      role="dialog"
      aria-modal="true"
      @click.self="reindexing || (showReindex = false)"
    >
      <div class="card modal-card kb-modal kb-reindex-modal">
        <div class="kb-modal-head">
          <div class="kb-modal-title-row">
            <div class="kb-modal-title">{{ t('kbmanage.reindexTitle', { name: detail?.name || '' }) }}</div>
            <button
              type="button"
              class="kb-modal-close"
              :aria-label="t('common.close')"
              :disabled="reindexing"
              @click="showReindex = false"
            >
              ×
            </button>
          </div>
          <div class="kb-modal-hint">{{ t('kbmanage.reindexHint') }}</div>
        </div>
        <div class="kb-modal-body">
          <div class="kb-field">
            <div class="kb-field-head">
              <label for="kb-reindex-reason">{{ t('kbmanage.reasonLabel') }}</label>
              <span class="kb-counter">{{ reindexReason.length }} / 200</span>
            </div>
            <textarea
              id="kb-reindex-reason"
              v-model="reindexReason"
              maxlength="200"
              rows="3"
              :placeholder="t('kbmanage.reasonPh')"
              :disabled="reindexing"
            ></textarea>
          </div>
        </div>
        <div class="kb-modal-foot">
          <button class="btn btn-ghost" :disabled="reindexing" @click="showReindex = false">{{ t('common.cancel') }}</button>
          <button class="btn btn-primary" :disabled="reindexing" @click="submitReindex">
            {{ reindexing ? t('common.submitting') : t('kbmanage.startReindex') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 删除确认弹窗：DELETE /api/knowledge_bases/{kbId}（需二次验证 X-Reauth-Token + Idempotency-Key） -->
    <div v-if="deleteTarget" class="modal-mask" @click.self="deleting || (deleteTarget = null)">
      <div class="card card-pad modal-card" style="width: 460px">
        <div class="card-title" style="margin-bottom: 8px">{{ t('kbmanage.deleteTitle', { name: deleteTarget.name }) }}</div>
        <div class="kb-warn" v-html="t('kbmanage.deleteWarnHtml')"></div>
        <div class="empty-hint" style="text-align: left; padding: 8px 0 0">
          {{ t('kbmanage.kbIdPrefix') }}<code>{{ deleteTarget.kbId }}</code>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 16px">
          <button class="btn btn-ghost" :disabled="deleting" @click="deleteTarget = null">{{ t('common.cancel') }}</button>
          <button class="btn btn-danger" :disabled="deleting || verifying" @click="confirmDelete">
            {{ verifying ? t('reauth.waitingAuth') : deleting ? t('common.deleting') : t('kbmanage.confirmDelete') }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.kb-toolbar {
  display: flex;
  gap: 8px;
  margin-bottom: 16px;
  align-items: center;
  flex-wrap: wrap;
}
.kb-input {
  width: 220px;
  height: 32px;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 0 12px;
  font-size:calc(13px * var(--fs, 1));
  outline: none;
  background: var(--card);
}
.kb-input:focus {
  border-color: var(--primary);
}
.kb-select {
  height: 32px;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 0 8px;
  font-size:calc(12.5px * var(--fs, 1));
  background: var(--card);
  outline: none;
}
.kb-spacer {
  flex: 1;
}
.kb-sub {
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
}
.kb-id {
  font-size:calc(11px * var(--fs, 1));
  color: var(--text-3);
  font-family: monospace;
}
.kb-link {
  cursor: pointer;
  color: var(--primary);
}
.kb-link:hover {
  text-decoration: underline;
}
.kb-danger {
  color: var(--red);
}
.kb-danger:hover {
  border-color: var(--red);
  color: var(--red);
}
.kb-pager {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 14px;
  flex-wrap: wrap;
}
.kb-required {
  color: var(--red);
}
.kb-counter {
  margin-top: 4px;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  text-align: left;
}
.form-item {
  margin-bottom: 12px;
  text-align: left;
}
.form-item label {
  display: block;
  margin-bottom: 5px;
  font-size:calc(12.5px * var(--fs, 1));
  color: var(--text-2);
}
.form-item textarea {
  width: 100%;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 8px 12px;
  font-size:calc(13px * var(--fs, 1));
  resize: vertical;
  outline: none;
  font-family: inherit;
  box-sizing: border-box;
}
.form-item textarea:focus {
  border-color: var(--primary);
}
.kb-check-label {
  display: inline-flex !important;
  align-items: center;
  gap: 6px;
  cursor: pointer;
  margin-top: 4px;
  font-size:calc(13px * var(--fs, 1)) !important;
  color: var(--text) !important;
}
.kb-check-label input {
  width: auto;
  height: auto;
}
.kb-warn {
  font-size:calc(12.5px * var(--fs, 1));
  color: var(--text-2);
  line-height:calc(1.8 * var(--lh, 1));
  background: var(--red-bg);
  border: 1px solid var(--red-border-soft);
  border-radius: 8px;
  padding: 10px 12px;
  text-align: left;
}
.btn-danger {
  background: var(--red);
  color: var(--text-inverse);
}
.btn-danger:hover {
  background: var(--red-dark);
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
  width: 540px;
  max-width: 100%;
  max-height: 85vh;
  overflow: auto;
}
/* ===== 知识库详情弹窗 ===== */
.modal-card.kb-detail-modal {
  width: 980px;
  max-width: 100%;
  max-height: 88vh;
  padding: 0;
  border-radius: 16px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  box-shadow: 0 24px 64px rgba(15, 23, 42, 0.24), 0 2px 6px rgba(15, 23, 42, 0.08);
  overflow: hidden;
  display: flex;
  flex-direction: column;
  animation: kbModalIn 0.18s ease-out;
}
.kb-detail-head {
  padding: 20px 24px 14px;
  border-bottom: 1px solid var(--line-faint);
  background: var(--card);
  flex-shrink: 0;
}
.kb-detail-title-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.kb-detail-title-group {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  min-width: 0;
}
.kb-detail-title {
  font-size: calc(17px * var(--fs, 1));
  font-weight: 600;
  color: var(--text);
  line-height: 1.4;
  letter-spacing: 0.01em;
  overflow-wrap: anywhere;
}
.kb-detail-head .kb-modal-close {
  margin: -3px -6px 0 0;
  flex-shrink: 0;
}
.kb-detail-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-top: 12px;
}
.kb-detail-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.kb-detail-actions .btn {
  height: 32px;
  padding: 0 12px;
  border-radius: 8px;
  font-size: calc(12.5px * var(--fs, 1));
}
.kb-detail-updated {
  margin-left: auto;
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.kb-detail-loading {
  padding: 48px 0;
}
.kb-detail-body {
  padding: 16px 24px 20px;
  overflow-y: auto;
  flex: 1;
  min-height: 0;
  background: var(--card);
}
.kb-detail-warn {
  margin-bottom: 12px;
}
.kb-detail-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px;
  margin-bottom: 18px;
  text-align: left;
}
.kb-detail-item {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
  padding: 11px 14px;
  border: 1px solid var(--line-soft);
  border-radius: 11px;
  background: var(--surface-soft);
  font-size: calc(12.5px * var(--fs, 1));
}
.kb-detail-item-wide {
  grid-column: 1 / -1;
}
.kb-detail-label {
  display: block;
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  line-height: 1.4;
}
.kb-detail-value {
  color: var(--text);
  font-weight: 500;
  line-height: 1.55;
  min-width: 0;
  overflow-wrap: anywhere;
}
.kb-detail-inline {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.kb-detail-mono {
  font-size: calc(12px * var(--fs, 1));
  color: var(--muted-strong);
  overflow-wrap: anywhere;
}
.kb-detail-desc {
  font-weight: 400;
  color: var(--text-2);
  line-height: 1.7;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.kb-detail-docs-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 10px;
}
.kb-section-title {
  font-size: calc(14px * var(--fs, 1));
  font-weight: 600;
  color: var(--text);
  text-align: left;
}
.kb-detail-toolbar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 12px;
}
.kb-detail-toolbar .kb-input,
.kb-detail-toolbar .kb-select {
  height: 36px;
  border-radius: 10px;
  border-color: var(--line);
  font-size: calc(12.5px * var(--fs, 1));
  background-color: var(--card);
  transition: border-color 0.15s, box-shadow 0.15s;
}
.kb-detail-toolbar .kb-input {
  width: 220px;
  padding: 0 12px;
}
.kb-detail-toolbar .kb-input:focus,
.kb-detail-toolbar .kb-select:focus {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px rgba(var(--primary-rgb), 0.12);
}
.kb-detail-toolbar .kb-select {
  padding: 0 10px;
}
.kb-detail-toolbar .btn {
  height: 36px;
  padding: 0 14px;
  border-radius: 10px;
  font-size: calc(12.5px * var(--fs, 1));
}
.kb-docs-table-wrap {
  border: 1px solid var(--line-subtle);
  border-radius: 12px;
  overflow: hidden;
  background: var(--card);
}
.kb-docs-table {
  width: 100%;
  border-collapse: collapse;
  font-size: calc(12.5px * var(--fs, 1));
  text-align: left;
}
.kb-docs-table th {
  padding: 11px 14px;
  background: var(--surface-sunken);
  border-bottom: 1px solid var(--line-subtle);
  color: var(--text-3);
  font-weight: 500;
  font-size: calc(11.5px * var(--fs, 1));
  white-space: nowrap;
  text-align: left;
}
.kb-docs-table td {
  padding: 12px 14px;
  border-bottom: 1px solid var(--line-faint);
  vertical-align: top;
  line-height: 1.55;
  color: var(--text);
}
.kb-docs-table tbody tr:last-child td {
  border-bottom: none;
}
.kb-docs-table tbody tr:hover td {
  background: var(--surface-soft);
}
.kb-doc-name {
  font-weight: 600;
  color: var(--text);
  overflow-wrap: anywhere;
}
.kb-docs-table .kb-id {
  margin-top: 2px;
  overflow-wrap: anywhere;
}
.kb-doc-type {
  color: var(--text-2);
  margin-bottom: 5px;
}
.kb-doc-time {
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-2);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.kb-doc-actions {
  white-space: nowrap;
}
.kb-row-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}
.kb-row-actions .btn {
  height: 28px;
  padding: 0 9px;
  border-radius: 7px;
  font-size: calc(11.5px * var(--fs, 1));
}
.kb-docs-empty {
  padding: 36px 0 !important;
  text-align: center;
  color: var(--text-3);
  font-size: calc(12.5px * var(--fs, 1));
}
.kb-detail-pager {
  margin-top: 12px;
}
.kb-detail-pager .kb-select {
  height: 30px;
  border-radius: 8px;
}
@media (max-width: 760px) {
  .kb-detail-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .kb-detail-toolbar .kb-input {
    flex: 1 1 180px;
  }
  .kb-detail-updated {
    margin-left: 0;
  }
}
@media (max-width: 560px) {
  .kb-detail-head,
  .kb-detail-body {
    padding-left: 18px;
    padding-right: 18px;
  }
  .kb-detail-grid {
    grid-template-columns: 1fr;
  }
}
/* ===== 新建/编辑知识库弹窗 ===== */
.kb-modal-mask {
  background: rgba(15, 23, 42, 0.42);
  backdrop-filter: blur(3px);
}
.kb-modal {
  width: 580px;
  max-height: 88vh;
  padding: 0;
  border-radius: 16px;
  border: 1px solid rgba(226, 232, 240, 0.9);
  box-shadow: 0 24px 64px rgba(15, 23, 42, 0.24), 0 2px 6px rgba(15, 23, 42, 0.08);
  overflow: hidden;
  display: flex;
  flex-direction: column;
  animation: kbModalIn 0.18s ease-out;
}
@keyframes kbModalIn {
  from {
    opacity: 0;
    transform: translateY(8px) scale(0.985);
  }
  to {
    opacity: 1;
    transform: none;
  }
}
@media (prefers-reduced-motion: reduce) {
  .kb-modal {
    animation: none;
  }
}
.kb-modal-head {
  padding: 22px 24px 0;
  flex-shrink: 0;
}
.kb-modal-title-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}
.kb-modal-title {
  font-size: calc(17px * var(--fs, 1));
  font-weight: 600;
  color: var(--text);
  line-height: 1.4;
  letter-spacing: 0.01em;
}
.kb-modal-close {
  width: 30px;
  height: 30px;
  margin: -3px -6px 0 0;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--text-3);
  font-size: 20px;
  line-height: 1;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: background 0.15s, color 0.15s;
}
.kb-modal-close:hover {
  background: var(--surface-hover);
  color: var(--text);
}
.kb-modal-close:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}
.kb-modal-hint {
  margin-top: 10px;
  padding: 9px 12px;
  background: var(--primary-light);
  border: 1px solid rgba(var(--primary-rgb), 0.14);
  border-radius: 9px;
  font-size: calc(12px * var(--fs, 1));
  line-height: 1.65;
  color: var(--muted-strong);
  text-align: left;
}
.kb-modal-hint :deep(code) {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 0.95em;
  color: var(--primary-dark);
  background: rgba(255, 255, 255, 0.75);
  border: 1px solid rgba(var(--primary-rgb), 0.16);
  border-radius: 5px;
  padding: 1px 5px;
}
.kb-modal-body {
  padding: 18px 24px 6px;
  overflow-y: auto;
  flex: 1;
  min-height: 0;
}
.kb-modal .kb-field {
  margin-bottom: 16px;
}
.kb-field-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 6px;
}
.kb-field-head label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-bottom: 0;
  font-size: calc(12.5px * var(--fs, 1));
  font-weight: 500;
  color: var(--text);
}
.kb-modal .kb-counter {
  margin-top: 0;
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.kb-modal .kb-field input,
.kb-modal .kb-field select,
.kb-modal .kb-field textarea {
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--card);
  color: var(--text);
  font-size: calc(13.5px * var(--fs, 1));
  transition: border-color 0.15s, box-shadow 0.15s;
}
.kb-modal .kb-field input,
.kb-modal .kb-field select {
  height: 40px;
  padding: 0 12px;
}
.kb-modal .kb-field textarea {
  padding: 10px 12px;
  line-height: 1.6;
  min-height: 84px;
  border-radius: 10px;
}
.kb-modal .kb-field input::placeholder,
.kb-modal .kb-field textarea::placeholder {
  color: var(--muted-weak);
}
.kb-modal .kb-field input:hover,
.kb-modal .kb-field select:hover,
.kb-modal .kb-field textarea:hover {
  border-color: var(--line-strong);
}
.kb-modal .kb-field input:focus,
.kb-modal .kb-field select:focus,
.kb-modal .kb-field textarea:focus {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px rgba(var(--primary-rgb), 0.12);
  outline: none;
}
.kb-modal .kb-field select {
  appearance: none;
  -webkit-appearance: none;
  padding-right: 34px;
  cursor: pointer;
  background-image: url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='12' height='12' viewBox='0 0 12 12'%3E%3Cpath d='M2.5 4.5L6 8l3.5-3.5' fill='none' stroke='%236b7280' stroke-width='1.5' stroke-linecap='round' stroke-linejoin='round'/%3E%3C/svg%3E");
  background-repeat: no-repeat;
  background-position: right 12px center;
  background-size: 12px;
}
.kb-field-hint {
  margin-top: 5px;
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  text-align: left;
  line-height: 1.55;
}
.kb-form-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 0 14px;
}
.kb-check-card {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 2px;
  padding: 11px 12px;
  border: 1px solid var(--border);
  border-radius: 10px;
  background: var(--surface-sunken);
  cursor: pointer;
  font-size: calc(13px * var(--fs, 1));
  color: var(--text);
  text-align: left;
  transition: border-color 0.15s, background 0.15s;
}
.kb-check-card:hover {
  border-color: var(--line-medium);
  background: var(--surface-tint);
}
.kb-check-card input[type='checkbox'] {
  width: 16px;
  height: 16px;
  margin: 0;
  accent-color: var(--primary);
  cursor: pointer;
  flex-shrink: 0;
}
.kb-modal-note {
  margin-top: 12px;
  font-size: calc(11.5px * var(--fs, 1));
  line-height: 1.65;
  color: var(--text-3);
  text-align: left;
}
.kb-modal-foot {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding: 14px 24px 18px;
  border-top: 1px solid var(--line-faint);
  background: var(--surface-soft);
  flex-shrink: 0;
}
.kb-modal-foot .btn {
  min-width: 88px;
  height: 38px;
  padding: 0 18px;
  justify-content: center;
  border-radius: 10px;
  font-size: calc(13px * var(--fs, 1));
}
.kb-modal-foot .btn-primary {
  box-shadow: 0 6px 16px rgba(var(--primary-rgb), 0.25);
}
@media (max-width: 560px) {
  .kb-form-grid {
    grid-template-columns: 1fr;
  }
  .kb-modal-head,
  .kb-modal-body,
  .kb-modal-foot {
    padding-left: 18px;
    padding-right: 18px;
  }
}
/* ===== 添加文档弹窗 ===== */
.kb-add-modal {
  width: 720px;
}
.kb-add-body {
  padding-top: 14px;
  padding-bottom: 14px;
}
.kb-add-toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 10px;
}
.kb-add-search {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 8px;
}
.kb-add-search .kb-input {
  flex: 1;
  width: auto;
  min-width: 0;
  height: 38px;
  padding: 0 12px;
  border: 1px solid var(--line);
  border-radius: 10px;
  font-size: calc(13.5px * var(--fs, 1));
  transition: border-color 0.15s, box-shadow 0.15s;
}
.kb-add-search .kb-input:hover {
  border-color: var(--line-strong);
}
.kb-add-search .kb-input:focus {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px rgba(var(--primary-rgb), 0.12);
}
.kb-add-search-btn {
  flex: none;
  height: 38px;
  padding: 0 16px;
  border-radius: 10px;
  font-size: calc(13px * var(--fs, 1));
  justify-content: center;
}
.kb-add-pickrow {
  display: flex;
  align-items: flex-end;
  gap: 10px;
  margin-bottom: 12px;
}
.kb-add-pick {
  flex: 1;
  min-width: 0;
  height: 38px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 10px;
  border: 1px dashed var(--line-medium);
  border-radius: 10px;
  background: var(--surface-soft);
  color: var(--text-2);
  transition: border-color 0.15s, background 0.15s, color 0.15s;
}
.kb-add-pick:hover {
  border-color: var(--line-focus);
  background: var(--surface-sunken);
}
.kb-add-pick.is-dragover {
  border-color: var(--primary);
  background: var(--primary-light);
  color: var(--primary);
}
.kb-add-pick.is-staged {
  border-style: solid;
  border-color: var(--border);
  background: var(--card);
  color: var(--text-1);
}
.kb-add-pick.is-disabled {
  opacity: 0.65;
}
.kb-local-ico {
  flex: none;
  width: 24px;
  height: 24px;
  border-radius: 6px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  color: var(--text-inverse);
  font-size: calc(9px * var(--fs, 1));
  font-weight: 700;
  letter-spacing: -0.2px;
  background: var(--muted);
}
.kb-local-ico.tone-word {
  background: var(--tone-word);
}
.kb-local-ico.tone-excel {
  background: var(--tone-excel);
}
.kb-local-ico.tone-ppt {
  background: var(--tone-ppt);
}
.kb-local-ico.tone-pdf {
  background: var(--tone-pdf);
}
.kb-local-ico.tone-md {
  background: var(--tone-md);
}
.kb-local-ico.tone-txt {
  background: var(--muted);
}
.kb-local-ico.tone-image {
  background: var(--tone-image);
}
.kb-local-name {
  flex: 1;
  min-width: 0;
  font-size: calc(12.5px * var(--fs, 1));
  font-weight: 500;
  color: var(--text);
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.kb-local-meta {
  flex: none;
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}
.kb-local-act {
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
.kb-local-act:hover:not(:disabled) {
  background: var(--primary-light);
}
.kb-local-act:disabled {
  color: var(--text-3);
  cursor: not-allowed;
}
.kb-local-x {
  flex: none;
  border: none;
  background: transparent;
  padding: 0 5px;
  border-radius: 6px;
  color: var(--text-3);
  font-size: calc(15px * var(--fs, 1));
  line-height: 1.1;
  cursor: pointer;
}
.kb-local-x:hover {
  color: var(--red);
  background: var(--red-bg);
}
.kb-add-sens {
  flex: none;
  display: flex;
  flex-direction: column;
  gap: 4px;
  text-align: left;
}
.kb-add-sens label {
  font-size: calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  line-height: 1;
}
.kb-add-sens select {
  height: 38px;
  min-width: 118px;
  border: 1px solid var(--line);
  border-radius: 10px;
  padding: 0 10px;
  background: var(--card);
  color: var(--text);
  font-size: calc(13px * var(--fs, 1));
  outline: none;
  cursor: pointer;
}
.kb-add-sens select:focus {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px rgba(var(--primary-rgb), 0.12);
}
.kb-add-sens select:disabled {
  background: var(--surface-sunken);
  color: var(--text-3);
  cursor: not-allowed;
}
.kb-file-native {
  display: none;
}
.kb-upload-btn {
  flex: 1;
  min-width: 0;
  height: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0;
  border: none;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: calc(12.5px * var(--fs, 1));
  text-align: left;
  cursor: pointer;
}
.kb-upload-btn:disabled {
  cursor: wait;
}
.kb-upload-btn:hover:not(:disabled) {
  color: var(--primary);
}
.kb-upload-plus {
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
.kb-upload-text {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.kb-add-listhead {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin: 0 2px 8px;
}
.kb-add-listtitle {
  font-size: calc(12.5px * var(--fs, 1));
  font-weight: 600;
  color: var(--text-2);
}
.kb-add-count {
  padding: 3px 10px;
  border-radius: 999px;
  background: var(--primary-light);
  color: var(--primary-dark);
  font-size: calc(11.5px * var(--fs, 1));
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.kb-pick-list {
  max-height: 304px;
  overflow-y: auto;
  padding: 4px;
  border: 1px solid var(--line-subtle);
  border-radius: 12px;
  background: var(--surface-soft);
}
.kb-pick-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  border-radius: 9px;
  cursor: pointer;
  text-align: left;
  transition: background 0.12s;
}
.kb-pick-row + .kb-pick-row {
  margin-top: 2px;
}
.kb-pick-row:hover {
  background: var(--surface-hover);
}
.kb-pick-row.is-checked {
  background: var(--primary-light);
}
.kb-pick-row.is-disabled {
  cursor: not-allowed;
  opacity: 0.62;
}
.kb-pick-row.is-disabled:hover {
  background: transparent;
}
.kb-pick-row input[type='checkbox'] {
  width: 16px;
  height: 16px;
  flex: none;
  margin: 0;
  accent-color: var(--primary);
  cursor: pointer;
}
.kb-pick-row.is-disabled input[type='checkbox'] {
  cursor: not-allowed;
}
.kb-pick-main {
  flex: 1;
  min-width: 0;
}
.kb-pick-name {
  font-size: calc(13.5px * var(--fs, 1));
  font-weight: 600;
  color: var(--text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.kb-pick-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 10px;
  margin-top: 3px;
  font-size: calc(11.5px * var(--fs, 1));
  line-height: 1.5;
  color: var(--text-3);
}
.kb-pick-type {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border-radius: 5px;
  background: var(--line-soft);
  color: var(--muted-strong);
  font-size: calc(10.5px * var(--fs, 1));
  font-weight: 600;
  letter-spacing: 0.02em;
}
.kb-pick-empty {
  padding: 36px 12px;
  text-align: center;
  font-size: calc(12.5px * var(--fs, 1));
  color: var(--text-3);
}
.kb-add-foot {
  align-items: center;
}
.kb-add-foottip {
  margin-right: auto;
  padding-right: 12px;
  text-align: left;
  font-size: calc(11.5px * var(--fs, 1));
  line-height: 1.5;
  color: var(--text-3);
}
@media (max-width: 640px) {
  .kb-add-foottip {
    display: none;
  }
  .kb-add-pickrow {
    flex-wrap: wrap;
  }
  .kb-add-sens {
    flex: 1 1 100%;
    flex-direction: row;
    align-items: center;
    gap: 8px;
  }
}

/* ===== 重新整理知识库：更多菜单 / 状态提示 ===== */
.kb-detail-actions .btn-primary {
  height: 32px;
  padding: 0 12px;
  border-radius: 8px;
  font-size: calc(12.5px * var(--fs, 1));
}
.kb-more {
  position: relative;
  display: inline-flex;
}
.kb-more-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}
.kb-more-caret {
  display: inline-block;
  font-size: calc(10px * var(--fs, 1));
  line-height: 1;
  color: var(--text-3);
  transition: transform 0.15s;
}
.kb-more-caret.is-open {
  transform: rotate(180deg);
}
.kb-more-menu {
  position: absolute;
  top: calc(100% + 6px);
  left: 0;
  z-index: 5;
  width: 268px;
  padding: 6px;
  border: 1px solid var(--line-input);
  border-radius: 12px;
  background: var(--card);
  box-shadow: 0 12px 32px rgba(15, 23, 42, 0.14);
  text-align: left;
}
.kb-more-group {
  padding: 5px 10px 4px;
  font-size: calc(11px * var(--fs, 1));
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--text-3);
}
.kb-more-item {
  display: flex;
  flex-direction: column;
  gap: 3px;
  width: 100%;
  padding: 8px 10px;
  border: none;
  border-radius: 8px;
  background: transparent;
  text-align: left;
  cursor: pointer;
  transition: background 0.12s;
}
.kb-more-item:hover:not(:disabled) {
  background: var(--primary-light);
}
.kb-more-item:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}
.kb-more-item-title {
  font-size: calc(13px * var(--fs, 1));
  font-weight: 600;
  color: var(--text);
}
.kb-more-item-desc {
  font-size: calc(11.5px * var(--fs, 1));
  line-height: 1.5;
  color: var(--text-3);
}
.kb-index-busy {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: calc(12px * var(--fs, 1));
  color: var(--text-2);
  white-space: nowrap;
}
.kb-spinner {
  flex: none;
  width: 13px;
  height: 13px;
  border-radius: 50%;
  border: 2px solid rgba(var(--primary-rgb), 0.22);
  border-top-color: var(--primary);
  animation: kbSpin 0.8s linear infinite;
}
@keyframes kbSpin {
  to {
    transform: rotate(360deg);
  }
}
.kb-index-banner {
  display: flex;
  align-items: center;
  gap: 8px;
}
.kb-index-fail-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}
.kb-index-fail-text {
  flex: 1 1 260px;
  line-height: 1.6;
}
.kb-index-fail-acts {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  flex: none;
}
.kb-index-fail-acts .btn {
  height: 28px;
  padding: 0 8px;
  border-radius: 7px;
  font-size: calc(12px * var(--fs, 1));
}
.kb-index-fail-reason {
  margin-top: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  background: rgba(255, 255, 255, 0.7);
  border: 1px solid rgba(220, 38, 38, 0.14);
  font-size: calc(11.5px * var(--fs, 1));
  line-height: 1.6;
  color: var(--text-2);
  word-break: break-word;
}
.kb-reindex-modal {
  width: 460px;
}

.kb-doc-edit-modal {
  width: 460px;
}
</style>
