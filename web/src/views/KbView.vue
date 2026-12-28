<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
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
interface ChatMessage {
  role: 'user' | 'assistant'
  content: string
  time: string
  attachments?: string[]
  citations?: any[]
}

const avatarChar = (localStorage.getItem('yushou_user') || '我').slice(0, 1)
const input = ref('')
const sending = ref(false)
const conversationId = ref('')
const lastMessageId = ref('')
const messages = ref<ChatMessage[]>([])
const scrollEl = ref<HTMLElement | null>(null)

// 知识库范围（9.1 创建会话 / 9.5 发送消息的 knowledgeBaseIds）
const kbs = ref<KbOption[]>([])
const selectedKbs = ref<string[]>([])
const showKbPicker = ref(false)

// 附件（9.5 attachments: [{fileId}]，文件先经 14.1 POST /api/files 上传）
const attachments = ref<PendingAttachment[]>([])
const uploadingAttachment = ref(false)
const attachInput = ref<HTMLInputElement | null>(null)

const kbScopeText = computed(() => {
  if (!selectedKbs.value.length) return t('kb.scopeAll')
  return t('kb.scopeSelected', { count: selectedKbs.value.length })
})

function now() {
  const d = new Date()
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms))

async function scrollBottom() {
  await new Promise((resolve) => setTimeout(resolve, 0))
  if (scrollEl.value) scrollEl.value.scrollTop = scrollEl.value.scrollHeight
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

/** 载入最近一个会话，后续提问沿用该会话 */
async function load() {
  try {
    const conv = await api.get('/conversations', { pageSize: 20 })
    const cl = conv?.list || []
    if (cl.length) {
      conversationId.value = String(cl[0].conversationId || cl[0].id || '')
    }
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 轮询等待异步生成的回答写入会话消息，同时带回引用来源 citations */
async function waitForAnswer(assistantId: string): Promise<{ content: string; citations: any[] }> {
  for (let i = 0; i < 30; i++) {
    await sleep(1500)
    try {
      const page = await api.get(`/conversations/${conversationId.value}/messages`, { pageSize: 50 })
      const list = page?.list || []
      const msg = list.find((m: any) => String(m.messageId) === assistantId)
      if (msg) {
        const status = String(msg.status || '').toUpperCase()
        const content = typeof msg.content === 'string' ? msg.content : ''
        const citations = Array.isArray(msg.citations) ? msg.citations : []
        if (['FAILED', 'ERROR'].includes(status)) {
          return { content: msg.error?.message || content || t('kb.answerFailed'), citations: [] }
        }
        if (content && (status === '' || ['COMPLETED', 'SUCCEEDED', 'DONE'].includes(status))) {
          return { content, citations }
        }
      }
    } catch {
      /* 单次轮询失败则继续重试 */
    }
  }
  return { content: t('kb.answerTimeout'), citations: [] }
}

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
  const attachNames = pending.map((a) => a.name)
  messages.value.push({
    role: 'user',
    content: text || t('kb.sentAttachments', { count: pending.length }),
    time: now(),
    attachments: attachNames.length ? attachNames : undefined,
  })
  sending.value = true
  const idx = messages.value.length
  messages.value.push({ role: 'assistant', content: t('kb.thinking'), time: '' })
  await scrollBottom()
  const kbScope = selectedKbs.value.slice()
  try {
    if (!conversationId.value) {
      const createBody: Record<string, any> = {
        title: (text || attachNames[0] || t('kb.defaultTitle')).slice(0, 30),
        primaryScene: 'KNOWLEDGE_QA',
      }
      if (kbScope.length) createBody.knowledgeBaseIds = kbScope
      const c = await api.post('/conversations', createBody, true)
      conversationId.value = String(c?.conversationId || c?.id || '')
    }
    const messageBody: Record<string, any> = {
      content: text,
      sceneHint: 'KNOWLEDGE_QA',
    }
    if (pending.length) messageBody.attachments = pending.map((a) => ({ fileId: a.fileId }))
    if (kbScope.length) messageBody.knowledgeBaseIds = kbScope
    const d = await api.post(`/conversations/${conversationId.value}/messages`, messageBody, true)
    const assistantId = String(d?.assistantMessageId || '')
    lastMessageId.value = assistantId
    if (assistantId) {
      const res = await waitForAnswer(assistantId)
      messages.value[idx].content = res.content
      messages.value[idx].citations = res.citations
      messages.value[idx].time = now()
    } else {
      messages.value[idx].content = t('kb.noAnswer')
      messages.value[idx].time = now()
    }
  } catch (e) {
    messages.value[idx].content = t('kb.requestFailedWith', { reason: (e as Error).message || t('kb.retryLater') })
    messages.value[idx].time = now()
  } finally {
    sending.value = false
    await scrollBottom()
  }
}

/** 提交回答反馈 */
async function feedback(type: string) {
  if (!lastMessageId.value) {
    toast(t('kb.feedbackFirst'))
    return
  }
  try {
    await api.post(`/messages/${lastMessageId.value}/feedbacks`, { feedbackType: type }, true)
    toast(t('kb.feedbackSubmitted'))
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

onMounted(() => {
  void loadKbs()
  void load()
})
</script>

<template>
  <section class="page active">
    <div class="chat-box">
      <!-- 9.1/9.5 知识库范围选择：不选则检索全部可见知识库 -->
      <div class="qa-scope-bar">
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

      <div ref="scrollEl" class="chat-scroll">
        <div v-if="!messages.length" class="empty-hint" style="text-align: center; padding: 48px 0">
          {{ t('kb.emptyHint') }}
        </div>

        <div
          v-for="(m, i) in messages"
          :key="i"
          class="msg"
          :class="m.role === 'user' ? 'user' : 'ai'"
        >
          <div class="msg-avatar">{{ m.role === 'user' ? avatarChar : '御' }}</div>
          <div class="msg-body">
            <div class="msg-bubble" style="white-space: pre-wrap">{{ m.content }}</div>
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
              v-if="m.role === 'assistant' && i === messages.length - 1 && lastMessageId && !sending"
              class="kb-actions"
              style="margin-top: 8px"
            >
              <button class="btn btn-ghost btn-sm" @click="feedback('HELPFUL')">{{ t('kb.helpful') }}</button>
              <button class="btn btn-ghost btn-sm" @click="feedback('NOT_ACCURATE')">{{ t('kb.notAccurate') }}</button>
            </div>
          </div>
        </div>
      </div>

      <div class="chat-input-bar">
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
  </section>
</template>

<style scoped>
.qa-scope-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 10px 24px 0;
  max-width: 908px;
  margin: 0 auto;
  width: 100%;
}
.qa-scope-picker {
  position: relative;
}
.qa-kb-panel {
  position: absolute;
  top: 38px;
  left: 0;
  width: 360px;
  max-width: 80vw;
  background: #fff;
  border: 1px solid var(--border);
  border-radius: 10px;
  box-shadow: 0 10px 28px rgba(15, 23, 42, 0.14);
  z-index: 60;
  text-align: left;
  overflow: hidden;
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
</style>
