<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { toast } from '../../composables/useToast'
import { api } from '../../api/http'
import { formatGmtLocal, gmtToLocalInput, localInputToGmt } from '../../utils/date'
import {
  normalizePriority,
  priorityClass,
  priorityLabel,
  sourceTypeClass,
  sourceTypeLabel,
  workStatusClass,
  workStatusLabel,
  workSyncLabel,
} from '../../utils/labels'

const props = defineProps<{ workItemId: string }>()
const emit = defineEmits<{
  (e: 'close'): void
  (e: 'changed'): void
}>()

const loading = ref(false)
const detail = ref<any>(null)
const comments = ref<any[]>([])

const editTitle = ref('')
const editPriority = ref('MEDIUM')
const editDue = ref('')
const editDesc = ref('')
const commentText = ref('')
const saving = ref(false)

watch(
  () => props.workItemId,
  (id) => {
    if (id) void load()
  },
  { immediate: true },
)

async function load() {
  loading.value = true
  try {
    const [d, c] = await Promise.all([
      api.get(`/work_items/${props.workItemId}`),
      api.get(`/work_items/${props.workItemId}/comments`, { pageSize: 50 }),
    ])
    detail.value = d
    comments.value = c?.list || []
    editTitle.value = d?.title || ''
    editPriority.value = normalizePriority(d?.priority)
    editDue.value = gmtToLocalInput(d?.dueTime || '')
    editDesc.value = d?.description || ''
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    loading.value = false
  }
}

async function saveItem() {
  const d = detail.value
  if (!d || saving.value) return
  const title = editTitle.value.trim()
  if (!title) return toast('请填写待办标题')
  saving.value = true
  try {
    const r = await api.put(
      `/work_items/${d.workItemId}`,
      {
        version: d.version,
        title,
        priority: editPriority.value,
        description: editDesc.value,
        dueTime: editDue.value ? localInputToGmt(editDue.value) : null,
      },
      true,
    )
    detail.value = r
    toast(`已保存，版本 v${r?.version ?? ''}`)
    emit('changed')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    saving.value = false
  }
}

/** 推进状态（TODO→DOING→DONE→TODO） */
async function advanceStatus() {
  const d = detail.value
  if (!d) return
  const next: Record<string, string> = { TODO: 'DOING', DOING: 'DONE', DONE: 'TODO', CANCELLED: 'TODO' }
  try {
    const r = await api.put(
      `/work_items/${d.workItemId}/status`,
      { status: next[d.status] || 'DOING', version: d.version },
      true,
    )
    detail.value = r
    toast(`状态已更新为 ${workStatusLabel(r?.status)}`)
    emit('changed')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function addComment() {
  const d = detail.value
  if (!d) return
  if (!commentText.value.trim()) return toast('请填写评论内容')
  try {
    await api.post(`/work_items/${d.workItemId}/comments`, { content: commentText.value.trim() }, true)
    toast('评论已添加')
    commentText.value = ''
    // BUG-R14-001：同步刷新详情，页头评论数（detail.commentCount）随之更新
    const [c, r] = await Promise.all([
      api.get(`/work_items/${d.workItemId}/comments`, { pageSize: 50 }),
      api.get(`/work_items/${d.workItemId}`),
    ])
    comments.value = c?.list || []
    detail.value = r
    emit('changed')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function deleteItem() {
  const d = detail.value
  if (!d) return
  if (!window.confirm(`确定删除待办「${d.title || ''}」吗？`)) return
  try {
    await api.del(`/work_items/${d.workItemId}`, true)
    toast('待办已删除')
    emit('changed')
    emit('close')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function syncItem() {
  const d = detail.value
  if (!d) return
  try {
    const r = await api.post('/work_item_syncs', { workItemIds: [d.workItemId], target: 'FEISHU_TASK' }, true)
    toast(`同步确认单已生成${r?.confirmationId ? `：${r.confirmationId}` : ''}，请在日程管理「待我确认」中确认`)
    emit('changed')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

const nextStatusLabel = computed(() => {
  const s = detail.value?.status
  if (s === 'TODO') return '开始处理'
  if (s === 'DOING') return '标记完成'
  if (s === 'DONE') return '重新打开'
  return '重新打开'
})
</script>

<template>
  <div class="drawer-mask" @click.self="emit('close')">
    <aside class="drawer-panel">
      <div class="drawer-head">
        <div class="drawer-title">待办详情</div>
        <button type="button" class="pop-close" aria-label="关闭" @click="emit('close')">✕</button>
      </div>

      <div class="drawer-body">
        <div v-if="loading" class="empty-hint">加载中…</div>
        <div v-else-if="!detail" class="empty-hint">待办不存在或加载失败</div>
        <template v-else>
          <div class="wi-head">
            <div class="wi-title">{{ detail.title }}</div>
            <div class="wi-tags">
              <span class="tag" :class="workStatusClass(detail.status)">{{ workStatusLabel(detail.status) }}</span>
              <span class="tag priority-tag" :class="priorityClass(detail.priority)">优先级 {{ priorityLabel(detail.priority) }}</span>
              <span class="tag tag-gray">{{ workSyncLabel(detail.syncStatus) }}</span>
              <span class="tag tag-gray">v{{ detail.version }}</span>
            </div>
            <div class="wi-meta">
              <span>责任人：{{ detail.ownerName || '—' }}</span>
              <span>截止：{{ detail.dueTime ? formatGmtLocal(detail.dueTime) : '待定' }}</span>
              <span>评论 {{ detail.commentCount ?? comments.length }}</span>
              <span><span class="tag" :class="sourceTypeClass(detail.sourceType)">{{ sourceTypeLabel(detail.sourceType) }}</span></span>
            </div>
          </div>

          <div class="form-item" style="margin-bottom: 10px">
            <label>标题</label>
            <input v-model="editTitle" maxlength="120" />
          </div>
          <div class="form-row" style="margin-bottom: 10px">
            <div class="form-item">
              <label>优先级</label>
              <select v-model="editPriority">
                <option value="LOW">低</option>
                <option value="MEDIUM">中</option>
                <option value="HIGH">高</option>
                <option value="URGENT">紧急</option>
              </select>
            </div>
            <div class="form-item">
              <label>截止时间</label>
              <input v-model="editDue" type="datetime-local" />
            </div>
          </div>
          <div class="form-item" style="margin-bottom: 12px">
            <label>描述</label>
            <textarea v-model="editDesc" class="chat-input" style="width: 100%; min-height: 64px" maxlength="2000" placeholder="待办说明（可选）"></textarea>
          </div>

          <div class="drawer-actions">
            <button class="btn btn-primary btn-sm" :disabled="saving" @click="saveItem">{{ saving ? '保存中…' : '保存' }}</button>
            <button class="btn btn-ghost btn-sm" @click="advanceStatus">{{ nextStatusLabel }}</button>
            <button class="btn btn-ghost btn-sm" @click="syncItem">同步飞书任务</button>
            <button class="btn btn-danger-ghost btn-sm" @click="deleteItem">删除</button>
          </div>

          <div class="drawer-section-title">评论</div>
          <div class="wi-comment-form">
            <input v-model="commentText" placeholder="写一条评论…" @keyup.enter="addComment" />
            <button class="btn btn-ghost btn-sm" @click="addComment">发送</button>
          </div>
          <div v-if="comments.length" class="wi-comments">
            <div v-for="c in comments" :key="c.commentId" class="wi-comment">
              <div class="wi-comment-head">
                <b>{{ c.authorName || '成员' }}</b>
                <span>{{ c.createdAt || '' }}</span>
              </div>
              <div class="wi-comment-body">{{ c.content }}</div>
            </div>
          </div>
          <div v-else class="empty-hint" style="padding: 14px 0">暂无评论</div>
        </template>
      </div>
    </aside>
  </div>
</template>
