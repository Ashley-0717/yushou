<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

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
const live = ref(false)
const heroLine = ref('正在加载工作台数据…')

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
  { ico: '✅', label: '查看待办', path: '/todo' },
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

/** 6.1 工作台概览：始终以接口返回为准，空数组渲染空态，不使用原型假数据兜底 */
async function loadOverview() {
  const d = await api.get('/dashboard/overview')
  if (!d) return
  live.value = true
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
      path: sceneStyle[q.scene]?.path || '/chat',
    }))
  }
}

/** 6.2 场景入口与模板推荐：空数组渲染空态，不使用原型假数据兜底 */
async function loadScenes() {
  const d = await api.get('/dashboard/scenes')
  if (!Array.isArray(d)) return
  live.value = true
  scenes.value = d.map((s: any) => ({
    path: sceneStyle[s.scene]?.path || '/chat',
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
    toast('工作台数据已从后端刷新')
  } catch {
    live.value = false
    heroLine.value = '工作台数据加载失败，请点击刷新重试。'
    toast('工作台数据加载失败，请稍后重试')
  } finally {
    loading.value = false
  }
}

/** 点击「全部 →」主动发起一次 6.2 请求 */
async function showScenes() {
  try {
    const d = await api.get('/dashboard/scenes')
    toast(`后端返回 ${Array.isArray(d) ? d.length : 0} 个可用场景`)
    if (Array.isArray(d)) await loadScenes()
  } catch {
    /* 拦截器已提示 */
  }
}

function go(path: string) {
  router.push(path)
}

function goChat() {
  const text = homeInput.value.trim()
  router.push({ path: '/chat', query: text ? { q: text } : undefined })
  homeInput.value = ''
}

function toolClick(name: string) {
  toast(`${name}（原型演示）`)
}

onMounted(refresh)
</script>

<template>
  <section class="page active">
    <div class="home-hero">
      <h2>{{ greeting }}，{{ userName }}</h2>
      <p>{{ heroLine }}</p>
      <div style="margin-top: 8px; display: flex; align-items: center; gap: 10px">
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="refresh">
          {{ loading ? '请求中…' : '⟳ 刷新工作台数据' }}
        </button>
        <span style="font-size: 11.5px; color: var(--text-3)">
          {{ live ? '● 已连接后端（6.1 / 6.2）' : '○ 后端未连接或加载失败，暂无数据' }}
        </span>
      </div>
    </div>

    <div class="card input-card">
      <textarea
        v-model="homeInput"
        placeholder="描述你要做的事，例如：把昨天的周会录音转成纪要并发给参会人…"
        @keydown.enter.exact.prevent="goChat"
      ></textarea>
      <div class="input-tools">
        <div class="left">
          <button class="tool-btn" title="上传附件" @click="toolClick('上传附件')">📎</button>
          <button class="tool-btn" title="语音输入" @click="toolClick('语音输入')">🎤</button>
          <button class="tool-btn" title="引用知识库" @click="toolClick('引用知识库')">📚</button>
        </div>
        <div style="flex: 1"></div>
        <button class="btn btn-primary" @click="goChat">发送 →</button>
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
          <div class="card-title">待办提醒</div>
          <div v-if="!homeTodos.length" class="empty-hint">暂无待办提醒</div>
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
