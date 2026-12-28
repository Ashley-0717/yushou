<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { api } from '../api/http'
import { streamChat } from '../api/chat'

const router = useRouter()

const rawName = ref(localStorage.getItem('yushou_user') || '')
const userName = computed(() => rawName.value || '用户')
const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return '凌晨好'
  if (h < 12) return '上午好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

const homeInput = ref('')
const loading = ref(false)
const heroLine = ref('正在加载工作台数据…')

const chatMessages = ref<{ role: 'user' | 'assistant'; content: string; time: string }[]>([])
const streaming = ref(false)
const modelLabel = ref('Qwen')
const chatScrollEl = ref<HTMLElement | null>(null)
const avatarChar = computed(() => (rawName.value || '我').slice(0, 1))

const stats = ref([
  { ico: '📅', bg: 'var(--primary-light)', num: '0', label: '今日日程' },
  { ico: '⏳', bg: 'var(--orange-bg)', num: '0', label: '待办事项' },
  { ico: '🤖', bg: 'var(--purple-bg)', num: '0', label: '进行中任务' },
  { ico: '✋', bg: 'var(--red-bg)', num: '0', label: '待我确认' },
])

const sceneStyle: Record<string, { path: string; ico: string; bg: string }> = {
  MEETING_MINUTES: { path: '/meeting', ico: '📝', bg: 'var(--primary-light)' },
  DOCUMENT_PROCESSING: { path: '/docs', ico: '📄', bg: 'var(--purple-bg)' },
  SCHEDULE_MANAGEMENT: { path: '/calendar', ico: '📅', bg: 'var(--orange-bg)' },
  KNOWLEDGE_QA: { path: '/kb', ico: '🔍', bg: 'var(--green-bg)' },
  TASK_COLLABORATION: { path: '/tasks', ico: '✅', bg: 'var(--red-bg)' },
}

const scenes = ref<Array<{ path: string; ico: string; bg: string; name: string; desc: string }>>([])

const recentTasks = ref<Array<{ name: string; scene: string; sceneClass: string; status: string; statusClass: string }>>([])

const todaySchedule = ref<Array<{ time: string; title: string; meta: string }>>([])

const homeTodos = ref<Array<{ title: string; meta: string }>>([])

const chips = ref([
  { ico: '📝', label: '生成会议纪要', path: '/meeting' },
  { ico: '🔍', label: '问知识库', path: '/kb' },
  { ico: '📅', label: '创建日程', path: '/calendar' },
  { ico: '📄', label: '处理文档', path: '/docs' },
  { ico: '📅', label: '日程与待办', path: '/calendar' },
])

function tagClass(status: string) {
  if (['已完成', 'SUCCEEDED', 'SUCCESS'].includes(status)) return 'tag-green'
  if (['待确认', 'PENDING', 'WAITING'].includes(status)) return 'tag-orange'
  if (['失败', 'FAILED'].includes(status)) return 'tag-red'
  return 'tag-blue'
}

function sceneClass(scene: string) {
  const s = (scene || '').toUpperCase()
  if (s.includes('DOCUMENT')) return 'tag-purple'
  if (s.includes('SCHEDULE')) return 'tag-orange'
  if (s.includes('KNOWLEDGE')) return 'tag-green'
  if (s.includes('TASK')) return 'tag-red'
  return 'tag-blue'
}

function timeOf(v: string) {
  if (!v) return ''
  const m = /T(\d{2}):(\d{2})/.exec(v) || /(\d{2}):(\d{2})/.exec(v)
  return m ? `${m[1]}:${m[2]}` : v.slice(0, 5)
}

/** 工作台概览：始终以接口返回为准，空数组渲染空态 */
async function loadOverview() {
  const d = await api.get('/dashboard/overview')
  if (!d) return
  const schedules = Array.isArray(d.todaySchedules) ? d.todaySchedules : []
  const pending = Array.isArray(d.pendingConfirmations) ? d.pendingConfirmations : []
  const workItems = d.workItems || {}
  const recent = Array.isArray(d.recentTasks) ? d.recentTasks : []
  const quick = Array.isArray(d.quickScenes) ? d.quickScenes : []
  const topItems = Array.isArray(workItems.topItems) ? workItems.topItems : []
  const pendingCount = workItems.pendingCount ?? pending.length

  stats.value[0].num = String(schedules.length)
  stats.value[1].num = String(pendingCount)
  stats.value[2].num = String(recent.filter((t: any) => !['已完成', 'SUCCEEDED', 'SUCCESS'].includes(t.status)).length)
  stats.value[3].num = String(pending.length)
  heroLine.value = `今天有 ${schedules.length} 场会议、${pendingCount} 项待办、${pending.length} 项任务等待你确认。试试直接告诉我你要做什么。`

  recentTasks.value = recent.slice(0, 5).map((t: any) => ({
    name: t.title || t.name || '未命名任务',
    scene: t.scene || '任务',
    sceneClass: sceneClass(t.scene),
    status: t.status || '进行中',
    statusClass: tagClass(t.status),
  }))
  todaySchedule.value = schedules.slice(0, 5).map((s: any) => ({
    time: timeOf(s.startTime || ''),
    title: s.title || '日程',
    meta: `${s.participantCount ?? 0}人 · ${s.location || '未指定'}`,
  }))
  homeTodos.value = topItems.slice(0, 5).map((t: any) => ({
    title: t.title || '待办',
    meta: `${t.dueTime || '无截止时间'} · ${t.status || ''}`,
  }))
  if (quick.length) {
    chips.value = quick.filter((q: any) => q.enabled !== false).map((q: any) => ({
      ico: sceneStyle[q.scene]?.ico || '✨',
      label: q.name,
      path: sceneStyle[q.scene]?.path || '/',
    }))
  }
}

/** 场景入口与模板推荐：空数组渲染空态 */
async function loadScenes() {
  const d = await api.get('/dashboard/scenes')
  if (!Array.isArray(d)) return
  scenes.value = d.map((s: any) => ({
    path: sceneStyle[s.scene]?.path || '/',
    ico: sceneStyle[s.scene]?.ico || '✨',
    bg: sceneStyle[s.scene]?.bg || 'var(--primary-light)',
    name: s.name,
    desc: s.description || '',
  }))
}

async function refresh() {
  if (loading.value) return
  loading.value = true
  try {
    const name = localStorage.getItem('yushou_user')
    if (name) rawName.value = name
    await Promise.all([loadOverview(), loadScenes()])
    toast('工作台数据已刷新')
  } catch {
    heroLine.value = '工作台数据加载失败，请点击刷新重试。'
    toast('工作台数据加载失败，请稍后重试')
  } finally {
    loading.value = false
  }
}

/** 点击「全部 →」刷新办公场景 */
async function showScenes() {
  try {
    await loadScenes()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

function go(path: string) {
  router.push(path)
}

function nowTime() {
  const d = new Date()
  const hh = String(d.getHours()).padStart(2, '0')
  const mm = String(d.getMinutes()).padStart(2, '0')
  return `${hh}:${mm}`
}

async function scrollChatBottom() {
  await nextTick()
  if (chatScrollEl.value) chatScrollEl.value.scrollTop = chatScrollEl.value.scrollHeight
}

/** 工作台直接对话：流式输出，不再跳转独立对话页 */
async function sendChat() {
  const text = homeInput.value.trim()
  if (!text || streaming.value) return
  homeInput.value = ''

  const history = chatMessages.value.slice(-20).map(m => ({
    role: m.role,
    content: m.content,
  }))
  chatMessages.value.push({ role: 'user', content: text, time: nowTime() })
  const idx = chatMessages.value.length
  chatMessages.value.push({ role: 'assistant', content: '', time: '' })
  streaming.value = true
  await scrollChatBottom()

  try {
    await streamChat(text, history, {
      onDelta: delta => {
        chatMessages.value[idx].content += delta
        void scrollChatBottom()
      },
      onDone: meta => {
        if (meta.model) {
          modelLabel.value = `Qwen · ${meta.model}${meta.fallback ? '（降级）' : ''}`
        }
      },
    })
    if (!chatMessages.value[idx].content) {
      chatMessages.value[idx].content = '（模型未返回内容，请重试）'
    }
  } catch (e) {
    const message = (e as Error).message || '对话请求失败'
    if (!chatMessages.value[idx].content) {
      chatMessages.value[idx].content = `（${message}）`
    }
    toast(message)
  } finally {
    chatMessages.value[idx].time = `${modelLabel.value} · ${nowTime()}`
    streaming.value = false
    await scrollChatBottom()
  }
}

function clearChat() {
  if (streaming.value) return
  chatMessages.value = []
}

onMounted(refresh)
</script>

<template>
  <section class="page active">
    <div class="home-hero">
      <h2>{{ greeting }}，{{ userName }}</h2>
      <p>{{ heroLine }}</p>
      <div style="margin-top: 8px">
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="refresh">
          {{ loading ? '请求中…' : '⟳ 刷新工作台数据' }}
        </button>
      </div>
    </div>

    <div class="card input-card">
      <textarea
        v-model="homeInput"
        placeholder="描述你要做的事，例如：把昨天的周会录音转成纪要并发给参会人…"
        @keydown.enter.exact.prevent="sendChat"
      ></textarea>
      <div class="input-tools">
        <div style="flex: 1"></div>
        <button class="btn btn-primary" :disabled="streaming" @click="sendChat">
          {{ streaming ? '回复中…' : '发送 →' }}
        </button>
      </div>
    </div>

    <div v-if="chatMessages.length" class="card card-pad" style="margin-top: 12px">
      <div class="card-title">
        对话
        <span style="font-size: 12px; font-weight: 400; color: var(--text-3)">{{ modelLabel }}</span>
        <span class="more" @click="clearChat">清空对话</span>
      </div>
      <div ref="chatScrollEl" class="chat-scroll" style="max-height: 420px; padding: 0 4px; max-width: none">
        <div
          v-for="(m, i) in chatMessages"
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
    </div>

    <div class="quick-chips">
      <div v-for="c in chips" :key="c.path" class="chip" @click="go(c.path)">
        {{ c.ico }} {{ c.label }}
      </div>
    </div>

    <div class="grid grid-4" style="margin-top: 16px">
      <div v-for="s in stats" :key="s.label" class="card stat-card">
        <div class="stat-ico" :style="{ background: s.bg }">{{ s.ico }}</div>
        <div class="stat-num">{{ s.num }}</div>
        <div class="stat-label">{{ s.label }}</div>
      </div>
    </div>

    <div class="home-grid">
      <div>
        <div class="grid grid-2">
          <div class="card card-pad">
            <div class="card-title">
              办公场景
              <span class="more" style="cursor: pointer" @click="showScenes">全部 →</span>
            </div>
            <div v-if="!scenes.length" class="empty-hint">暂无可用场景</div>
            <div v-else class="scene-grid" style="grid-template-columns: repeat(2, 1fr)">
              <div
                v-for="(s, idx) in scenes"
                :key="`${s.path}-${idx}`"
                class="scene-card card"
                @click="go(s.path)"
              >
                <div class="scene-ico" :style="{ background: s.bg }">{{ s.ico }}</div>
                <div class="scene-name">{{ s.name }}</div>
                <div class="scene-desc">{{ s.desc }}</div>
              </div>
            </div>
          </div>

          <div class="card card-pad">
            <div class="card-title">
              最近任务
              <span class="more" @click="go('/tasks')">任务中心 →</span>
            </div>
            <table v-if="recentTasks.length">
              <tr>
                <th>任务</th>
                <th>场景</th>
                <th>状态</th>
              </tr>
              <tr v-for="(t, idx) in recentTasks" :key="`${t.name}-${idx}`">
                <td>{{ t.name }}</td>
                <td><span class="tag" :class="t.sceneClass">{{ t.scene }}</span></td>
                <td><span class="tag" :class="t.statusClass">{{ t.status }}</span></td>
              </tr>
            </table>
            <div v-else class="empty-hint">暂无最近任务</div>
          </div>
        </div>
      </div>

      <div>
        <div class="card card-pad" style="margin-bottom: 16px">
          <div class="card-title">今日日程</div>
          <div v-if="!todaySchedule.length" class="empty-hint">今日暂无日程</div>
          <div v-for="(s, idx) in todaySchedule" :key="`${s.time}-${idx}`" class="todo-item">
            <div class="todo-time">{{ s.time }}</div>
            <div>
              <div class="todo-title">{{ s.title }}</div>
              <div class="todo-meta">{{ s.meta }}</div>
            </div>
          </div>
        </div>

        <div class="card card-pad">
          <div class="card-title">
            我的待办
            <span class="more" @click="go('/calendar')">日程管理 →</span>
          </div>
          <div v-if="!homeTodos.length" class="empty-hint">暂无待办</div>
          <div v-for="(t, idx) in homeTodos" :key="`${t.title}-${idx}`" class="todo-item">
            <div class="todo-check"></div>
            <div style="flex: 1">
              <div class="todo-title">{{ t.title }}</div>
              <div class="todo-meta">{{ t.meta }}</div>
            </div>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>
