<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { api } from '../api/http'
import { streamTask } from '../api/taskStream'
import { cancelTask, regenerateMessage } from '../api/conversation'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import { t } from '../i18n'

interface KbOption {
  kbId: string
  name: string
}
interface PendingAttachment {
  fileId: string
  name: string
  sizeBytes?: number
}
interface MessageAttachment {
  fileId?: string
  name: string
}
interface ConversationItem {
  conversationId: string
  title: string
  messageCount: number
  lastMessagePreview: string
  updatedAt: string
  knowledgeBaseIds: string[]
}
interface ClarifyState {
  question: string
  candidates: string[]
  text: string
  attachments: PendingAttachment[]
  kbScope: string[]
}
interface SubmitOptions {
  /** A1 总调度：显式场景（澄清候选重发时使用），默认 AUTO 交给意图识别 */
  sceneHint?: string
  /** 澄清后重发复用原用户气泡所在位置，保留其场景提示以便重试 */
  userMsg?: ChatMessage
  /** 澄清后重发复用原助手气泡，不再追加新气泡 */
  reuseAssistant?: ChatMessage
  /** 澄清后重发沿用发起提问时的知识库范围 */
  kbScope?: string[]
}
interface ChatMessage {
  id?: string
  taskId?: string
  role: 'user' | 'assistant'
  content: string
  rawContent?: string
  time: string
  attachments?: MessageAttachment[]
  citations?: any[]
  status?: string
  finishReason?: string
  stopped?: boolean
  feedback?: string
  /** 用户气泡记录最近一次显式选定的场景，失败重试时保持不丢 */
  sceneHint?: string
  /** A1 低置信度澄清：提示问题与候选场景（仅本地展示，不落库） */
  clarify?: ClarifyState
}
interface ContentSegment {
  text?: string
  cite?: number
}

const CONV_STORAGE_KEY = 'yushou_kb_active_conversation'
const CONV_PAGE_SIZE = 30
const MSG_PAGE_SIZE = 30

const route = useRoute()
const router = useRouter()
const avatarChar = (localStorage.getItem('yushou_user') || '我').slice(0, 1)

const input = ref('')
const sending = ref(false)
const conversationId = ref('')
const messages = ref<ChatMessage[]>([])
const msgLoading = ref(false)
const loadingOlder = ref(false)
const msgPageNum = ref(1)
const msgPages = ref(0)
const scrollEl = ref<HTMLElement | null>(null)
const inputEl = ref<HTMLTextAreaElement | null>(null)

// 左侧对话历史
const conversations = ref<ConversationItem[]>([])
/** 待确认删除的会话（应用内确认弹窗，替代原生 confirm） */
const deleteTarget = ref<ConversationItem | null>(null)
const convLoading = ref(false)
const convKeyword = ref('')
const convPageNum = ref(1)
const convTotal = ref(0)
let searchTimer: number | undefined

// 知识库范围（9.1 创建会话 / 9.5 发送消息的 knowledgeBaseIds）
const kbs = ref<KbOption[]>([])
const selectedKbs = ref<string[]>([])
const showKbPicker = ref(false)

// 附件（9.5 attachments: [{fileId}]，文件先经 14.1 POST /api/files 上传）
const attachments = ref<PendingAttachment[]>([])
const uploadingAttachment = ref(false)
const attachInput = ref<HTMLInputElement | null>(null)

// 引用定位高亮
const hitCite = ref('')
let citeTimer: number | undefined

/** 会话切换 / 新建对话时递增，使旧的流与发送回调自动失效，避免写错会话 */
let activeSeq = 0
/** 当前进行中的任务流，用于「停止生成」或切换会话时中止 */
let activeAbort: AbortController | null = null
let activeGeneration: { convId: string; assistantId: string; taskId: string; msg: ChatMessage; seq: number } | null = null

const SCENE_LABEL_KEYS: Record<string, string> = {
  MEETING_MINUTES: 'kb.sceneMeeting',
  DOCUMENT_PROCESSING: 'kb.sceneDoc',
  SCHEDULE_MANAGEMENT: 'kb.sceneSchedule',
  KNOWLEDGE_QA: 'kb.sceneKb',
  TASK_COLLABORATION: 'kb.sceneCollab',
  GENERAL: 'kb.sceneGeneral',
}

/** 澄清候选显示中文场景名，值本身仍是后端场景枚举 */
function sceneLabel(scene: string): string {
  const key = SCENE_LABEL_KEYS[scene]
  return key ? t(key) : scene
}

const kbScopeText = computed(() => {
  if (!selectedKbs.value.length) return t('kb.scopeAll')
  return t('kb.scopeSelected', { count: selectedKbs.value.length })
})

const activeTitle = computed(() => {
  const cur = conversations.value.find((c) => c.conversationId === conversationId.value)
  return cur?.title || t('kb.untitled')
})

function pad(n: number) {
  return String(n).padStart(2, '0')
}

function now() {
  const d = new Date()
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`
}

/** 后端时间为 UTC `yyyy-MM-dd HH:mm:ss`，转为本地时间展示 */
function parseUtc(s?: string): Date | null {
  if (!s) return null
  const d = new Date(s.includes('T') ? s : `${s.replace(' ', 'T')}Z`)
  return Number.isNaN(d.getTime()) ? null : d
}

function fmtTime(s?: string): string {
  const d = parseUtc(s)
  return d ? `${pad(d.getHours())}:${pad(d.getMinutes())}` : ''
}

function fmtConvTime(s?: string): string {
  const d = parseUtc(s)
  if (!d) return ''
  const n = new Date()
  if (d.getFullYear() === n.getFullYear() && d.getMonth() === n.getMonth() && d.getDate() === n.getDate()) {
    return `${pad(d.getHours())}:${pad(d.getMinutes())}`
  }
  if (d.getFullYear() === n.getFullYear()) return `${d.getMonth() + 1}-${pad(d.getDate())}`
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`
}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

async function scrollBottom() {
  await nextTick()
  if (scrollEl.value) scrollEl.value.scrollTop = scrollEl.value.scrollHeight
}

function nearBottom(): boolean {
  const el = scrollEl.value
  if (!el) return true
  return el.scrollHeight - el.scrollTop - el.clientHeight < 120
}

function autoScroll() {
  if (nearBottom()) void scrollBottom()
}

function messageText(m: ChatMessage): string {
  if (m.content) return m.content
  if (m.role !== 'assistant') return ''
  if (m.stopped) return t('kb.stopped')
  if (m.status === 'FAILED') return t('kb.answerFailed')
  if (m.status === 'GENERATING') return t('kb.thinking')
  return t('kb.noAnswer')
}

/** 回答文本切分：把 [n] 引用角标转成可点击片段（仅助手消息且存在引用时生效） */
function contentSegments(m: ChatMessage): ContentSegment[] {
  const text = messageText(m)
  if (m.role !== 'assistant' || !m.citations?.length) return [{ text }]
  const segs: ContentSegment[] = []
  const re = /\[(\d+)\]/g
  let last = 0
  let match: RegExpExecArray | null
  while ((match = re.exec(text)) !== null) {
    const n = Number(match[1])
    const exists = (m.citations || []).some((c, ci) => Number(c?.index ?? ci + 1) === n)
    if (!exists) continue
    if (match.index > last) segs.push({ text: text.slice(last, match.index) })
    segs.push({ cite: n })
    last = match.index + match[0].length
  }
  if (last < text.length) segs.push({ text: text.slice(last) })
  return segs.length ? segs : [{ text }]
}

function jumpToCitation(msgIndex: number, m: ChatMessage, n?: number) {
  if (!n) return
  const exists = (m.citations || []).some((c, ci) => Number(c?.index ?? ci + 1) === n)
  if (!exists) return
  const key = `${msgIndex}-${n}`
  hitCite.value = key
  void nextTick(() => {
    document.getElementById(`cite-${key}`)?.scrollIntoView({ behavior: 'smooth', block: 'center' })
  })
  window.clearTimeout(citeTimer)
  citeTimer = window.setTimeout(() => {
    hitCite.value = ''
  }, 1800)
}

function kbName(kbId: string): string {
  const found = kbs.value.find((k) => k.kbId === kbId)
  return found ? found.name : kbId
}

function toggleKb(kbId: string) {
  const idx = selectedKbs.value.indexOf(kbId)
  if (idx >= 0) selectedKbs.value.splice(idx, 1)
  else selectedKbs.value.push(kbId)
}

function clearKbs() {
  selectedKbs.value = []
}

/** 可选知识库列表：GET /api/knowledge_bases（后端已按 ACL 可见性过滤，仅取已启用） */
async function loadKbs() {
  try {
    const d = await api.get('/knowledge_bases', { pageNum: 1, pageSize: 100, enabled: true })
    kbs.value = (d?.list || [])
      .map((k: any) => ({ kbId: String(k?.kbId || ''), name: k?.name || t('kb.unnamedKb') }))
      .filter((k: KbOption) => !!k.kbId)
  } catch {
    kbs.value = []
  }
}

// ------------------------------------------------------------------ 对话历史（左侧）

function rememberActive() {
  try {
    localStorage.setItem(CONV_STORAGE_KEY, conversationId.value)
  } catch {
    /* localStorage 不可用时忽略 */
  }
  const query = { ...route.query }
  if (conversationId.value) query.c = conversationId.value
  else delete query.c
  void router.replace({ path: route.path, query }).catch(() => undefined)
}

/** 9.2 会话列表：按更新时间倒序，支持关键字搜索与加载更多 */
async function loadConversations(reset = true) {
  if (reset) convPageNum.value = 1
  convLoading.value = true
  try {
    const params: Record<string, any> = { pageNum: convPageNum.value, pageSize: CONV_PAGE_SIZE }
    const kw = convKeyword.value.trim()
    if (kw) params.keyword = kw
    const d = await api.get('/conversations', params)
    const list: ConversationItem[] = (d?.list || [])
      .map((c: any) => ({
        conversationId: String(c?.conversationId || c?.id || ''),
        title: String(c?.title || ''),
        messageCount: Number(c?.messageCount || 0),
        lastMessagePreview: String(c?.lastMessagePreview || ''),
        updatedAt: String(c?.updatedAt || ''),
        knowledgeBaseIds: Array.isArray(c?.knowledgeBaseIds)
          ? c.knowledgeBaseIds.map((v: any) => String(v)).filter(Boolean)
          : [],
      }))
      .filter((c: ConversationItem) => !!c.conversationId)
    convTotal.value = Number(d?.total || 0)
    if (reset) {
      conversations.value = list
    } else {
      const exists = new Set(conversations.value.map((c) => c.conversationId))
      conversations.value.push(...list.filter((c) => !exists.has(c.conversationId)))
    }
  } catch {
    /* 错误提示由请求拦截器统一给出，保留现有列表 */
  } finally {
    convLoading.value = false
  }
}

function loadMoreConversations() {
  if (convLoading.value || conversations.value.length >= convTotal.value) return
  convPageNum.value += 1
  void loadConversations(false)
}

function onSearchInput() {
  window.clearTimeout(searchTimer)
  searchTimer = window.setTimeout(() => {
    void loadConversations(true)
  }, 300)
}

/** 回填会话级知识库范围，保证顶部范围展示与实际提问口径一致 */
async function backfillScope(convId: string) {
  const item = conversations.value.find((c) => c.conversationId === convId)
  if (item) {
    selectedKbs.value = item.knowledgeBaseIds.slice()
    return
  }
  try {
    const d = await api.get(`/conversations/${convId}`)
    selectedKbs.value = Array.isArray(d?.knowledgeBaseIds)
      ? d.knowledgeBaseIds.map((v: any) => String(v)).filter(Boolean)
      : []
  } catch {
    selectedKbs.value = []
  }
}

// ------------------------------------------------------------------ 会话消息（右侧）

function mapServerMessage(raw: any): ChatMessage {
  const role = String(raw?.role || '').toUpperCase() === 'USER' ? 'user' : 'assistant'
  const attachments: MessageAttachment[] = Array.isArray(raw?.attachments)
    ? raw.attachments
        .map((a: any) => ({
          fileId: a?.fileId ? String(a.fileId) : undefined,
          name: String(a?.name || a?.fileName || a?.fileId || ''),
        }))
        .filter((a: MessageAttachment) => !!a.name)
    : []
  const status = String(raw?.status || '').toUpperCase()
  const finishReason = String(raw?.finishReason || '').toUpperCase()
  const stopped = finishReason === 'CANCELLED'
  const errObj = raw?.error && typeof raw.error === 'object' ? raw.error : null
  const error = errObj ? String(errObj.message || errObj.userTip || '') : ''
  const rawContent = typeof raw?.content === 'string' ? raw.content : ''
  let content = rawContent
  if (role === 'user' && !content && attachments.length) {
    content = t('kb.sentAttachments', { count: attachments.length })
  }
  if (role === 'assistant' && ['FAILED', 'ERROR'].includes(status) && !content && !stopped) {
    content = error || t('kb.answerFailed')
  }
  return {
    id: String(raw?.messageId || ''),
    taskId: raw?.taskId ? String(raw.taskId) : undefined,
    role,
    content,
    rawContent,
    time: fmtTime(raw?.createdAt),
    attachments: attachments.length ? attachments : undefined,
    citations: Array.isArray(raw?.citations) ? raw.citations : [],
    status,
    finishReason,
    stopped,
    feedback: String(raw?.feedback?.feedbackType || ''),
  }
}

/** 9.6 会话消息列表：按时间倒序分页，前端反转成正序展示 */
async function fetchMessagePage(convId: string, pageNum: number) {
  const page = await api.get(`/conversations/${convId}/messages`, {
    pageNum,
    pageSize: MSG_PAGE_SIZE,
    sortOrder: 'DESC',
  })
  const list: ChatMessage[] = (page?.list || []).map(mapServerMessage).reverse()
  return { list, pages: Number(page?.pages || 0), total: Number(page?.total || 0) }
}

/** 轮询异步生成的助手回答（SSE 不可用时的兜底） */
async function pollAnswer(convId: string, assistantId: string, target: ChatMessage, seq: number): Promise<void> {
  for (let i = 0; i < 40; i++) {
    await sleep(1500)
    if (seq !== activeSeq || convId !== conversationId.value) return
    try {
      const page = await api.get(`/conversations/${convId}/messages`, { pageSize: 50 })
      if (seq !== activeSeq || convId !== conversationId.value) return
      const list = page?.list || []
      const raw = list.find((m: any) => String(m.messageId) === assistantId)
      if (!raw) continue
      const status = String(raw.status || '').toUpperCase()
      const content = typeof raw.content === 'string' ? raw.content : ''
      const citations = Array.isArray(raw.citations) ? raw.citations : []
      const finishReason = String(raw.finishReason || '').toUpperCase()
      const errObj = raw.error && typeof raw.error === 'object' ? raw.error : null
      const errMsg = errObj ? String(errObj.message || errObj.userTip || '') : ''
      if (['FAILED', 'ERROR'].includes(status)) {
        if (finishReason === 'CANCELLED') {
          target.stopped = true
          if (content) target.content = content
        } else {
          target.content = content || errMsg || t('kb.answerFailed')
        }
        target.status = 'FAILED'
        target.time = fmtTime(raw.createdAt) || now()
        return
      }
      if (content) {
        target.content = content
        target.status = status || 'GENERATING'
        if (citations.length) target.citations = citations
        target.time = fmtTime(raw.createdAt) || target.time
        autoScroll()
      }
      if (['COMPLETED', 'SUCCEEDED', 'DONE'].includes(status)) {
        if (!content) target.content = t('kb.noAnswer')
        target.status = 'COMPLETED'
        target.citations = citations
        target.time = fmtTime(raw.createdAt) || now()
        return
      }
    } catch {
      /* 单次轮询失败则继续重试 */
    }
  }
  if (seq !== activeSeq) return
  target.status = 'FAILED'
  target.time = now()
  if (!target.content) target.content = t('kb.answerTimeout')
}

/** 订阅任务 SSE 流式接收回答；连接失败或异常结束时降级为轮询兜底 */
async function consumeAnswerStream(
  convId: string,
  assistantId: string,
  taskId: string,
  target: ChatMessage,
  seq: number,
): Promise<void> {
  if (!taskId) {
    await pollAnswer(convId, assistantId, target, seq)
    return
  }
  const abort = new AbortController()
  activeAbort = abort
  activeGeneration = { convId, assistantId, taskId, msg: target, seq }
  let deltaSeq = 0
  let terminal = false
  try {
    await streamTask(
      taskId,
      {
        onEvent: (event, payload) => {
          if (seq !== activeSeq || convId !== conversationId.value) {
            abort.abort()
            return
          }
          if (event === 'message.delta') {
            const s = Number(payload?.seq || 0)
            if (s && s <= deltaSeq) return
            if (s) deltaSeq = s
            const delta = String(payload?.delta || '')
            if (delta) {
              target.content = (target.content || '') + delta
              target.status = 'GENERATING'
              autoScroll()
            }
          } else if (event === 'message.completed') {
            terminal = true
            const content = typeof payload?.content === 'string' ? payload.content : ''
            if (content) target.content = content
            if (Array.isArray(payload?.citations)) target.citations = payload.citations
            target.status = 'COMPLETED'
            target.stopped = false
            target.time = now()
            autoScroll()
          } else if (event === 'task.failed') {
            terminal = true
            if (!target.content) {
              target.content = String(payload?.userTip || payload?.errorMessage || '') || t('kb.answerFailed')
            }
            target.status = 'FAILED'
            target.time = now()
          } else if (event === 'task.status') {
            const st = String(payload?.status || '').toUpperCase()
            if (st === 'CANCELLED') {
              terminal = true
              target.stopped = true
              target.finishReason = 'CANCELLED'
              target.status = 'FAILED'
              target.time = now()
            } else if (st === 'FAILED') {
              terminal = true
              target.status = 'FAILED'
              target.time = now()
            }
          } else if (event === 'task.completed') {
            terminal = true
            if (target.status !== 'FAILED' && target.status !== 'COMPLETED') {
              target.status = 'COMPLETED'
              target.time = now()
            }
          }
        },
      },
      abort.signal,
    )
  } catch {
    if (abort.signal.aborted) return
    if (seq === activeSeq && convId === conversationId.value) {
      await pollAnswer(convId, assistantId, target, seq)
    }
    return
  } finally {
    if (activeAbort === abort) activeAbort = null
    if (activeGeneration && activeGeneration.taskId === taskId) activeGeneration = null
  }
  // 流正常关闭但未收到终态事件：轮询兜底
  if (!terminal && !abort.signal.aborted && seq === activeSeq && convId === conversationId.value) {
    await pollAnswer(convId, assistantId, target, seq)
  }
}

/** 停止本地流（切换会话 / 新建对话 / 离开页面时调用） */
function stopLocalStream() {
  activeGeneration = null
  if (activeAbort) {
    activeAbort.abort()
    activeAbort = null
  }
}

/** 用服务端最新消息状态校准本地气泡（停止生成后调用） */
async function syncMessage(convId: string, assistantId: string, msg: ChatMessage) {
  try {
    const page = await api.get(`/conversations/${convId}/messages`, { pageSize: 50 })
    const raw = (page?.list || []).find((m: any) => String(m.messageId) === assistantId)
    if (!raw) return
    const mapped = mapServerMessage(raw)
    if (mapped.status === 'GENERATING') return
    if (mapped.content) msg.content = mapped.content
    if (mapped.status) msg.status = mapped.status
    if (mapped.citations?.length) msg.citations = mapped.citations
    msg.stopped = mapped.stopped
    if (mapped.finishReason) msg.finishReason = mapped.finishReason
    if (mapped.time) msg.time = mapped.time
  } catch {
    /* 同步失败保留本地状态，列表刷新会再次校准 */
  }
}

/**
 * 用户停止生成：静默取消任务后中止本地流，保留已生成的片段。
 * 若任务刚好结束（A0430）：不标记“已停止”，直接以服务端终态为准。
 */
async function stopGenerating() {
  const gen = activeGeneration
  if (!gen || !sending.value) return
  const { convId, assistantId, taskId, msg, seq } = gen
  let conflict = false
  try {
    await cancelTask(taskId, true)
  } catch (e) {
    const code = (e as any)?.errorCode || (e as any)?.response?.data?.errorCode
    conflict = code === 'A0430'
  }
  if (seq !== activeSeq || convId !== conversationId.value) return
  const finishedByStream = msg.status === 'COMPLETED' || msg.status === 'FAILED'
  activeGeneration = null
  if (activeAbort) {
    activeAbort.abort()
    activeAbort = null
  }
  sending.value = false
  if (!conflict && !finishedByStream) {
    msg.status = 'FAILED'
    msg.stopped = true
    msg.finishReason = 'CANCELLED'
    msg.time = now()
  }
  await syncMessage(convId, assistantId, msg)
  if (seq === activeSeq && convId === conversationId.value && msg.status === 'GENERATING') {
    void pollAnswer(convId, assistantId, msg, seq)
  }
  void loadConversations(true)
}

/** 载入会话最新一页消息；若最后一条仍在生成中则自动续上流式输出 */
async function loadMessages(convId: string) {
  const seq = ++activeSeq
  msgLoading.value = true
  loadingOlder.value = false
  hitCite.value = ''
  try {
    const first = await fetchMessagePage(convId, 1)
    if (seq !== activeSeq || convId !== conversationId.value) return
    messages.value = first.list
    msgPageNum.value = 1
    msgPages.value = first.pages
    msgLoading.value = false
    await scrollBottom()
    const last = messages.value[messages.value.length - 1]
    if (last && last.role === 'assistant' && last.status === 'GENERATING' && last.id) {
      sending.value = true
      void consumeAnswerStream(convId, last.id, last.taskId || '', last, seq).finally(() => {
        if (seq !== activeSeq) return
        sending.value = false
        void loadConversations(true)
        void scrollBottom()
      })
    }
  } catch {
    if (seq !== activeSeq) return
    msgLoading.value = false
    // 会话不存在或无权限（如已被删除）：回到新对话
    newChat()
  }
}

/** 向上加载更早消息，并保持当前阅读位置不跳动 */
async function loadOlderMessages() {
  const convId = conversationId.value
  if (!convId || loadingOlder.value || msgPageNum.value >= msgPages.value) return
  const seq = activeSeq
  loadingOlder.value = true
  const el = scrollEl.value
  const prevHeight = el?.scrollHeight || 0
  const prevTop = el?.scrollTop || 0
  try {
    const olderPage = await fetchMessagePage(convId, msgPageNum.value + 1)
    if (seq !== activeSeq || convId !== conversationId.value) return
    const existing = new Set(messages.value.map((m) => m.id).filter(Boolean))
    const older = olderPage.list.filter((m) => !m.id || !existing.has(m.id))
    msgPageNum.value += 1
    msgPages.value = olderPage.pages || msgPages.value
    if (older.length) {
      messages.value = [...older, ...messages.value]
      await nextTick()
      if (scrollEl.value) scrollEl.value.scrollTop = prevTop + (scrollEl.value.scrollHeight - prevHeight)
    }
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    if (seq === activeSeq) loadingOlder.value = false
  }
}

async function selectConversation(id: string) {
  if (id === conversationId.value) return
  stopLocalStream()
  activeSeq += 1
  sending.value = false
  conversationId.value = id
  rememberActive()
  await backfillScope(id)
  await loadMessages(id)
}

function newChat() {
  stopLocalStream()
  activeSeq += 1
  sending.value = false
  msgLoading.value = false
  loadingOlder.value = false
  conversationId.value = ''
  messages.value = []
  selectedKbs.value = []
  msgPageNum.value = 1
  msgPages.value = 0
  hitCite.value = ''
  rememberActive()
  void nextTick(() => inputEl.value?.focus())
}

function askDeleteConversation(c: ConversationItem) {
  if (!c?.conversationId) return
  deleteTarget.value = c
}

function cancelDeleteConversation() {
  deleteTarget.value = null
}

async function confirmDeleteConversation() {
  const c = deleteTarget.value
  deleteTarget.value = null
  if (!c) return
  try {
    await api.del(`/conversations/${c.conversationId}`, true)
    conversations.value = conversations.value.filter((x) => x.conversationId !== c.conversationId)
    convTotal.value = Math.max(0, convTotal.value - 1)
    if (c.conversationId === conversationId.value) newChat()
    toast(t('kb.convDeleted'))
    void loadConversations(true)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

// ------------------------------------------------------------------ 提问与附件

/** 附件上传：POST /api/files（bizType=ATTACHMENT），拿到 fileId 后随消息提交 */
async function onAttachChange(e: Event) {
  const target = e.target as HTMLInputElement
  const file = target.files?.[0]
  target.value = ''
  if (!file) return
  if (attachments.value.length >= 10) {
    toast(t('kb.maxAttach'))
    return
  }
  if (file.size > 200 * 1024 * 1024) {
    toast(t('kb.attachTooLarge'))
    return
  }
  uploadingAttachment.value = true
  try {
    const form = new FormData()
    form.append('file', file)
    form.append('bizType', 'ATTACHMENT')
    const meta = await api.upload('/files', form, true)
    const fileId = String(meta?.fileId || '')
    if (!fileId) {
      toast(t('kb.attachUploadFailed'))
      return
    }
    attachments.value.push({
      fileId,
      name: String(meta?.name || file.name),
      sizeBytes: Number(meta?.sizeBytes || file.size),
    })
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    uploadingAttachment.value = false
  }
}

function removeAttachment(i: number) {
  attachments.value.splice(i, 1)
}

/** 发送输入框内容 */
async function send() {
  const text = input.value.trim()
  if ((!text && !attachments.value.length) || sending.value || uploadingAttachment.value) return
  const pending = attachments.value.slice()
  input.value = ''
  attachments.value = []
  await submitQuestion(text, pending)
}

/** 提交一条问题：新会话自动创建，9.5 发送消息后订阅任务 SSE 流式接收回答 */
async function submitQuestion(text: string, pending: PendingAttachment[], opts: SubmitOptions = {}) {
  if (sending.value) return
  const seq = activeSeq
  const sceneHint = opts.sceneHint || 'AUTO'
  let userMsg = opts.userMsg
  let assistantMsg = opts.reuseAssistant
  if (assistantMsg) {
    // 澄清后选中场景重发：复用原助手气泡，清掉澄清态与上一次的流状态
    assistantMsg.content = ''
    assistantMsg.id = undefined
    assistantMsg.taskId = undefined
    assistantMsg.citations = []
    assistantMsg.status = 'GENERATING'
    assistantMsg.clarify = undefined
    assistantMsg.stopped = false
    assistantMsg.finishReason = undefined
    assistantMsg.feedback = ''
    assistantMsg.time = ''
    if (userMsg && sceneHint !== 'AUTO') userMsg.sceneHint = sceneHint
  } else {
    userMsg = {
      role: 'user',
      content: text || t('kb.sentAttachments', { count: pending.length }),
      rawContent: text,
      time: now(),
      attachments: pending.length ? pending.map((a) => ({ fileId: a.fileId, name: a.name })) : undefined,
      sceneHint: sceneHint !== 'AUTO' ? sceneHint : undefined,
    }
    messages.value.push(userMsg)
    messages.value.push({ role: 'assistant', content: '', time: '', status: 'GENERATING' })
    assistantMsg = messages.value[messages.value.length - 1] as ChatMessage
  }
  const target = assistantMsg as ChatMessage
  sending.value = true
  await scrollBottom()
  const kbScope = (opts.kbScope ?? selectedKbs.value).slice()
  let createdConvId = ''
  try {
    let cid = conversationId.value
    if (!cid) {
      const createBody: Record<string, any> = {
        title: (text || pending[0]?.name || t('kb.defaultTitle')).slice(0, 30),
        primaryScene: 'AUTO',
      }
      if (kbScope.length) createBody.knowledgeBaseIds = kbScope
      const c = await api.post('/conversations', createBody, true)
      if (seq !== activeSeq) return
      cid = String(c?.conversationId || c?.id || '')
      if (!cid) throw new Error(t('kb.retryLater'))
      conversationId.value = cid
      createdConvId = cid
      rememberActive()
      void loadConversations(true)
    }
    const messageBody: Record<string, any> = {
      content: text,
      sceneHint,
    }
    if (pending.length) messageBody.attachments = pending.map((a) => ({ fileId: a.fileId }))
    if (kbScope.length) messageBody.knowledgeBaseIds = kbScope
    const d = await api.post(`/conversations/${cid}/messages`, messageBody, true)
    if (seq !== activeSeq) return
    const needClarify =
      Boolean(d?.needClarify) || String(d?.status || '').toUpperCase() === 'NEED_CLARIFICATION'
    if (needClarify) {
      // A1 低置信度：后端不写消息、不建任务，这里只在本地面板展示提示与候选，选中后带场景重发
      const question = String(d?.clarifyQuestion || '').trim() || t('kb.clarifyFallback')
      const candidates = Array.isArray(d?.candidates)
        ? d.candidates.map((v: any) => String(v)).filter(Boolean)
        : []
      target.content = question
      target.status = 'CLARIFY'
      target.clarify = { question, candidates, text, attachments: pending.slice(), kbScope: kbScope.slice() }
      target.time = now()
      // 新会话没有任何消息落库，清掉这张空会话，避免历史列表出现空对话
      if (createdConvId) {
        try {
          await api.del(`/conversations/${createdConvId}`, true)
          if (conversationId.value === createdConvId) {
            conversationId.value = ''
            rememberActive()
          }
        } catch {
          /* 清理失败则保留空会话，下次选场景重发仍可复用 */
        }
      }
      return
    }
    const assistantId = String(d?.assistantMessageId || '')
    const taskId = String(d?.taskId || '')
    target.id = assistantId
    target.taskId = taskId
    if (assistantId) {
      await consumeAnswerStream(cid, assistantId, taskId, target, seq)
    } else {
      target.content = t('kb.noAnswer')
      target.status = 'COMPLETED'
      target.time = now()
    }
  } catch (e) {
    if (seq === activeSeq) {
      target.content = t('kb.requestFailedWith', { reason: (e as Error).message || t('kb.retryLater') })
      target.status = 'FAILED'
      target.time = now()
    }
  } finally {
    if (seq === activeSeq) {
      sending.value = false
      await scrollBottom()
    }
    void loadConversations(true)
  }
}

/** 重新回答：仅最后一条助手回答；调用 9.8 复用原提问并重置该条回答（刷新后不重复） */
async function regenerateAnswer(m: ChatMessage, index: number) {
  if (sending.value || !m.id || m.role !== 'assistant') return
  if (index !== messages.value.length - 1 || m.status === 'GENERATING') return
  const seq = activeSeq
  const convId = conversationId.value
  if (!convId) return
  const snapshot = {
    content: m.content,
    time: m.time,
    citations: m.citations ? m.citations.slice() : [],
    status: m.status,
    finishReason: m.finishReason,
    stopped: m.stopped,
    feedback: m.feedback,
  }
  m.content = ''
  m.citations = []
  m.status = 'GENERATING'
  m.finishReason = ''
  m.stopped = false
  m.time = ''
  sending.value = true
  try {
    const d = await regenerateMessage(m.id)
    if (seq !== activeSeq || convId !== conversationId.value) return
    const taskId = String(d?.taskId || '')
    m.taskId = taskId
    await consumeAnswerStream(convId, m.id, taskId, m, seq)
  } catch {
    if (seq === activeSeq && convId === conversationId.value) {
      m.content = snapshot.content
      m.time = snapshot.time
      m.citations = snapshot.citations
      m.status = snapshot.status
      m.finishReason = snapshot.finishReason
      m.stopped = snapshot.stopped
      m.feedback = snapshot.feedback
    }
  } finally {
    if (seq === activeSeq) {
      sending.value = false
      void loadConversations(true)
    }
  }
}

/** A1 澄清：用户点选候选场景后，带该场景重发原问题 */
async function chooseClarifyScene(m: ChatMessage, scene: string) {
  if (sending.value || !m.clarify) return
  const state = m.clarify
  const idx = messages.value.indexOf(m)
  let prevUser: ChatMessage | undefined
  for (let j = idx - 1; j >= 0; j--) {
    if (messages.value[j].role === 'user') {
      prevUser = messages.value[j]
      break
    }
  }
  await submitQuestion(state.text, state.attachments, {
    sceneHint: scene,
    userMsg: prevUser,
    reuseAssistant: m,
    kbScope: state.kbScope,
  })
}

/** 重试某条失败回答：取它前面的用户问题重新提交（请求阶段失败、消息尚未落库时使用） */
async function retryMessage(m: ChatMessage, index: number) {
  if (sending.value || m.status !== 'FAILED') return
  let prev: ChatMessage | undefined
  for (let j = index - 1; j >= 0; j--) {
    if (messages.value[j].role === 'user') {
      prev = messages.value[j]
      break
    }
  }
  if (!prev) {
    toast(t('kb.retryNoQuestion'))
    return
  }
  const text = prev.rawContent ?? ''
  const pending: PendingAttachment[] = (prev.attachments || [])
    .filter((a) => !!a.fileId)
    .map((a) => ({ fileId: a.fileId as string, name: a.name }))
  if (!text && !pending.length) {
    toast(t('kb.retryNoQuestion'))
    return
  }
  await submitQuestion(text, pending, { sceneHint: prev.sceneHint || 'AUTO' })
}

/** 复制回答文本（优先 Clipboard API，非安全上下文降级 execCommand） */
async function copyMessage(m: ChatMessage) {
  const text = m.content
  if (!text) return
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
    } else {
      const ta = document.createElement('textarea')
      ta.value = text
      ta.style.position = 'fixed'
      ta.style.opacity = '0'
      document.body.appendChild(ta)
      ta.select()
      document.execCommand('copy')
      document.body.removeChild(ta)
    }
    toast(t('kb.copied'))
  } catch {
    toast(t('kb.copyFailed'))
  }
}

/** 提交回答反馈：9.7 LIKE / DISLIKE（DISLIKE 需带 reasonCode） */
async function feedback(m: ChatMessage, type: 'LIKE' | 'DISLIKE') {
  if (!m.id) {
    toast(t('kb.feedbackFirst'))
    return
  }
  try {
    const body: Record<string, any> = { feedbackType: type }
    if (type === 'DISLIKE') body.reasonCode = 'OTHER'
    await api.post(`/messages/${m.id}/feedbacks`, body, true)
    m.feedback = type
    toast(t('kb.feedbackSubmitted'))
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

// ------------------------------------------------------------------ 初始化

async function init() {
  await loadKbs()
  await loadConversations(true)
  const queryId = typeof route.query.c === 'string' ? route.query.c : ''
  let stored: string | null = null
  try {
    stored = localStorage.getItem(CONV_STORAGE_KEY)
  } catch {
    /* localStorage 不可用时忽略 */
  }
  // 优先取地址栏会话；否则恢复上次打开的会话；首次进入默认打开最近一条历史
  let target = queryId || (stored === null ? '' : stored)
  if (!target && stored === null && conversations.value.length) {
    target = conversations.value[0].conversationId
  }
  if (target) {
    conversationId.value = target
    rememberActive()
    await backfillScope(target)
    await loadMessages(target)
  } else {
    rememberActive()
  }
}

onMounted(() => {
  void init()
})

onBeforeUnmount(() => {
  window.clearTimeout(searchTimer)
  window.clearTimeout(citeTimer)
  stopLocalStream()
  activeSeq += 1
})
</script>

<template>
  <section class="page active">
    <div class="qa-layout">
      <!-- 左侧：对话历史目录 -->
      <aside class="qa-side">
        <div class="qa-side-head">
          <div class="qa-side-title">{{ t('kb.historyTitle') }}</div>
          <button class="btn btn-primary btn-sm" @click="newChat">＋ {{ t('kb.newChat') }}</button>
        </div>
        <div class="qa-side-search">
          <input
            v-model="convKeyword"
            class="qa-search-input"
            :placeholder="t('kb.searchPh')"
            @input="onSearchInput"
            @keydown.enter.prevent="loadConversations(true)"
          />
        </div>
        <div class="qa-conv-list">
          <div v-if="convLoading && !conversations.length" class="empty-hint" style="padding: 20px 0">
            {{ t('common.loading') }}
          </div>
          <div v-else-if="!conversations.length" class="empty-hint" style="padding: 20px 12px">
            {{ convKeyword.trim() ? t('kb.noMatch') : t('kb.noHistory') }}
          </div>
          <div
            v-for="c in conversations"
            :key="c.conversationId"
            class="qa-conv-item"
            :class="{ active: c.conversationId === conversationId }"
            @click="selectConversation(c.conversationId)"
          >
            <div class="qa-conv-main">
              <div class="qa-conv-title" :title="c.title">{{ c.title || t('kb.untitled') }}</div>
              <div class="qa-conv-preview">{{ c.lastMessagePreview || t('kb.noPreview') }}</div>
              <div class="qa-conv-meta">{{ fmtConvTime(c.updatedAt) }} · {{ t('kb.msgCount', { count: c.messageCount }) }}</div>
            </div>
            <button
              class="qa-conv-del"
              :title="t('kb.deleteConv')"
              :aria-label="t('kb.deleteConv')"
              @click.stop="askDeleteConversation(c)"
            >
              🗑
            </button>
          </div>
          <button
            v-if="conversations.length < convTotal"
            class="btn btn-ghost btn-sm qa-load-more"
            :disabled="convLoading"
            @click="loadMoreConversations"
          >
            {{ convLoading ? t('common.loading') : t('kb.loadMore') }}
          </button>
        </div>
      </aside>

      <!-- 右侧：问答区 -->
      <div class="qa-main">
        <div class="qa-chat-head">
          <div class="qa-chat-title" :title="activeTitle">{{ activeTitle }}</div>
          <div class="qa-scope-picker">
            <button class="btn btn-ghost btn-sm" @click="showKbPicker = !showKbPicker">
              {{ t('kb.scopeLabel') }}{{ kbScopeText }} {{ showKbPicker ? '▴' : '▾' }}
            </button>
            <div v-if="showKbPicker" class="qa-kb-panel">
              <div class="qa-kb-panel-head">{{ t('kb.scopePanelHead') }}</div>
              <div v-if="!kbs.length" class="empty-hint" style="padding: 12px">{{ t('kb.noKbAvailable') }}</div>
              <label v-for="k in kbs" :key="k.kbId" class="qa-kb-row">
                <input type="checkbox" :checked="selectedKbs.includes(k.kbId)" @change="toggleKb(k.kbId)" />
                <span class="qa-kb-name">{{ k.name }}</span>
                <span class="qa-sub">{{ k.kbId }}</span>
              </label>
              <div class="qa-kb-panel-foot">
                <span class="qa-sub">{{ t('kb.availableKbs', { count: kbs.length }) }}</span>
                <div style="flex: 1"></div>
                <button class="btn btn-ghost btn-sm" :disabled="!selectedKbs.length" @click="clearKbs">{{ t('kb.clearSelection') }}</button>
                <button class="btn btn-primary btn-sm" @click="showKbPicker = false">{{ t('kb.done') }}</button>
              </div>
            </div>
          </div>
          <span v-for="kbId in selectedKbs" :key="kbId" class="tag tag-blue qa-kb-chip">
            {{ kbName(kbId) }}
            <span class="qa-remove" :title="t('kb.remove')" @click="toggleKb(kbId)">✕</span>
          </span>
        </div>

        <div ref="scrollEl" class="qa-chat-scroll">
          <div v-if="msgLoading" class="empty-hint" style="padding: 48px 0">{{ t('common.loading') }}</div>
          <template v-else>
            <div v-if="msgPageNum < msgPages" class="qa-load-older-wrap">
              <button class="btn btn-ghost btn-sm" :disabled="loadingOlder" @click="loadOlderMessages">
                {{ loadingOlder ? t('common.loading') : t('kb.loadOlder') }}
              </button>
            </div>
            <div v-if="!messages.length" class="qa-empty">
              <div class="qa-empty-ico">御</div>
              <div class="qa-empty-title">{{ t('kb.emptyHint') }}</div>
              <div class="qa-empty-sub">{{ t('kb.emptySubHint') }}</div>
            </div>

            <div
              v-for="(m, i) in messages"
              :key="m.id || i"
              class="msg"
              :class="m.role === 'user' ? 'user' : 'ai'"
            >
              <div class="msg-avatar">{{ m.role === 'user' ? avatarChar : '御' }}</div>
              <div class="msg-body">
                <div class="msg-bubble qa-msg-bubble">
                  <template v-for="(seg, si) in contentSegments(m)" :key="si">
                    <span
                      v-if="seg.cite !== undefined"
                      class="qa-cite-ref"
                      :title="t('kb.citationJump')"
                      @click="jumpToCitation(i, m, seg.cite)"
                    >[{{ seg.cite }}]</span>
                    <template v-else>{{ seg.text }}</template>
                  </template>
                </div>
                <div v-if="m.clarify?.candidates?.length" class="qa-clarify-actions">
                  <button
                    v-for="scene in m.clarify.candidates"
                    :key="scene"
                    class="btn btn-sm qa-clarify-btn"
                    :disabled="sending"
                    @click="chooseClarifyScene(m, scene)"
                  >
                    {{ sceneLabel(scene) }}
                  </button>
                </div>
                <div v-if="m.stopped && m.content" class="qa-sub qa-stopped-hint">{{ t('kb.stopped') }}</div>
                <div v-if="m.attachments?.length" class="qa-msg-attach">
                  <span v-for="(a, ai) in m.attachments" :key="ai">📎 {{ a.name }}</span>
                </div>
                <div v-if="m.time" class="msg-meta">{{ m.role === 'user' ? t('home.me') : t('app.name') }} · {{ m.time }}</div>
                <div v-if="m.role === 'assistant' && m.citations?.length" class="qa-cites">
                  <div class="qa-sub" style="margin-bottom: 4px">{{ t('kb.citations', { count: m.citations.length }) }}</div>
                  <div
                    v-for="(c, ci) in m.citations"
                    :id="'cite-' + i + '-' + (c.index ?? ci + 1)"
                    :key="ci"
                    class="source-card qa-cite-card"
                    :class="{ 'qa-cite-hit': hitCite === i + '-' + (c.index ?? ci + 1) }"
                  >
                    <div class="src-name">
                      <span class="cite">{{ c.index ?? ci + 1 }}</span>
                      {{ c.documentName || t('kb.document') }}
                    </div>
                    <div class="src-meta">
                      P{{ c.pageNo ?? '—' }}
                      <span v-if="c.sectionPath"> · {{ c.sectionPath }}</span>
                      <span v-if="c.effectiveDate"> · {{ t('kb.effectiveDate', { date: c.effectiveDate }) }}</span>
                    </div>
                    <div style="margin-top: 4px; color: var(--text-2)">{{ c.quote || '' }}</div>
                  </div>
                </div>
                <div
                  v-if="m.role === 'assistant' && m.status !== 'GENERATING'"
                  class="kb-actions"
                  style="margin-top: 8px"
                >
                  <button
                    v-if="m.content"
                    class="btn btn-ghost btn-sm"
                    @click="copyMessage(m)"
                  >
                    {{ t('kb.copy') }}
                  </button>
                  <button
                    v-if="m.id"
                    class="btn btn-ghost btn-sm"
                    :class="{ 'qa-fb-active': m.feedback === 'LIKE' }"
                    :disabled="!!m.feedback"
                    @click="feedback(m, 'LIKE')"
                  >
                    {{ t('kb.helpful') }}
                  </button>
                  <button
                    v-if="m.id"
                    class="btn btn-ghost btn-sm"
                    :class="{ 'qa-fb-active': m.feedback === 'DISLIKE' }"
                    :disabled="!!m.feedback"
                    @click="feedback(m, 'DISLIKE')"
                  >
                    {{ t('kb.notAccurate') }}
                  </button>
                  <button
                    v-if="i === messages.length - 1 && (m.id ? m.status !== 'GENERATING' && m.status !== 'CLARIFY' : m.status === 'FAILED')"
                    class="btn btn-ghost btn-sm"
                    :disabled="sending"
                    @click="m.id ? regenerateAnswer(m, i) : retryMessage(m, i)"
                  >
                    {{ m.id ? t('kb.regenerate') : t('kb.retry') }}
                  </button>
                  <span v-if="m.feedback" class="qa-sub qa-fb-state">{{ t('kb.feedbackDone') }}</span>
                </div>
              </div>
            </div>
          </template>
        </div>

        <div class="chat-input-bar qa-input-bar">
          <div v-if="attachments.length || uploadingAttachment" class="qa-attach-bar">
            <span v-for="(a, i) in attachments" :key="a.fileId" class="tag tag-gray qa-attach-chip">
              📎 {{ a.name }}
              <span class="qa-remove" :title="t('kb.removeAttach')" @click="removeAttachment(i)">✕</span>
            </span>
            <span v-if="uploadingAttachment" class="qa-sub">{{ t('kb.uploadingAttach') }}</span>
          </div>
          <div class="chat-input-inner">
            <input ref="attachInput" type="file" style="display: none" @change="onAttachChange" />
            <button
              class="tool-btn"
              :title="t('kb.addAttachTitle')"
              :disabled="uploadingAttachment || sending"
              @click="attachInput?.click()"
            >
              📎
            </button>
            <textarea
              ref="inputEl"
              v-model="input"
              class="chat-input"
              :placeholder="t('kb.inputPh')"
              rows="1"
              @keydown.enter.exact.prevent="send"
            ></textarea>
            <button
              v-if="sending"
              class="send-btn qa-stop-btn"
              :title="t('kb.stop')"
              :aria-label="t('kb.stop')"
              @click="stopGenerating"
            >
              ■
            </button>
            <button
              v-else
              class="send-btn"
              :disabled="uploadingAttachment || (!input.trim() && !attachments.length)"
              @click="send"
            >
              ➤
            </button>
          </div>
        </div>
      </div>
    </div>

    <ConfirmDialog
      :open="!!deleteTarget"
      :title="t('kb.deleteConv')"
      :message="t('kb.deleteConvConfirm', { title: deleteTarget?.title || t('kb.untitled') })"
      :confirm-text="t('common.delete')"
      danger
      @confirm="confirmDeleteConversation"
      @cancel="cancelDeleteConversation"
    />
  </section>
</template>

<style scoped>
.qa-layout {
  display: grid;
  grid-template-columns: 272px minmax(0, 1fr);
  gap: 16px;
  height: calc(100vh - 56px - 48px);
  min-height: 480px;
}

/* 左侧历史目录 */
.qa-side {
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: var(--card);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  box-shadow: var(--shadow);
  overflow: hidden;
}
.qa-side-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 12px 12px 10px;
  border-bottom: 1px solid var(--border);
}
.qa-side-title {
  font-size:calc(13.5px * var(--fs, 1));
  font-weight: 600;
}
.qa-side-search {
  padding: 10px 12px 6px;
}
.qa-search-input {
  width: 100%;
  height: 32px;
  border: 1px solid var(--border);
  border-radius: 8px;
  padding: 0 10px;
  font-size:calc(12.5px * var(--fs, 1));
  background: var(--card);
  outline: none;
}
.qa-search-input:focus {
  border-color: var(--primary);
}
.qa-conv-list {
  flex: 1;
  overflow-y: auto;
  padding: 4px 8px 10px;
}
.qa-conv-item {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 10px 8px 10px 12px;
  border-radius: 8px;
  border-left: 3px solid transparent;
  cursor: pointer;
  transition: background 0.15s;
  margin-bottom: 2px;
}
.qa-conv-item:hover {
  background: var(--surface-soft);
}
.qa-conv-item.active {
  background: var(--primary-light);
  border-left-color: var(--primary);
}
.qa-conv-main {
  flex: 1;
  min-width: 0;
}
.qa-conv-title {
  font-size:calc(13px * var(--fs, 1));
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.qa-conv-preview {
  margin-top: 3px;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.qa-conv-meta {
  margin-top: 3px;
  font-size:calc(11px * var(--fs, 1));
  color: var(--text-3);
}
.qa-conv-del {
  flex-shrink: 0;
  border: none;
  background: transparent;
  cursor: pointer;
  font-size:calc(12px * var(--fs, 1));
  line-height: 1;
  padding: 4px;
  border-radius: 6px;
  opacity: 0;
  transition: opacity 0.15s, background 0.15s;
}
.qa-conv-item:hover .qa-conv-del,
.qa-conv-item.active .qa-conv-del {
  opacity: 0.6;
}
.qa-conv-del:hover {
  opacity: 1 !important;
  background: var(--red-bg);
}
.qa-load-more {
  display: flex;
  margin: 8px auto 0;
}

/* 右侧问答区 */
.qa-main {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  background: var(--card);
  border: 1px solid var(--border);
  border-radius: var(--radius);
  box-shadow: var(--shadow);
  overflow: hidden;
}
.qa-chat-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 10px 20px;
  border-bottom: 1px solid var(--border);
  position: relative;
  z-index: 20;
}
.qa-chat-title {
  flex: 1 1 160px;
  min-width: 0;
  font-size:calc(14.5px * var(--fs, 1));
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.qa-scope-picker {
  position: relative;
  margin-left: auto;
}
.qa-kb-panel {
  position: absolute;
  top: 38px;
  left: auto;
  right: 0;
  width: 360px;
  max-width: 78vw;
  max-height: 340px;
  overflow-y: auto;
  background: var(--card);
  border: 1px solid var(--border);
  border-radius: 10px;
  box-shadow: 0 10px 28px rgba(15, 23, 42, 0.14);
  z-index: 60;
  text-align: left;
}
.qa-kb-panel-head {
  padding: 10px 12px;
  font-size:calc(12px * var(--fs, 1));
  color: var(--text-2);
  border-bottom: 1px solid var(--border);
  line-height:calc(1.6 * var(--lh, 1));
}
.qa-kb-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  cursor: pointer;
  border-bottom: 1px solid var(--line-muted);
  font-size:calc(13px * var(--fs, 1));
}
.qa-kb-row:hover {
  background: var(--surface-soft);
}
.qa-kb-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.qa-kb-panel-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-top: 1px solid var(--border);
  background: var(--card);
  position: sticky;
  bottom: 0;
}
.qa-kb-chip {
  gap: 4px;
}
.qa-remove {
  cursor: pointer;
  font-size:calc(10px * var(--fs, 1));
  opacity: 0.65;
}
.qa-remove:hover {
  opacity: 1;
}
.qa-sub {
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-3);
}
.qa-chat-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 20px 24px;
}
.qa-load-older-wrap {
  display: flex;
  justify-content: center;
  margin-bottom: 14px;
}
.qa-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 72px 16px;
  text-align: center;
}
.qa-empty-ico {
  width: 48px;
  height: 48px;
  border-radius: 14px;
  background: linear-gradient(135deg, var(--primary), var(--logo-accent, #60a5fa));
  color: var(--text-inverse);
  display: flex;
  align-items: center;
  justify-content: center;
  font-size:calc(22px * var(--fs, 1));
  font-weight: 600;
  box-shadow: 0 6px 16px rgba(var(--primary-rgb), 0.28);
  margin-bottom: 4px;
}
.qa-empty-title {
  font-size:calc(14px * var(--fs, 1));
  color: var(--text-2);
  font-weight: 500;
}
.qa-empty-sub {
  font-size:calc(12px * var(--fs, 1));
  color: var(--text-3);
}
.qa-msg-bubble {
  white-space: pre-wrap;
}
.qa-cite-ref {
  color: var(--primary);
  font-weight: 600;
  cursor: pointer;
  padding: 0 1px;
  border-radius: 3px;
}
.qa-cite-ref:hover {
  text-decoration: underline;
  background: var(--primary-light);
}
.qa-stopped-hint {
  margin-top: 4px;
}
.qa-clarify-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 8px;
}
.qa-clarify-btn {
  border: 1px solid var(--primary);
  color: var(--primary);
  background: var(--card);
}
.qa-clarify-btn:hover:not(:disabled) {
  background: var(--primary-light);
}
.qa-cite-card {
  transition: box-shadow 0.2s, background 0.2s;
}
.qa-cite-hit {
  background: var(--primary-light);
  box-shadow: 0 0 0 2px var(--primary);
}
.qa-msg-attach {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 4px;
  font-size:calc(11.5px * var(--fs, 1));
  color: var(--text-2);
}
.qa-cites {
  margin-top: 8px;
  text-align: left;
}
.qa-fb-active {
  border-color: var(--primary) !important;
  color: var(--primary) !important;
  background: var(--primary-light) !important;
}
.qa-fb-state {
  align-self: center;
}
.qa-input-bar {
  padding: 12px 24px;
}
.qa-attach-bar {
  max-width: 860px;
  margin: 0 auto 8px;
  display: flex;
  gap: 6px;
  align-items: center;
  flex-wrap: wrap;
}
.qa-attach-chip {
  gap: 4px;
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.chat-input-inner .tool-btn {
  width: 40px;
  height: 44px;
  flex-shrink: 0;
  border: 1px solid var(--border);
  border-radius: 12px;
  background: var(--card);
  font-size:calc(16px * var(--fs, 1));
}
.chat-input-inner .tool-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.qa-stop-btn {
  background: var(--red);
  font-size:calc(14px * var(--fs, 1));
}
.qa-stop-btn:hover {
  background: var(--red);
  filter: brightness(0.94);
}

@media (max-width: 900px) {
  .qa-layout {
    grid-template-columns: 1fr;
    height: auto;
    min-height: 0;
  }
  .qa-side {
    max-height: 240px;
  }
  .qa-main {
    height: calc(100vh - 56px - 48px);
    min-height: 420px;
  }
}
</style>
