<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { api } from '../api/http'
import { t } from '../i18n'

interface KbOption {
  kbId: string
  name: string
}
interface PendingAttachment {
  fileId: string
  name: string
  sizeBytes: number
}
interface ConversationItem {
  conversationId: string
  title: string
  messageCount: number
  lastMessagePreview: string
  updatedAt: string
}
interface ChatMessage {
  id?: string
  role: 'user' | 'assistant'
  content: string
  time: string
  attachments?: string[]
  citations?: any[]
  status?: string
  feedback?: string
}

const CONV_STORAGE_KEY = 'yushou_kb_active_conversation'
const CONV_PAGE_SIZE = 30

const route = useRoute()
const router = useRouter()
const avatarChar = (localStorage.getItem('yushou_user') || '我').slice(0, 1)

const input = ref('')
const sending = ref(false)
const conversationId = ref('')
const messages = ref<ChatMessage[]>([])
const msgLoading = ref(false)
const scrollEl = ref<HTMLElement | null>(null)
const inputEl = ref<HTMLTextAreaElement | null>(null)

// 左侧对话历史
const conversations = ref<ConversationItem[]>([])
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

/** 会话切换 / 新建对话时递增，使旧的轮询与发送回调自动失效，避免写错会话 */
let activeSeq = 0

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
  if (m.status === 'FAILED') return t('kb.answerFailed')
  if (m.status === 'GENERATING') return t('kb.thinking')
  return t('kb.noAnswer')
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

// ------------------------------------------------------------------ 会话消息（右侧）

function mapServerMessage(raw: any): ChatMessage {
  const role = String(raw?.role || '').toUpperCase() === 'USER' ? 'user' : 'assistant'
  const attachments = Array.isArray(raw?.attachments)
    ? raw.attachments.map((a: any) => String(a?.name || a?.fileName || a?.fileId || '')).filter(Boolean)
    : []
  const status = String(raw?.status || '').toUpperCase()
  const errObj = raw?.error && typeof raw.error === 'object' ? raw.error : null
  const error = errObj ? String(errObj.message || errObj.userTip || '') : ''
  let content = typeof raw?.content === 'string' ? raw.content : ''
  if (role === 'user' && !content && attachments.length) {
    content = t('kb.sentAttachments', { count: attachments.length })
  }
  if (role === 'assistant' && ['FAILED', 'ERROR'].includes(status) && !content) {
    content = error || t('kb.answerFailed')
  }
  return {
    id: String(raw?.messageId || ''),
    role,
    content,
    time: fmtTime(raw?.createdAt),
    attachments: attachments.length ? attachments : undefined,
    citations: Array.isArray(raw?.citations) ? raw.citations : [],
    status,
    feedback: String(raw?.feedback?.feedbackType || ''),
  }
}

/** 9.6 会话消息列表：按时间正序分页拉全量历史 */
async function fetchAllMessages(convId: string): Promise<ChatMessage[]> {
  const pageSize = 100
  let pageNum = 1
  const all: ChatMessage[] = []
  for (;;) {
    const page = await api.get(`/conversations/${convId}/messages`, { pageNum, pageSize, sortOrder: 'ASC' })
    const list = page?.list || []
    for (const item of list) all.push(mapServerMessage(item))
    const pages = Number(page?.pages || 0)
    if (!list.length || pageNum >= pages) break
    pageNum += 1
  }
  return all
}

/** 轮询异步生成的助手回答；切换会话后自动停止写入 */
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
      const errObj = raw.error && typeof raw.error === 'object' ? raw.error : null
      const errMsg = errObj ? String(errObj.message || errObj.userTip || '') : ''
      if (['FAILED', 'ERROR'].includes(status)) {
        target.content = errMsg || content || t('kb.answerFailed')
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

/** 载入会话消息；若最后一条仍在生成中则自动续上轮询 */
async function loadMessages(convId: string) {
  const seq = ++activeSeq
  msgLoading.value = true
  try {
    const list = await fetchAllMessages(convId)
    if (seq !== activeSeq || convId !== conversationId.value) return
    messages.value = list
    msgLoading.value = false
    await scrollBottom()
    const last = messages.value[messages.value.length - 1]
    if (last && last.role === 'assistant' && last.status === 'GENERATING' && last.id) {
      sending.value = true
      void pollAnswer(convId, last.id, last, seq).finally(() => {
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

async function selectConversation(id: string) {
  if (id === conversationId.value) return
  activeSeq += 1
  sending.value = false
  conversationId.value = id
  rememberActive()
  await loadMessages(id)
}

function newChat() {
  activeSeq += 1
  sending.value = false
  msgLoading.value = false
  conversationId.value = ''
  messages.value = []
  rememberActive()
  void nextTick(() => inputEl.value?.focus())
}

async function deleteConversation(c: ConversationItem) {
  const title = c.title || t('kb.untitled')
  if (!window.confirm(t('kb.deleteConvConfirm', { title }))) return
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

/** 发送消息（后端异步生成回答，随后轮询会话消息获取结果） */
async function send() {
  const text = input.value.trim()
  if ((!text && !attachments.value.length) || sending.value || uploadingAttachment.value) return
  const pending = attachments.value.slice()
  input.value = ''
  attachments.value = []
  const seq = activeSeq
  messages.value.push({
    role: 'user',
    content: text || t('kb.sentAttachments', { count: pending.length }),
    time: now(),
    attachments: pending.length ? pending.map((a) => a.name) : undefined,
  })
  messages.value.push({ role: 'assistant', content: '', time: '', status: 'GENERATING' })
  const assistantMsg = messages.value[messages.value.length - 1] as ChatMessage
  sending.value = true
  await scrollBottom()
  const kbScope = selectedKbs.value.slice()
  try {
    let cid = conversationId.value
    if (!cid) {
      const createBody: Record<string, any> = {
        title: (text || pending[0]?.name || t('kb.defaultTitle')).slice(0, 30),
        primaryScene: 'KNOWLEDGE_QA',
      }
      if (kbScope.length) createBody.knowledgeBaseIds = kbScope
      const c = await api.post('/conversations', createBody, true)
      if (seq !== activeSeq) return
      cid = String(c?.conversationId || c?.id || '')
      if (!cid) throw new Error(t('kb.retryLater'))
      conversationId.value = cid
      rememberActive()
      void loadConversations(true)
    }
    const messageBody: Record<string, any> = {
      content: text,
      sceneHint: 'KNOWLEDGE_QA',
    }
    if (pending.length) messageBody.attachments = pending.map((a) => ({ fileId: a.fileId }))
    if (kbScope.length) messageBody.knowledgeBaseIds = kbScope
    const d = await api.post(`/conversations/${cid}/messages`, messageBody, true)
    if (seq !== activeSeq) return
    const assistantId = String(d?.assistantMessageId || '')
    assistantMsg.id = assistantId
    if (assistantId) {
      await pollAnswer(cid, assistantId, assistantMsg, seq)
    } else {
      assistantMsg.content = t('kb.noAnswer')
      assistantMsg.status = 'COMPLETED'
      assistantMsg.time = now()
    }
  } catch (e) {
    if (seq === activeSeq) {
      assistantMsg.content = t('kb.requestFailedWith', { reason: (e as Error).message || t('kb.retryLater') })
      assistantMsg.status = 'FAILED'
      assistantMsg.time = now()
    }
  } finally {
    if (seq === activeSeq) {
      sending.value = false
      await scrollBottom()
    }
    void loadConversations(true)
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
              @click.stop="deleteConversation(c)"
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
          <div v-else-if="!messages.length" class="qa-empty">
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
              <div class="msg-bubble" style="white-space: pre-wrap">{{ messageText(m) }}</div>
              <div v-if="m.attachments?.length" class="qa-msg-attach">
                <span v-for="(a, ai) in m.attachments" :key="ai">📎 {{ a }}</span>
              </div>
              <div v-if="m.time" class="msg-meta">{{ m.role === 'user' ? t('home.me') : t('app.name') }} · {{ m.time }}</div>
              <div v-if="m.role === 'assistant' && m.citations?.length" class="qa-cites">
                <div class="qa-sub" style="margin-bottom: 4px">{{ t('kb.citations', { count: m.citations.length }) }}</div>
                <div v-for="(c, ci) in m.citations" :key="ci" class="source-card">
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
                v-if="m.role === 'assistant' && m.id && m.status !== 'GENERATING'"
                class="kb-actions"
                style="margin-top: 8px"
              >
                <button
                  class="btn btn-ghost btn-sm"
                  :class="{ 'qa-fb-active': m.feedback === 'LIKE' }"
                  :disabled="!!m.feedback"
                  @click="feedback(m, 'LIKE')"
                >
                  {{ t('kb.helpful') }}
                </button>
                <button
                  class="btn btn-ghost btn-sm"
                  :class="{ 'qa-fb-active': m.feedback === 'DISLIKE' }"
                  :disabled="!!m.feedback"
                  @click="feedback(m, 'DISLIKE')"
                >
                  {{ t('kb.notAccurate') }}
                </button>
                <span v-if="m.feedback" class="qa-sub qa-fb-state">{{ t('kb.feedbackDone') }}</span>
              </div>
            </div>
          </div>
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
            <button class="send-btn" :disabled="sending || uploadingAttachment || (!input.trim() && !attachments.length)" @click="send">
              {{ sending ? '…' : '➤' }}
            </button>
          </div>
        </div>
      </div>
    </div>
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
  background: #fff;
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
  background: #fafbfc;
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
  background: #fff;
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
  border-bottom: 1px solid #f3f4f6;
  font-size:calc(13px * var(--fs, 1));
}
.qa-kb-row:hover {
  background: #fafbfc;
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
  background: #fff;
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
  color: #fff;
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
  background: #fff;
  font-size:calc(16px * var(--fs, 1));
}
.chat-input-inner .tool-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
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
