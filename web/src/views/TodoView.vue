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
}

const todos = ref<TodoItem[]>([
  { id: 1, title: '提交 Q4 需求文档', source: '会议纪要提取', sourceClass: 'tag-blue', meta: '责任人：林晓彤 · 截止 12-26 · 提醒：明天 09:00', done: false },
  { id: 2, title: '协调前端设计支持', source: '会议纪要提取', sourceClass: 'tag-blue', meta: '责任人：苏晴 · 截止 12-25', done: false },
  { id: 3, title: '准备评审材料（PPT 初稿）', source: '对话提取', sourceClass: 'tag-purple', meta: '截止 12-26 · 重复：每周五', done: false },
  { id: 4, title: '回复客户邮件', source: '手动创建', sourceClass: 'tag-gray', meta: '截止明天 · 提醒：18:00', done: false },
])
const live = ref(false)

/** 6.3 通知列表 + 13.9 待确认列表：后端有数据时叠加到待办视图 */
async function load() {
  try {
    const [msg, conf] = await Promise.all([
      api.get('/messages', { pageSize: 50 }),
      api.get('/confirmations', { pageSize: 50 }),
    ])
    live.value = true
    const rows: TodoItem[] = []
    for (const n of conf?.list || []) {
      rows.push({
        id: `c-${n.confirmationId || n.id}`,
        title: n.title || n.confirmationType || '待确认事项',
        source: '待我确认',
        sourceClass: 'tag-orange',
        meta: `类型 ${n.confirmationType || '—'} · 过期 ${n.expiresAt || '—'}`,
        done: false,
        confirmationId: String(n.confirmationId || n.id || ''),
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
    if (rows.length) todos.value = rows
    else toast('后端暂无通知与确认单，继续展示原型数据')
  } catch {
    live.value = false
  }
}

/** 勾选：确认单走 13.11 提交决策；通知走 6.4 标记已读 */
async function toggle(t: TodoItem) {
  t.done = !t.done
  toast(t.done ? `已完成：${t.title}` : `已恢复：${t.title}`)
  try {
    if (t.confirmationId) {
      await api.post(`/confirmations/${t.confirmationId}/decisions`, { decision: 'APPROVE' }, true)
      toast('确认决策已提交后端')
    } else if (t.notificationId && t.done) {
      await api.put('/messages/read_flags', { readStatus: 'READ', notificationIds: [t.notificationId] }, true)
      toast('已通知后端标记已读')
    }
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
            <span class="more" style="cursor: pointer" @click="load">＋ 手动添加（刷新后端数据）</span>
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
            <button class="btn btn-ghost btn-sm" @click="toast('编辑待办（原型演示）')">编辑</button>
          </div>
        </div>
      </div>

      <div class="card card-pad">
        <div class="card-title">
          提醒规则
          <span style="font-size: 11.5px; color: var(--text-3)">{{ live ? '● 已连后端' : '○ 原型' }}</span>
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
