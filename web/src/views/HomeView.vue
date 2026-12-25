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
const heroLine = ref('今天有 3 场会议、5 项待办、1 项任务等待你确认。试试直接告诉我你要做什么。')

const stats = ref([
  { ico: '📅', bg: 'var(--primary-light)', num: '3', label: '今日日程' },
  { ico: '⏳', bg: 'var(--orange-bg)', num: '5', label: '待办事项' },
  { ico: '🤖', bg: 'var(--purple-bg)', num: '2', label: '进行中任务' },
  { ico: '✋', bg: 'var(--red-bg)', num: '1', label: '待我确认' },
])

const sceneStyle: Record<string, { path: string; ico: string; bg: string }> = {
  MEETING_MINUTES: { path: '/meeting', ico: '📝', bg: 'var(--primary-light)' },
  DOCUMENT_PROCESSING: { path: '/docs', ico: '📄', bg: 'var(--purple-bg)' },
  SCHEDULE_MANAGEMENT: { path: '/calendar', ico: '📅', bg: 'var(--orange-bg)' },
  KNOWLEDGE_QA: { path: '/kb', ico: '🔍', bg: 'var(--green-bg)' },
  TASK_COLLABORATION: { path: '/tasks', ico: '✅', bg: 'var(--red-bg)' },
}

const scenes = ref([
  { path: '/meeting', ico: '📝', bg: 'var(--primary-light)', name: '会议纪要', desc: '录音转写、发言人分离、结构化纪要' },
  { path: '/kb', ico: '🔍', bg: 'var(--green-bg)', name: '知识问答', desc: '权限感知检索，答案带引用溯源' },
  { path: '/calendar', ico: '📅', bg: 'var(--orange-bg)', name: '日程管理', desc: '自然语言创建、冲突检测、改期取消' },
  { path: '/docs', ico: '📄', bg: 'var(--purple-bg)', name: '文档处理', desc: '解析、摘要、改写、导出 Word/PDF' },
])

const recentTasks = ref([
  { name: '客户回访会议纪要', scene: '会议纪要', sceneClass: 'tag-blue', status: '待确认', statusClass: 'tag-orange' },
  { name: 'Q4 产品方案解析', scene: '文档处理', sceneClass: 'tag-purple', status: '已完成', statusClass: 'tag-green' },
  { name: '下周评审会议安排', scene: '日程管理', sceneClass: 'tag-orange', status: '进行中', statusClass: 'tag-blue' },
  { name: '报销流程咨询', scene: '知识问答', sceneClass: 'tag-green', status: '已完成', statusClass: 'tag-green' },
])

const todaySchedule = ref([
  { time: '14:00', title: '产品评审会', meta: '3人 · 会议室A' },
  { time: '16:30', title: '客户回访', meta: '线上 · 45分钟' },
  { time: '18:00', title: '部门周会', meta: '5人 · 大会议室' },
])

const homeTodos = ref([
  { title: '提交 Q4 需求文档', meta: '今天截止 · 文档处理提取' },
  { title: '回复客户邮件', meta: '明天截止 · 手动创建' },
  { title: '准备评审材料', meta: '周五截止 · 会议纪要提取' },
])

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

/** 6.1 工作台概览：后端有数据时覆盖原型假数据 */
async function loadOverview() {
  const d = await api.get('/dashboard/overview')
  if (!d) return
  live.value = true
  const schedules = d.todaySchedules || []
  const pending = d.pendingConfirmations || []
  const workItems = d.workItems || {}
  const recent = d.recentTasks || []
  const quick = d.quickScenes || []

  stats.value[0].num = String(schedules.length)
  stats.value[1].num = String(workItems.pendingCount ?? pending.length)
  stats.value[2].num = String(recent.filter((t: any) => !['已完成', 'SUCCEEDED'].includes(t.status)).length)
  stats.value[3].num = String(d.unreadNotificationCount ?? pending.length)
  heroLine.value = `今天有 ${schedules.length} 场会议、${workItems.pendingCount ?? 0} 项待办、${pending.length} 项任务等待你确认。试试直接告诉我你要做什么。`

  if (recent.length) {
    recentTasks.value = recent.slice(0, 5).map((t: any) => ({
      name: t.title || t.name || '未命名任务',
      scene: t.scene || '任务',
      sceneClass: sceneClass(t.scene),
      status: t.status || '进行中',
      statusClass: tagClass(t.status),
    }))
  }
  if (schedules.length) {
    todaySchedule.value = schedules.slice(0, 5).map((s: any) => ({
      time: timeOf(s.startTime || ''),
      title: s.title || '日程',
      meta: `${s.participantCount ?? 0}人 · ${s.location || '未指定'}`,
    }))
  }
  if (workItems.topItems?.length) {
    homeTodos.value = workItems.topItems.slice(0, 5).map((t: any) => ({
      title: t.title || '待办',
      meta: `${t.dueTime || '无截止时间'} · ${t.status || ''}`,
    }))
  }
  if (quick.length) {
    chips.value = quick.filter((q: any) => q.enabled !== false).map((q: any) => ({
      ico: sceneStyle[q.scene]?.ico || '✨',
      label: q.name,
      path: sceneStyle[q.scene]?.path || '/chat',
    }))
  }
}

/** 6.2 场景入口与模板推荐 */
async function loadScenes() {
  const d = await api.get('/dashboard/scenes')
  if (!Array.isArray(d) || !d.length) return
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
    toast('后端未连通，当前展示原型数据')
  } finally {
    loading.value = false
  }
}

/** 点击「全部 →」主动发起一次 6.2 请求 */
async function showScenes() {
  try {
    const d = await api.get('/dashboard/scenes')
    toast(`后端返回 ${Array.isArray(d) ? d.length : 0} 个可用场景`)
    if (Array.isArray(d) && d.length) await loadScenes()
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
          {{ live ? '● 已连接后端（6.1 / 6.2）' : '○ 后端连接异常，当前展示原型预览' }}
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
            <div class="scene-grid" style="grid-template-columns: repeat(2, 1fr)">
              <div
                v-for="s in scenes"
                :key="s.path"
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
            <table>
              <tr>
                <th>任务</th>
                <th>场景</th>
                <th>状态</th>
              </tr>
              <tr v-for="t in recentTasks" :key="t.name">
                <td>{{ t.name }}</td>
                <td><span class="tag" :class="t.sceneClass">{{ t.scene }}</span></td>
                <td><span class="tag" :class="t.statusClass">{{ t.status }}</span></td>
              </tr>
            </table>
          </div>
        </div>
      </div>

      <div>
        <div class="card card-pad" style="margin-bottom: 16px">
          <div class="card-title">今日日程</div>
          <div v-for="s in todaySchedule" :key="s.time" class="todo-item">
            <div class="todo-time">{{ s.time }}</div>
            <div>
              <div class="todo-title">{{ s.title }}</div>
              <div class="todo-meta">{{ s.meta }}</div>
            </div>
          </div>
        </div>

        <div class="card card-pad">
          <div class="card-title">待办提醒</div>
          <div v-for="t in homeTodos" :key="t.title" class="todo-item">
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
