<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

const avatarChar = (localStorage.getItem('yushou_user') || '我').slice(0, 1)
const input = ref('')
const sending = ref(false)
const conversationId = ref('')
const lastMessageId = ref('')
const messages = ref<{ role: 'user' | 'assistant'; content: string; time: string }[]>([])
const scrollEl = ref<HTMLElement | null>(null)

function now() {
  const d = new Date()
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

const sleep = (ms: number) => new Promise(resolve => setTimeout(resolve, ms))

async function scrollBottom() {
  await new Promise(resolve => setTimeout(resolve, 0))
  if (scrollEl.value) scrollEl.value.scrollTop = scrollEl.value.scrollHeight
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

/** 轮询等待异步生成的回答写入会话消息 */
async function waitForAnswer(assistantId: string) {
  for (let i = 0; i < 30; i++) {
    await sleep(1500)
    try {
      const page = await api.get(`/conversations/${conversationId.value}/messages`, { pageSize: 50 })
      const list = page?.list || []
      const msg = list.find((m: any) => String(m.messageId) === assistantId)
      if (msg) {
        const status = String(msg.status || '').toUpperCase()
        const content = typeof msg.content === 'string' ? msg.content : ''
        if (['FAILED', 'ERROR'].includes(status)) {
          return msg.error?.message || content || '（回答生成失败，请稍后重试）'
        }
        if (content && (status === '' || ['COMPLETED', 'SUCCEEDED', 'DONE'].includes(status))) {
          return content
        }
      }
    } catch {
      /* 单次轮询失败则继续重试 */
    }
  }
  return '（回答生成时间较长，请稍后在会话中查看）'
}

/** 发送消息（后端异步生成回答，随后轮询会话消息获取结果） */
async function send() {
  const text = input.value.trim()
  if (!text || sending.value) return
  input.value = ''
  messages.value.push({ role: 'user', content: text, time: now() })
  sending.value = true
  const idx = messages.value.length
  messages.value.push({ role: 'assistant', content: '正在思考…', time: '' })
  await scrollBottom()
  try {
    if (!conversationId.value) {
      const c = await api.post('/conversations', { title: text.slice(0, 30), primaryScene: 'KNOWLEDGE_QA' }, true)
      conversationId.value = String(c?.conversationId || c?.id || '')
    }
    const d = await api.post(`/conversations/${conversationId.value}/messages`, {
      content: text,
      sceneHint: 'KNOWLEDGE_QA',
    }, true)
    const assistantId = String(d?.assistantMessageId || '')
    lastMessageId.value = assistantId
    const answer = assistantId
      ? await waitForAnswer(assistantId)
      : '（未获取到回答，请稍后重试）'
    messages.value[idx].content = answer
    messages.value[idx].time = now()
  } catch (e) {
    messages.value[idx].content = `（请求失败：${(e as Error).message || '请稍后重试'}）`
    messages.value[idx].time = now()
  } finally {
    sending.value = false
    await scrollBottom()
  }
}

/** 提交回答反馈 */
async function feedback(type: string) {
  if (!lastMessageId.value) {
    toast('请先发送一条问题，拿到回答后再反馈')
    return
  }
  try {
    await api.post(`/messages/${lastMessageId.value}/feedbacks`, { feedbackType: type }, true)
    toast('反馈已提交')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

onMounted(load)
</script>

<template>
  <section class="page active">
    <div class="chat-box">
      <div ref="scrollEl" class="chat-scroll">
        <div v-if="!messages.length" class="empty-hint" style="text-align: center; padding: 48px 0">
          向企业知识库提问，回答会显示在这里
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
            <div v-if="m.time" class="msg-meta">{{ m.role === 'user' ? '我' : '御助手' }} · {{ m.time }}</div>
            <div
              v-if="m.role === 'assistant' && i === messages.length - 1 && lastMessageId && !sending"
              class="kb-actions"
              style="margin-top: 8px"
            >
              <button class="btn btn-ghost btn-sm" @click="feedback('HELPFUL')">👍 有帮助</button>
              <button class="btn btn-ghost btn-sm" @click="feedback('NOT_ACCURATE')">👎 不准确</button>
            </div>
          </div>
        </div>
      </div>

      <div class="chat-input-bar">
        <div class="chat-input-inner">
          <textarea
            v-model="input"
            class="chat-input"
            placeholder="向企业知识库提问…"
            rows="1"
            @keydown.enter.exact.prevent="send"
          ></textarea>
          <button class="send-btn" :disabled="sending" @click="send">{{ sending ? '…' : '➤' }}</button>
        </div>
      </div>
    </div>
  </section>
</template>
