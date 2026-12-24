<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { useRoute } from 'vue-router'
import { streamChat } from '../api/chat'
import { toast } from '../composables/useToast'

const route = useRoute()

const avatarChar = (localStorage.getItem('yushou_user') || '林').slice(0, 1)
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
        <!-- 原型演示会话 -->
        <div class="msg user">
          <div class="msg-avatar">{{ avatarChar }}</div>
          <div class="msg-body">
            <div class="msg-bubble">帮我把昨天的产品评审会录音转成纪要，发给参会人</div>
            <div class="msg-meta">昨天 17:42</div>
          </div>
        </div>

        <div class="msg ai">
          <div class="msg-avatar">御</div>
          <div class="msg-body">
            <div class="msg-bubble">
              <div class="route-card">
                <div class="route-line">
                  🎯 意图识别：<b>会议纪要</b>
                  <span class="route-arrow">→</span> 已分配 <b>会议纪要 Agent</b>
                </div>
                <div class="route-line route-sub">
                  任务编号 MT-20261223-017 · 已关联录音文件「产品评审_1216.mp3」
                </div>
              </div>

              <div class="steps">
                <div class="step done"><span class="dot"></span>已受理</div>
                <span class="step-line"></span>
                <div class="step done"><span class="dot"></span>音频解析</div>
                <span class="step-line"></span>
                <div class="step done"><span class="dot"></span>语音转写</div>
                <span class="step-line"></span>
                <div class="step done"><span class="dot"></span>发言人分离</div>
                <span class="step-line"></span>
                <div class="step active"><span class="dot"></span>纪要生成</div>
                <span class="step-line"></span>
                <div class="step"><span class="dot"></span>待确认</div>
              </div>

              纪要已生成，摘要如下：
              <br /><br />
              <b>「产品评审会」纪要要点</b><br />
              · 确认 Q4 版本范围：新增导出模板、延期智能拆解<br />
              · 风险：设计资源不足，需协调一名前端支持<br />
              · 产出 4 项待办，责任人已标注

              <div class="artifact">
                <div class="artifact-head">
                  📄 产品评审会_纪要_v1.docx
                  <span class="tag tag-gray">草稿</span>
                  <span class="tag tag-blue">含 4 项引用</span>
                </div>
                <div class="artifact-body">纪要 · 决议事项 · 待办清单（含责任人与截止时间）· 全文转写索引</div>
              </div>

              <div class="confirm-card">
                <div class="ct">✋ 需要你确认：是否将纪要发送给 5 位参会人？</div>
                <div class="confirm-desc">
                  发送后将通过 IM 卡片推送，并将 4 项待办同步至任务中心。
                </div>
                <div class="confirm-actions">
                  <button class="btn btn-primary btn-sm" @click="toast('已确认，纪要已发送')">确认发送</button>
                  <button class="btn btn-ghost btn-sm" @click="toast('已进入编辑模式')">先修改</button>
                  <button class="btn btn-ghost btn-sm" @click="toast('已取消发送')">取消</button>
                </div>
              </div>
            </div>
            <div class="msg-meta">御助手 · 17:45</div>
          </div>
        </div>

        <!-- 真实对话消息（走 /api/chat/stream） -->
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
            placeholder="输入指令，或拖入文件…"
            @keydown.enter.exact.prevent="send"
          ></textarea>
          <button class="tool-btn" style="width: 40px; height: 40px" @click="toast('选择文件（原型演示）')">📎</button>
          <button class="send-btn" :disabled="streaming" @click="send">{{ streaming ? '…' : '➤' }}</button>
        </div>
      </div>
    </div>
  </section>
</template>
