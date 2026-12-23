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
      throw new Error(`HTTP ${resp.status}`)
    }
    const reader = resp.body.getReader()
    const decoder = new TextDecoder()
    let buffer = ''
    for (;;) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      const parts = buffer.split('\n')
      buffer = parts.pop() ?? ''
      for (const line of parts) {
        if (!line.startsWith('data:')) continue
        const data = line.slice(5).trim()
        if (data === '[DONE]') continue
        // SSE event 行格式: "data:xxx"；错误事件无 name 时按 data 处理
        try {
          const parsed = JSON.parse(data)
          if (parsed && typeof parsed === 'object' && 'reply' in parsed) {
            assistantMsg.content += String(parsed.reply)
          } else {
            assistantMsg.content += data
          }
        } catch {
          assistantMsg.content += data
        }
        await scrollBottom()
      }
    }
  } catch (e) {
    assistantMsg.content = assistantMsg.content || `（请求失败：${(e as Error).message}）`
    ElMessage.error('对话请求失败')
  } finally {
    streaming.value = false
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
          <div class="status">Qwen · qwen-plus</div>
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
