<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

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
}

const tasks = ref<TaskRow[]>([])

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

/** 任务列表：筛选与关键字都走后端查询参数 */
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
    }))
  } catch {
    live.value = false
    tasks.value = []
  } finally {
    loading.value = false
  }
}

async function setFilter(f: string) {
  activeFilter.value = f
  await load()
}

/** 查看任务详情：读取基本信息、执行步骤与事件 */
async function onAction(t: TaskRow) {
  if (!t.taskId) return
  try {
    const [detail, steps, events] = await Promise.all([
      api.get(`/tasks/${t.taskId}`),
      api.get(`/tasks/${t.taskId}/steps`),
      api.get(`/tasks/${t.taskId}/events`),
    ])
    const stepCount = Array.isArray(steps) ? steps.length : (steps?.list?.length ?? 0)
    toast(`任务 ${t.name}：状态 ${detail?.status || t.status} · ${stepCount} 个步骤 · ${events?.events?.length ?? events?.total ?? 0} 条事件`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

onMounted(load)
</script>

<template>
  <section class="page active">
    <div class="card card-pad">
      <div class="card-title">任务中心</div>
      <div style="display: flex; gap: 8px; margin-bottom: 16px; align-items: center; flex-wrap: wrap">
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
        <input
          v-model="keyword"
          class="chat-input"
          style="width: 200px; height: 32px"
          placeholder="搜索任务名称"
          @keydown.enter.exact.prevent="load"
        />
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="load">
          {{ loading ? '查询中…' : '搜索' }}
        </button>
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
        <tr v-if="!loading && !tasks.length">
          <td colspan="7" style="text-align: center; color: var(--text-3); padding: 28px 0">
            {{ live ? '暂无符合条件的任务' : '任务加载失败，请稍后重试' }}
          </td>
        </tr>
        <tr v-for="t in tasks" :key="t.code || t.name">
          <td>
            <b>{{ t.name }}</b><br />
            <span style="font-size:calc(11.5px * var(--fs, 1)); color: var(--text-3)">{{ t.code }}</span>
          </td>
          <td><span class="tag" :class="t.sceneClass">{{ t.scene }}</span></td>
          <td>{{ t.agent }}</td>
          <td><span class="tag" :class="t.statusClass">{{ t.status }}</span></td>
          <td>{{ t.duration }}</td>
          <td>{{ t.created }}</td>
          <td>
            <button class="btn btn-ghost btn-sm" @click="onAction(t)">查看详情</button>
          </td>
        </tr>
      </table>
    </div>
  </section>
</template>
