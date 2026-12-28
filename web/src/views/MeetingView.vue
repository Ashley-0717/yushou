<script setup lang="ts">
import { computed, nextTick, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { toast } from '../composables/useToast'
import { useUser } from '../composables/useUser'
import { api } from '../api/http'
import { t } from '../i18n'
import { formatGmtDate, formatGmtLocal, localToGmt } from '../utils/date'

const route = useRoute()
defineOptions({ name: 'MeetingView' })
const { hasPermission } = useUser()
/** 会议管理（创建/转写校正/生成纪要/保存/分发）需 meeting:manage，无权限按钮不渲染 */
const canManage = computed(() => hasPermission('meeting:manage'))
const step = ref(1)
const wizSteps = [
  { n: 1, labelKey: 'mt.step1' },
  { n: 2, labelKey: 'mt.step2' },
  { n: 3, labelKey: 'mt.step3' },
  { n: 4, labelKey: 'mt.step4' },
]

const form = ref({
  title: '',
  time: '',
  remark: '',
})

const loading = ref(false)
const meetingId = ref('')
const meetingList = ref<any[]>([])
const selectedMeetingId = ref('')
const audioFileId = ref('')
const audioInput = ref<HTMLInputElement | null>(null)
const audioFileName = ref('')
const uploadingAudio = ref(false)
const uploadPercent = ref(0)
const showGuide = ref(false)
const transcript = ref<any>(null)
const transcriptProgress = ref(0)
const minutes = ref<any>(null)
const minutesGenerating = ref(false)
const minutesProgress = ref(0)
const versions = ref<any[]>([])
const participants = ref<any[]>([])

const MAX_AUDIO_BYTES = 200 * 1024 * 1024
let transcriptTimer: number | null = null
let minutesTimer: number | null = null

/** 已在下拉框选中已有会议：重复操作时直接复用该会议，不再新建 */
const usingExisting = computed(() => Boolean(selectedMeetingId.value && selectedMeetingId.value === meetingId.value))
const startLabel = computed(() => {
  if (loading.value) return usingExisting.value ? t('mt.startingTranscribe') : t('common.creating')
  if (!canManage.value) return t('mt.nextStep')
  if (usingExisting.value) return audioFileId.value.trim() ? t('mt.transcribeExisting') : t('mt.nextStep')
  return audioFileId.value.trim() ? t('mt.createAndTranscribe') : t('mt.createMeetingGo')
})

/** 正在语音转写（轮询进度条） */
const transcribing = computed(() => {
  const st = transcript.value?.status
  return st === 'PENDING' || st === 'PROCESSING'
})
const transcriptPercent = computed(() =>
  transcribing.value ? Math.max(5, Math.min(99, transcriptProgress.value || 0)) : 100,
)
const transcribeFailed = computed(() => transcript.value?.status === 'FAILED')
const transcribeError = computed(() => {
  const reason = transcript.value?.failedReason
  return reason?.userTip || reason?.errorMessage || ''
})
const minutesPercent = computed(() =>
  minutesGenerating.value ? Math.max(8, Math.min(99, minutesProgress.value || 0)) : 100,
)

const transcripts = ref<Array<{ time: string; speaker: string; color: string; text: string }>>([])
interface TodoOwner {
  ownerId: string
  ownerName: string
}
interface TodoRow {
  actionItemId: string
  title: string
  owners: TodoOwner[]
  dueDate: string
  priority: string
  description: string
  sourceSegmentId: string
  confirmed: boolean
}
const todos = ref<TodoRow[]>([])

/** 新增一条空白待办（步骤3手填） */
function addTodo() {
  todos.value.push({
    actionItemId: '',
    title: '',
    owners: [],
    dueDate: '',
    priority: 'MEDIUM',
    description: '',
    sourceSegmentId: '',
    confirmed: false,
  })
}

function removeTodo(index: number) {
  todos.value.splice(index, 1)
  if (ownerSearchIndex.value >= 0) closeOwnerSearch()
}

/** 组装提交给后端的待办事项（忽略标题为空的行） */
function buildActionItems() {
  return todos.value
    .filter((row) => row.title.trim())
    .map((row) => {
      const owners = row.owners.filter((o) => o.ownerName.trim())
      const ownerIds = owners.map((o) => o.ownerId).filter(Boolean)
      const ownerNames = owners.map((o) => o.ownerName.trim())
      const ownerName = ownerNames.join('、')
      const ownerPending = !owners.length
      const duePending = !row.dueDate
      return {
        actionItemId: row.actionItemId || '',
        title: row.title.trim(),
        description: row.description || '',
        ownerId: ownerIds[0] || '',
        ownerName,
        ownerIds,
        ownerNames,
        ownerPending,
        dueTime: row.dueDate ? localToGmt(row.dueDate, '23:59') : '',
        duePending,
        priority: row.priority || 'MEDIUM',
        sourceSegmentId: row.sourceSegmentId || '',
        confirmed: row.confirmed && !ownerPending && !duePending,
      }
    })
}
const summaryText = ref('')
const keyPointsText = ref('')

/** 待办行责任人展示文本（多个用「、」连接） */
function ownerNamesText(row: TodoRow): string {
  return row.owners.map((o) => o.ownerName.trim()).filter(Boolean).join('、')
}

/** 后端待办责任人 → 前端多责任人数组（兼容旧单责任人数据） */
function normalizeOwners(it: any): TodoOwner[] {
  const ids: string[] = Array.isArray(it?.ownerIds) ? it.ownerIds.map(String) : []
  const names: string[] = Array.isArray(it?.ownerNames) ? it.ownerNames.map(String) : []
  if (!names.length) {
    const legacy = String(it?.ownerName || '').trim()
    if (!legacy) return []
    const parts = legacy.split(/[、,，;；]/).map((n) => n.trim()).filter(Boolean)
    if (parts.length > 1) return parts.map((n) => ({ ownerId: '', ownerName: n }))
    return [{ ownerId: String(it?.ownerId || ''), ownerName: legacy }]
  }
  return names
    .map((n, i) => ({ ownerId: ids[i] || '', ownerName: String(n).trim() }))
    .filter((o) => o.ownerName)
}
const savedMinutesSignature = ref('')

/** 当前纪要表单签名：用于判断进入分发前是否需要先保存改动 */
function minutesSignature() {
  return JSON.stringify({
    summary: summaryText.value,
    keyPoints: keyPoints.value,
    actionItems: buildActionItems(),
  })
}
const keyPoints = computed(() =>
  keyPointsText.value
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean),
)
const minutesLoaded = ref(false)
const savingMinutes = ref(false)
const distributing = ref(false)

interface Recipient {
  userId: string
  name: string
  email: string
}
const minutesListCard = ref<HTMLElement | null>(null)
/** 最新生成/分发的会议纪要，用于列表高亮与放大动效 */
const latestMinutesMeetingId = ref('')
const detailOpen = ref(false)
const detailLoading = ref(false)
const detailMeeting = ref<any>(null)
const detailMinutes = ref<any>(null)
const deletingId = ref('')
const refreshingMeetings = ref(false)
const meetingSearchInput = ref('')
const meetingSearchOpen = ref(false)
const meetingSearchWrap = ref<HTMLElement | null>(null)
const meetingSearchResults = ref<any[]>([])
const meetingSearchLoading = ref(false)
let meetingSearchTimer: ReturnType<typeof setTimeout> | null = null
let meetingSearchSeq = 0
const MEETING_SEARCH_HISTORY_KEY = 'yushou.meeting.searchHistory'
const MEETING_SEARCH_HISTORY_MAX = 12

function dedupeMeetingHistory(list: unknown): string[] {
  const seen = new Set<string>()
  const result: string[] = []
  if (!Array.isArray(list)) return result
  for (const raw of list) {
    const kw = String(raw || '').trim()
    if (!kw) continue
    const key = kw.toLowerCase()
    if (seen.has(key)) continue
    seen.add(key)
    result.push(kw)
  }
  return result
}

function loadMeetingSearchHistory(): string[] {
  try {
    const raw = localStorage.getItem(MEETING_SEARCH_HISTORY_KEY)
    return dedupeMeetingHistory(raw ? JSON.parse(raw) : [])
  } catch {
    return []
  }
}

const meetingSearchHistory = ref<string[]>(loadMeetingSearchHistory())

function persistMeetingSearchHistory() {
  try {
    localStorage.setItem(MEETING_SEARCH_HISTORY_KEY, JSON.stringify(meetingSearchHistory.value))
  } catch {
    /* 本地存储不可用时忽略 */
  }
}

/* 待办责任人搜索选择（复用 /directory/users） */
const ownerSearchIndex = ref(-1)
const ownerKeyword = ref('')
const ownerCandidates = ref<Recipient[]>([])
const ownerSearching = ref(false)
let ownerTimer: ReturnType<typeof setTimeout> | null = null

/** 已生成纪要列表（来自会议列表中的 minutes 摘要） */
const generatedList = computed(() =>
  meetingList.value.filter((m: any) => m?.minutes && (m.minutes.minutesId || m.minutes.status)),
)

function minutesStatusText(status?: string) {
  if (status === 'CONFIRMED') return t('mt.minutesStatusConfirmed')
  if (status === 'GENERATING') return t('mt.minutesStatusGenerating')
  return t('mt.minutesStatusDraft')
}

/** 打开纪要详情弹窗：拉取当前纪要内容 */
async function openMinutesDetail(m: any) {
  detailMeeting.value = m
  detailMinutes.value = null
  detailOpen.value = true
  detailLoading.value = true
  try {
    detailMinutes.value = await api.get(`/meetings/${m.meetingId}/minutes`)
  } catch {
    detailMinutes.value = null
  } finally {
    detailLoading.value = false
  }
}

function closeMinutesDetail() {
  detailOpen.value = false
  detailMeeting.value = null
  detailMinutes.value = null
}

/** 从详情进入步骤3编辑 */
async function editFromDetail() {
  const id = detailMeeting.value?.meetingId
  closeMinutesDetail()
  if (!id) return
  selectedMeetingId.value = String(id)
  await loadDetail(String(id))
  await loadMinutes()
  go(3)
}

/** 删除会议纪要（当前纪要及历史版本） */
async function deleteMinutesOf(m: any) {
  const id = String(m?.meetingId || '')
  if (!id || deletingId.value) return
  if (!window.confirm(t('mt.deleteMinutesConfirm', { title: m?.title || '' }))) return
  deletingId.value = id
  try {
    await api.del(`/meetings/${id}/minutes`, true)
    toast(t('mt.deleteMinutesDone'))
    if (meetingId.value === id) {
      minutes.value = null
      minutesLoaded.value = false
      summaryText.value = ''
      keyPointsText.value = ''
      todos.value = []
    }
    if (detailMeeting.value?.meetingId === id) closeMinutesDetail()
    await loadMeetings()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    deletingId.value = ''
  }
}

/** 当前输入的检索文本（单关键词，输入即按数据库匹配） */
const meetingSearchKeyword = computed(() => meetingSearchInput.value.trim())

/** 未输入且有搜索记录时，下拉展示搜索记录列表 */
const showMeetingSearchHistory = computed(
  () => !meetingSearchKeyword.value && meetingSearchHistory.value.length > 0,
)

/** 按输入文本查询数据库匹配会议（输入为空时展示全部已有会议），过滤掉已删除会议 */
const filteredMeetingList = computed(() => {
  const src = meetingSearchKeyword.value ? meetingSearchResults.value : meetingList.value
  return src.filter((m: any) => !m?.deletedAt
    && String(m?.status || '').toUpperCase() !== 'DELETED'
    && m?.deleted !== true)
})

/** 打开下拉时同步后端会议列表，避免已删除会议残留在匹配列表里 */
async function refreshMeetingOptions() {
  try {
    const d = await api.get('/meetings', { pageSize: 100 }, { silent: true })
    meetingList.value = Array.isArray(d?.list) ? d.list : []
  } catch {
    /* 请求失败时保留现有列表，错误提示由拦截器处理 */
  }
}

function openMeetingSearch() {
  meetingSearchOpen.value = true
  void refreshMeetingOptions()
}

/** 输入变化时防抖查询后端 /meetings?keyword=，结果按数据库匹配逐条展示 */
watch(meetingSearchInput, (raw) => {
  const kw = raw.trim()
  // 顶部唯一主题输入：新建会议时同步到表单主题（已有会议不覆盖详情返回的主题）
  if (!selectedMeetingId.value) form.value.title = kw
  if (meetingSearchTimer) clearTimeout(meetingSearchTimer)
  const seq = ++meetingSearchSeq
  if (!kw) {
    meetingSearchResults.value = []
    meetingSearchLoading.value = false
    return
  }
  meetingSearchLoading.value = true
  meetingSearchTimer = setTimeout(async () => {
    try {
      const d = await api.get('/meetings', { pageSize: 100, keyword: kw })
      if (seq !== meetingSearchSeq) return
      meetingSearchResults.value = d?.list || []
    } catch {
      if (seq !== meetingSearchSeq) return
      meetingSearchResults.value = []
    } finally {
      if (seq === meetingSearchSeq) meetingSearchLoading.value = false
    }
  }, 200)
})

/** 记录一条搜索内容（按会议名称去重，一个会议只保留一个名称） */
function rememberMeetingSearch(keyword: string) {
  const kw = keyword.trim()
  if (!kw) return
  const next = dedupeMeetingHistory([kw, ...meetingSearchHistory.value])
  meetingSearchHistory.value = next.slice(0, MEETING_SEARCH_HISTORY_MAX)
  persistMeetingSearchHistory()
}

/** 回车记录当前搜索内容 */
function rememberCurrentMeetingSearch() {
  rememberMeetingSearch(meetingSearchInput.value)
}

/** 清除全部搜索记录：仅清空历史，不关闭下拉，继续展示数据库匹配会议 */
function clearMeetingSearch() {
  meetingSearchHistory.value = []
  try {
    localStorage.removeItem(MEETING_SEARCH_HISTORY_KEY)
  } catch {
    /* 本地存储不可用时忽略 */
  }
}

/** 清空匹配列表：清掉本地缓存与搜索历史，再按数据库当前数据重建（已删除会议不再出现） */
async function clearMatchedList() {
  meetingSearchHistory.value = []
  try {
    localStorage.removeItem(MEETING_SEARCH_HISTORY_KEY)
  } catch {
    /* 本地存储不可用时忽略 */
  }
  meetingSearchInput.value = ''
  meetingSearchResults.value = []
  meetingList.value = []
  meetingSearchOpen.value = true
  await refreshMeetingOptions()
}

/** 当前选中的已有会议标题 */
const selectedMeetingTitle = computed(() => {
  const hit = meetingList.value.find((m: any) => String(m.meetingId) === String(selectedMeetingId.value))
  return hit?.title || selectedMeetingId.value
})

/** 选择已有会议并关闭搜索面板 */
async function pickExistingMeeting(id: string) {
  meetingSearchOpen.value = false
  const hit = meetingList.value.find((m: any) => String(m.meetingId) === String(id))
  if (hit?.title) rememberMeetingSearch(String(hit.title))
  meetingSearchInput.value = ''
  selectedMeetingId.value = id
  await onExistingMeetingChange()
}

/** 切回新建会议：保留顶部已输入的主题作为新会议名称 */
async function pickNewMeeting() {
  meetingSearchOpen.value = false
  selectedMeetingId.value = ''
  await onExistingMeetingChange()
  form.value.title = meetingSearchInput.value.trim()
}

/** 点击搜索区域外时收起搜索面板（同浏览器搜索下拉） */
function onMeetingSearchDocClick(e: MouseEvent) {
  if (!meetingSearchOpen.value) return
  const el = meetingSearchWrap.value
  if (el && e.target instanceof Node && !el.contains(e.target)) {
    meetingSearchOpen.value = false
  }
}

/** 刷新会议列表：重新拉取列表、保留当前选中项（如已不存在则清空选中）并提示结果 */
async function refreshMeetings() {
  if (refreshingMeetings.value) return
  refreshingMeetings.value = true
  try {
    const d = await api.get('/meetings', { pageSize: 100 })
    meetingList.value = d?.list || []
    if (selectedMeetingId.value && !meetingList.value.some((m: any) => String(m.meetingId) === String(selectedMeetingId.value))) {
      selectedMeetingId.value = ''
      resetForNewMeeting()
    }
    toast(t('mt.meetingsRefreshed', { count: meetingList.value.length }))
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    refreshingMeetings.value = false
  }
}

/** 开始搜索某行待办的责任人 */
function openOwnerSearch(index: number) {
  if (ownerTimer) clearTimeout(ownerTimer)
  ownerSearchIndex.value = index
  ownerKeyword.value = ''
  ownerCandidates.value = []
}

function closeOwnerSearch() {
  if (ownerTimer) clearTimeout(ownerTimer)
  ownerSearchIndex.value = -1
  ownerKeyword.value = ''
  ownerCandidates.value = []
}

function onOwnerInputEvent(index: number, e: Event) {
  const target = e.target as HTMLInputElement
  onOwnerInput(index, target.value)
}

function onOwnerInput(index: number, value: string) {
  if (ownerTimer) clearTimeout(ownerTimer)
  ownerSearchIndex.value = index
  ownerKeyword.value = value
  if (!value.trim()) {
    ownerCandidates.value = []
    return
  }
  ownerTimer = setTimeout(() => {
    void searchOwnerCandidates()
  }, 300)
}

async function searchOwnerCandidates() {
  const kw = ownerKeyword.value.trim()
  if (!kw) {
    ownerCandidates.value = []
    return
  }
  ownerSearching.value = true
  try {
    const list = await api.get('/directory/users', { keyword: kw, size: 10 })
    ownerCandidates.value = (Array.isArray(list) ? list : [])
      .map((u: any) => ({
        userId: String(u?.userId || ''),
        name: String(u?.name || u?.email || ''),
        email: String(u?.email || ''),
      }))
      .filter((u: Recipient) => u.userId)
  } catch {
    ownerCandidates.value = []
  } finally {
    ownerSearching.value = false
  }
}

/** 清除全部责任人搜索内容 */
function clearOwnerSearchContent() {
  if (ownerTimer) clearTimeout(ownerTimer)
  ownerKeyword.value = ''
  ownerCandidates.value = []
}

/** 选中候选人作为待办责任人：可多选，保留搜索框以便继续添加 */
function pickTodoOwner(index: number, u: Recipient) {
  const row = todos.value[index]
  if (!row) return
  const id = u.userId
  const name = u.name || u.email || u.userId
  if (row.owners.some((o) => (o.ownerId && o.ownerId === id) || o.ownerName === name)) return
  row.owners.push({ ownerId: id, ownerName: name })
  clearOwnerSearchContent()
}

/** 移除单个责任人 */
function removeTodoOwner(index: number, ownerIndex: number) {
  const row = todos.value[index]
  if (!row) return
  row.owners.splice(ownerIndex, 1)
}

/** 清空该行全部责任人（原「更换」按钮） */
function clearTodoOwners(index: number) {
  const row = todos.value[index]
  if (!row) return
  row.owners = []
  openOwnerSearch(index)
}

/** 转写完成才可生成纪要（BUG-R17-001：无转写时禁用按钮，避免无效 409） */
const canGenerateMinutes = computed(() => transcript.value?.status === 'COMPLETED')

/** datetime-local（2026-12-23T14:00）→ 后端契约 LocalDateTime 字符串（2026-12-23 14:00:00，空格分隔） */
function toLdt(v: string) {
  if (!v) return ''
  const s = v.length === 16 ? `${v}:00` : v
  return s.replace('T', ' ')
}
function fmtMs(ms: number) {
  const total = Math.floor((ms || 0) / 1000)
  return `${String(Math.floor(total / 60)).padStart(2, '0')}:${String(total % 60).padStart(2, '0')}`
}

function stepClass(n: number) {
  if (n < step.value) return 'done'
  if (n === step.value) return 'current'
  return ''
}

function go(n: number) {
  step.value = Math.min(4, Math.max(1, n))
  persistActiveMeeting()
}

/* ===== 当前会议上下文持久化：切换页面/刷新后自动恢复，转写与纪要生成在后台继续 ===== */
const ACTIVE_MEETING_KEY = 'yushou.meeting.active'

/** 保存当前会议与步骤，离开页面再回来可恢复现场并继续轮询转写/纪要进度 */
function persistActiveMeeting(stepOverride?: number) {
  try {
    if (!meetingId.value) {
      sessionStorage.removeItem(ACTIVE_MEETING_KEY)
      return
    }
    sessionStorage.setItem(ACTIVE_MEETING_KEY, JSON.stringify({
      meetingId: meetingId.value,
      step: stepOverride ?? step.value,
    }))
  } catch {
    /* 忽略隐私模式等存储异常 */
  }
}

/** 清除当前会议上下文（切回新建会议/解除已有会议关联时） */
function clearActiveMeeting() {
  try {
    sessionStorage.removeItem(ACTIVE_MEETING_KEY)
  } catch {
    /* 忽略隐私模式等存储异常 */
  }
}

function readActiveMeeting(): { meetingId: string; step: number } | null {
  try {
    const raw = sessionStorage.getItem(ACTIVE_MEETING_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw)
    if (!parsed || !parsed.meetingId) return null
    return {
      meetingId: String(parsed.meetingId),
      step: Math.min(4, Math.max(1, Number(parsed.step) || 1)),
    }
  } catch {
    return null
  }
}

/** 会议列表 */
async function loadMeetings() {
  try {
    const d = await api.get('/meetings', { pageSize: 100 })
    meetingList.value = d?.list || []
  } catch {
    meetingList.value = []
  }
}

function stopTranscriptPolling() {
  if (transcriptTimer !== null) {
    window.clearInterval(transcriptTimer)
    transcriptTimer = null
  }
}

function startTranscriptPolling() {
  if (transcriptTimer !== null) return
  transcriptTimer = window.setInterval(async () => {
    if (!meetingId.value) {
      stopTranscriptPolling()
      return
    }
    await loadTranscript(true)
    if (!transcribing.value) stopTranscriptPolling()
  }, 2000)
}

function stopMinutesPolling() {
  if (minutesTimer !== null) {
    window.clearInterval(minutesTimer)
    minutesTimer = null
  }
}

function startMinutesPolling() {
  if (minutesTimer !== null) return
  minutesTimer = window.setInterval(async () => {
    if (!meetingId.value) {
      stopMinutesPolling()
      return
    }
    await loadMinutes()
    if (!minutesGenerating.value) stopMinutesPolling()
  }, 2000)
}

/** 触发隐藏的文件选择框（避免原生文件框显示「未选择文件」） */
function chooseAudio() {
  if (uploadingAudio.value) return
  audioInput.value?.click()
}

/** 选择录音文件后立即上传（POST /api/files, bizType=MEETING_AUDIO），拿到 fileId */
async function onAudioChange(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  const name = (file.name || '').toLowerCase()
  const supportedExt = /\.(m4a|mp3|wav)$/.test(name)
  const supportedMime = String(file.type || '').toLowerCase().startsWith('audio/')
  if (!supportedExt && !supportedMime) {
    toast(t('mt.audioUnsupported'))
    return
  }
  if (file.size > MAX_AUDIO_BYTES) {
    toast(t('mt.audioTooLarge'))
    return
  }
  await uploadAudio(file)
}

async function uploadAudio(file: File): Promise<boolean> {
  audioFileName.value = file.name || ''
  audioFileId.value = ''
  uploadingAudio.value = true
  uploadPercent.value = 0
  try {
    const form = new FormData()
    form.append('file', file)
    form.append('bizType', 'MEETING_AUDIO')
    const meta = await api.upload('/files', form, true, (percent) => {
      uploadPercent.value = percent
    })
    const fileId = String(meta?.fileId || '')
    if (!fileId) {
      toast(t('mt.audioUploadFailed'))
      audioFileName.value = ''
      return false
    }
    audioFileId.value = fileId
    uploadPercent.value = 100
    return true
  } catch {
    audioFileName.value = ''
    return false
  } finally {
    uploadingAudio.value = false
  }
}

function clearAudio() {
  if (uploadingAudio.value) return
  audioFileName.value = ''
  audioFileId.value = ''
  uploadPercent.value = 0
}

/** 选中已有会议后若用户手动修改会议信息，视为新建会议：解除已有会议关联但保留当前输入内容 */
function detachExistingIfEdited() {
  if (!selectedMeetingId.value) return
  selectedMeetingId.value = ''
  meetingId.value = ''
  clearActiveMeeting()
  participants.value = []
  transcript.value = null
  transcriptProgress.value = 0
  transcripts.value = []
  minutes.value = null
  minutesGenerating.value = false
  minutesProgress.value = 0
  minutesLoaded.value = false
  summaryText.value = ''
  keyPointsText.value = ''
  todos.value = []
  closeOwnerSearch()
  stopTranscriptPolling()
  stopMinutesPolling()
  step.value = 1
}

/** 切回新建会议：清空已有会议带来的主题/时间/议程及转写纪要状态 */
function resetForNewMeeting() {
  meetingId.value = ''
  clearActiveMeeting()
  form.value = { title: '', time: '', remark: '' }
  participants.value = []
  transcript.value = null
  transcriptProgress.value = 0
  transcripts.value = []
  minutes.value = null
  minutesGenerating.value = false
  minutesProgress.value = 0
  minutesLoaded.value = false
  summaryText.value = ''
  keyPointsText.value = ''
  todos.value = []
  closeOwnerSearch()
  stopTranscriptPolling()
  stopMinutesPolling()
  step.value = 1
}

/** 已有会议下拉切换：仅选择已有会议时才加载并覆盖下方会议主题；切回新建则清空表单 */
async function onExistingMeetingChange() {
  if (!selectedMeetingId.value) {
    resetForNewMeeting()
    return
  }
  await loadDetail(selectedMeetingId.value)
}

/** 会议详情 */
async function loadDetail(id?: string) {
  const target = id || selectedMeetingId.value || meetingId.value
  if (!target) return toast(t('mt.selectMeetingFirst'))
  stopTranscriptPolling()
  stopMinutesPolling()
  try {
    const d = await api.get(`/meetings/${target}`)
    meetingId.value = String(d.meetingId || target)
    persistActiveMeeting()
    form.value.title = d.title || ''
    form.value.time = d.startTime ? String(d.startTime).replace(' ', 'T').slice(0, 16) : ''
    form.value.remark = d.agenda || ''
    participants.value = Array.isArray(d.participants) ? d.participants : []
    transcript.value = null
    transcriptProgress.value = 0
    transcripts.value = []
    minutes.value = null
    minutesGenerating.value = false
    minutesProgress.value = 0
    minutesLoaded.value = false
    summaryText.value = ''
    keyPointsText.value = ''
    todos.value = []
    toast(t('mt.detailLoaded', { title: d.title || target }))
    await loadTranscript()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 创建会议，已选择录音文件时同时发起转写；已选已有会议时复用该会议，不再重复新建 */
async function startFlow() {
  if (!canManage.value) {
    if (!meetingId.value) return toast(t('mt.createOrSelect'))
    await loadTranscript()
    if (transcribing.value) startTranscriptPolling()
    go(2)
    return
  }
  if (loading.value) return
  if (uploadingAudio.value) return toast(t('mt.audioUploading', { percent: uploadPercent.value }))

  if (usingExisting.value) {
    loading.value = true
    try {
      if (audioFileId.value.trim()) {
        await requestTranscription()
      } else {
        await loadTranscript()
        if (transcribing.value) startTranscriptPolling()
        go(2)
      }
    } finally {
      loading.value = false
    }
    return
  }

  if (!form.value.title.trim()) return toast(t('mt.titleRequired'))
  if (!form.value.time) return toast(t('mt.timeRequired'))
  loading.value = true
  try {
    const d = await api.post(
      '/meetings',
      { title: form.value.title.trim(), startTime: toLdt(form.value.time), agenda: form.value.remark || '' },
      true,
    )
    meetingId.value = String(d?.meetingId || '')
    persistActiveMeeting(1)
    toast(t('mt.created', { suffix: meetingId.value ? t('common.withId', { id: meetingId.value }) : '' }))
    await loadMeetings()
  } catch {
    loading.value = false
    return
  }

  if (audioFileId.value.trim()) {
    await requestTranscription()
  } else {
    await loadTranscript()
    if (transcribing.value) startTranscriptPolling()
    go(2)
  }
  loading.value = false
}

/** 为当前会议发起录音转写并进入转写步骤 */
async function requestTranscription() {
  try {
    const tr = await api.post(
      `/meetings/${meetingId.value}/transcriptions`,
      { source: 'UPLOAD', fileId: audioFileId.value.trim(), language: 'auto' },
      true,
    )
    const trId = tr?.taskId || tr?.transcriptionId
    toast(t('mt.transcriptionAccepted', { suffix: trId ? t('common.withId', { id: trId }) : '' }))
    transcript.value = { status: 'PENDING', progress: 5 }
    transcriptProgress.value = 5
    startTranscriptPolling()
  } catch {
    /* 转写发起失败不阻断进入下一步，错误提示由拦截器给出 */
  }
  await loadTranscript()
  if (transcribing.value) startTranscriptPolling()
  go(2)
}

/** 查询转写结果（silent=true 时用于轮询，不覆盖已有结果） */
async function loadTranscript(silent = false) {
  if (!meetingId.value) return
  try {
    const d = await api.get(`/meetings/${meetingId.value}/transcript`)
    transcript.value = d
    transcriptProgress.value = Number(d?.progress || 0)
    const segs = d?.segments || []
    if (segs.length) {
      const palette = ['#2563eb', '#16a34a', '#d97706', '#7c3aed', '#db2777', '#0891b2', '#65a30d', '#9333ea']
      const speakerColors = new Map<string, string>()
      transcripts.value = segs.map((s: any, i: number) => {
        const speaker = s.speakerName || t('mt.speakerN', { n: i + 1 })
        if (!speakerColors.has(speaker)) {
          speakerColors.set(speaker, palette[speakerColors.size % palette.length])
        }
        return {
          time: fmtMs(s.startMs),
          speaker,
          color: speakerColors.get(speaker) as string,
          text: s.text || '',
        }
      })
    } else {
      transcripts.value = []
    }
    if (d?.status === 'PENDING' || d?.status === 'PROCESSING') {
      startTranscriptPolling()
    } else {
      stopTranscriptPolling()
    }
  } catch {
    if (silent) return
    transcript.value = null
    transcripts.value = []
    stopTranscriptPolling()
  }
}

/** 校正发言人 */
async function correctSpeakers() {
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  await loadTranscript()
  const seg = transcript.value?.segments?.[0]
  if (!seg) return toast(t('mt.noTranscriptSegments'))
  try {
    await api.put(
      `/meetings/${meetingId.value}/transcript/speakers`,
      { segments: [{ segmentId: seg.segmentId, speakerName: seg.speakerName || t('mt.speakerN', { n: 1 }) }] },
      true,
    )
    toast(t('mt.speakersUpdated'))
    await loadTranscript()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 下一步：有转写且有管理权限则触发生成纪要；否则进入手动填写/只读查看纪要 */
async function goMinutesStep() {
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  if (canGenerateMinutes.value && canManage.value) {
    await generateMinutes()
    return
  }
  await loadMinutes()
  go(3)
}

/** 生成纪要（异步任务 + 进度条轮询） */
async function generateMinutes() {
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  if (!canGenerateMinutes.value) return toast(t('mt.transcriptNotComplete'))
  if (minutesGenerating.value) {
    go(3)
    return
  }
  try {
    const task = await api.post(`/meetings/${meetingId.value}/minutes`, { instruction: '生成结构化纪要' }, true)
    toast(t('mt.minutesAccepted', { suffix: task?.taskId ? t('common.withId', { id: task.taskId }) : '' }))
  } catch {
    /* 未完成转写时后端返回 409/A0430（带明确 userTip），拦截器已提示；失败不跳步（BUG-R17-001） */
    return
  }
  minutesGenerating.value = true
  minutesProgress.value = 10
  go(3)
  startMinutesPolling()
}

function applyMinutes(d: any) {
  minutes.value = d
  summaryText.value = d?.summary || ''
  keyPointsText.value = Array.isArray(d?.keyPoints) ? d.keyPoints.join('\n') : ''
  todos.value = Array.isArray(d?.actionItems)
    ? d.actionItems.map((it: any) => ({
      actionItemId: it.actionItemId || '',
      title: it.title || '',
      owners: normalizeOwners(it),
      dueDate: it.dueTime ? formatGmtDate(it.dueTime) : '',
      priority: it.priority || 'MEDIUM',
      description: it.description || '',
      sourceSegmentId: it.sourceSegmentId || '',
      confirmed: Boolean(it.confirmed),
    }))
    : []
  minutesLoaded.value = Boolean(
    summaryText.value || keyPoints.value.length || todos.value.length || Number(d?.version || 0) > 0,
  )
  savedMinutesSignature.value = minutesSignature()
}

/** 查询当前纪要（GENERATING 时刷新进度并继续轮询） */
async function loadMinutes() {
  if (!meetingId.value) return
  try {
    const d = await api.get(`/meetings/${meetingId.value}/minutes`)
    if (!d || d?.status === 'NONE') {
      minutes.value = d || null
      minutesGenerating.value = false
      minutesProgress.value = 0
      summaryText.value = ''
      keyPointsText.value = ''
      todos.value = []
      minutesLoaded.value = false
      savedMinutesSignature.value = ''
      stopMinutesPolling()
      return
    }
    if (d?.status === 'GENERATING') {
      minutes.value = d
      minutesGenerating.value = true
      minutesProgress.value = Number(d?.progress || 0)
      startMinutesPolling()
      return
    }
    const wasGenerating = minutesGenerating.value
    minutesGenerating.value = false
    minutesProgress.value = 100
    stopMinutesPolling()
    applyMinutes(d)
    if (wasGenerating && (d?.summary || (d?.keyPoints?.length ?? 0) > 0)) {
      toast(t('mt.minutesGenerateDone'))
    }
    if (wasGenerating) void loadMeetings()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 保存纪要修改；尚无纪要时由后端创建第一版，支持手动填写后直接分发 */
async function saveMinutes(silent = false): Promise<boolean> {
  if (!meetingId.value) {
    if (!silent) toast(t('mt.createOrSelect'))
    return false
  }
  if (savingMinutes.value) return false
  savingMinutes.value = true
  try {
    const hasMinute = minutes.value && minutes.value.status && minutes.value.status !== 'NONE'
    const version = hasMinute ? Number(minutes.value.version || 0) : 0
    const d = await api.put(
      `/meetings/${meetingId.value}/minutes`,
      {
        version,
        summary: summaryText.value,
        keyPoints: keyPoints.value,
        actionItems: buildActionItems(),
      },
      true,
    )
    applyMinutes(d)
    minutesLoaded.value = true
    void loadMeetings()
    if (!silent) toast(t('mt.minutesSaved', { version: d?.version ?? version + 1 }))
    return true
  } catch {
    /* 错误提示由请求拦截器统一给出 */
    return false
  } finally {
    savingMinutes.value = false
  }
}

/** 进入确认分发步骤：有管理权限时自动保存/加载版本，否则只读查看 */
async function nextToDistribute() {
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  if (!canManage.value) {
    go(4)
    return
  }
  await loadVersions()
}

/** 查询纪要版本记录并进入分发步骤；进入前保存当前编辑内容（含待办负责人/截止时间等改动） */
async function loadVersions() {
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  // 已生成过纪要时也要保存本页修改（如待办负责人/截止时间），避免未入库导致详情读不到
  const dirty = minutesSignature() !== savedMinutesSignature.value
  if (!minutes.value?.version || dirty) {
    const ok = await saveMinutes(true)
    if (!ok) return
  }
  if (!minutes.value?.version) return toast(t('mt.noMinutesToSend'))
  try {
    const d = await api.get(`/meetings/${meetingId.value}/minutes/versions`, { pageSize: 20 })
    versions.value = d?.list || []
  } catch {
    versions.value = []
  }
  go(4)
}

/** 等待后端自动执行的分发结果（步骤4点击即分发，无需去日程管理二次确认） */
async function waitDistributionResult(confirmationId: string): Promise<boolean> {
  for (let i = 0; i < 30; i++) {
    await new Promise((resolve) => window.setTimeout(resolve, 1500))
    try {
      const c = await api.get(`/confirmations/${encodeURIComponent(confirmationId)}`, undefined, { silent: true })
      const status = String(c?.status || '')
      if (status === 'EXECUTED') {
        toast(t('mt.distributeDone'))
        await loadMinutes()
        void loadMeetings()
        return true
      }
      if (['FAILED', 'REJECTED', 'CANCELLED', 'EXPIRED'].includes(status)) {
        toast(t('mt.distributeFailed'))
        await loadMinutes()
        void loadMeetings()
        return false
      }
    } catch {
      /* 轮询期间网络异常忽略，继续重试 */
    }
  }
  toast(t('mt.distributePendingSlow'))
  return false
}

/** 滚动到页面最下方「已生成的会议纪要」列表 */
async function scrollToMinutesList() {
  await nextTick()
  const scroller = minutesListCard.value?.closest('.content') as HTMLElement | null
  if (scroller) {
    scroller.scrollTo({ top: scroller.scrollHeight, behavior: 'smooth' })
  } else if (minutesListCard.value) {
    minutesListCard.value.scrollIntoView({ behavior: 'smooth', block: 'end' })
  }
}

/** 分发纪要：提交后后端自动审批执行，无需在日程管理/消息通知再确认 */
async function confirmSend() {
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  if (distributing.value) return
  await loadMinutes()
  if (!minutes.value?.version) return toast(t('mt.noMinutesToSend'))
  distributing.value = true
  try {
    const sentMeetingId = meetingId.value
    const d = await api.post(
      `/meetings/${sentMeetingId}/distributions`,
      {
        minutesVersion: minutes.value.version,
        message: form.value.remark || '',
        createWorkItems: true,
      },
      true,
    )
    const confirmationId = String(d?.confirmationId || '')
    let executed = true
    if (confirmationId) {
      executed = await waitDistributionResult(confirmationId)
    } else {
      toast(t('mt.distributeCreated', { suffix: '' }))
    }
    // 分发完成后回到创建会议（第一步）并滚动到已生成纪要列表
    resetForNewMeeting()
    await loadMeetings()
    await nextTick()
    if (executed && sentMeetingId) {
      latestMinutesMeetingId.value = ''
      await nextTick()
      latestMinutesMeetingId.value = sentMeetingId
    }
    await scrollToMinutesList()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    distributing.value = false
  }
}

function onGuideKey(e: KeyboardEvent) {
  if (e.key === 'Escape') showGuide.value = false
}

/** 示例会议时间：明天 14:00（datetime-local 值） */
function tomorrowAt14(): string {
  const d = new Date()
  d.setDate(d.getDate() + 1)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T14:00`
}

/** 一键回填示例案例：产品评审会 / 明天 14:00 / 评审 V1.2 需求范围与上线时间 */
function fillExample() {
  form.value.title = t('mt.sampleTitle')
  form.value.time = tomorrowAt14()
  form.value.remark = t('mt.sampleRemark')
  clearAudio()
  step.value = 1
  showGuide.value = false
  toast(t('mt.sampleFilled'))
}

/** 从日程浮窗「查看会议纪要」带 meetingId 跳转时直达对应会议 */
async function openMeetingFromQuery(qid: string) {
  selectedMeetingId.value = qid
  await loadDetail(qid)
  await loadMinutes()
  if (minutes.value && minutes.value.status && minutes.value.status !== 'NONE') go(3)
}

let firstActivation = true
onActivated(() => {
  if (firstActivation) {
    firstActivation = false
    return
  }
  const qid = typeof route.query.meetingId === 'string' ? route.query.meetingId : ''
  if (qid && qid !== meetingId.value) {
    void openMeetingFromQuery(qid)
  }
})

onDeactivated(() => {
  meetingSearchOpen.value = false
  showGuide.value = false
})

onMounted(async () => {
  window.addEventListener('keydown', onGuideKey)
  document.addEventListener('mousedown', onMeetingSearchDocClick)
  await loadMeetings()
  // 支持从日程浮窗「查看会议纪要」带 meetingId 跳转直达
  const qid = typeof route.query.meetingId === 'string' ? route.query.meetingId : ''
  if (qid) {
    await openMeetingFromQuery(qid)
    return
  }
  // 从其他页面返回：恢复上次会议与步骤，转写/纪要若仍在后台生成则自动继续轮询
  const saved = readActiveMeeting()
  if (saved) {
    selectedMeetingId.value = saved.meetingId
    await loadDetail(saved.meetingId)
    if (meetingId.value === saved.meetingId) {
      await loadMinutes()
      if (saved.step >= 2 && saved.step <= 4) go(saved.step)
    }
  }
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onGuideKey)
  document.removeEventListener('mousedown', onMeetingSearchDocClick)
  if (ownerTimer) clearTimeout(ownerTimer)
  if (meetingSearchTimer) clearTimeout(meetingSearchTimer)
  stopTranscriptPolling()
  stopMinutesPolling()
})
</script>

<template>
  <section class="page active">
    <div class="card card-pad" style="max-width: 860px; margin: 0 auto">
      <div class="card-title">
        {{ t('mt.title') }}
        <span class="title-actions">
          <span class="guide-entry" @click="showGuide = true">{{ t('mt.guideEntry') }}</span>
          <span class="more" :class="{ refreshing: refreshingMeetings }" @click="refreshMeetings">
            {{ refreshingMeetings ? t('common.loading') : t('mt.refreshList') }}
          </span>
        </span>
      </div>

      <div v-if="step === 1" class="form-row" style="margin-bottom: 12px">
        <div class="form-item">
          <label>{{ t('mt.existingMeetings') }}</label>
          <div ref="meetingSearchWrap" class="meeting-search-bar">
            <div class="ms-input-wrap">
              <input
                v-model="meetingSearchInput"
                class="ms-input"
                :placeholder="t('mt.meetingSearchPh')"
                @focus="openMeetingSearch"
                @keyup.enter="rememberCurrentMeetingSearch"
                @keydown.esc="meetingSearchOpen = false"
              />
              <button
                v-if="meetingSearchInput"
                type="button"
                class="ms-input-x"
                :title="t('mt.clearAllSearch')"
                @click="meetingSearchInput = ''"
              >✕</button>
            </div>
            <div v-if="selectedMeetingId" class="ms-selected-line">
              <span class="tag tag-blue ms-selected-chip">
                {{ selectedMeetingTitle }}
                <span class="chip-x" @click="pickNewMeeting">✕</span>
              </span>
            </div>
            <div v-if="meetingSearchOpen" class="ms-panel card">
              <!-- 未输入且有搜索记录：展示搜索记录（不可逐条删除），底部清除全部 -->
              <template v-if="showMeetingSearchHistory">
                <div class="ms-panel-label">{{ t('mt.recentSearches') }}</div>
                <div
                  v-for="kw in meetingSearchHistory"
                  :key="kw"
                  class="ms-history-row"
                  @click="meetingSearchInput = kw"
                >
                  <span class="ms-clock" aria-hidden="true">
                    <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.6">
                      <circle cx="12" cy="12" r="9"></circle>
                      <path d="M12 7v5l3.2 2"></path>
                    </svg>
                  </span>
                  <span class="ms-kw">{{ kw }}</span>
                </div>
                <div class="ms-panel-footer">
                  <button type="button" class="link-inline" @click="clearMeetingSearch">{{ t('mt.clearAllSearch') }}</button>
                </div>
              </template>
              <!-- 输入中：数据库匹配结果逐条显示；未输入且无搜索记录：默认展示已有会议 -->
              <template v-else>
                <div class="ms-panel-label">{{ t('mt.matchedMeetings', { count: filteredMeetingList.length }) }}</div>
                <div
                  v-if="!meetingSearchKeyword"
                  class="ms-meeting-row"
                  :class="{ active: !selectedMeetingId }"
                  @click="pickNewMeeting"
                >
                  <span class="ms-mtitle">{{ t('mt.newMeetingOption') }}</span>
                  <span v-if="!selectedMeetingId" class="ms-check">✓</span>
                </div>
                <div
                  v-for="m in filteredMeetingList"
                  :key="m.meetingId"
                  class="ms-meeting-row"
                  :class="{ active: String(selectedMeetingId) === String(m.meetingId) }"
                  @click="pickExistingMeeting(String(m.meetingId))"
                >
                  <span class="ms-mtitle">{{ m.title || m.meetingId }}</span>
                  <span class="ms-mstatus">{{ m.status || '—' }}</span>
                  <span v-if="String(selectedMeetingId) === String(m.meetingId)" class="ms-check">✓</span>
                </div>
                <div v-if="!filteredMeetingList.length" class="ms-empty">
                  {{ meetingSearchLoading ? t('common.loading') : t('mt.noMatchedMeetings') }}
                </div>
                <div class="ms-panel-footer">
                  <button type="button" class="link-inline" @click="clearMatchedList">{{ t('mt.clearMatchedList') }}</button>
                </div>
              </template>
            </div>
          </div>
          <div v-if="usingExisting" class="field-hint">{{ t('mt.existingSelectedHint') }}</div>
        </div>
        <div class="form-item">
          <div class="label-line">
            <label>{{ t('mt.audioFile') }}</label>
            <button type="button" class="link-inline" @click="showGuide = true">{{ t('mt.howToGet') }}</button>
          </div>
          <input
            ref="audioInput"
            type="file"
            class="audio-file-hidden"
            accept=".m4a,.mp3,.wav,audio/*"
            :disabled="uploadingAudio"
            @change="onAudioChange"
          />
          <div class="audio-pick-row">
            <button
              type="button"
              class="btn btn-ghost btn-sm"
              :disabled="uploadingAudio"
              @click="chooseAudio"
            >{{ audioFileName ? t('mt.reselectAudio') : t('mt.chooseAudio') }}</button>
            <span v-if="!audioFileName && !uploadingAudio" class="audio-none">{{ t('mt.noAudioChosen') }}</span>
          </div>
          <div v-if="uploadingAudio" class="prog-box" style="margin-top: 8px">
            <div class="progress">
              <div class="progress-fill" :style="{ width: uploadPercent + '%' }"></div>
            </div>
            <div class="prog-text">{{ t('mt.audioUploading', { percent: uploadPercent }) }}</div>
          </div>
          <div v-else-if="audioFileName" class="audio-picked">
            <span>🎵 {{ audioFileName }}</span>
            <span v-if="audioFileId" class="audio-ready">✓ {{ t('mt.audioReady') }}</span>
            <button type="button" class="link-inline" @click="clearAudio">{{ t('mt.removeAudio') }}</button>
          </div>
          <div class="field-hint">{{ t('mt.uploadHint') }}</div>
        </div>
      </div>

      <div class="wizard">
        <div
          v-for="s in wizSteps"
          :key="s.n"
          class="wiz-step"
          :class="stepClass(s.n)"
        >
          <div class="lbl">{{ t(s.labelKey) }}</div>
        </div>
      </div>

      <!-- Step 1 -->
      <div v-if="step === 1">
        <div class="form-row">
          <div class="form-item">
            <label>{{ t('mt.meetingTime') }}</label>
            <input v-model="form.time" type="datetime-local" @input="detachExistingIfEdited" />
          </div>
        </div>
        <div class="form-item" style="margin-bottom: 16px">
          <label>{{ t('mt.agendaOptional') }}</label>
          <input v-model="form.remark" :placeholder="t('mt.agendaPh')" @input="detachExistingIfEdited" />
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 18px">
          <button
            class="btn btn-primary"
            :disabled="loading || uploadingAudio"
            @click="startFlow"
          >
            {{ startLabel }}
          </button>
        </div>
      </div>

      <!-- Step 2 -->
      <div v-else-if="step === 2">
        <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 14px; flex-wrap: wrap">
          <span v-if="transcripts.length" class="tag tag-green">{{ t('mt.transcriptResult') }}</span>
          <span v-if="transcripts.length" style="font-size:calc(12.5px * var(--fs, 1)); color: var(--text-2)">
            {{ t('mt.segmentCount', { count: transcripts.length }) }}
          </span>
          <div style="flex: 1"></div>
          <button class="btn btn-ghost btn-sm" @click="loadTranscript()">{{ t('mt.refreshTranscript') }}</button>
          <button v-if="canManage" class="btn btn-ghost btn-sm" @click="correctSpeakers">{{ t('mt.correctSpeakers') }}</button>
        </div>
        <div v-if="transcribing" class="gen-progress">
          <div class="prog-head">
            <span>{{ t('mt.transcribing') }}</span>
            <b>{{ transcriptPercent }}%</b>
          </div>
          <div class="progress">
            <div class="progress-fill" :style="{ width: transcriptPercent + '%' }"></div>
          </div>
          <div class="prog-hint">{{ t('mt.transcribingHint') }}</div>
        </div>
        <div v-else-if="transcribeFailed" class="gen-error">
          {{ t('mt.transcribeFailed', { reason: transcribeError || '—' }) }}
        </div>
        <div v-if="!transcripts.length && !transcribing && !transcribeFailed" class="empty-hint" style="padding: 28px 0; text-align: center">
          {{ t('mt.noTranscript') }}
          <div style="margin-top: 8px">
            <button type="button" class="link-inline" @click="showGuide = true">{{ t('mt.viewGuide') }}</button>
          </div>
        </div>
        <div v-if="transcripts.length" class="card" style="padding: 6px 16px; max-height: 280px; overflow-y: auto">
          <div v-for="seg in transcripts" :key="`${seg.time}-${seg.speaker}-${seg.text.slice(0, 8)}`" class="seg">
            <div class="seg-time">{{ seg.time }}</div>
            <div class="seg-speaker" :style="{ color: seg.color }">{{ seg.speaker }}</div>
            <div class="seg-text">{{ seg.text }}</div>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 16px; gap: 8px">
          <button class="btn btn-ghost" @click="go(1)">{{ t('mt.prevStep') }}</button>
          <span v-if="!canGenerateMinutes && !transcribing" style="font-size:calc(12px * var(--fs, 1)); color: var(--text-3); align-self: center">{{ t('mt.transcriptIncompleteHint') }}</span>
          <button class="btn btn-primary" @click="goMinutesStep">{{ canGenerateMinutes && canManage ? t('mt.generateGo') : t('mt.nextStep') }}</button>
        </div>
      </div>

      <!-- Step 3 -->
      <div v-else-if="step === 3">
        <div v-if="minutesGenerating" class="gen-progress" style="margin: 6px 0 16px">
          <div class="prog-head">
            <span>{{ t('mt.minutesGenerating') }}</span>
            <b>{{ minutesPercent }}%</b>
          </div>
          <div class="progress">
            <div class="progress-fill" :style="{ width: minutesPercent + '%' }"></div>
          </div>
          <div class="prog-hint">{{ t('mt.minutesGeneratingHint') }}</div>
        </div>
        <template v-else>
          <div v-if="!minutesLoaded" class="empty-hint" style="padding: 6px 0 14px; text-align: left">
            {{ t('mt.noMinutesManual') }}
          </div>
          <div class="minutes-section">
            <h4>{{ t('mt.summaryTitle') }}</h4>
            <textarea
              v-model="summaryText"
              class="chat-input"
              style="width: 100%; min-height: 84px; padding: 8px 10px"
              :placeholder="t('mt.summaryPh')"
            ></textarea>
          </div>
          <div class="minutes-section">
            <h4>{{ t('mt.keyPointsTitle') }}</h4>
            <textarea
              v-model="keyPointsText"
              class="chat-input"
              style="width: 100%; min-height: 82px; padding: 8px 10px"
              :placeholder="t('mt.keyPointsPh')"
            ></textarea>
          </div>
          <div class="minutes-section">
            <h4>{{ t('mt.actionItemsTitle') }}</h4>
            <table class="todo-table">
              <tr>
                <th>{{ t('mt.thItem') }}</th>
                <th>{{ t('mt.thOwner') }}</th>
                <th>{{ t('mt.thDue') }}</th>
                <th>{{ t('mt.thStatus') }}</th>
                <th v-if="canManage" style="width: 64px">{{ t('mt.thAction') }}</th>
              </tr>
              <tr v-if="!todos.length">
                <td :colspan="canManage ? 5 : 4" style="text-align: center; color: var(--text-3)">{{ t('mt.noActionItems') }}</td>
              </tr>
              <tr v-for="(todo, idx) in todos" :key="`${todo.actionItemId}-${idx}`">
                <template v-if="canManage">
                  <td>
                    <input v-model="todo.title" class="todo-input" :placeholder="t('mt.todoItemPh')" />
                  </td>
                  <td class="owner-cell">
                    <div v-if="todo.owners.length" class="owner-chips">
                      <span v-for="(o, oi) in todo.owners" :key="`${o.ownerId}-${oi}`" class="tag tag-blue owner-chip">
                        {{ o.ownerName }}<span class="chip-x" @click="removeTodoOwner(idx, oi)">✕</span>
                      </span>
                    </div>
                    <input
                      class="todo-input"
                      :value="ownerSearchIndex === idx ? ownerKeyword : ''"
                      :placeholder="t('mt.todoOwnerSearchPh')"
                      @focus="openOwnerSearch(idx)"
                      @input="onOwnerInputEvent(idx, $event)"
                      @keyup.enter="searchOwnerCandidates"
                    />
                    <div v-if="ownerSearchIndex === idx" class="people-candidates card owner-candidates">
                      <div class="owner-search-head">
                        <span>{{ ownerSearching ? t('common.searching') : t('mt.todoOwnerSearchHint') }}</span>
                        <button type="button" class="link-inline" @click="clearOwnerSearchContent">{{ t('mt.clearAllSearch') }}</button>
                      </div>
                      <div v-for="u in ownerCandidates" :key="u.userId" class="people-candidate" @click="pickTodoOwner(idx, u)">
                        <span>{{ u.name || u.email }} <span style="color: var(--text-3)">{{ u.email }}</span></span>
                        <span style="color: var(--primary)">＋</span>
                      </div>
                    </div>
                    <button v-if="todo.owners.length" type="button" class="link-inline owner-change" @click="clearTodoOwners(idx)">{{ t('mt.clearOwner') }}</button>
                  </td>
                  <td>
                    <input v-model="todo.dueDate" class="todo-input" type="date" />
                  </td>
                  <td><span class="tag tag-orange">{{ t('mt.pendingStatus') }}</span></td>
                  <td>
                    <button type="button" class="link-inline" @click="removeTodo(idx)">{{ t('mt.removeTodo') }}</button>
                  </td>
                </template>
                <template v-else>
                  <td>{{ todo.title || t('mt.unnamedTodo') }}</td>
                  <td>{{ ownerNamesText(todo) || t('mt.unassigned') }}</td>
                  <td>{{ todo.dueDate || t('cal.tbd') }}</td>
                  <td><span class="tag tag-orange">{{ t('mt.pendingStatus') }}</span></td>
                </template>
              </tr>
            </table>
            <div v-if="canManage" style="margin-top: 8px">
              <button type="button" class="btn btn-ghost btn-sm" @click="addTodo">{{ t('mt.addTodo') }}</button>
            </div>
          </div>
        </template>
        <div style="display: flex; justify-content: flex-end; margin-top: 16px; gap: 8px">
          <template v-if="!minutesGenerating">
            <button class="btn btn-ghost btn-sm" @click="loadMinutes()">{{ t('mt.refreshMinutes') }}</button>
            <button v-if="canManage" class="btn btn-ghost btn-sm" :disabled="savingMinutes" @click="saveMinutes(false)">{{ savingMinutes ? t('common.saving') : t('mt.saveMinutes') }}</button>
            <button class="btn btn-ghost" @click="go(2)">{{ t('mt.prevStep') }}</button>
            <button class="btn btn-primary" :disabled="savingMinutes" @click="nextToDistribute">{{ canManage ? t('mt.confirmDistributeGo') : t('mt.nextStep') }}</button>
          </template>
          <button v-else class="btn btn-ghost" @click="go(2)">{{ t('mt.prevStep') }}</button>
        </div>
      </div>

      <!-- Step 4 -->
      <div v-else>
        <div v-if="minutes?.version" class="result-banner">
          <div class="rb-title">{{ t('mt.readyTitle') }}</div>
          <div class="rb-desc">
            {{ t('mt.readyDesc', { count: todos.length }) }}<template v-if="versions.length">{{ t('mt.historyVersions', { count: versions.length }) }}</template>{{ t('mt.descEnd') }}
          </div>
        </div>
        <div v-else class="result-banner">
          <div class="rb-title">{{ t('mt.notReadyTitle') }}</div>
          <div class="rb-desc">{{ t('mt.notReadyDesc') }}</div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>{{ t('mt.postscriptOptional') }}</label>
            <input v-model="form.remark" :placeholder="t('mt.postscriptPh')" />
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 8px; gap: 8px">
          <button class="btn btn-ghost" @click="go(3)">{{ t('mt.prevStep') }}</button>
          <button v-if="canManage" class="btn btn-primary" :disabled="!minutes?.version || distributing" @click="confirmSend">{{ distributing ? t('mt.distributeSending') : t('mt.confirmSend') }}</button>
        </div>
      </div>
    </div>

    <!-- 已生成的会议纪要列表 -->
    <div ref="minutesListCard" class="card card-pad" style="max-width: 860px; margin: 16px auto 0">
      <div class="card-title">{{ t('mt.generatedListTitle') }}</div>
      <div v-if="!generatedList.length" class="empty-hint" style="padding: 18px 0; text-align: center">
        {{ t('mt.generatedListEmpty') }}
      </div>
      <div v-else class="minutes-list">
        <div
          v-for="m in generatedList"
          :key="m.meetingId"
          class="minutes-row"
          :class="{ latest: String(m.meetingId) === latestMinutesMeetingId }"
          @click="openMinutesDetail(m)"
        >
          <div class="minutes-row-main">
            <div class="minutes-row-title">{{ m.title || m.meetingId }}</div>
            <div class="minutes-row-meta">
              <span class="tag" :class="m.minutes?.status === 'CONFIRMED' ? 'tag-green' : 'tag-orange'">
                {{ minutesStatusText(m.minutes?.status) }}
              </span>
              <span v-if="m.minutes?.version">{{ t('mt.minutesVersionLabel', { n: m.minutes.version }) }}</span>
              <span v-if="m.updatedAt">{{ formatGmtLocal(m.updatedAt) }}</span>
              <span v-if="String(m.meetingId) === latestMinutesMeetingId" class="tag tag-blue latest-badge">
                {{ t('mt.latestMinutesBadge') }}
              </span>
            </div>
          </div>
          <div class="minutes-row-actions">
            <button type="button" class="btn btn-ghost btn-sm" @click.stop="openMinutesDetail(m)">{{ t('mt.listDetail') }}</button>
            <button
              v-if="canManage"
              type="button"
              class="btn btn-ghost btn-sm"
              :disabled="deletingId === m.meetingId"
              @click.stop="deleteMinutesOf(m)"
            >{{ deletingId === m.meetingId ? t('common.submitting') : t('mt.deleteMinutes') }}</button>
          </div>
        </div>
      </div>
    </div>

    <!-- 纪要详情弹窗 -->
    <div v-if="detailOpen" class="modal-mask" @click.self="closeMinutesDetail">
      <div class="card guide-card" style="width: 760px">
        <div class="guide-head">
          <div class="guide-title">{{ t('mt.detailTitle') }} · {{ detailMeeting?.title || '' }}</div>
          <button type="button" class="guide-close" :aria-label="t('common.close')" @click="closeMinutesDetail">✕</button>
        </div>
        <div class="guide-body">
          <div v-if="detailLoading" class="empty-hint" style="padding: 24px 0; text-align: center">{{ t('common.loading') }}</div>
          <template v-else-if="detailMinutes && detailMinutes.status && detailMinutes.status !== 'NONE'">
            <div class="minutes-row-meta" style="margin-bottom: 12px">
              <span class="tag" :class="detailMinutes.status === 'CONFIRMED' ? 'tag-green' : 'tag-orange'">
                {{ minutesStatusText(detailMinutes.status) }}
              </span>
              <span>{{ t('mt.minutesVersionLabel', { n: detailMinutes.version || 0 }) }}</span>
              <span v-if="detailMinutes.updatedAt">{{ formatGmtLocal(detailMinutes.updatedAt) }}</span>
            </div>
            <div class="minutes-section">
              <h4>{{ t('mt.actionItemsTitle') }} · {{ (detailMinutes.actionItems || []).length }}</h4>
              <table v-if="(detailMinutes.actionItems || []).length" class="todo-table">
                <tr>
                  <th>{{ t('mt.thItem') }}</th>
                  <th>{{ t('mt.thOwner') }}</th>
                  <th>{{ t('mt.thDue') }}</th>
                </tr>
                <tr v-for="(it, i) in detailMinutes.actionItems" :key="i">
                  <td>
                    <div>{{ it.title || t('mt.unnamedTodo') }}</div>
                    <div v-if="it.description" class="detail-todo-desc">{{ it.description }}</div>
                  </td>
                  <td>{{ it.ownerName || t('mt.unassigned') }}</td>
                  <td>{{ it.dueTime ? formatGmtDate(it.dueTime) : t('cal.tbd') }}</td>
                </tr>
              </table>
              <div v-else class="detail-text">{{ t('mt.noActionItems') }}</div>
            </div>
            <div class="minutes-section">
              <h4>{{ t('mt.summaryTitle') }}</h4>
              <div class="detail-text">{{ detailMinutes.summary || t('mt.listEmptySummary') }}</div>
            </div>
            <div class="minutes-section">
              <h4>{{ t('mt.keyPointsTitle') }}</h4>
              <ul v-if="detailMinutes.keyPoints?.length" class="detail-points">
                <li v-for="(kp, i) in detailMinutes.keyPoints" :key="i">{{ kp }}</li>
              </ul>
              <div v-else class="detail-text">{{ t('mt.noActionItems') }}</div>
            </div>
          </template>
          <div v-else class="empty-hint" style="padding: 24px 0; text-align: center">{{ t('mt.generatedListEmpty') }}</div>
        </div>
        <div class="guide-actions">
          <button
            v-if="canManage && detailMeeting"
            type="button"
            class="btn btn-ghost"
            :disabled="deletingId === detailMeeting.meetingId"
            @click="deleteMinutesOf(detailMeeting)"
          >{{ t('mt.deleteMinutes') }}</button>
          <button v-if="canManage && detailMinutes?.version" type="button" class="btn btn-ghost" @click="editFromDetail">{{ t('mt.detailOpenEdit') }}</button>
          <button type="button" class="btn btn-primary" @click="closeMinutesDetail">{{ t('common.close') }}</button>
        </div>
      </div>
    </div>

    <!-- 使用指南弹窗 -->
    <div v-if="showGuide" class="modal-mask" @click.self="showGuide = false">
      <div class="card guide-card">
        <div class="guide-head">
          <div class="guide-title">{{ t('mt.guideTitle') }}</div>
          <button type="button" class="guide-close" :aria-label="t('common.close')" @click="showGuide = false">✕</button>
        </div>
        <div class="guide-body">
          <section class="guide-sec">
            <h4>{{ t('mt.guideSec1') }}</h4>
            <ol class="guide-steps">
              <li><b>{{ t('mt.gs1Title') }}</b>{{ t('mt.gs1Text') }}</li>
              <li><b>{{ t('mt.gs2Title') }}</b>{{ t('mt.gs2Text') }}</li>
              <li><b>{{ t('mt.gs3Title') }}</b>{{ t('mt.gs3Text') }}</li>
              <li><b>{{ t('mt.gs4Title') }}</b>{{ t('mt.gs4Text') }}</li>
              <li><b>{{ t('mt.gs5Title') }}</b>{{ t('mt.gs5Text') }}</li>
            </ol>
          </section>

          <section class="guide-sec">
            <h4>{{ t('mt.guideSec2') }}</h4>
            <div class="guide-demo">
              <div class="demo-row"><span>{{ t('mt.demoTitle') }}</span>{{ t('mt.sampleTitle') }}</div>
              <div class="demo-row"><span>{{ t('mt.demoTime') }}</span>{{ t('mt.demoTimeVal') }}</div>
              <div class="demo-row"><span>{{ t('mt.demoAgenda') }}</span>{{ t('mt.sampleRemark') }}</div>
            </div>
            <div class="demo-expect">
              <div><b>{{ t('mt.demoSummary') }}</b>{{ t('mt.demoSummaryText') }}</div>
              <div><b>{{ t('mt.demoKey') }}</b>{{ t('mt.demoKeyText') }}</div>
              <div><b>{{ t('mt.demoTodo') }}</b>{{ t('mt.demoTodoText') }}</div>
            </div>
            <div class="demo-tip">{{ t('mt.demoTip') }}</div>
          </section>

          <section class="guide-sec">
            <h4>{{ t('mt.guideSec3') }}</h4>
            <p>{{ t('mt.guideUploadText') }}</p>
            <ul class="guide-bullets">
              <li v-html="t('mt.guideUpload1')"></li>
              <li v-html="t('mt.guideUpload2')"></li>
              <li v-html="t('mt.guideUpload3')"></li>
            </ul>
          </section>
        </div>
        <div class="guide-actions">
          <button type="button" class="btn btn-ghost" @click="showGuide = false">{{ t('common.close') }}</button>
          <button type="button" class="btn btn-primary" @click="fillExample">{{ t('mt.guideFillExample') }}</button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.title-actions{margin-left:auto;display:flex;align-items:center;gap:14px}
.title-actions .more{margin-left:0}
.guide-entry{font-size:calc(12px * var(--fs, 1));color:var(--primary);cursor:pointer;font-weight:400}
.guide-entry:hover{text-decoration:underline}
.label-line{display:flex;align-items:center;gap:8px;margin-bottom:6px}
.label-line label{margin-bottom:0}
.link-inline{border:0;background:none;padding:0;color:var(--primary);font-size:calc(12px * var(--fs, 1));cursor:pointer;font-family:inherit}
.link-inline:hover{text-decoration:underline}
.field-hint{font-size:calc(11.5px * var(--fs, 1));color:var(--text-3);line-height:calc(1.5 * var(--lh, 1));margin-top:5px}
.meeting-search-bar{position:relative;margin-bottom:8px}
.ms-input-wrap{position:relative;display:flex;align-items:center}
.ms-input-wrap .ms-input{padding-right:32px}
.ms-input-x{position:absolute;right:8px;top:50%;transform:translateY(-50%);border:none;background:transparent;color:var(--text-3);cursor:pointer;font-size:calc(12px * var(--fs, 1));padding:4px;line-height:1}
.ms-input-x:hover{color:var(--text)}
.ms-selected-line{margin-top:6px;display:flex;align-items:center;gap:6px}
.ms-selected-chip{display:inline-flex;align-items:center;max-width:100%}
.ms-panel{position:absolute;left:0;right:0;top:calc(100% + 4px);z-index:40;background:var(--card);border:1px solid var(--border);border-radius:10px;box-shadow:0 10px 28px rgba(15,23,42,.16);padding:6px 0;max-height:360px;overflow:auto}
.ms-panel-label{padding:6px 14px 4px;font-size:calc(11.5px * var(--fs, 1));color:var(--text-3)}
.ms-history-row,.ms-meeting-row{display:flex;align-items:center;gap:10px;padding:9px 14px;font-size:calc(13px * var(--fs, 1));color:var(--text);cursor:pointer}
.ms-history-row:hover,.ms-meeting-row:hover{background:var(--bg)}
.ms-meeting-row.active{background:var(--primary-light);color:var(--primary-dark)}
.ms-clock{display:inline-flex;align-items:center;color:var(--text-3);flex-shrink:0}
.ms-kw{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.ms-row-x{border:none;background:transparent;color:var(--text-3);cursor:pointer;font-size:calc(12px * var(--fs, 1));padding:2px 6px;border-radius:6px;line-height:1;opacity:.7}
.ms-history-row:hover .ms-row-x,.ms-row-x:hover{opacity:1;color:var(--text)}
.ms-mtitle{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.ms-mstatus{font-size:calc(11.5px * var(--fs, 1));color:var(--text-3);flex-shrink:0}
.ms-check{color:var(--primary);font-weight:600;flex-shrink:0}
.ms-empty{padding:10px 14px;font-size:calc(12.5px * var(--fs, 1));color:var(--text-3)}
.ms-panel-footer{border-top:1px solid var(--border);margin-top:4px;padding:8px 14px 4px}
.owner-cell{position:relative}
.owner-chip{display:inline-flex;align-items:center;max-width:100%}
.owner-chips{display:flex;flex-wrap:wrap;gap:4px;margin-bottom:5px}
.owner-change{display:block;margin-top:4px}
.owner-candidates{position:absolute;z-index:30;left:0;right:0;min-width:220px;background:var(--card);box-shadow:0 6px 18px rgba(15,23,42,.12)}
.owner-search-head{display:flex;justify-content:space-between;gap:8px;padding:4px 6px;font-size:calc(11.5px * var(--fs, 1));color:var(--text-3);border-bottom:1px solid var(--border);margin-bottom:4px}
.more.refreshing{opacity:.6;pointer-events:none}
.minutes-list{display:flex;flex-direction:column}
.minutes-row{display:flex;align-items:center;gap:12px;padding:12px 4px;border-bottom:1px solid var(--border);cursor:pointer}
.minutes-row:last-child{border-bottom:0}
.minutes-row:hover{background:var(--bg)}
.minutes-row{transition:transform .28s ease,box-shadow .28s ease,background .28s ease;transform-origin:center}
.minutes-row.latest{border-radius:12px;border-bottom-color:transparent;background:linear-gradient(135deg,var(--primary-light),var(--card) 72%);box-shadow:0 10px 28px rgba(37,99,235,.18);transform:scale(1.025);animation:minutesLatestPop .95s cubic-bezier(.2,.85,.25,1.2)}
.minutes-row.latest .latest-badge{animation:minutesLatestBadge 1.4s ease-in-out infinite alternate}
@keyframes minutesLatestPop{0%{transform:scale(.94);opacity:.55}55%{transform:scale(1.06);box-shadow:0 14px 36px rgba(37,99,235,.28)}100%{transform:scale(1.025);box-shadow:0 10px 28px rgba(37,99,235,.18)}}
@keyframes minutesLatestBadge{from{transform:scale(1);opacity:.85}to{transform:scale(1.08);opacity:1}}
.minutes-row-main{flex:1;min-width:0}
.minutes-row-title{font-size:calc(13.5px * var(--fs, 1));color:var(--text);font-weight:500;margin-bottom:4px}
.minutes-row-meta{display:flex;align-items:center;gap:10px;flex-wrap:wrap;font-size:calc(12px * var(--fs, 1));color:var(--text-3)}
.minutes-row-actions{display:flex;gap:6px;flex-shrink:0}
.detail-text{font-size:calc(13px * var(--fs, 1));color:var(--text-2);line-height:calc(1.8 * var(--lh, 1));white-space:pre-wrap}
.detail-todo-desc{font-size:calc(11.5px * var(--fs, 1));color:var(--text-3);line-height:calc(1.5 * var(--lh, 1));margin-top:3px;white-space:pre-wrap}
.detail-points{margin:0;padding-left:20px;font-size:calc(13px * var(--fs, 1));color:var(--text-2);line-height:calc(1.8 * var(--lh, 1))}
.todo-input{width:100%;box-sizing:border-box;padding:5px 8px;font-size:calc(12.5px * var(--fs, 1));border:1px solid var(--border);border-radius:6px;background:var(--card);color:var(--text)}
.progress{height:8px;border-radius:999px;background:var(--bg);border:1px solid var(--border);overflow:hidden}
.progress-fill{height:100%;border-radius:999px;background:linear-gradient(90deg,var(--primary),#60a5fa);transition:width .45s ease}
.prog-box{width:100%}
.prog-text{font-size:calc(12px * var(--fs, 1));color:var(--text-3);margin-top:6px}
.gen-progress{background:var(--bg);border:1px solid var(--border);border-radius:10px;padding:14px 16px;margin-bottom:14px}
.prog-head{display:flex;justify-content:space-between;align-items:center;gap:12px;font-size:calc(13px * var(--fs, 1));color:var(--text);margin-bottom:10px}
.prog-hint{font-size:calc(12px * var(--fs, 1));color:var(--text-3);margin-top:8px;line-height:calc(1.6 * var(--lh, 1))}
.gen-error{background:var(--orange-bg);border:1px solid #fde68a;color:var(--text-2);border-radius:8px;padding:10px 12px;font-size:calc(12.5px * var(--fs, 1));margin-bottom:12px}
.audio-file-hidden{display:none}
.audio-pick-row{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-top:2px}
.audio-none{font-size:calc(12px * var(--fs, 1));color:var(--text-3)}
.audio-picked{display:flex;align-items:center;gap:10px;flex-wrap:wrap;margin-top:6px;font-size:calc(12.5px * var(--fs, 1));color:var(--text-2)}
.audio-ready{color:var(--primary);font-size:calc(12px * var(--fs, 1))}
.guide-bullets{margin:0;padding-left:18px;font-size:calc(12.5px * var(--fs, 1));color:var(--text-2);line-height:calc(1.8 * var(--lh, 1))}
.modal-mask{position:fixed;inset:0;background:rgba(15,23,42,.45);display:flex;align-items:center;justify-content:center;z-index:2000;padding:20px}
.guide-card{width:700px;max-width:100%;max-height:86vh;display:flex;flex-direction:column;padding:0;overflow:hidden}
.guide-head{display:flex;align-items:center;padding:16px 20px;border-bottom:1px solid var(--border);flex-shrink:0}
.guide-title{font-size:calc(15px * var(--fs, 1));font-weight:600}
.guide-close{margin-left:auto;border:0;background:none;font-size:calc(15px * var(--fs, 1));color:var(--text-3);cursor:pointer;line-height:1;padding:4px}
.guide-close:hover{color:var(--text)}
.guide-body{padding:16px 20px;overflow-y:auto;flex:1}
.guide-sec{margin-bottom:16px}
.guide-sec:last-child{margin-bottom:0}
.guide-sec h4{font-size:calc(13.5px * var(--fs, 1));font-weight:600;margin:0 0 8px}
.guide-steps{margin:0;padding-left:20px;font-size:calc(13px * var(--fs, 1));color:var(--text-2);line-height:calc(1.85 * var(--lh, 1))}
.guide-steps b{color:var(--text)}
.guide-demo{background:var(--bg);border:1px solid var(--border);border-radius:8px;padding:10px 12px;margin-bottom:8px}
.demo-row{font-size:calc(12.5px * var(--fs, 1));color:var(--text);line-height:calc(1.9 * var(--lh, 1))}
.demo-row span{display:inline-block;min-width:72px;margin-right:10px;color:var(--text-3)}
.demo-expect{font-size:calc(12.5px * var(--fs, 1));color:var(--text-2);line-height:calc(1.8 * var(--lh, 1));margin-bottom:6px}
.demo-expect b{color:var(--text)}
.demo-tip{font-size:calc(12px * var(--fs, 1));color:var(--text-3);line-height:calc(1.6 * var(--lh, 1))}
.guide-sec p{font-size:calc(12.5px * var(--fs, 1));color:var(--text-2);line-height:calc(1.8 * var(--lh, 1));margin:0 0 8px}
.guide-sec code{background:var(--bg);border:1px solid var(--border);border-radius:4px;padding:0 4px;font-size:calc(11.5px * var(--fs, 1));color:var(--text)}
.guide-code{background:#0f172a;color:#e2e8f0;border-radius:8px;padding:10px 12px;font-size:calc(11.5px * var(--fs, 1));line-height:calc(1.7 * var(--lh, 1));overflow-x:auto;margin:0 0 8px;white-space:pre-wrap;word-break:break-all}
.guide-warn{background:var(--orange-bg);border:1px solid #fde68a;border-radius:8px;padding:10px 12px}
.warn-title{font-size:calc(12.5px * var(--fs, 1));font-weight:600;color:var(--orange);margin-bottom:4px}
.guide-warn ul{margin:0;padding-left:18px;font-size:calc(12.5px * var(--fs, 1));color:var(--text-2);line-height:calc(1.8 * var(--lh, 1))}
.guide-actions{display:flex;justify-content:flex-end;gap:8px;padding:12px 20px;border-top:1px solid var(--border);flex-shrink:0}
</style>
