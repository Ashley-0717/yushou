<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

const avatarChar = (localStorage.getItem('yushou_user') || '林').slice(0, 1)
const input = ref('')
const sending = ref(false)
const conversationId = ref('')
const kbId = ref('')
const kbCount = ref(0)
const lastMessageId = ref('')
const live = ref(false)
const messages = ref<{ role: 'user' | 'assistant'; content: string; time: string }[]>([])

function now() {
  const d = new Date()
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
}

/** 9.2 会话列表 + 7.1 知识库列表 */
async function load() {
  try {
    const [conv, kb] = await Promise.all([
      api.get('/conversations', { pageSize: 20 }),
      api.get('/knowledge_bases', { pageSize: 20 }),
    ])
    live.value = true
    const cl = conv?.list || []
    if (cl.length) conversationId.value = String(cl[0].conversationId || cl[0].id || '')
    const kl = kb?.list || []
    kbCount.value = kl.length
    if (kl.length) kbId.value = String(kl[0].kbId || kl[0].id || '')
  } catch {
    live.value = false
  }
}

function extractAnswer(d: any): string {
  if (typeof d === 'string') return d
  const text = d?.answer?.content ?? d?.answer ?? d?.content ?? d?.reply ?? d?.message?.content
  if (typeof text === 'string' && text.trim()) return text
  // 联调期直接展示后端原始响应，便于确认字段
  try {
    return `后端已响应（字段见下）：\n${JSON.stringify(d, null, 2).slice(0, 800)}`
  } catch {
    return '后端已响应'
  }
}

/** 9.1 创建会话 + 9.5 发送消息 */
async function send() {
  const text = input.value.trim()
  if (!text || sending.value) return
  input.value = ''
  messages.value.push({ role: 'user', content: text, time: now() })
  sending.value = true
  try {
    if (!conversationId.value) {
      const c = await api.post('/conversations', { title: text.slice(0, 30), primaryScene: 'KNOWLEDGE_QA' })
      conversationId.value = String(c?.conversationId || c?.id || '')
    }
    const d = await api.post(`/conversations/${conversationId.value}/messages`, {
      content: text,
      sceneHint: 'KNOWLEDGE_QA',
    })
    lastMessageId.value = String(d?.messageId || d?.id || d?.assistantMessageId || '')
    messages.value.push({ role: 'assistant', content: extractAnswer(d), time: now() })
  } catch (e) {
    messages.value.push({ role: 'assistant', content: `（请求失败：${(e as Error).message || '见顶栏日志'}）`, time: now() })
  } finally {
    sending.value = false
  }
}

/** 9.7 提交回答反馈 */
async function feedback(type: string) {
  if (!lastMessageId.value) {
    toast('请先发送一条问题，拿到 messageId 后再反馈')
    return
  }
  try {
    await api.post(`/messages/${lastMessageId.value}/feedbacks`, { feedbackType: type })
    toast('反馈已提交后端')
  } catch {
    /* 拦截器已提示 */
  }
}

/** 7.10 检索测试 */
async function testSearch() {
  if (!kbId.value) {
    toast('后端暂无知识库（7.1 返回 0 条），先创建知识库才能检索')
    await load()
    return
  }
  try {
    const d = await api.post(`/knowledge_bases/${kbId.value}/searches`, { query: '差旅报销', topK: 3 })
    toast(`检索完成：${d?.hits?.length ?? d?.results?.length ?? 0} 条命中`)
  } catch {
    /* 拦截器已提示 */
  }
}

onMounted(load)
</script>

<template>
  <section class="page active">
    <div class="chat-box">
      <div class="chat-scroll">
        <div class="msg user">
          <div class="msg-avatar">{{ avatarChar }}</div>
          <div class="msg-body">
            <div class="msg-bubble">差旅报销的流程是什么？需要哪些材料？</div>
            <div class="msg-meta">今天 15:20</div>
          </div>
        </div>

        <div class="msg ai">
          <div class="msg-avatar">御</div>
          <div class="msg-body">
            <div class="msg-bubble">
              根据《费用报销管理办法》<span class="cite">1</span>，差旅报销流程如下：
              <br /><br />
              <b>1. 提交报销单</b>：在 OA 系统「费用报销」模块填写，或直接告诉我帮你起草。<br />
              <b>2. 附件材料</b>：发票原件扫描件、行程单、审批单（超 2000 元需总监审批）。<br />
              <b>3. 审批与到账</b>：部门负责人 → 财务复核 → 3 个工作日内打款。<br /><br />
              <span class="kb-safe-note">💡 知识库检索范围已按你的权限过滤，仅展示你有权访问的内容。</span>

              <div class="source-card">
                <div class="src-name">📄 费用报销管理办法 V3.2</div>
                <div class="src-meta">知识库 · 行政制度 · 更新于 2026-09-15 · 命中片段 3 处</div>
              </div>
              <div class="source-card">
                <div class="src-name">📄 2026年差旅报销 FAQ</div>
                <div class="src-meta">知识库 · 财务共享中心 · 更新于 2026-06-01</div>
              </div>

              <div class="kb-actions">
                <button class="btn btn-ghost btn-sm" @click="feedback('HELPFUL')">👍 有帮助</button>
                <button class="btn btn-ghost btn-sm" @click="feedback('NOT_ACCURATE')">👎 不准确</button>
                <button class="btn btn-ghost btn-sm" @click="testSearch">🔍 检索测试（7.10）</button>
              </div>
            </div>
            <div class="msg-meta">御助手 · 知识问答 Agent · 4.2s</div>
          </div>
        </div>

        <div class="msg user">
          <div class="msg-avatar">{{ avatarChar }}</div>
          <div class="msg-body">
            <div class="msg-bubble">那薪酬保密协议的具体条款呢？</div>
            <div class="msg-meta">今天 15:22</div>
          </div>
        </div>

        <div class="msg ai">
          <div class="msg-avatar">御</div>
          <div class="msg-body">
            <div class="msg-bubble">
              <div class="kb-refuse">
                <div class="kb-refuse-head">
                  <span style="font-size: 16px">🔒</span>
                  <b>未找到你有权访问的可靠依据</b>
                </div>
                <div class="kb-refuse-body">
                  「薪酬保密协议」属于人事敏感文档，按当前账号权限不可检索。<br /><br />
                  建议：<br />
                  · 如需查阅，请联系<b>人力资源部</b>（内线 8012）<br />
                  · 或向管理员申请该知识库的访问授权
                </div>
                <div class="conf-bar" style="margin-top: 12px">
                  <div class="conf-fill" style="width: 22%; background: var(--red)"></div>
                </div>
                <div style="font-size: 11px; color: var(--text-3); margin-top: 4px">
                  置信度 22% · 已拒绝生成可能越权的答案
                </div>
              </div>
            </div>
            <div class="msg-meta">御助手 · 知识问答 Agent · 3.8s</div>
          </div>
        </div>

        <!-- 真实会话消息：走 9.1 / 9.5 -->
        <div v-for="(m, i) in messages" :key="i" class="msg" :class="m.role === 'user' ? 'user' : 'ai'">
          <div class="msg-avatar">{{ m.role === 'user' ? avatarChar : '御' }}</div>
          <div class="msg-body">
            <div class="msg-bubble" style="white-space: pre-wrap">{{ m.content }}</div>
            <div class="msg-meta">{{ m.role === 'user' ? '我' : '御助手 · 9.5 接口' }} · {{ m.time }}</div>
          </div>
        </div>
      </div>

      <div class="chat-input-bar">
        <div style="font-size: 11px; color: var(--text-3); padding: 0 12px 4px">
          {{ live ? '● 已连后端' : '○ 未连后端' }} · 会话 {{ conversationId || '未创建' }} · 知识库 {{ kbCount }} 个
        </div>
        <div class="chat-input-inner">
          <textarea
            v-model="input"
            class="chat-input"
            placeholder="向企业知识库提问（9.5 发送消息）…"
            rows="1"
            @keydown.enter.exact.prevent="send"
          ></textarea>
          <button class="send-btn" :disabled="sending" @click="send">{{ sending ? '…' : '➤' }}</button>
        </div>
      </div>
    </div>
  </section>
</template>
