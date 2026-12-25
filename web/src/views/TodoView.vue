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

const todos = ref<TodoItem[]>([
  { id: 1, title: '提交 Q4 需求文档', source: '会议纪要提取', sourceClass: 'tag-blue', meta: '责任人：林晓彤 · 截止 12-26 · 提醒：明天 09:00', done: false },
  { id: 2, title: '协调前端设计支持', source: '会议纪要提取', sourceClass: 'tag-blue', meta: '责任人：苏晴 · 截止 12-25', done: false },
  { id: 3, title: '准备评审材料（PPT 初稿）', source: '对话提取', sourceClass: 'tag-purple', meta: '截止 12-26 · 重复：每周五', done: false },
  { id: 4, title: '回复客户邮件', source: '手动创建', sourceClass: 'tag-gray', meta: '截止明天 · 提醒：18:00', done: false },
])
const live = ref(false)
const board = ref<any>(null)
const detail = ref<any>(null)
const comments = ref<any[]>([])
const editTitle = ref('')
const commentText = ref('')
const showCreate = ref(false)
const newItem = ref({ title: '', priority: 'MEDIUM', dueTime: '' })
const extractText = ref('从会议纪要里提取：王浩周五前更新项目排期，苏晴协调一名前端支持')

/** GMT yyyy-MM-dd HH:mm:ss（接口 2.7）↔ 本地表单值 */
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

/** 12.1 待办列表 + 12.3 看板 + 6.3 通知 + 13.9 确认单 */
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
    if (rows.length) todos.value = rows
    else toast('后端暂无待办/通知/确认单，继续展示原型数据')
  } catch {
    live.value = false
  }
}

/** 12.2 新建待办 */
async function createItem() {
  if (!newItem.value.title.trim()) return toast('请填写待办标题')
  try {
    const d = await api.post('/work_items', {
      title: newItem.value.title.trim(),
      priority: newItem.value.priority,
      dueTime: localToGmt(newItem.value.dueTime),
    }, true)
    toast(`12.2 待办已创建：${d?.workItemId || ''}`)
    newItem.value.title = ''
    showCreate.value = false
    await load()
  } catch {
    /* 拦截器已提示 */
  }
}

/** 12.4 从内容提取待办（异步任务，结果在任务详情 outputRefs.suggestedWorkItems） */
async function extractItems() {
  if (!extractText.value.trim()) return toast('请填写待提取内容')
  try {
    const d = await api.post('/work_item_extractions', { sourceType: 'TEXT', text: extractText.value.trim() }, true)
    toast(`12.4 提取任务已受理：${d?.taskId || ''}（到任务中心查看 suggestedWorkItems）`)
  } catch {
    /* 拦截器已提示 */
  }
}

/** 勾选：业务待办走 12.7 状态流转；确认单走 13.11；通知走 6.4 */
async function toggle(t: TodoItem) {
  const before = t.done
  t.done = !t.done
  toast(t.done ? `已完成：${t.title}` : `已恢复：${t.title}`)
  try {
    if (t.workItemId) {
      const target = t.done ? 'DONE' : 'TODO'
      const d = await api.put(`/work_items/${t.workItemId}/status`,
        { status: target, version: t.version ?? 0, comment: '前端联调：勾选变更状态' }, true)
      t.version = Number(d?.version ?? (t.version ?? 0) + 1)
      t.status = target
      toast(`12.7 状态已变更为 ${target}`)
    } else if (t.confirmationId) {
      await api.post(`/confirmations/${t.confirmationId}/decisions`, { decision: 'APPROVE' }, true)
      toast('确认决策已提交后端')
    } else if (t.notificationId && t.done) {
      await api.put('/messages/read_flags', { readStatus: 'READ', notificationIds: [t.notificationId] }, true)
      toast('已通知后端标记已读')
    }
  } catch {
    t.done = before
  }
}

/** 12.5 详情 + 12.9 评论列表 */
async function openDetail(t: TodoItem) {
  if (!t.workItemId) return toast('编辑待办（原型演示）')
  try {
    const [d, c] = await Promise.all([
      api.get(`/work_items/${t.workItemId}`),
      api.get(`/work_items/${t.workItemId}/comments`, { pageSize: 20 }),
    ])
    detail.value = d
    editTitle.value = d?.title || t.title
    comments.value = c?.list || []
    toast(`12.5 已加载待办详情，12.9 评论 ${comments.value.length} 条`)
  } catch {
    /* 拦截器已提示 */
  }
}

/** 12.6 修改待办 */
async function updateItem() {
  const d = detail.value
  if (!d) return
  try {
    const r = await api.put(`/work_items/${d.workItemId}`, { version: d.version, title: editTitle.value }, true)
    detail.value = r
    toast(`12.6 已保存，版本 v${r?.version}`)
    await load()
  } catch {
    /* 拦截器已提示 */
  }
}

/** 12.7 推进状态（TODO→DOING→DONE→TODO） */
async function advanceStatus() {
  const d = detail.value
  if (!d) return
  const next: Record<string, string> = { TODO: 'DOING', DOING: 'DONE', DONE: 'TODO', CANCELLED: 'TODO' }
  try {
    const r = await api.put(`/work_items/${d.workItemId}/status`,
      { status: next[d.status] || 'DOING', version: d.version }, true)
    detail.value = r
    toast(`12.7 状态已推进到 ${r?.status}`)
    await load()
  } catch {
    /* 拦截器已提示 */
  }
}

/** 12.10 添加评论 */
async function addComment() {
  const d = detail.value
  if (!d || !commentText.value.trim()) return toast('请填写评论内容')
  try {
    await api.post(`/work_items/${d.workItemId}/comments`, { content: commentText.value.trim() }, true)
    toast('12.10 评论已添加')
    commentText.value = ''
    const c = await api.get(`/work_items/${d.workItemId}/comments`, { pageSize: 20 })
    comments.value = c?.list || []
  } catch {
    /* 拦截器已提示 */
  }
}

/** 12.8 删除待办 */
async function deleteItem() {
  const d = detail.value
  if (!d) return
  try {
    await api.del(`/work_items/${d.workItemId}`, true)
    toast('12.8 待办已逻辑删除')
    detail.value = null
    await load()
  } catch {
    /* 拦截器已提示 */
  }
}

/** 12.11 提交待办同步（创建 WORK_ITEM_SYNC 确认单） */
async function syncItem() {
  const d = detail.value
  if (!d) return
  try {
    const r = await api.post('/work_item_syncs', { workItemIds: [d.workItemId], target: 'FEISHU_TASK' }, true)
    toast(`12.11 同步确认单：${r?.confirmationId || ''}（到待办提醒确认）`)
  } catch {
    /* 拦截器已提示 */
  }
}

/** 5.6 查询个人偏好 */
async function showPreferences() {
  try {
    const d = await api.get('/users/me/preferences')
    toast(`偏好：${d?.language || '—'} · ${d?.timeZone || '—'} · 免打扰 ${d?.quietHours?.enabled ? '开' : '关'}`)
  } catch {
    /* 拦截器已提示 */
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
            <span class="more" style="cursor: pointer" @click="load">↻ 刷新（12.1/12.3）</span>
            <span class="more" style="cursor: pointer; margin-left: 10px" @click="showCreate = !showCreate">＋ 新建待办（12.2）</span>
          </div>

          <!-- 12.2 新建待办 / 12.4 从内容提取 -->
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
              <label>从内容提取待办（12.4 · sourceType=TEXT）</label>
              <input v-model="extractText" placeholder="粘贴会议纪要或对话文本" />
            </div>
            <div style="display: flex; gap: 8px; margin-top: 10px">
              <button class="btn btn-primary btn-sm" @click="createItem">创建待办（12.2）</button>
              <button class="btn btn-ghost btn-sm" @click="extractItems">提取待办（12.4）</button>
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
            <button class="btn btn-ghost btn-sm" @click="openDetail(t)">编辑</button>
          </div>
        </div>

        <!-- 12.5~12.11 待办详情面板 -->
        <div v-if="detail" class="card card-pad" style="margin-bottom: 16px">
          <div class="card-title">
            待办详情（12.5）
            <span class="more" style="cursor: pointer" @click="detail = null">✕ 关闭</span>
          </div>
          <div style="font-size: 13px; line-height: 1.9; color: var(--text-2)">
            <div><b>{{ detail.title }}</b> · {{ detail.status }} · v{{ detail.version }} · {{ detail.syncStatus }}</div>
            <div>责任人：{{ detail.ownerName || '—' }} · 截止：{{ detail.dueTime ? gmtToLocal(detail.dueTime) : '待定' }} · 评论 {{ detail.commentCount ?? comments.length }}</div>
          </div>
          <div class="form-row" style="margin-top: 10px">
            <div class="form-item"><label>标题（12.6）</label><input v-model="editTitle" /></div>
            <div class="form-item"><label>评论（12.10）</label><input v-model="commentText" placeholder="写一条评论" /></div>
          </div>
          <div style="display: flex; gap: 8px; margin-top: 10px; flex-wrap: wrap">
            <button class="btn btn-primary btn-sm" @click="updateItem">保存（12.6）</button>
            <button class="btn btn-ghost btn-sm" @click="advanceStatus">推进状态（12.7）</button>
            <button class="btn btn-ghost btn-sm" @click="addComment">添加评论（12.10）</button>
            <button class="btn btn-ghost btn-sm" @click="syncItem">同步飞书任务（12.11）</button>
            <button class="btn btn-ghost btn-sm" @click="deleteItem">删除（12.8）</button>
          </div>
          <div v-if="comments.length" style="margin-top: 12px; font-size: 12.5px; color: var(--text-2)">
            <div v-for="c in comments" :key="c.commentId">· {{ c.authorName }}：{{ c.content }}（{{ c.createdAt }}）</div>
          </div>
        </div>
      </div>

      <div class="card card-pad">
        <div class="card-title">
          提醒规则
          <span style="font-size: 11.5px; color: var(--text-3)">{{ live ? '● 已连后端' : '○ 原型' }}</span>
        </div>

        <!-- 12.3 待办看板 -->
        <div v-if="board?.summary" style="margin-bottom: 12px; font-size: 12.5px; line-height: 1.9; color: var(--text-2)">
          <div style="font-weight: 600; color: var(--text-1)">待办看板（12.3）</div>
          <div>共 {{ board.summary.total }} 项 · 今日到期 {{ board.summary.dueTodayCount }} · 逾期 {{ board.summary.overdueCount }} · 本周完成 {{ board.summary.doneThisWeekCount }}</div>
          <div>
            <span v-for="c in board?.columns || []" :key="c.status" class="tag tag-blue" style="margin-right: 6px">
              {{ c.status }} {{ c.count }}
            </span>
          </div>
        </div>

        <div style="font-size: 13px; color: var(--text-2); line-height: 2">
          · 截止前 1 天 09:00 推送<br />
          · 临期任务每日汇总到工作台<br />
          · 免打扰时段：22:00–08:00<br />
          · 通知渠道：站内 + IM 卡片
        </div>
        <button class="btn btn-ghost btn-sm" style="margin-top: 12px" @click="showPreferences">
          修改设置（读取个人偏好）
        </button>
      </div>
    </div>
  </section>
</template>
