<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

const router = useRouter()
const activeFilter = ref('全部')
const keyword = ref('')
const loading = ref(false)
const live = ref(false)

const filters = ['全部', '进行中', '待确认', '已完成']

interface TaskRow {
  taskId?: string
  name: string
  code: string
  scene: string
  sceneClass: string
  agent: string
  status: string
  statusClass: string
  duration: string
  created: string
  action: string
  target: string
}

const tasks = ref<TaskRow[]>([
  {
    name: '客户回访会议纪要', code: 'MT-20261223-017', scene: '会议纪要', sceneClass: 'tag-blue',
    agent: '会议纪要 Agent', status: '待确认', statusClass: 'tag-orange', duration: '3分42秒',
    created: '今天 16:30', action: '处理', target: '/meeting',
  },
  {
    name: 'Q4 产品方案解析与摘要', code: 'DOC-20261223-009', scene: '文档处理', sceneClass: 'tag-purple',
    agent: '文档处理 Agent', status: '已完成', statusClass: 'tag-green', duration: '1分08秒',
    created: '今天 14:20', action: '查看', target: '/docs',
  },
  {
    name: '下周三评审会议安排', code: 'CAL-20261223-004', scene: '日程管理', sceneClass: 'tag-orange',
    agent: '日程管理 Agent', status: '进行中', statusClass: 'tag-blue', duration: '—',
    created: '今天 11:05', action: '查看', target: '/calendar',
  },
  {
    name: '报销流程咨询', code: 'KB-20261222-031', scene: '知识问答', sceneClass: 'tag-green',
    agent: '知识问答 Agent', status: '已完成', statusClass: 'tag-green', duration: '4秒',
    created: '昨天 10:12', action: '查看', target: '/kb',
  },
  {
    name: '供应商对账数据核对', code: 'TSK-20261222-015', scene: '任务协同', sceneClass: 'tag-red',
    agent: '任务规划 Agent', status: '失败', statusClass: 'tag-red', duration: '2分15秒',
    created: '昨天 09:40', action: '重试', target: '',
  },
  {
    name: '周报初稿生成', code: 'DOC-20261221-002', scene: '文档处理', sceneClass: 'tag-purple',
    agent: '文档处理 Agent', status: '已完成', statusClass: 'tag-green', duration: '58秒',
    created: '12-21', action: '查看', target: '/docs',
  },
])

function tagClass(status: string) {
  if (['已完成', 'SUCCEEDED', 'SUCCESS'].includes(status)) return 'tag-green'
  if (['待确认', 'PENDING', 'WAITING_CONFIRM'].includes(status)) return 'tag-orange'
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

function scenePath(scene: string) {
  const s = (scene || '').toUpperCase()
  if (s.includes('MEETING')) return '/meeting'
  if (s.includes('DOCUMENT')) return '/docs'
  if (s.includes('SCHEDULE')) return '/calendar'
  if (s.includes('KNOWLEDGE')) return '/kb'
  return '/chat'
}

/** 13.2 任务列表：筛选与关键字都走后端查询参数 */
async function load() {
  if (loading.value) return
  loading.value = true
  try {
    const params: Record<string, any> = { pageSize: 50 }
    const statusMap: Record<string, string> = { 进行中: 'RUNNING', 待确认: 'WAITING_CONFIRM', 已完成: 'SUCCEEDED' }
    if (statusMap[activeFilter.value]) params.status = statusMap[activeFilter.value]
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    const d = await api.get('/tasks', params)
    live.value = true
    const list = d?.list || []
    if (!list.length) {
      toast(`后端返回 0 条任务，继续展示原型数据（筛选：${activeFilter.value}）`)
      return
    }
    tasks.value = list.map((t: any) => ({
      taskId: String(t.taskId || t.id || ''),
      name: t.title || t.name || '未命名任务',
      code: String(t.taskId || t.code || ''),
      scene: t.scene || '任务',
      sceneClass: sceneClass(t.scene),
      agent: t.agentName || t.agentType || t.scene || '智能体',
      status: t.status || '进行中',
      statusClass: tagClass(t.status),
      duration: t.elapsedMs ? `${(t.elapsedMs / 1000).toFixed(1)}秒` : '—',
      created: t.createdAt || '',
      action: t.status === 'FAILED' ? '重试' : '处理',
      target: scenePath(t.scene),
    }))
  } catch {
    live.value = false
  } finally {
    loading.value = false
  }
}

async function setFilter(f: string) {
  activeFilter.value = f
  await load()
}

/** 13.1 手工创建任务（写操作需 Idempotency-Key，返回 HTTP 202） */
async function createTask() {
  try {
    const d = await api.post('/tasks', {
      scene: 'TASK_COLLABORATION',
      title: '前端联调新建任务',
      input: { source: 'web-prototype' },
    }, true)
    toast(`任务已受理：${d?.taskId || d?.id || 'ok'}`)
    await load()
  } catch {
    /* 拦截器已提示 */
  }
}

/** 点击「处理/查看」：真实任务走 13.3/13.4/13.5，原型行仍走页面跳转 */
async function onAction(t: TaskRow) {
  if (!t.taskId) {
    if (t.action === '重试') toast('已重新排队（原型演示）')
    else if (t.target) router.push(t.target)
    return
  }
  try {
    const [detail, steps, events] = await Promise.all([
      api.get(`/tasks/${t.taskId}`),
      api.get(`/tasks/${t.taskId}/steps`),
      api.get(`/tasks/${t.taskId}/events`),
    ])
    const stepCount = Array.isArray(steps) ? steps.length : (steps?.list?.length ?? 0)
    toast(`任务 ${t.taskId}：状态 ${detail?.status || '—'} · ${stepCount} 个步骤 · ${events?.events?.length ?? events?.total ?? 0} 条事件`)
  } catch {
    /* 拦截器已提示 */
  }
}

function search() {
  void load()
}

onMounted(load)
</script>

<template>
  <section class="page active">
    <div class="card card-pad">
      <div class="card-title">
        任务中心
        <span style="font-size: 11.5px; color: var(--text-3); margin-left: 8px">
          {{ live ? '● 已连接后端（13.2）' : '○ 原型数据' }}
        </span>
      </div>
      <div style="display: flex; gap: 8px; margin-bottom: 16px">
        <button class="btn btn-primary btn-sm" @click="createTask">＋ 新建任务</button>
        <button
          v-for="f in filters"
          :key="f"
          class="btn btn-sm"
          :class="activeFilter === f ? 'btn-primary' : 'btn-ghost'"
          @click="setFilter(f)"
        >
          {{ f }}
        </button>
        <div style="flex: 1"></div>
        <div class="search-box" style="width: 200px; height: 32px; cursor: pointer" @click="search">
          🔍 {{ keyword || '筛选任务（点此按关键字查询）' }}
        </div>
      </div>

      <table>
        <tr>
          <th>任务</th>
          <th>场景</th>
          <th>执行智能体</th>
          <th>状态</th>
          <th>耗时</th>
          <th>创建时间</th>
          <th>操作</th>
        </tr>
        <tr
          v-for="t in tasks"
          :key="t.code"
          v-show="activeFilter === '全部' || live || activeFilter === t.status"
        >
          <td>
            <b>{{ t.name }}</b><br />
            <span style="font-size: 11.5px; color: var(--text-3)">{{ t.code }}</span>
          </td>
          <td><span class="tag" :class="t.sceneClass">{{ t.scene }}</span></td>
          <td>{{ t.agent }}</td>
          <td><span class="tag" :class="t.statusClass">{{ t.status }}</span></td>
          <td>{{ t.duration }}</td>
          <td>{{ t.created }}</td>
          <td>
            <button class="btn btn-ghost btn-sm" @click="onAction(t)">{{ t.action }}</button>
          </td>
        </tr>
      </table>
    </div>
  </section>
</template>
