<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'
import { useReauth } from '../composables/useReauth'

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
const KB_DELETE_ROLES = ['KB_ADMIN', 'EXECUTIVE', 'PLATFORM_ADMIN']
const isKbDeleteRole = computed(() => me.value.roles.some((r) => KB_DELETE_ROLES.includes(r)))

function canDelete(row: KbRow): boolean {
  return row.ownerId === me.value.userId || canManage.value || isKbDeleteRole.value
}

// ------------------------------------------------------------------ 7.2 新建
const showCreate = ref(false)
const creating = ref(false)
const form = ref({
  name: '',
  description: '',
  sensitivityLevel: 'L2',
  scope: 'ALL',
  deptIds: '',
  roleCodes: '',
  userIds: '',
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
  if (a.scope === 'DEPT') return `指定部门（${a.deptIds.join('、') || '—'}）`
  if (a.scope === 'ROLE') return `指定角色（${a.roleCodes.join('、') || '—'}）`
  if (a.scope === 'USER') return `指定成员（${a.userIds.join('、') || '—'}）`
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
  deptIds: '',
  roleCodes: '',
  userIds: '',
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

// 7.8 移除文档
const removeTarget = ref<KbDocRow | null>(null)
const removing = ref(false)

// 7.9 重建索引
const showReindex = ref(false)
const reindexReason = ref('')
const reindexing = ref(false)

function aclLabel(scope: string): string {
  switch ((scope || '').toUpperCase()) {
    case 'ALL':
      return '全员可见'
    case 'DEPT':
      return '指定部门'
    case 'ROLE':
      return '指定角色'
    case 'USER':
      return '指定成员'
    default:
      return scope || '—'
  }
}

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

function indexLabel(status: string): string {
  switch ((status || '').toUpperCase()) {
    case 'READY':
      return '正常'
    case 'REBUILDING':
      return '重建中'
    case 'FAILED':
      return '失败'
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

function docIndexLabel(status: string): string {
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
    name: x?.name || '未命名知识库',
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
    name: x?.name || '未命名知识库',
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
    name: x?.name || '未命名文档',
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
    loadError.value = '知识库列表加载失败，请稍后重试'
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

function splitIds(raw: string): string[] {
  return raw
    .split(/[,，\s]+/)
    .map((v) => v.trim())
    .filter(Boolean)
}

/** 构造并校验 ACL 请求体：范围非法或缺明细时 toast 提示并返回 null */
function buildAcl(scope: string, deptIdsRaw: string, roleCodesRaw: string, userIdsRaw: string): KbAcl | null {
  const acl: KbAcl = { scope }
  if (scope === 'DEPT') {
    const ids = splitIds(deptIdsRaw)
    if (!ids.length) {
      toast('可见范围为「指定部门」时，请填写部门 ID')
      return null
    }
    if (ids.some((v) => !/^\d+$/.test(v))) {
      toast('部门 ID 只能是数字，多个用逗号分隔')
      return null
    }
    acl.deptIds = ids
  } else if (scope === 'ROLE') {
    const codes = splitIds(roleCodesRaw)
    if (!codes.length) {
      toast('可见范围为「指定角色」时，请填写角色编码')
      return null
    }
    if (codes.some((v) => v.length > 64)) {
      toast('角色编码不能超过 64 个字符')
      return null
    }
    acl.roleCodes = codes
  } else if (scope === 'USER') {
    const ids = splitIds(userIdsRaw)
    if (!ids.length) {
      toast('可见范围为「指定成员」时，请填写用户 ID')
      return null
    }
    if (ids.some((v) => !/^\d+$/.test(v))) {
      toast('用户 ID 只能是数字，多个用逗号分隔')
      return null
    }
    acl.userIds = ids
  }
  return acl
}

function openCreate() {
  form.value = {
    name: '',
    description: '',
    sensitivityLevel: 'L2',
    scope: 'ALL',
    deptIds: '',
    roleCodes: '',
    userIds: '',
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
    toast('请填写知识库名称')
    return
  }
  if (name.length > 64) {
    toast('名称不能超过 64 个字符')
    return
  }
  if (description.length > 500) {
    toast('描述不能超过 500 个字符')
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
    toast(`知识库已创建：${name}`)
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
  detailOpen.value = true
  detailKbId.value = kbId
  detail.value = null
  docsError.value = ''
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
}

function closeDetail() {
  pollSeq += 1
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
    docsError.value = '库内文档加载失败，请稍后重试'
  } finally {
    docsLoading.value = false
  }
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

// ------------------------------------------------------------------ 7.4 编辑

function openEdit() {
  const d = detail.value
  if (!d) return
  editForm.value = {
    name: d.name,
    description: d.description,
    sensitivityLevel: d.sensitivityLevel,
    scope: d.acl.scope,
    deptIds: d.acl.deptIds.join(','),
    roleCodes: d.acl.roleCodes.join(','),
    userIds: d.acl.userIds.join(','),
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
    toast('请填写知识库名称')
    return
  }
  if (name.length > 64) {
    toast('名称不能超过 64 个字符')
    return
  }
  if (description.length > 500) {
    toast('描述不能超过 500 个字符')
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
    toast('知识库已更新')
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
  showAddDocs.value = true
  await Promise.all([loadMyDocs(), loadExistingKbDocs()])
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
        name: x?.name || '未命名文档',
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
    toast('一次最多添加 50 篇文档')
    return
  }
  selectedDocIds.value.push(docId)
}

/** 7.7 向知识库添加文档 POST /api/knowledge_bases/{kbId}/documents（202，返回 taskId） */
async function submitAddDocs() {
  if (addingDocs.value) return
  if (!selectedDocIds.value.length) {
    toast('请先勾选要添加的文档')
    return
  }
  addingDocs.value = true
  try {
    const r = await api.post(
      `/knowledge_bases/${encodeURIComponent(detailKbId.value)}/documents`,
      { documentIds: selectedDocIds.value },
      true,
    )
    toast(`已添加 ${r?.documentIds?.length ?? selectedDocIds.value.length} 篇文档到知识库（任务 ${r?.taskId || '—'}）`)
    showAddDocs.value = false
    await Promise.all([loadDetail(), loadKbDocs(), load()])
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    addingDocs.value = false
  }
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
    toast(`已从知识库移除：${target.name}`)
    removeTarget.value = null
    if (kbDocs.value.length === 1 && docPageNum.value > 1) docPageNum.value -= 1
    await Promise.all([loadDetail(), loadKbDocs(), load()])
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    removing.value = false
  }
}

// ------------------------------------------------------------------ 7.9 重建索引

function openReindex() {
  reindexReason.value = ''
  showReindex.value = true
}

/** 7.9 重建索引 POST /api/knowledge_bases/{kbId}/reindex_jobs（202/PENDING，异步执行） */
async function submitReindex() {
  if (reindexing.value) return
  const reason = reindexReason.value.trim()
  if (reason.length > 200) {
    toast('重建原因不能超过 200 个字符')
    return
  }
  reindexing.value = true
  try {
    const r = await api.post(
      `/knowledge_bases/${encodeURIComponent(detailKbId.value)}/reindex_jobs`,
      { reason },
      true,
    )
    toast(`重建任务已提交：${r?.reindexJobId || ''}（${r?.status || 'PENDING'}）`)
    showReindex.value = false
    await loadDetail()
    void pollReindex()
    await load()
  } catch {
    // 409/A0430 表示已有任务进行中：刷新详情让界面显示最新状态
    await loadDetail()
  } finally {
    reindexing.value = false
  }
}

/** 轮询详情直到索引状态离开 REBUILDING（最多约 90 秒） */
async function pollReindex() {
  const seq = ++pollSeq
  for (let i = 0; i < 60; i++) {
    await sleep(1500)
    if (seq !== pollSeq || !detailOpen.value) return
    await loadDetail()
    if (!detail.value || detail.value.indexStatus !== 'REBUILDING') {
      await Promise.all([loadKbDocs(), load()])
      if (detail.value?.indexStatus === 'FAILED') {
        toast(`索引重建失败：${detail.value.indexInfo?.failedReason || '请查看失败原因'}`)
      } else {
        toast('索引重建完成')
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
    toast(e?.message || '二次验证未完成')
    deleting.value = false
    return
  }
  try {
    await api.del(`/knowledge_bases/${encodeURIComponent(target.kbId)}`, true, {
      'X-Reauth-Token': reauthToken,
    })
    toast(`知识库已删除：${target.name}`)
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
})
</script>

<template>
  <section class="page active">
    <div class="card card-pad">
      <div class="card-title">
        知识库管理
        <span class="more" style="cursor: pointer" @click="load">↻ 刷新</span>
      </div>

      <!-- 筛选：关键字 / 密级 / 启用状态，全部走后端查询参数 -->
      <div class="kb-toolbar">
        <input
          v-model="keyword"
          class="kb-input"
          placeholder="搜索知识库名称或描述"
          @keydown.enter.exact.prevent="search"
        />
        <select v-model="sensitivityFilter" class="kb-select" aria-label="按密级筛选" @change="search">
          <option value="">全部密级</option>
          <option value="L1">L1 公开</option>
          <option value="L2">L2 内部</option>
          <option value="L3">L3 敏感</option>
        </select>
        <select v-model="enabledFilter" class="kb-select" aria-label="按启用状态筛选" @change="search">
          <option value="">全部状态</option>
          <option value="true">已启用</option>
          <option value="false">已停用</option>
        </select>
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="search">
          {{ loading ? '查询中…' : '搜索' }}
        </button>
        <button class="btn btn-ghost btn-sm" @click="resetFilters">重置</button>
        <div class="kb-spacer"></div>
        <button v-if="canManage" class="btn btn-primary btn-sm" @click="openCreate">＋ 新建知识库</button>
      </div>

      <table>
        <tr>
          <th>知识库</th>
          <th>密级</th>
          <th>可见范围</th>
          <th>文档 / 切片</th>
          <th>索引</th>
          <th>状态</th>
          <th>负责人</th>
          <th>更新时间</th>
          <th>操作</th>
        </tr>
        <tr v-if="!loading && !rows.length">
          <td colspan="9" style="text-align: center; color: var(--text-3); padding: 28px 0">
            {{ loadError || (live ? '暂无知识库，点击右上角「新建知识库」创建第一个' : '知识库加载失败，请稍后重试') }}
          </td>
        </tr>
        <tr v-for="r in rows" :key="r.kbId">
          <td>
            <b class="kb-link" @click="openDetail(r.kbId)">{{ r.name }}</b>
            <br />
            <span class="kb-sub">{{ r.description || '（无描述）' }}</span>
            <br />
            <span class="kb-id">{{ r.kbId }}</span>
          </td>
          <td><span class="tag" :class="sensClass(r.sensitivityLevel)">{{ sensLabel(r.sensitivityLevel) }}</span></td>
          <td>{{ aclLabel(r.aclScope) }}</td>
          <td>{{ r.documentCount }} 篇 / {{ r.chunkCount }} 切片</td>
          <td>
            <span class="tag" :class="indexClass(r.indexStatus)">{{ indexLabel(r.indexStatus) }}</span>
            <span class="kb-sub" style="margin-left: 4px">v{{ r.indexVersion }}</span>
          </td>
          <td>
            <span class="tag" :class="r.enabled ? 'tag-green' : 'tag-gray'">{{ r.enabled ? '启用' : '停用' }}</span>
          </td>
          <td>{{ r.ownerName }}</td>
          <td>{{ r.updatedAt || '—' }}</td>
          <td>
            <div style="display: flex; gap: 6px; flex-wrap: wrap">
              <button class="btn btn-ghost btn-sm" @click="openDetail(r.kbId)">详情</button>
              <button
                v-if="canDelete(r)"
                class="btn btn-ghost btn-sm kb-danger"
                :disabled="deleting"
                @click="askDelete(r)"
              >
                删除
              </button>
            </div>
          </td>
        </tr>
      </table>

      <div class="kb-pager">
        <span class="kb-sub">共 {{ total }} 个知识库 · 第 {{ pageNum }} / {{ pages || 1 }} 页</span>
        <div class="kb-spacer"></div>
        <select v-model.number="pageSize" class="kb-select" aria-label="每页条数" @change="changePageSize">
          <option v-for="s in PAGE_SIZES" :key="s" :value="s">{{ s }} 条/页</option>
        </select>
        <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum <= 1" @click="goPage(pageNum - 1)">
          上一页
        </button>
        <button class="btn btn-ghost btn-sm" :disabled="loading || pageNum >= pages" @click="goPage(pageNum + 1)">
          下一页
        </button>
      </div>
    </div>

    <!-- 新建知识库弹窗：POST /api/knowledge_bases（需 kb:manage + Idempotency-Key） -->
    <div v-if="showCreate" class="modal-mask" @click.self="showCreate = false">
      <div class="card card-pad modal-card">
        <div class="card-title" style="margin-bottom: 6px">新建知识库</div>
        <div class="empty-hint" style="margin-bottom: 14px; line-height: 1.7">
          创建后可在知识库中关联已上传的文档；向量模型默认使用 <code>text-embedding-v4</code>。
        </div>
        <div class="form-item">
          <label for="kb-name">名称 <span class="kb-required">*</span></label>
          <input id="kb-name" v-model="form.name" maxlength="64" placeholder="例如：财务制度知识库" />
          <div class="kb-counter">{{ form.name.length }} / 64</div>
        </div>
        <div class="form-item">
          <label for="kb-desc">描述</label>
          <textarea id="kb-desc" v-model="form.description" maxlength="500" rows="3" placeholder="选填，最多 500 字"></textarea>
          <div class="kb-counter">{{ form.description.length }} / 500</div>
        </div>
        <div class="form-item">
          <label for="kb-sens">密级 <span class="kb-required">*</span></label>
          <select id="kb-sens" v-model="form.sensitivityLevel">
            <option value="L1">L1 公开</option>
            <option value="L2">L2 内部</option>
            <option value="L3">L3 敏感</option>
          </select>
        </div>
        <div class="form-item">
          <label for="kb-scope">可见范围 <span class="kb-required">*</span></label>
          <select id="kb-scope" v-model="form.scope">
            <option value="ALL">全员可见</option>
            <option value="DEPT">指定部门</option>
            <option value="ROLE">指定角色</option>
            <option value="USER">指定成员</option>
          </select>
        </div>
        <div v-if="form.scope === 'DEPT'" class="form-item">
          <label for="kb-dept">部门 ID <span class="kb-required">*</span></label>
          <input id="kb-dept" v-model="form.deptIds" placeholder="多个用逗号分隔，例如：1001,1002" />
          <div class="kb-counter">填写数字部门 ID，仅这些部门成员可见</div>
        </div>
        <div v-if="form.scope === 'ROLE'" class="form-item">
          <label for="kb-role">角色编码 <span class="kb-required">*</span></label>
          <input id="kb-role" v-model="form.roleCodes" placeholder="多个用逗号分隔，例如：EMPLOYEE,DEPT_MANAGER" />
          <div class="kb-counter">填写角色 code，仅这些角色可见</div>
        </div>
        <div v-if="form.scope === 'USER'" class="form-item">
          <label for="kb-user">用户 ID <span class="kb-required">*</span></label>
          <input id="kb-user" v-model="form.userIds" placeholder="多个用逗号分隔，例如：2136433688833871873" />
          <div class="kb-counter">填写数字用户 ID，仅这些成员可见</div>
        </div>
        <div class="form-item">
          <label class="kb-check-label">
            <input v-model="form.enabled" type="checkbox" />
            创建后立即启用
          </label>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 6px">
          <button class="btn btn-ghost" :disabled="creating" @click="showCreate = false">取消</button>
          <button class="btn btn-primary" :disabled="creating" @click="submitCreate">
            {{ creating ? '创建中…' : '创建' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 知识库详情与管理弹窗 -->
    <div v-if="detailOpen" class="modal-mask" @click.self="closeDetail">
      <div class="card card-pad modal-card kb-detail-card">
        <div class="card-title" style="margin-bottom: 10px">
          {{ detail?.name || '知识库详情' }}
          <span v-if="detail" class="tag" :class="indexClass(detail.indexStatus)">{{ indexLabel(detail.indexStatus) }}</span>
          <span class="more" style="cursor: pointer" @click="closeDetail">✕ 关闭</span>
        </div>

        <div v-if="detailLoading && !detail" class="empty-hint" style="padding: 40px 0">正在加载知识库详情…</div>

        <template v-if="detail">
          <div class="kb-detail-actions">
            <button v-if="canManageDetail" class="btn btn-ghost btn-sm" @click="openEdit">编辑</button>
            <button v-if="canManageDetail" class="btn btn-ghost btn-sm" @click="openAddDocs">＋ 添加文档</button>
            <button
              v-if="canManageDetail"
              class="btn btn-primary btn-sm"
              :disabled="detail.indexStatus === 'REBUILDING'"
              @click="openReindex"
            >
              {{ detail.indexStatus === 'REBUILDING' ? '索引重建中…' : '重建索引' }}
            </button>
            <div class="kb-spacer"></div>
            <span class="kb-sub">最后更新：{{ detail.updatedAt || '—' }}</span>
          </div>

          <div v-if="detail.indexStatus === 'FAILED' && detail.indexInfo?.failedReason" class="kb-warn" style="margin-bottom: 12px">
            索引重建失败：{{ detail.indexInfo.failedReason }}
          </div>

          <div class="kb-detail-grid">
            <div><span class="kb-detail-label">知识库 ID</span><span class="kb-id">{{ detail.kbId }}</span></div>
            <div>
              <span class="kb-detail-label">密级</span>
              <span class="tag" :class="sensClass(detail.sensitivityLevel)">{{ sensLabel(detail.sensitivityLevel) }}</span>
            </div>
            <div>
              <span class="kb-detail-label">状态</span>
              <span class="tag" :class="detail.enabled ? 'tag-green' : 'tag-gray'">{{ detail.enabled ? '启用' : '停用' }}</span>
            </div>
            <div><span class="kb-detail-label">负责人</span>{{ detail.ownerName || '—' }}</div>
            <div><span class="kb-detail-label">可见范围</span>{{ detailAclText }}</div>
            <div><span class="kb-detail-label">向量模型</span>{{ detail.embeddingModel || '—' }}</div>
            <div><span class="kb-detail-label">文档 / 切片</span>{{ detail.documentCount }} 篇 / {{ detail.chunkCount }} 切片</div>
            <div>
              <span class="kb-detail-label">索引版本</span>
              <span class="tag" :class="indexClass(detail.indexStatus)">{{ indexLabel(detail.indexStatus) }}</span>
              <span class="kb-sub" style="margin-left: 4px">v{{ detail.indexVersion }}</span>
            </div>
            <div><span class="kb-detail-label">最近索引时间</span>{{ detail.indexInfo?.lastIndexedAt || '—' }}</div>
            <div><span class="kb-detail-label">数据版本号</span>{{ detail.version }}</div>
            <div><span class="kb-detail-label">创建时间</span>{{ detail.createdAt || '—' }}</div>
            <div><span class="kb-detail-label">描述</span>{{ detail.description || '（无描述）' }}</div>
          </div>

          <div class="kb-section-title">库内文档（{{ docTotal }}）</div>
          <div class="kb-toolbar" style="margin-bottom: 10px">
            <input
              v-model="docKeyword"
              class="kb-input"
              style="width: 180px"
              placeholder="搜索文档名称"
              @keydown.enter.exact.prevent="searchDocs"
            />
            <select v-model="docParseStatus" class="kb-select" aria-label="按解析状态筛选" @change="searchDocs">
              <option value="">全部解析状态</option>
              <option value="PARSING">解析中</option>
              <option value="PARSED">已解析</option>
              <option value="FAILED">解析失败</option>
            </select>
            <select v-model="docIndexStatus" class="kb-select" aria-label="按索引状态筛选" @change="searchDocs">
              <option value="">全部索引状态</option>
              <option value="NOT_INDEXED">未索引</option>
              <option value="INDEXING">索引中</option>
              <option value="INDEXED">已索引</option>
              <option value="FAILED">索引失败</option>
              <option value="REMOVING">移除中</option>
            </select>
            <button class="btn btn-ghost btn-sm" :disabled="docsLoading" @click="searchDocs">
              {{ docsLoading ? '查询中…' : '搜索' }}
            </button>
            <button class="btn btn-ghost btn-sm" @click="resetDocFilters">重置</button>
          </div>

          <table>
            <tr>
              <th>文档</th>
              <th>类型 / 密级</th>
              <th>解析</th>
              <th>索引</th>
              <th>切片</th>
              <th>更新时间</th>
              <th>操作</th>
            </tr>
            <tr v-if="!docsLoading && !kbDocs.length">
              <td colspan="7" style="text-align: center; color: var(--text-3); padding: 22px 0">
                {{ docsError || '库内暂无文档，点击上方「添加文档」从我的文档中关联' }}
              </td>
            </tr>
            <tr v-for="d in kbDocs" :key="d.documentId">
              <td>
                <b>{{ d.name }}</b><br />
                <span class="kb-id">{{ d.documentId }}</span>
              </td>
              <td>
                {{ d.fileType }} · {{ fmtSize(d.sizeBytes) }}<br />
                <span class="tag" :class="sensClass(d.sensitivityLevel)">{{ sensLabel(d.sensitivityLevel) }}</span>
              </td>
              <td><span class="tag" :class="parseClass(d.parseStatus)">{{ parseLabel(d.parseStatus) }}</span></td>
              <td><span class="tag" :class="docIndexClass(d.indexStatus)">{{ docIndexLabel(d.indexStatus) }}</span></td>
              <td>{{ d.chunkCount }}</td>
              <td>{{ d.updatedAt || '—' }}</td>
              <td>
                <button
                  v-if="canManageDetail"
                  class="btn btn-ghost btn-sm kb-danger"
                  :disabled="removing"
                  @click="removeTarget = d"
                >
                  移除
                </button>
                <span v-else class="kb-sub">—</span>
              </td>
            </tr>
          </table>

          <div class="kb-pager">
            <span class="kb-sub">共 {{ docTotal }} 篇文档 · 第 {{ docPageNum }} / {{ docPages || 1 }} 页</span>
            <div class="kb-spacer"></div>
            <select v-model.number="docPageSize" class="kb-select" aria-label="库内文档每页条数" @change="changeDocPageSize">
              <option v-for="s in PAGE_SIZES" :key="s" :value="s">{{ s }} 条/页</option>
            </select>
            <button class="btn btn-ghost btn-sm" :disabled="docsLoading || docPageNum <= 1" @click="goDocPage(docPageNum - 1)">
              上一页
            </button>
            <button class="btn btn-ghost btn-sm" :disabled="docsLoading || docPageNum >= docPages" @click="goDocPage(docPageNum + 1)">
              下一页
            </button>
          </div>
        </template>
      </div>
    </div>

    <!-- 7.4 编辑知识库弹窗 -->
    <div v-if="showEdit && detail" class="modal-mask" @click.self="editing || (showEdit = false)">
      <div class="card card-pad modal-card">
        <div class="card-title" style="margin-bottom: 10px">编辑知识库 · {{ detail.name }}</div>
        <div class="form-item">
          <label for="kb-edit-name">名称 <span class="kb-required">*</span></label>
          <input id="kb-edit-name" v-model="editForm.name" maxlength="64" placeholder="知识库名称" />
          <div class="kb-counter">{{ editForm.name.length }} / 64</div>
        </div>
        <div class="form-item">
          <label for="kb-edit-desc">描述</label>
          <textarea id="kb-edit-desc" v-model="editForm.description" maxlength="500" rows="3" placeholder="选填，最多 500 字"></textarea>
          <div class="kb-counter">{{ editForm.description.length }} / 500</div>
        </div>
        <div class="form-item">
          <label for="kb-edit-sens">密级 <span class="kb-required">*</span></label>
          <select id="kb-edit-sens" v-model="editForm.sensitivityLevel">
            <option value="L1">L1 公开</option>
            <option value="L2">L2 内部</option>
            <option value="L3">L3 敏感</option>
          </select>
        </div>
        <div class="form-item">
          <label for="kb-edit-scope">可见范围 <span class="kb-required">*</span></label>
          <select id="kb-edit-scope" v-model="editForm.scope">
            <option value="ALL">全员可见</option>
            <option value="DEPT">指定部门</option>
            <option value="ROLE">指定角色</option>
            <option value="USER">指定成员</option>
          </select>
        </div>
        <div v-if="editForm.scope === 'DEPT'" class="form-item">
          <label for="kb-edit-dept">部门 ID <span class="kb-required">*</span></label>
          <input id="kb-edit-dept" v-model="editForm.deptIds" placeholder="多个用逗号分隔，例如：1001,1002" />
        </div>
        <div v-if="editForm.scope === 'ROLE'" class="form-item">
          <label for="kb-edit-role">角色编码 <span class="kb-required">*</span></label>
          <input id="kb-edit-role" v-model="editForm.roleCodes" placeholder="多个用逗号分隔，例如：EMPLOYEE,DEPT_MANAGER" />
        </div>
        <div v-if="editForm.scope === 'USER'" class="form-item">
          <label for="kb-edit-user">用户 ID <span class="kb-required">*</span></label>
          <input id="kb-edit-user" v-model="editForm.userIds" placeholder="多个用逗号分隔，例如：2136433688833871873" />
        </div>
        <div class="form-item">
          <label class="kb-check-label">
            <input v-model="editForm.enabled" type="checkbox" />
            启用该知识库
          </label>
        </div>
        <div class="kb-counter" style="margin-bottom: 8px; text-align: left">
          乐观锁版本：v{{ detail.version }}（若期间被他人修改，提交后会提示版本冲突并刷新最新数据）
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 6px">
          <button class="btn btn-ghost" :disabled="editing" @click="showEdit = false">取消</button>
          <button class="btn btn-primary" :disabled="editing" @click="submitEdit">
            {{ editing ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 7.7 添加文档弹窗：从我的文档中勾选 1~50 篇关联进知识库 -->
    <div v-if="showAddDocs" class="modal-mask" @click.self="addingDocs || (showAddDocs = false)">
      <div class="card card-pad modal-card" style="width: 640px">
        <div class="card-title" style="margin-bottom: 8px">添加文档 · {{ detail?.name || '' }}</div>
        <div class="empty-hint" style="text-align: left; padding: 0 0 10px; line-height: 1.7">
          从「我的文档」中勾选要加入知识库的文档（1~50 篇）；已在库中的文档自动置灰，重复添加会被忽略。
        </div>
        <div class="kb-toolbar" style="margin-bottom: 10px">
          <input
            v-model="addDocsKeyword"
            class="kb-input"
            style="width: 220px"
            placeholder="搜索我的文档名称"
            @keydown.enter.exact.prevent="loadMyDocs"
          />
          <button class="btn btn-ghost btn-sm" :disabled="addDocsLoading" @click="loadMyDocs">
            {{ addDocsLoading ? '查询中…' : '搜索' }}
          </button>
          <div class="kb-spacer"></div>
          <span class="kb-sub">已选 {{ selectedDocIds.length }} / 50</span>
        </div>
        <div class="kb-pick-list">
          <div v-if="!addDocsLoading && !myDocs.length" class="empty-hint" style="padding: 22px 0">
            暂无可添加的文档，请先到「文档处理」上传文档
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
              :disabled="existingKbDocIds.has(m.documentId)"
              @change="toggleDocSelection(m.documentId)"
            />
            <div class="kb-pick-main">
              <div class="kb-pick-name">{{ m.name }}</div>
              <div class="kb-sub">
                {{ m.fileType }} · {{ fmtSize(m.sizeBytes) }} · {{ parseLabel(m.parseStatus) }} · {{ m.documentId }}
              </div>
            </div>
            <span v-if="existingKbDocIds.has(m.documentId)" class="tag tag-gray">已在库中</span>
          </label>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 14px">
          <button class="btn btn-ghost" :disabled="addingDocs" @click="showAddDocs = false">取消</button>
          <button class="btn btn-primary" :disabled="addingDocs || !selectedDocIds.length" @click="submitAddDocs">
            {{ addingDocs ? '添加中…' : `添加所选文档（${selectedDocIds.length}）` }}
          </button>
        </div>
      </div>
    </div>

    <!-- 7.8 移除文档确认弹窗 -->
    <div v-if="removeTarget" class="modal-mask" @click.self="removing || (removeTarget = null)">
      <div class="card card-pad modal-card" style="width: 460px">
        <div class="card-title" style="margin-bottom: 8px">从知识库移除文档</div>
        <div class="kb-warn">
          将解除该文档与当前知识库的关联，并清理本库中的切片与向量；<br />
          文档本身仍保留在「我的文档」中，不影响其他知识库。
        </div>
        <div class="empty-hint" style="text-align: left; padding: 8px 0 0">
          文档：<code>{{ removeTarget.name }}</code>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 16px">
          <button class="btn btn-ghost" :disabled="removing" @click="removeTarget = null">取消</button>
          <button class="btn btn-danger" :disabled="removing" @click="confirmRemove">
            {{ removing ? '移除中…' : '确认移除' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 7.9 重建索引弹窗 -->
    <div v-if="showReindex" class="modal-mask" @click.self="reindexing || (showReindex = false)">
      <div class="card card-pad modal-card" style="width: 480px">
        <div class="card-title" style="margin-bottom: 8px">重建索引 · {{ detail?.name || '' }}</div>
        <div class="empty-hint" style="text-align: left; padding: 0 0 10px; line-height: 1.7">
          将为库内全部文档重新生成切片与向量（任务异步执行，期间旧索引仍可检索）；
          若已有任务进行中，接口会返回 409（A0430）拒绝重复触发。
        </div>
        <div class="form-item">
          <label for="kb-reindex-reason">重建原因（选填，最多 200 字）</label>
          <textarea id="kb-reindex-reason" v-model="reindexReason" maxlength="200" rows="3" placeholder="例如：文档解析模型升级后全量重建"></textarea>
          <div class="kb-counter">{{ reindexReason.length }} / 200</div>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 6px">
          <button class="btn btn-ghost" :disabled="reindexing" @click="showReindex = false">取消</button>
          <button class="btn btn-primary" :disabled="reindexing" @click="submitReindex">
            {{ reindexing ? '提交中…' : '开始重建' }}
          </button>
        </div>
      </div>
    </div>

    <!-- 删除确认弹窗：DELETE /api/knowledge_bases/{kbId}（需二次验证 X-Reauth-Token + Idempotency-Key） -->
    <div v-if="deleteTarget" class="modal-mask" @click.self="deleting || (deleteTarget = null)">
      <div class="card card-pad modal-card" style="width: 460px">
        <div class="card-title" style="margin-bottom: 8px">删除知识库 · {{ deleteTarget.name }}</div>
        <div class="kb-warn">
          删除立即生效，且不可恢复：<br />
          · 知识库及其可见范围配置将被删除；<br />
          · 库内关联文档的切片与向量将被清理（仍被其他知识库引用的文档只解除本库关联）；<br />
          · 该操作需要完成飞书二次验证。
        </div>
        <div class="empty-hint" style="text-align: left; padding: 8px 0 0">
          kbId：<code>{{ deleteTarget.kbId }}</code>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end; margin-top: 16px">
          <button class="btn btn-ghost" :disabled="deleting" @click="deleteTarget = null">取消</button>
          <button class="btn btn-danger" :disabled="deleting || verifying" @click="confirmDelete">
            {{ verifying ? '等待飞书授权…' : deleting ? '删除中…' : '确认删除' }}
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
  background: #fff;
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
  background: #fff;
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
  border: 1px solid #fee2e2;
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
.kb-detail-card {
  width: 920px;
  max-height: 88vh;
}
.kb-detail-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.kb-detail-grid {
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
.kb-detail-grid > div {
  min-width: 0;
  word-break: break-all;
}
.kb-detail-label {
  display: block;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
  margin-bottom: 3px;
}
.kb-section-title {
  font-size:calc(13.5px * var(--fs, 1));
  font-weight: 600;
  margin: 6px 0 10px;
  text-align: left;
}
.kb-pick-list {
  max-height: 320px;
  overflow-y: auto;
  border: 1px solid var(--border);
  border-radius: 8px;
}
.kb-pick-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 12px;
  border-bottom: 1px solid #f3f4f6;
  cursor: pointer;
  text-align: left;
}
.kb-pick-row:last-child {
  border-bottom: none;
}
.kb-pick-row.is-checked {
  background: var(--primary-light);
}
.kb-pick-row.is-disabled {
  cursor: not-allowed;
  opacity: 0.65;
}
.kb-pick-main {
  flex: 1;
  min-width: 0;
}
.kb-pick-name {
  font-size:calc(13px * var(--fs, 1));
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
