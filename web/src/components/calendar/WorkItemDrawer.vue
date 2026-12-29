<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useUser } from '../../composables/useUser'
import { toast } from '../../composables/useToast'
import { api } from '../../api/http'
import { t } from '../../i18n'
import { formatGmtDate, gmtToLocalInfo, localToGmt } from '../../utils/date'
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

const { hasPermission } = useUser()
/** 修改/删除/评论待办需 work_item:manage，无权限不展示对应操作 */
const canManageWork = computed(() => hasPermission('work_item:manage'))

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
    editDue.value = gmtToLocalInfo(d?.dueTime || '')?.date || ''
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
  if (!title) return toast(t('cal.titleRequired'))
  saving.value = true
  try {
    const r = await api.put(
      `/work_items/${d.workItemId}`,
      {
        version: d.version,
        title,
        priority: editPriority.value,
        description: editDesc.value,
        dueTime: editDue.value ? localToGmt(editDue.value, '23:59') : null,
      },
      true,
    )
    detail.value = r
    toast(t('cal.savedVersion', { version: r?.version ?? '' }))
    emit('changed')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    saving.value = false
  }
}


async function addComment() {
  const d = detail.value
  if (!d) return
  if (!commentText.value.trim()) return toast(t('cal.commentRequired'))
  try {
    await api.post(`/work_items/${d.workItemId}/comments`, { content: commentText.value.trim() }, true)
    toast(t('cal.commentAdded'))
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
  if (!window.confirm(t('cal.deleteConfirm', { title: d.title || '' }))) return
  try {
    await api.del(`/work_items/${d.workItemId}`, true)
    toast(t('cal.todoDeleted'))
    emit('changed')
    emit('close')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}


</script>

<template>
  <div class="modal-mask wi-float-mask" @click.self="emit('close')">
    <div class="card wi-float" role="dialog" aria-modal="true">
      <div class="drawer-head">
        <div class="drawer-title">{{ t('cal.todoDetail') }}</div>
        <button type="button" class="pop-close" :aria-label="t('common.close')" @click="emit('close')">✕</button>
      </div>

      <div class="drawer-body">
        <div v-if="loading" class="empty-hint">{{ t('common.loading') }}</div>
        <div v-else-if="!detail" class="empty-hint">{{ t('cal.todoNotFound') }}</div>
        <template v-else>
          <div class="wi-head">
            <div class="wi-title">{{ detail.title }}</div>
            <div class="wi-tags">
              <span class="tag" :class="workStatusClass(detail.status)">{{ workStatusLabel(detail.status) }}</span>
              <span class="tag priority-tag" :class="priorityClass(detail.priority)">{{ t('cal.priorityText', { level: priorityLabel(detail.priority) }) }}</span>
              <span class="tag tag-gray">{{ workSyncLabel(detail.syncStatus) }}</span>
              <span class="tag tag-gray">v{{ detail.version }}</span>
            </div>
            <div class="wi-meta">
              <span>{{ t('cal.owner', { name: detail.ownerName || '—' }) }}</span>
              <span>{{ t('cal.dueLabel', { time: detail.dueTime ? formatGmtDate(detail.dueTime) : t('cal.tbd') }) }}</span>
              <span>{{ t('cal.comments', { count: detail.commentCount ?? comments.length }) }}</span>
              <span><span class="tag" :class="sourceTypeClass(detail.sourceType)">{{ sourceTypeLabel(detail.sourceType) }}</span></span>
            </div>
          </div>

          <div class="form-item" style="margin-bottom: 10px">
            <label>{{ t('common.title') }}</label>
            <input v-model="editTitle" maxlength="120" />
          </div>
          <div class="form-row" style="margin-bottom: 10px">
            <div class="form-item">
              <label>{{ t('common.priority') }}</label>
              <select v-model="editPriority">
                <option value="LOW">{{ t('labels.priLow') }}</option>
                <option value="MEDIUM">{{ t('labels.priMedium') }}</option>
                <option value="HIGH">{{ t('labels.priHigh') }}</option>
                <option value="URGENT">{{ t('labels.priUrgent') }}</option>
              </select>
            </div>
            <div class="form-item">
              <label>{{ t('cal.dueDateLabel') }}</label>
              <input v-model="editDue" type="date" />
            </div>
          </div>
          <div class="form-item" style="margin-bottom: 12px">
            <label>{{ t('common.description') }}</label>
            <textarea v-model="editDesc" class="chat-input" style="width: 100%; min-height: 64px" maxlength="2000" :placeholder="t('cal.descPh')"></textarea>
          </div>

          <div v-if="canManageWork" class="drawer-actions">
            <button class="btn btn-primary btn-sm" :disabled="saving" @click="saveItem">{{ saving ? t('common.saving') : t('common.save') }}</button>
            <button class="btn btn-danger-ghost btn-sm" @click="deleteItem">{{ t('common.delete') }}</button>
          </div>

          <div class="drawer-section-title">{{ t('cal.commentsTitle') }}</div>
          <div v-if="canManageWork" class="wi-comment-form">
            <input v-model="commentText" :placeholder="t('cal.commentPh')" @keyup.enter="addComment" />
            <button class="btn btn-ghost btn-sm" @click="addComment">{{ t('cal.send') }}</button>
          </div>
          <div v-if="comments.length" class="wi-comments">
            <div v-for="c in comments" :key="c.commentId" class="wi-comment">
              <div class="wi-comment-head">
                <b>{{ c.authorName || t('common.member') }}</b>
                <span>{{ c.createdAt || '' }}</span>
              </div>
              <div class="wi-comment-body">{{ c.content }}</div>
            </div>
          </div>
          <div v-else class="empty-hint" style="padding: 14px 0">{{ t('cal.noComments') }}</div>
        </template>
      </div>
    </div>
  </div>
</template>

<style>
.wi-float-mask{z-index:150}
.wi-float{width:560px;max-width:calc(100vw - 32px);max-height:84vh;display:flex;flex-direction:column;padding:0;border-radius:12px;overflow:hidden;background:var(--card);box-shadow:0 18px 50px rgba(15,23,42,.25)}
.wi-float .drawer-head{border-bottom:1px solid var(--border)}
.wi-float .drawer-body{padding:16px 20px 20px;overflow-y:auto;flex:1}
.rem-work-clickable{cursor:pointer}
.rem-work-clickable:hover .rem-work-title{color:var(--primary)}
</style>
