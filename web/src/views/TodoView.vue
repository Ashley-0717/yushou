<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

interface TodoItem {
  id: number | string
  title: string
  source: string
  sourceClass: string
  meta: string
  done: boolean
  confirmationId?: string
  notificationId?: string
  workItemId?: string
  version?: number
  status?: string
  priority?: string
  syncStatus?: string
}

const todos = ref<TodoItem[]>([])
const live = ref(false)
const board = ref<any>(null)
const detail = ref<any>(null)
const comments = ref<any[]>([])
const editTitle = ref('')
const commentText = ref('')
const showCreate = ref(false)
const newItem = ref({ title: '', priority: 'MEDIUM', dueTime: '' })
const extractText = ref('')

function localToGmt(v: string) {
  if (!v) return ''
  const d = new Date(v.length === 16 ? `${v}:00` : v)
  return Number.isNaN(d.getTime()) ? '' : d.toISOString().slice(0, 19).replace('T', ' ')
}
function gmtToLocal(gmt: string) {
  if (!gmt) return ''
  const d = new Date(String(gmt).replace(' ', 'T') + 'Z')
  if (Number.isNaN(d.getTime())) return String(gmt)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`
}
function sourceLabel(s: string) {
  const map: Record<string, string> = {
    MANUAL: '手动创建', MEETING_MINUTES: '会议纪要提取', CONVERSATION: '对话提取',
    CONVERSATION_MESSAGE: '对话提取', DOCUMENT: '文档提取', MESSAGE: '消息提取',
  }
  return map[s] || s || '业务待办'
}
function sourceCls(s: string) {
  if (s === 'MEETING_MINUTES') return 'tag-blue'
  if (s === 'CONVERSATION' || s === 'CONVERSATION_MESSAGE') return 'tag-purple'
  if (s === 'DOCUMENT') return 'tag-green'
  return 'tag-gray'
}
function toRow(w: any): TodoItem {
  return {
    id: `w-${w.workItemId}`,
    title: w.title || '未命名待办',
    source: sourceLabel(w.sourceType),
    sourceClass: sourceCls(w.sourceType),
    meta: `责任人：${w.ownerName || '—'} · 截止 ${w.dueTime ? gmtToLocal(w.dueTime) : '待定'} · ${w.priority || 'MEDIUM'} · ${w.syncStatus || 'NOT_SYNCED'}`,
    done: w.status === 'DONE',
    workItemId: String(w.workItemId || ''),
    version: Number(w.version || 0),
    status: w.status,
    priority: w.priority,
    syncStatus: w.syncStatus,
  }
}

/** 待办列表 + 看板 + 通知 + 确认单 */
async function load() {
  try {
    const [wi, bo, msg, conf] = await Promise.all([
      api.get('/work_items', { view: 'mine', pageSize: 50 }),
      api.get('/work_items/board', { view: 'mine' }),
      api.get('/messages', { pageSize: 50 }),
      api.get('/confirmations', { pageSize: 50 }),
    ])
    live.value = true
    board.value = bo
    const rows: TodoItem[] = []
    for (const c of conf?.list || []) {
      rows.push({
        id: `c-${c.confirmationId || c.id}`,
        title: c.title || c.confirmationType || '待确认事项',
        source: '待我确认', sourceClass: 'tag-orange',
        meta: `类型 ${c.confirmationType || '—'} · 过期 ${c.expiresAt || '—'}`,
        done: false, confirmationId: String(c.confirmationId || c.id || ''),
        version: Number(c.version ?? 0),
        status: c.status,
      })
    }
    for (const n of msg?.list || []) {
      rows.push({
        id: `n-${n.notificationId || n.id}`,
        title: n.title || n.content || '通知',
        source: n.messageType || '通知',
        sourceClass: n.readStatus === 'UNREAD' ? 'tag-blue' : 'tag-gray',
        meta: `${n.bizType || '系统'} · ${n.createdAt || ''}`,
        done: n.readStatus === 'READ',
        notificationId: String(n.notificationId || n.id || ''),
      })
    }
    const items: TodoItem[] = (wi?.list || []).map(toRow)
    if (items.length) rows.push(...items)
    todos.value = rows
  } catch {
    live.value = false
    board.value = null
    todos.value = []
  }
}

/** 新建待办 */
async function createItem() {
  if (!newItem.value.title.trim()) return toast('请填写待办标题')
  try {
    const d = await api.post('/work_items', {
      title: newItem.value.title.trim(),
      priority: newItem.value.priority,
      dueTime: localToGmt(newItem.value.dueTime),
    }, true)
    toast(`待办已创建${d?.workItemId ? `：${d.workItemId}` : ''}`)
    newItem.value.title = ''
    showCreate.value = false
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 从内容提取待办（异步任务，结果在任务中心查看） */
async function extractItems() {
  if (!extractText.value.trim()) return toast('请填写待提取内容')
  try {
    const d = await api.post('/work_item_extractions', { sourceType: 'TEXT', text: extractText.value.trim() }, true)
    toast(`提取任务已受理${d?.taskId ? `：${d.taskId}` : ''}，可在任务中心查看结果`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 勾选：业务待办走状态流转；确认单提交批准；通知标记已读 */
async function toggle(t: TodoItem) {
  const before = t.done
  t.done = !t.done
  try {
    if (t.workItemId) {
      const target = t.done ? 'DONE' : 'TODO'
      const d = await api.put(`/work_items/${t.workItemId}/status`,
        { status: target, version: t.version ?? 0, comment: '通过待办列表更新状态' }, true)
      t.version = Number(d?.version ?? (t.version ?? 0) + 1)
      t.status = target
      toast(t.done ? `已完成：${t.title}` : `已恢复：${t.title}`)
    } else if (t.confirmationId) {
      // 乐观锁：回传列表实时 version，缺省会被后端 400 / A0401「version is required」拒绝
      await api.post(`/confirmations/${t.confirmationId}/decisions`,
        { decision: 'APPROVE', version: t.version ?? 0 }, true)
      toast('确认已提交')
      await load()
    } else if (t.notificationId && t.done) {
      await api.put('/messages/read_flags', { readStatus: 'READ', notificationIds: [t.notificationId] }, true)
      toast('已标记为已读')
    } else {
      toast(t.done ? `已完成：${t.title}` : `已恢复：${t.title}`)
    }
  } catch {
    t.done = before
  }
}

/** 待办详情 + 评论列表 */
async function openDetail(t: TodoItem) {
  if (!t.workItemId) return toast(t.confirmationId ? '确认事项请通过左侧勾选提交决策' : '通知条目不支持编辑')
  try {
    const [d, c] = await Promise.all([
      api.get(`/work_items/${t.workItemId}`),
      api.get(`/work_items/${t.workItemId}/comments`, { pageSize: 20 }),
    ])
    detail.value = d
    editTitle.value = d?.title || t.title
    comments.value = c?.list || []
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 修改待办 */
async function updateItem() {
  const d = detail.value
  if (!d) return
  try {
    const r = await api.put(`/work_items/${d.workItemId}`, { version: d.version, title: editTitle.value }, true)
    detail.value = r
    toast(`已保存，版本 v${r?.version}`)
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 推进状态（TODO→DOING→DONE→TODO） */
async function advanceStatus() {
  const d = detail.value
  if (!d) return
  const next: Record<string, string> = { TODO: 'DOING', DOING: 'DONE', DONE: 'TODO', CANCELLED: 'TODO' }
  try {
    const r = await api.put(`/work_items/${d.workItemId}/status`,
      { status: next[d.status] || 'DOING', version: d.version }, true)
    detail.value = r
    toast(`状态已更新为 ${r?.status}`)
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 添加评论 */
async function addComment() {
  const d = detail.value
  if (!d || !commentText.value.trim()) return toast('请填写评论内容')
  try {
    await api.post(`/work_items/${d.workItemId}/comments`, { content: commentText.value.trim() }, true)
    toast('评论已添加')
    commentText.value = ''
    // BUG-R14-001：同步刷新详情，页头评论数（detail.commentCount）随之更新
    const [c, r] = await Promise.all([
      api.get(`/work_items/${d.workItemId}/comments`, { pageSize: 20 }),
      api.get(`/work_items/${d.workItemId}`),
    ])
    comments.value = c?.list || []
    detail.value = r
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 删除待办 */
async function deleteItem() {
  const d = detail.value
  if (!d) return
  try {
    await api.del(`/work_items/${d.workItemId}`, true)
    toast('待办已删除')
    detail.value = null
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 同步飞书任务（创建确认单） */
async function syncItem() {
  const d = detail.value
  if (!d) return
  try {
    const r = await api.post('/work_item_syncs', { workItemIds: [d.workItemId], target: 'FEISHU_TASK' }, true)
    toast(`同步确认单已生成${r?.confirmationId ? `：${r.confirmationId}` : ''}，请到待办提醒确认`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

onMounted(load)
</script>

<template>
  <section class="page active">
    <div class="grid" style="grid-template-columns: 1fr 340px">
      <div>
        <div class="card card-pad" style="margin-bottom: 16px">
          <div class="card-title">
            从对话与会议收集的待办
            <span class="more" style="cursor: pointer" @click="load">↻ 刷新</span>
            <span class="more" style="cursor: pointer; margin-left: 10px" @click="showCreate = !showCreate">＋ 新建待办</span>
          </div>

          <div v-if="showCreate" class="card card-pad" style="margin-bottom: 14px; background: var(--bg-2, #fafafa)">
            <div class="form-row">
              <div class="form-item"><label>标题</label><input v-model="newItem.title" placeholder="待办标题" /></div>
              <div class="form-item">
                <label>优先级</label>
                <select v-model="newItem.priority">
                  <option>LOW</option><option>MEDIUM</option><option>HIGH</option><option>URGENT</option>
                </select>
              </div>
              <div class="form-item"><label>截止（本地时间）</label><input v-model="newItem.dueTime" type="datetime-local" /></div>
            </div>
            <div class="form-item" style="margin-top: 6px">
              <label>从内容识别待办</label>
              <input v-model="extractText" placeholder="粘贴会议纪要或对话文本，自动提取待办" />
            </div>
            <div style="display: flex; gap: 8px; margin-top: 10px">
              <button class="btn btn-primary btn-sm" @click="createItem">创建待办</button>
              <button class="btn btn-ghost btn-sm" @click="extractItems">提取待办</button>
            </div>
          </div>

          <div v-for="t in todos" :key="t.id" class="todo-item">
            <div class="todo-check" :class="{ done: t.done }" @click="toggle(t)">
              {{ t.done ? '✓' : '' }}
            </div>
            <div style="flex: 1">
              <div class="todo-title" :style="t.done ? 'text-decoration: line-through; color: var(--text-3)' : ''">
                {{ t.title }}
              </div>
              <div class="todo-meta">
                <span class="tag" :class="t.sourceClass">{{ t.source }}</span>{{ t.meta }}
              </div>
            </div>
            <button class="btn btn-ghost btn-sm" @click="openDetail(t)">{{ t.workItemId ? '编辑' : '查看' }}</button>
          </div>
          <div v-if="!todos.length" style="padding: 18px 4px; font-size: 12.5px; color: var(--text-3)">
            {{ live ? '暂无待办、通知或待确认事项' : '数据加载失败，请稍后刷新重试' }}
          </div>
        </div>

        <div v-if="detail" class="card card-pad" style="margin-bottom: 16px">
          <div class="card-title">
            待办详情
            <span class="more" style="cursor: pointer" @click="detail = null">✕ 关闭</span>
          </div>
          <div style="font-size: 13px; line-height: 1.9; color: var(--text-2)">
            <div><b>{{ detail.title }}</b> · {{ detail.status }} · v{{ detail.version }} · {{ detail.syncStatus }}</div>
            <div>责任人：{{ detail.ownerName || '—' }} · 截止：{{ detail.dueTime ? gmtToLocal(detail.dueTime) : '待定' }} · 评论 {{ detail.commentCount ?? comments.length }}</div>
          </div>
          <div class="form-row" style="margin-top: 10px">
            <div class="form-item"><label>标题</label><input v-model="editTitle" /></div>
            <div class="form-item"><label>评论</label><input v-model="commentText" placeholder="写一条评论" /></div>
          </div>
          <div style="display: flex; gap: 8px; margin-top: 10px; flex-wrap: wrap">
            <button class="btn btn-primary btn-sm" @click="updateItem">保存</button>
            <button class="btn btn-ghost btn-sm" @click="advanceStatus">推进状态</button>
            <button class="btn btn-ghost btn-sm" @click="addComment">添加评论</button>
            <button class="btn btn-ghost btn-sm" @click="syncItem">同步飞书任务</button>
            <button class="btn btn-ghost btn-sm" @click="deleteItem">删除</button>
          </div>
          <div v-if="comments.length" style="margin-top: 12px; font-size: 12.5px; color: var(--text-2)">
            <div v-for="c in comments" :key="c.commentId">· {{ c.authorName }}：{{ c.content }}（{{ c.createdAt }}）</div>
          </div>
        </div>
      </div>

      <div class="card card-pad">
        <div class="card-title">待办概览</div>
        <div v-if="board?.summary" style="font-size: 12.5px; line-height: 1.9; color: var(--text-2)">
          <div>共 {{ board.summary.total }} 项 · 今日到期 {{ board.summary.dueTodayCount }} · 逾期 {{ board.summary.overdueCount }} · 本周完成 {{ board.summary.doneThisWeekCount }}</div>
          <div style="margin-top: 8px">
            <span v-for="c in board?.columns || []" :key="c.status" class="tag tag-blue" style="margin-right: 6px">
              {{ c.status }} {{ c.count }}
            </span>
          </div>
        </div>
        <div v-else class="empty-hint">暂无待办统计</div>
      </div>
    </div>
  </section>
</template>
