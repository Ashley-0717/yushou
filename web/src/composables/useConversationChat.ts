import { computed, ref } from 'vue'
import { t } from '../i18n'
import { toast } from './useToast'
import { formatLocalTime } from '../utils/time'
import { streamTask } from '../api/taskStream'
import {
  cancelTask,
  createConversation,
  deleteConversation,
  getConversation,
  listConversations,
  listMessages,
  regenerateMessage,
  sendMessage,
  submitFeedback,
  type CitationView,
  type ConversationSummary,
  type FeedbackType,
  type ServerMessage,
} from '../api/conversation'

/** 首页气泡模型：messageId 为空表示乐观消息（POST 尚未返回） */
export interface ChatMessage {
  /** 列表 v-for key：乐观阶段用 local-*，拿到服务端 messageId 后替换为 messageId */
  key: string
  messageId: string
  role: 'user' | 'assistant'
  content: string
  /** 服务端消息状态：GENERATING / COMPLETED / FAILED；乐观用户消息为 COMPLETED */
  status: string
  /** 本地时区 yyyy-MM-dd HH:mm；空串不显示 */
  time: string
  citations: CitationView[]
  taskId: string
  feedback: { feedbackType: string; reasonCode?: string }
  /** FAILED 时给用户看的提示（error.userTip） */
  errorTip: string
  finishReason: string
  /** A1 总调度低置信度澄清：提示问题与候选场景（仅本地展示，不落库） */
  clarify?: ClarifyState
}

/** A1 澄清态：选中候选后带 sceneHint 重发原提问 */
export interface ClarifyState {
  question: string
  candidates: string[]
  text: string
}

export type SendOutcome = 'ok' | 'failed' | 'stale' | 'busy'

const STORAGE_KEY = 'yushou_home_conversation'
/** 9.6 每页条数（9.6 允许 1~100） */
const PAGE_SIZE = 30
/** 历史下拉每页条数 */
const HISTORY_PAGE_SIZE = 20
/** SSE 断线/停止后回查 9.6 的兜底轮询间隔与上限：2s × 90 = 3 分钟 */
const POLL_INTERVAL_MS = 2000
const POLL_MAX_ATTEMPTS = 90

function hhmm(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${pad(d.getHours())}:${pad(d.getMinutes())}`
}

function errorCodeOf(e: unknown): string {
  const err = e as { errorCode?: string; response?: { data?: { errorCode?: string } } } | null
  return err?.errorCode || err?.response?.data?.errorCode || ''
}

function failureTip(m: Pick<ServerMessage, 'status' | 'finishReason' | 'error'>): string {
  if (m.status !== 'FAILED') return ''
  if ('CANCELLED' === m.finishReason) return m.error?.userTip || ''
  return m.error?.userTip || t('home.answerFailed')
}

function toChatMessage(m: ServerMessage): ChatMessage {
  return {
    key: m.messageId,
    messageId: m.messageId,
    role: m.role === 'USER' ? 'user' : 'assistant',
    content: m.content || '',
    status: m.status || '',
    time: formatLocalTime(m.createdAt),
    citations: Array.isArray(m.citations) ? m.citations : [],
    taskId: m.taskId || '',
    feedback: m.feedback?.feedbackType
      ? { feedbackType: m.feedback.feedbackType, reasonCode: m.feedback.reasonCode }
      : { feedbackType: '' },
    errorTip: failureTip(m),
    finishReason: m.finishReason || '',
  }
}

export function useConversationChat() {
  const conversationId = ref<string>(localStorage.getItem(STORAGE_KEY) || '')
  const messages = ref<ChatMessage[]>([])
  const generating = ref(false)
  const sending = ref(false)
  const initializing = ref(false)
  const loadingOlder = ref(false)
  const hasMore = ref(false)
  const pageNum = ref(1)
  const total = ref(0)
  const conversations = ref<ConversationSummary[]>([])
  const historyOpen = ref(false)
  const activeMessageId = ref('')

  /** 按钮/输入区统一用「是否在等回答」判断 */
  const streaming = computed(() => sending.value || generating.value)

  /**
   * 仅会话最后一条消息是助手回答时可「重新回答」：
   * 已经出现新的用户提问（或后续回答）后，前面的问题不再提供重新回答入口。
   */
  const retryableKey = computed(() => {
    const list = messages.value
    const last = list[list.length - 1]
    return last && last.role === 'assistant' && last.status !== 'CLARIFY' ? last.key : ''
  })

  /** 切换会话/新对话/卸载时自增：旧流、旧请求的后续回调全部丢弃 */
  let activeGeneration = 0
  let activeAbort: AbortController | null = null

  function busy(): boolean {
    return sending.value || generating.value
  }

  function patchMessage(messageId: string, gen: number, fn: (m: ChatMessage) => void) {
    if (gen !== activeGeneration || !messageId) return
    const target = messages.value.find(m => m.messageId === messageId)
    if (target) fn(target)
  }

  /** 回查 9.6 把指定消息同步到服务端状态；返回是否已到终态 */
  async function syncMessage(messageId: string, gen: number): Promise<boolean> {
    const cid = conversationId.value
    if (!cid || !messageId) return true
    const res = await listMessages(cid, { pageNum: 1, pageSize: PAGE_SIZE, sortOrder: 'DESC' })
    if (gen !== activeGeneration) return true
    const server = (Array.isArray(res?.list) ? res.list : []).find(x => x.messageId === messageId)
    if (!server) return false
    patchMessage(messageId, gen, m => {
      if (server.content) m.content = server.content
      if (server.status) m.status = server.status
      if (Array.isArray(server.citations)) m.citations = server.citations
      if (server.finishReason) m.finishReason = server.finishReason
      m.errorTip = failureTip(server)
      if (server.feedback?.feedbackType) {
        m.feedback = { feedbackType: server.feedback.feedbackType, reasonCode: server.feedback.reasonCode }
      }
    })
    return !!server.status && server.status !== 'GENERATING'
  }

  /** SSE 断线/无终态事件时轮询 9.6 直到消息终态或超时 */
  async function pollMessage(messageId: string, gen: number): Promise<boolean> {
    for (let i = 0; i < POLL_MAX_ATTEMPTS; i++) {
      if (gen !== activeGeneration) return true
      const finished = await syncMessage(messageId, gen).catch(() => false)
      if (finished) return true
      await new Promise<void>(resolve => window.setTimeout(resolve, POLL_INTERVAL_MS))
    }
    return false
  }

  /** 跟随一条助手消息直到终态：SSE 优先，断线/无终态事件回查 9.6 兜底 */
  async function followAnswer(messageId: string, taskId: string, gen: number) {
    generating.value = true
    activeMessageId.value = messageId
    let terminal = false
    const abort = new AbortController()
    activeAbort = abort
    try {
      if (taskId) {
        await streamTask(
          taskId,
          {
            onEvent: (event, data) => {
              if (gen !== activeGeneration) return
              if (event === 'message.delta') {
                const delta = typeof data?.delta === 'string' ? data.delta : ''
                if (delta) patchMessage(messageId, gen, m => { m.content += delta })
              } else if (event === 'message.completed') {
                terminal = true
                patchMessage(messageId, gen, m => {
                  if (typeof data?.content === 'string' && data.content) m.content = data.content
                  if (Array.isArray(data?.citations)) m.citations = data.citations
                  m.status = 'COMPLETED'
                  m.finishReason = typeof data?.finishReason === 'string' && data.finishReason ? data.finishReason : 'STOP'
                  m.errorTip = ''
                  m.time = hhmm(new Date())
                })
              } else if (event === 'task.failed') {
                terminal = true
                patchMessage(messageId, gen, m => {
                  m.status = 'FAILED'
                  m.errorTip = (typeof data?.userTip === 'string' && data.userTip) || t('home.answerFailed')
                  m.time = hhmm(new Date())
                })
              } else if (event === 'task.completed') {
                terminal = true
              }
            },
          },
          abort.signal,
        )
      }
      if (!terminal && gen === activeGeneration) {
        const synced = await syncMessage(messageId, gen).catch(() => false)
        if (!synced) await pollMessage(messageId, gen)
      }
    } catch {
      // 主动 abort（停止生成/切会话）不兜底；其余异常（网络、401 等）回查为准
      if (gen === activeGeneration && !abort.signal.aborted) {
        const synced = await syncMessage(messageId, gen).catch(() => false)
        if (!synced) await pollMessage(messageId, gen)
      }
    } finally {
      if (gen === activeGeneration) {
        generating.value = false
        activeMessageId.value = ''
        activeAbort = null
      }
    }
  }

  /** 加载某个会话最近一页消息（9.6 DESC → reverse 成正序展示）；若尾部助手消息仍在生成则续跟 */
  async function loadLatest(cid: string) {
    const res = await listMessages(cid, { pageNum: 1, pageSize: PAGE_SIZE, sortOrder: 'DESC' })
    if (cid !== conversationId.value) return
    const raw = Array.isArray(res?.list) ? res.list : []
    messages.value = raw.slice().reverse().map(toChatMessage)
    pageNum.value = 1
    total.value = res?.total ?? messages.value.length
    hasMore.value = messages.value.length < total.value
    const last = messages.value[messages.value.length - 1]
    if (last && last.role === 'assistant' && last.status === 'GENERATING' && last.taskId) {
      const gen = activeGeneration
      void followAnswer(last.messageId, last.taskId, gen)
    }
  }

  async function refreshHistory() {
    try {
      const res = await listConversations({ pageNum: 1, pageSize: HISTORY_PAGE_SIZE }, true)
      conversations.value = Array.isArray(res?.list) ? res.list : []
    } catch {
      /* 静默：保留上次列表 */
    }
  }

  /** 页面挂载时调用一次：拉历史下拉 + 恢复上次会话（刷新后保留历史） */
  async function init() {
    initializing.value = true
    try {
      void refreshHistory()
      const saved = (localStorage.getItem(STORAGE_KEY) || '').trim()
      if (!saved) return
      try {
        await getConversation(saved, true)
        conversationId.value = saved
        await loadLatest(saved)
      } catch {
        localStorage.removeItem(STORAGE_KEY)
        conversationId.value = ''
        messages.value = []
      }
    } finally {
      initializing.value = false
    }
  }

  /**
   * 发送一条文本：无会话时先 9.1 建会话（懒创建，避免首页每次进来都多一条空会话）。
   * A1 总调度拿不准时返回澄清（不落库）：保留本次气泡并展示候选，用户选中后带 sceneHint 重发。
   * echoUser=false 用于「重新回答」旧路径；reuseUser/reuseAssistant 用于澄清后重发复用原气泡。
   */
  async function send(
    text: string,
    options: { echoUser?: boolean; sceneHint?: string; reuseUser?: ChatMessage; reuseAssistant?: ChatMessage } = {},
  ): Promise<SendOutcome> {
    const content = (text || '').trim()
    if (!content || busy()) return 'busy'
    sending.value = true
    const gen = ++activeGeneration
    let userMsg: ChatMessage | null = null
    let assistantMsg: ChatMessage
    const prevClarify = options.reuseAssistant?.clarify
    if (options.reuseAssistant) {
      // A1 澄清后重发：复用原助手气泡（保留提问所在位置），清掉澄清态与上一次流状态
      assistantMsg = options.reuseAssistant
      userMsg = options.reuseUser ?? null
      assistantMsg.content = ''
      assistantMsg.status = 'GENERATING'
      assistantMsg.clarify = undefined
      assistantMsg.time = ''
      assistantMsg.citations = []
      assistantMsg.taskId = ''
      assistantMsg.errorTip = ''
      assistantMsg.finishReason = ''
      assistantMsg.feedback = { feedbackType: '' }
    } else {
      assistantMsg = {
        key: `local-assistant-${gen}`,
        messageId: '',
        role: 'assistant',
        content: '',
        status: 'GENERATING',
        time: '',
        citations: [],
        taskId: '',
        feedback: { feedbackType: '' },
        errorTip: '',
        finishReason: '',
      }
    }
    try {
      let cid = conversationId.value
      let createdCid = ''
      if (!cid) {
        // 用首条提问截取标题（≤30 字），避免历史列表里多条会话都叫「新对话」
        const created = await createConversation({ title: content.slice(0, 30) })
        cid = created.conversationId
        createdCid = cid
        if (gen === activeGeneration) {
          conversationId.value = cid
          localStorage.setItem(STORAGE_KEY, cid)
        }
      }
      // 生成/发送中点「新对话」或切走会话：本次提问仍在后台完成，之后可在历史里找到
      if (gen === activeGeneration && !options.reuseAssistant) {
        if (options.echoUser !== false) {
          userMsg = {
            key: `local-user-${gen}`,
            messageId: '',
            role: 'user',
            content,
            status: 'COMPLETED',
            time: hhmm(new Date()),
            citations: [],
            taskId: '',
            feedback: { feedbackType: '' },
            errorTip: '',
            finishReason: 'STOP',
          }
          messages.value.push(userMsg)
        }
        messages.value.push(assistantMsg)
      }
      const res = await sendMessage(cid, content, options.sceneHint)
      if (gen !== activeGeneration) {
        void refreshHistory()
        return 'stale'
      }
      const needClarify =
        Boolean(res?.needClarify) || String(res?.status || '').toUpperCase() === 'NEED_CLARIFICATION'
      if (needClarify) {
        // A1 低置信度：后端不写消息、不建任务，这里只在本地面板展示提示与候选，选中后带场景重发
        const question = String(res?.clarifyQuestion || '').trim() || t('kb.clarifyFallback')
        const candidates = Array.isArray(res?.candidates)
          ? res.candidates.map((v: any) => String(v)).filter(Boolean)
          : []
        assistantMsg.content = question
        assistantMsg.status = 'CLARIFY'
        assistantMsg.clarify = { question, candidates, text: content }
        assistantMsg.time = hhmm(new Date())
        if (createdCid) {
          // 新会话没有任何消息落库，清掉这张空会话，避免历史列表出现空对话；重发时重新建会话
          try {
            await deleteConversation(createdCid)
          } catch {
            /* 清理失败则保留空会话，下次选场景重发仍可复用 */
          }
          if (gen === activeGeneration && conversationId.value === createdCid) {
            conversationId.value = ''
            localStorage.removeItem(STORAGE_KEY)
          }
        }
        void refreshHistory()
        return 'ok'
      }
      if (userMsg) {
        userMsg.messageId = res.userMessageId
        userMsg.key = res.userMessageId
      }
      assistantMsg.messageId = res.assistantMessageId
      assistantMsg.key = res.assistantMessageId
      assistantMsg.taskId = res.taskId
      sending.value = false
      await followAnswer(res.assistantMessageId, res.taskId, gen)
      void refreshHistory()
      return 'ok'
    } catch {
      if (gen !== activeGeneration) return 'stale'
      if (prevClarify) {
        // 澄清后重发失败：恢复原澄清气泡，用户可再次选场景重试
        assistantMsg.content = prevClarify.question
        assistantMsg.status = 'CLARIFY'
        assistantMsg.clarify = prevClarify
        assistantMsg.time = hhmm(new Date())
      } else {
        messages.value = messages.value.filter(m => m !== userMsg && m !== assistantMsg)
      }
      return 'failed'
    } finally {
      if (gen === activeGeneration) sending.value = false
    }
  }

  /** A1 澄清：用户点选候选场景后，带该场景重发原问题（复用原气泡） */
  async function chooseClarify(message: ChatMessage, scene: string): Promise<SendOutcome> {
    const state = message?.clarify
    if (!state || !scene || busy()) return 'busy'
    const idx = messages.value.indexOf(message)
    let userMsg: ChatMessage | undefined
    for (let j = idx - 1; j >= 0; j--) {
      if (messages.value[j].role === 'user') {
        userMsg = messages.value[j]
        break
      }
    }
    return send(state.text, { sceneHint: scene, reuseUser: userMsg, reuseAssistant: message })
  }

  /**
   * 13.7 停止生成：先静默调任务流转接口，再中止本地流并即时收尾；1s 后回查确认。
   * 若任务刚好结束（A0430）：不弹错、不标记“已停止”，直接以服务端终态为准。
   */
  async function stop() {
    const target = [...messages.value].reverse().find(m => m.role === 'assistant' && m.status === 'GENERATING')
    if (!target) return
    const gen = activeGeneration
    let conflict = false
    if (target.taskId) {
      try {
        await cancelTask(target.taskId, true)
      } catch (e) {
        conflict = errorCodeOf(e) === 'A0430'
      }
    }
    if (gen !== activeGeneration) return
    activeAbort?.abort()
    activeAbort = null
    // 等待取消响应期间 SSE 可能已收到完成/失败终态
    const finishedByStream = target.status !== 'GENERATING'
    generating.value = false
    activeMessageId.value = ''
    if (!conflict && !finishedByStream) {
      patchMessage(target.messageId, gen, m => {
        m.status = 'FAILED'
        m.errorTip = t('home.stopped')
        m.finishReason = 'CANCELLED'
      })
    }
    if (target.messageId) {
      const syncWhenIdle = async () => {
        if (gen !== activeGeneration) return
        const done = await syncMessage(target.messageId, gen).catch(() => false)
        if (!done && gen === activeGeneration) void pollMessage(target.messageId, gen)
      }
      if (conflict) {
        void syncWhenIdle()
      } else {
        window.setTimeout(() => void syncWhenIdle(), 1000)
      }
    }
  }

  /**
   * 重新回答：仅会话最后一条助手回答可用。
   * 调用 9.8 复用原提问并重置该条回答（messageId 不变），刷新后不会出现重复问答。
   */
  async function retry(message: ChatMessage): Promise<SendOutcome> {
    if (!message || message.role !== 'assistant') return 'failed'
    if (busy()) return 'busy'
    if (message.key !== retryableKey.value) return 'failed'
    if (message.status === 'GENERATING' || message.status === 'CLARIFY' || !message.messageId) return 'failed'
    const gen = ++activeGeneration
    const snapshot = {
      content: message.content,
      status: message.status,
      time: message.time,
      citations: message.citations.slice(),
      taskId: message.taskId,
      feedback: { ...message.feedback },
      errorTip: message.errorTip,
      finishReason: message.finishReason,
    }
    message.content = ''
    message.status = 'GENERATING'
    message.time = ''
    message.citations = []
    message.taskId = ''
    message.feedback = { feedbackType: '' }
    message.errorTip = ''
    message.finishReason = ''
    sending.value = true
    try {
      const res = await regenerateMessage(message.messageId)
      if (gen !== activeGeneration) return 'stale'
      message.taskId = res.taskId
      sending.value = false
      await followAnswer(message.messageId, res.taskId, gen)
      void refreshHistory()
      return 'ok'
    } catch {
      if (gen === activeGeneration) {
        message.content = snapshot.content
        message.status = snapshot.status
        message.time = snapshot.time
        message.citations = snapshot.citations
        message.taskId = snapshot.taskId
        message.feedback = snapshot.feedback
        message.errorTip = snapshot.errorTip
        message.finishReason = snapshot.finishReason
      }
      return 'failed'
    } finally {
      if (gen === activeGeneration) sending.value = false
    }
  }

  /** 9.7 反馈：已赞再点赞不重复提交；点踩默认 reasonCode=OTHER（9.7 要求 DISLIKE 必填 reasonCode） */
  async function feedback(message: ChatMessage, type: FeedbackType) {
    if (!message?.messageId || message.status === 'GENERATING') return
    if (message.feedback.feedbackType === type) return
    try {
      const res = type === 'DISLIKE'
        ? await submitFeedback(message.messageId, { feedbackType: type, reasonCode: 'OTHER' })
        : await submitFeedback(message.messageId, { feedbackType: type })
      message.feedback = { feedbackType: res.feedbackType || type }
      toast(t('home.feedbackThanks'))
    } catch {
      /* 拦截器已提示 */
    }
  }

  /** 向上加载更早消息（9.6 下一页，插到列表头部并去重） */
  async function loadOlder() {
    if (loadingOlder.value || !hasMore.value) return
    const cid = conversationId.value
    if (!cid) return
    loadingOlder.value = true
    const gen = activeGeneration
    try {
      const next = pageNum.value + 1
      const res = await listMessages(cid, { pageNum: next, pageSize: PAGE_SIZE, sortOrder: 'DESC' })
      if (gen !== activeGeneration || cid !== conversationId.value) return
      const existing = new Set(messages.value.map(m => m.key))
      const older = (Array.isArray(res?.list) ? res.list : [])
        .slice()
        .reverse()
        .map(toChatMessage)
        .filter(m => !existing.has(m.key))
      messages.value = [...older, ...messages.value]
      pageNum.value = next
      total.value = res?.total ?? total.value
      hasMore.value = older.length > 0 && pageNum.value * PAGE_SIZE < total.value
    } catch {
      /* 拦截器已提示 */
    } finally {
      loadingOlder.value = false
    }
  }

  /** 新对话：只切换上下文，不删除任何历史会话 */
  function newConversation() {
    activeGeneration++
    activeAbort?.abort()
    activeAbort = null
    generating.value = false
    sending.value = false
    activeMessageId.value = ''
    conversationId.value = ''
    localStorage.removeItem(STORAGE_KEY)
    messages.value = []
    pageNum.value = 1
    total.value = 0
    hasMore.value = false
    historyOpen.value = false
  }

  async function openConversation(cid: string) {
    if (!cid) return
    historyOpen.value = false
    if (cid === conversationId.value) return
    activeGeneration++
    activeAbort?.abort()
    activeAbort = null
    generating.value = false
    sending.value = false
    activeMessageId.value = ''
    conversationId.value = cid
    localStorage.setItem(STORAGE_KEY, cid)
    messages.value = []
    pageNum.value = 1
    total.value = 0
    hasMore.value = false
    try {
      await loadLatest(cid)
    } catch {
      /* 会话已被删除/无权限：拦截器已提示，保留空列表 */
    }
  }

  /** 9.4 删除历史会话；删的是当前会话则回到新对话 */
  async function removeConversation(cid: string) {
    if (!cid) return
    try {
      await deleteConversation(cid)
      if (cid === conversationId.value) newConversation()
      toast(t('home.deleted'))
      void refreshHistory()
    } catch {
      /* 拦截器已提示 */
    }
  }

  function toggleHistory() {
    historyOpen.value = !historyOpen.value
    if (historyOpen.value) void refreshHistory()
  }

  function closeHistory() {
    historyOpen.value = false
  }

  /** 卸载时中止流并让所有在途回调失效 */
  function dispose() {
    activeGeneration++
    activeAbort?.abort()
    activeAbort = null
    generating.value = false
    sending.value = false
  }

  return {
    conversationId,
    messages,
    streaming,
    generating,
    retryableKey,
    sending,
    initializing,
    loadingOlder,
    hasMore,
    total,
    conversations,
    historyOpen,
    activeMessageId,
    init,
    refreshHistory,
    send,
    chooseClarify,
    stop,
    retry,
    feedback,
    loadOlder,
    newConversation,
    openConversation,
    removeConversation,
    toggleHistory,
    closeHistory,
    dispose,
  }
}
