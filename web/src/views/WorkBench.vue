<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue'
import http from '../api/http'
import { Connection, Document, ChatDotRound, Promotion, User, Cpu } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'

interface Health {
  service: string
  status: string
}
interface Deps {
  postgres: string
  redis: string
}
interface ChatMsg {
  role: 'user' | 'assistant'
  content: string
}

const apiStatus = ref('检测中...')
const deps = ref<Deps | null>(null)

const messages = ref<ChatMsg[]>([])
const input = ref('')
const streaming = ref(false)
const modelLabel = ref('Qwen · qwen-plus')
const chatBox = ref<HTMLElement | null>(null)

onMounted(async () => {
  try {
    const res = (await http.get('/health')) as { data: Health }
    apiStatus.value = `${res.data.service} · ${res.data.status}`
  } catch {
    apiStatus.value = '后端未连接'
  }
  try {
    const res = (await http.get('/health/deps')) as { data: Deps }
    deps.value = res.data
  } catch {
    deps.value = null
  }
})

async function scrollBottom() {
  await nextTick()
  if (chatBox.value) chatBox.value.scrollTop = chatBox.value.scrollHeight
}

async function send() {
  const text = input.value.trim()
  if (!text || streaming.value) return
  input.value = ''
  messages.value.push({ role: 'user', content: text })
  const assistantMsg: ChatMsg = { role: 'assistant', content: '' }
  messages.value.push(assistantMsg)
  streaming.value = true
  await scrollBottom()

  // 最近 10 轮历史
  const history = messages.value
    .slice(0, -2)
    .slice(-20)
    .map(m => ({ role: m.role, content: m.content }))

  let reader: ReadableStreamDefaultReader<Uint8Array> | null = null
  try {
    const token = localStorage.getItem('yushou_token')
    const resp = await fetch('/api/chat/stream', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: JSON.stringify({ message: text, history }),
    })
    if (!resp.ok || !resp.body) {
      let message = `请求失败（HTTP ${resp.status}）`
      try {
        const errBody = await resp.json()
        message = errBody.userTip || errBody.errorMessage || message
      } catch {
        // 非 JSON 错误响应，保留 HTTP 状态提示
      }
      throw new Error(message)
    }
    reader = resp.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    let currentEvent = ''
    let sawTerminalEvent = false

    const handleLine = async (rawLine: string) => {
      const line = rawLine.endsWith('\r') ? rawLine.slice(0, -1) : rawLine
      if (line === '') {
        currentEvent = ''
        return
      }
      if (line.startsWith(':')) return
      if (line.startsWith('event:')) {
        currentEvent = line.slice(6).trim()
        return
      }
      if (!line.startsWith('data:')) return
      const data = line.slice(5).trim()
      if (!data) return
      if (data === '[DONE]') {
        sawTerminalEvent = true
        return
      }
      if (currentEvent === 'error') {
        let tip = data || '模型服务异常，请稍后重试'
        try {
          const payload = JSON.parse(data)
          tip = payload.userTip || payload.errorMessage || tip
        } catch {
          // 兼容纯文本错误负载
        }
        throw new Error(tip)
      }
      if (currentEvent === 'done') {
        sawTerminalEvent = true
        try {
          const payload = JSON.parse(data)
          if (payload && payload.model) {
            modelLabel.value = `Qwen · ${payload.model}${payload.fallback ? '（降级）' : ''}`
          }
        } catch {
          // 结束元数据解析失败不影响已生成内容
        }
        return
      }
      // 增量事件：优先读取 {"delta":"..."}，兼容旧格式 {"reply":"..."} 或纯文本
      try {
        const parsed = JSON.parse(data)
        if (parsed && typeof parsed === 'object' && 'delta' in parsed) {
          assistantMsg.content += String(parsed.delta)
        } else if (parsed && typeof parsed === 'object' && 'reply' in parsed) {
          assistantMsg.content += String(parsed.reply)
        } else {
          assistantMsg.content += data
        }
      } catch {
        assistantMsg.content += data
      }
      await scrollBottom()
    }

    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      const lines = buffer.split('\n')
      buffer = lines.pop() ?? ''
      for (const rawLine of lines) {
        await handleLine(rawLine)
      }
    }
    buffer += decoder.decode()
    if (buffer.trim()) {
      await handleLine(buffer)
    }
    if (!assistantMsg.content && !sawTerminalEvent) {
      assistantMsg.content = '（模型未返回内容，请重试）'
    }
  } catch (e) {
    const message = (e as Error).message || '对话请求失败'
    assistantMsg.content = assistantMsg.content || `（${message}）`
    ElMessage.error(message)
    if (reader) {
      try {
        await reader.cancel()
      } catch {
        // 忽略取消流失败
      }
    }
  } finally {
    streaming.value = false
    await scrollBottom()
  }
}
</script>

<template>
  <div>
    <el-row :gutter="16">
      <el-col :span="6">
        <el-card>
          <template #header>
            <div class="card-head">
              <el-icon><Connection /></el-icon> 后端服务
            </div>
          </template>
          <div class="status">{{ apiStatus }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card>
          <template #header>
            <div class="card-head">
              <el-icon><Document /></el-icon> PostgreSQL / pgvector
            </div>
          </template>
          <div class="status">{{ deps?.postgres ?? '未知' }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card>
          <template #header>
            <div class="card-head">
              <el-icon><ChatDotRound /></el-icon> Redis
            </div>
          </template>
          <div class="status">{{ deps?.redis ?? '未知' }}</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card>
          <template #header>
            <div class="card-head">
              <el-icon><Cpu /></el-icon> 模型
            </div>
          </template>
          <div class="status">{{ modelLabel }}</div>
        </el-card>
      </el-col>
    </el-row>

    <el-card style="margin-top: 16px">
      <template #header>
        <div class="card-head">
          <el-icon><Promotion /></el-icon> 御助手对话
          <el-tag v-if="streaming" size="small" type="warning" style="margin-left: 8px">生成中…</el-tag>
        </div>
      </template>
      <div ref="chatBox" class="chat-box">
        <div v-if="messages.length === 0" class="chat-empty">
          你好，我是御助手。可以问我办公相关的问题，或描述你要做的事。
        </div>
        <div
          v-for="(m, i) in messages"
          :key="i"
          class="msg"
          :class="m.role"
        >
          <el-icon class="msg-icon"><User v-if="m.role === 'user'" /><Cpu v-else /></el-icon>
          <div class="msg-body">{{ m.content || '…' }}</div>
        </div>
      </div>
      <div class="chat-input">
        <el-input
          v-model="input"
          type="textarea"
          :rows="2"
          placeholder="输入消息，Enter 发送 / Shift+Enter 换行"
          @keydown.enter.exact.prevent="send"
        />
        <el-button type="primary" :loading="streaming" style="margin-left: 12px" @click="send">
          发送
        </el-button>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.card-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
}
.status {
  font-size: 18px;
  color: #303133;
}
.chat-box {
  height: 380px;
  overflow-y: auto;
  padding: 8px;
  background: #f7f8fa;
  border-radius: 8px;
}
.chat-empty {
  color: #909399;
  text-align: center;
  padding-top: 160px;
}
.msg {
  display: flex;
  gap: 8px;
  margin: 10px 0;
}
.msg-icon {
  margin-top: 4px;
  flex-shrink: 0;
}
.msg.user .msg-icon {
  color: #409eff;
}
.msg.assistant .msg-icon {
  color: #67c23a;
}
.msg-body {
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 8px;
  padding: 8px 12px;
  max-width: 80%;
  white-space: pre-wrap;
  word-break: break-word;
}
.msg.user {
  flex-direction: row-reverse;
}
.msg.user .msg-body {
  background: #ecf5ff;
}
.chat-input {
  display: flex;
  margin-top: 12px;
  align-items: flex-end;
}
.chat-input :deep(.el-textarea) {
  flex: 1;
}
</style>
