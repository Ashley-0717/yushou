<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'
import { t } from '../i18n'
import { formatLocalTime } from '../utils/time'

const activeFilter = ref('ALL')
const keyword = ref('')
const loading = ref(false)
const live = ref(false)

const filters = computed(() => [
  { key: 'ALL', label: t('tasks.filterAll'), status: '' },
  { key: 'RUNNING', label: t('tasks.filterRunning'), status: 'RUNNING' },
  { key: 'WAITING_CONFIRM', label: t('tasks.filterPending'), status: 'WAITING_CONFIRM' },
  { key: 'SUCCEEDED', label: t('tasks.filterDone'), status: 'SUCCEEDED' },
])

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

function statusLabel(status: string): string {
  const s = String(status || '').trim()
  if (['已完成', 'SUCCEEDED', 'SUCCESS'].includes(s)) return t('tasks.statusDone')
  if (['待确认', 'PENDING', 'WAITING_CONFIRM', 'WAITING'].includes(s)) return t('tasks.statusPending')
  if (['失败', 'FAILED'].includes(s)) return t('tasks.statusFailed')
  if (['进行中', 'RUNNING'].includes(s)) return t('tasks.statusRunning')
  return s || '—'
}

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
    const statusMap: Record<string, string> = {
      RUNNING: 'RUNNING',
      WAITING_CONFIRM: 'WAITING_CONFIRM',
      SUCCEEDED: 'SUCCEEDED',
    }
    const status = statusMap[activeFilter.value]
    if (status) params.status = status
    if (keyword.value.trim()) params.keyword = keyword.value.trim()
    const d = await api.get('/tasks', params)
    live.value = true
    const list = d?.list || []
    tasks.value = list.map((row: any) => ({
      taskId: String(row.taskId || row.id || ''),
      name: row.title || row.name || t('tasks.unnamed'),
      code: String(row.taskId || row.code || ''),
      scene: row.scene || t('tasks.defaultScene'),
      sceneClass: sceneClass(row.scene),
      agent: row.agentName || row.agentType || row.scene || t('tasks.defaultAgent'),
      status: statusLabel(row.status || 'RUNNING'),
      statusClass: tagClass(row.status),
      duration: row.elapsedMs ? t('tasks.seconds', { n: (row.elapsedMs / 1000).toFixed(1) }) : '—',
      created: row.createdAt ? formatLocalTime(row.createdAt) : '',
    }))
  } catch {
    live.value = false
    tasks.value = []
  } finally {
    loading.value = false
  }
}

async function setFilter(key: string) {
  activeFilter.value = key
  await load()
}

/** 查看任务详情：读取基本信息、执行步骤与事件 */
async function onAction(row: TaskRow) {
  if (!row.taskId) return
  try {
    const [detail, steps, events] = await Promise.all([
      api.get(`/tasks/${row.taskId}`),
      api.get(`/tasks/${row.taskId}/steps`),
      api.get(`/tasks/${row.taskId}/events`),
    ])
    const stepCount = Array.isArray(steps) ? steps.length : (steps?.list?.length ?? 0)
    const eventCount = events?.events?.length ?? events?.total ?? 0
    toast(
      t('tasks.detailToast', {
        name: row.name,
        status: statusLabel(detail?.status || row.status),
        steps: stepCount,
        events: eventCount,
      }),
    )
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

onMounted(load)
</script>

<template>
  <section class="page active">
    <div class="card card-pad">
      <div class="card-title">{{ t('nav.tasks') }}</div>
      <div style="display: flex; gap: 8px; margin-bottom: 16px; align-items: center; flex-wrap: wrap">
        <button
          v-for="f in filters"
          :key="f.key"
          class="btn btn-sm"
          :class="activeFilter === f.key ? 'btn-primary' : 'btn-ghost'"
          @click="setFilter(f.key)"
        >
          {{ f.label }}
        </button>
        <div style="flex: 1"></div>
        <input
          v-model="keyword"
          class="chat-input"
          style="width: 200px; height: 32px"
          :placeholder="t('tasks.searchPlaceholder')"
          @keydown.enter.exact.prevent="load"
        />
        <button class="btn btn-ghost btn-sm" :disabled="loading" @click="load">
          {{ loading ? t('tasks.searching') : t('tasks.search') }}
        </button>
      </div>

      <table>
        <tr>
          <th>{{ t('tasks.thTask') }}</th>
          <th>{{ t('tasks.thScene') }}</th>
          <th>{{ t('tasks.thAgent') }}</th>
          <th>{{ t('tasks.thStatus') }}</th>
          <th>{{ t('tasks.thDuration') }}</th>
          <th>{{ t('tasks.thCreated') }}</th>
          <th>{{ t('tasks.thAction') }}</th>
        </tr>
        <tr v-if="!loading && !tasks.length">
          <td colspan="7" style="text-align: center; color: var(--text-3); padding: 28px 0">
            {{ live ? t('tasks.empty') : t('tasks.loadFailed') }}
          </td>
        </tr>
        <tr v-for="task in tasks" :key="task.code || task.name">
          <td>
            <b>{{ task.name }}</b><br />
            <span style="font-size:calc(11.5px * var(--fs, 1)); color: var(--text-3)">{{ task.code }}</span>
          </td>
          <td><span class="tag" :class="task.sceneClass">{{ task.scene }}</span></td>
          <td>{{ task.agent }}</td>
          <td><span class="tag" :class="task.statusClass">{{ task.status }}</span></td>
          <td>{{ task.duration }}</td>
          <td>{{ task.created }}</td>
          <td>
            <button class="btn btn-ghost btn-sm" @click="onAction(task)">{{ t('tasks.viewDetail') }}</button>
          </td>
        </tr>
      </table>
    </div>
  </section>
</template>
