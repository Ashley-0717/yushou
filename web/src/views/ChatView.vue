<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { useRoute } from 'vue-router'
import { streamChat } from '../api/chat'
import { toast } from '../composables/useToast'

const route = useRoute()

const avatarChar = (localStorage.getItem('yushou_user') || '我').slice(0, 1)
const input = ref(typeof route.query.q === 'string' ? route.query.q : '')
const dynamicMessages = ref<
  { role: 'user' | 'assistant'; content: string; time: string }[]
>([])
const streaming = ref(false)
const modelLabel = ref('Qwen')
const scrollEl = ref<HTMLElement | null>(null)

function nowTime() {
  const d = new Date()
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  return `${hh}:${mm}`
}

async function scrollBottom() {
  await nextTick()
  if (scrollEl.value) scrollEl.value.scrollTop = scrollEl.value.scrollHeight
}

async function send() {
  const text = input.value.trim()
  if (!text || streaming.value) return
  input.value = ''

  const history = dynamicMessages.value.slice(-20).map(m => ({
    role: m.role,
    content: m.content,
  }))
  dynamicMessages.value.push({ role: 'user', content: text, time: nowTime() })
  const idx = dynamicMessages.value.length
  dynamicMessages.value.push({ role: 'assistant', content: '', time: '' })
  streaming.value = true
  await scrollBottom()

  try {
    await streamChat(text, history, {
      onDelta: delta => {
        dynamicMessages.value[idx].content += delta
        void scrollBottom()
      },
      onDone: meta => {
        if (meta.model) {
          modelLabel.value = `Qwen · ${meta.model}${meta.fallback ? '（降级）' : ''}`
        }
      },
    })
    if (!dynamicMessages.value[idx].content) {
      dynamicMessages.value[idx].content = '（模型未返回内容，请重试）'
    }
  } catch (e) {
    const message = (e as Error).message || '对话请求失败'
    if (!dynamicMessages.value[idx].content) {
      dynamicMessages.value[idx].content = `（${message}）`
    }
    toast(message)
  } finally {
    dynamicMessages.value[idx].time = `${modelLabel.value} · ${nowTime()}`
    streaming.value = false
    await scrollBottom()
  }
}
</script>

<template>
  <section class="page active">
    <div class="chat-box">
      <div ref="scrollEl" class="chat-scroll">
        <div v-if="!dynamicMessages.length" class="empty-hint" style="text-align: center; padding: 48px 0">
          输入你的需求，御助手将为你处理
        </div>

        <div
          v-for="(m, i) in dynamicMessages"
          :key="i"
          class="msg"
          :class="m.role === 'user' ? 'user' : 'ai'"
        >
          <div class="msg-avatar">{{ m.role === 'user' ? avatarChar : '御' }}</div>
          <div class="msg-body">
            <div class="msg-bubble" style="white-space: pre-wrap">{{ m.content || '…' }}</div>
            <div v-if="m.time" class="msg-meta">{{ m.time }}</div>
          </div>
        </div>
      </div>

      <div class="chat-input-bar">
        <div class="chat-input-inner">
          <textarea
            v-model="input"
            class="chat-input"
            rows="1"
            placeholder="输入指令…"
            @keydown.enter.exact.prevent="send"
          ></textarea>
          <button class="send-btn" :disabled="streaming" @click="send">{{ streaming ? '…' : '➤' }}</button>
        </div>
      </div>
    </div>
  </section>
</template>
