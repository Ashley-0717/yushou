<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import UserAvatar from '../UserAvatar.vue'
import { useUser } from '../../composables/useUser'
import { toast } from '../../composables/useToast'
import { api } from '../../api/http'
import { t } from '../../i18n'
import {
  durationMinutes,
  gmtToLocalInfo,
  gmtToLocalInput,
  localInputToGmt,
  parseGmt,
} from '../../utils/date'
import {
  attendeeStatusLabel,
  normalizePriority,
  priorityClass,
  priorityLabel,
  scheduleSourceLabel,
  scheduleSyncLabel,
} from '../../utils/labels'

interface SchedulePopoverItem {
  scheduleId?: string
  title?: string
  startTime?: string
  endTime?: string
  priority?: string
  status?: string
  organizerName?: string
  location?: string
  roomName?: string
  source?: string
  syncStatus?: string
  attendeeCount?: number
}

const props = defineProps<{
  scheduleId: string
  item?: SchedulePopoverItem | null
  x: number
  y: number
}>()

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'submitted', payload: { type: 'update' | 'cancel'; confirmationId: string }): void
  (e: 'refresh-confirm'): void
  (e: 'deleted'): void
}>()

const router = useRouter()
const { hasPermission } = useUser()
/** 改期/取消日程需 schedule:manage，无权限不展示操作按钮 */
const canManageSchedule = computed(() => hasPermission('schedule:manage'))

const detail = ref<any>(null)
const loading = ref(false)
const loadError = ref(false)
const editing = ref(false)
const submitting = ref(false)
const editConflicts = ref<string[]>([])

const form = reactive({
  start: '',
  end: '',
  location: '',
  /** 提前提醒：默认 20 分钟，可选 10 / 15 / 20，或选“自定义”手填分钟数 */
  reminderChoice: '20',
  reminderCustom: '',
  priority: 'MEDIUM',
  description: '',
})

/** 会议位置下拉选项（meeting_room 字典中的名称） */
const roomNames = ref<string[]>([])
const locationOptions = computed(() => {
  const list = [...roomNames.value]
  const cur = form.location.trim()
  if (cur && !list.includes(cur)) list.unshift(cur)
  return list
})

async function loadRooms() {
  try {
    const list = await api.get('/meeting_rooms')
    roomNames.value = (Array.isArray(list) ? list : [])
      .map((r: any) => String(r?.name || ''))
      .filter((name: string) => !!name)
  } catch {
    roomNames.value = []
  }
}

const current = computed<any>(() => detail.value || props.item || {})
const title = computed(() => current.value.title || t('cal.detailTitle'))
const status = computed(() => String(current.value.status || 'ACTIVE'))
const effectivePriority = computed(() => normalizePriority(current.value.priority))
const hasDescription = computed(() => !!detail.value && Object.prototype.hasOwnProperty.call(detail.value, 'description'))
const relatedMeetingId = computed(() => String(detail.value?.relatedMeetingId || ''))
const attendees = computed<any[]>(() => (Array.isArray(detail.value?.attendees) ? detail.value.attendees : []))

/** 已过结束时间的有效日程展示为已完成 */
const completed = computed(() => {
  if (status.value === 'CANCELLED') return false
  const end = parseGmt(current.value.endTime)
  return !!end && end.getTime() < Date.now()
})

/** 未确认（尚未回复）的参会人姓名，用于详情展示 xxx 成员未确认 */
const unconfirmedNames = computed(() =>
  attendees.value
    .filter((a: any) => {
      const st = String(a?.status || '').trim().toUpperCase()
      return !st || (st !== 'ACCEPTED' && st !== 'DECLINED')
    })
    .map((a: any) => String(a?.name || a?.userId || '').trim())
    .filter(Boolean),
)

const statusLabel = computed(() => {
  if (status.value === 'CANCELLED') return t('labels.workCancelled')
  return completed.value ? t('cal.statusCompleted') : t('cal.statusActive')
})
const statusClass = computed(() => (status.value === 'CANCELLED' || completed.value ? 'tag-gray' : 'tag-green'))

const timeText = computed(() => {
  const s = gmtToLocalInfo(current.value.startTime)
  const e = gmtToLocalInfo(current.value.endTime)
  if (!s || !e) return '—'
  const range = s.date === e.date ? `${s.date} ${s.time} – ${e.time}` : `${s.date} ${s.time} – ${e.date} ${e.time}`
  const mins = durationMinutes(current.value.startTime, current.value.endTime)
  if (!mins) return range
  const h = Math.floor(mins / 60)
  const m = mins % 60
  const dur = mins >= 60 ? (m ? t('cal.durationHM', { h, m }) : t('cal.durationH', { h })) : t('cal.durationM', { m: mins })
  return t('cal.timeWithDuration', { range, dur })
})

const locationText = computed(() => {
  const parts = Array.from(
    new Set([current.value.location, current.value.roomName].map((v) => String(v || '').trim()).filter(Boolean)),
  )
  return parts.length ? parts.join(' · ') : '—'
})

const reminderText = computed(() => {
  const list = detail.value?.reminderMinutes
  // 旧日程未配置提醒时按默认提前 20 分钟展示
  if (!Array.isArray(list) || !list.length) return t('cal.reminder20')
  return t('cal.remindBefore', { list: list.join(' / ') })
})

const orgName = computed(() => current.value.organizerName || '—')
const attendeeCount = computed(() => (detail.value ? attendees.value.length : Number(current.value.attendeeCount || 0)))

const popStyle = computed(() => {
  const W = 380
  const vw = typeof window !== 'undefined' ? window.innerWidth : 1280
  const vh = typeof window !== 'undefined' ? window.innerHeight : 800
  const left = Math.min(Math.max(12, props.x), Math.max(12, vw - W - 12))
  const top = Math.min(Math.max(12, props.y), Math.max(12, vh - 280))
  return {
    left: `${left}px`,
    top: `${top}px`,
    width: `${W}px`,
    maxHeight: `${Math.max(240, vh - top - 16)}px`,
  }
})

async function load() {
  if (!props.scheduleId) return
  loading.value = true
  loadError.value = false
  try {
    detail.value = await api.get(`/schedules/${encodeURIComponent(props.scheduleId)}`)
  } catch {
    loadError.value = true
  } finally {
    loading.value = false
  }
}

watch(
  () => props.scheduleId,
  () => {
    detail.value = null
    editing.value = false
    void load()
  },
)

onMounted(() => {
  void load()
  void loadRooms()
})

function startEdit() {
  const s = detail.value
  if (!s) return
  form.start = gmtToLocalInput(s.startTime)
  form.end = gmtToLocalInput(s.endTime)
  form.location = s.location || ''
  const reminderList: number[] = Array.isArray(s.reminderMinutes)
    ? s.reminderMinutes.filter((v: any) => Number.isInteger(v) && v >= 0 && v <= 1440)
    : []
  setReminderFromMinutes(reminderList.length ? reminderList[0] : 20)
  form.priority = normalizePriority(s.priority)
  form.description = s.description || ''
  editing.value = true
  editConflicts.value = []
  loadError.value = false
}

/** 将提醒分钟数回显到“提前提醒”下拉/自定义输入 */
function setReminderFromMinutes(minutes: number) {
  if (minutes === 10 || minutes === 15 || minutes === 20) {
    form.reminderChoice = String(minutes)
    form.reminderCustom = ''
  } else {
    form.reminderChoice = 'custom'
    form.reminderCustom = String(minutes)
  }
}

/** 读取当前编辑表单的提前提醒分钟数（0~1440 整数），非法返回 null */
function currentReminderMinutes(): number | null {
  if (form.reminderChoice === 'custom') {
    const raw = String(form.reminderCustom ?? '').trim()
    if (!/^\d{1,4}$/.test(raw)) return null
    const n = Number(raw)
    return n >= 0 && n <= 1440 ? n : null
  }
  const n = Number(form.reminderChoice)
  return Number.isInteger(n) && n >= 0 && n <= 1440 ? n : null
}

async function submitEdit() {
  if (!detail.value || submitting.value) return
  const startTime = localInputToGmt(form.start)
  const endTime = localInputToGmt(form.end)
  if (!startTime || !endTime) return toast(t('cal.startEndRequired'))
  if (endTime <= startTime) return toast(t('cal.endAfterStart'))
  const reminder = currentReminderMinutes()
  if (reminder === null) return toast(t('cal.reminderInvalid'))

  const payload: Record<string, any> = {
    version: detail.value.version,
    startTime,
    endTime,
    location: form.location.trim(),
    reminderMinutes: [reminder],
    priority: form.priority,
  }
  if (hasDescription.value) payload.description = form.description

  submitting.value = true
  try {
    const r = await api.put(`/schedules/${encodeURIComponent(props.scheduleId)}`, payload, true)
    editConflicts.value = Array.isArray(r?.conflicts) ? r.conflicts : []
    if (editConflicts.value.length) {
      // 保留浮窗展示冲突详情，确认单已创建并刷新待确认列表
      toast(t('cal.editConflictCreated'))
      emit('refresh-confirm')
      return
    }
    toast(t('cal.rescheduleCreated', { suffix: r?.confirmationId ? t('common.withId', { id: r.confirmationId }) : '' }))
    emit('submitted', { type: 'update', confirmationId: String(r?.confirmationId || '') })
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    submitting.value = false
  }
}

async function cancelSchedule() {
  if (!detail.value || submitting.value) return
  if (!window.confirm(t('cal.cancelConfirm', { title: detail.value.title || '' }))) return
  submitting.value = true
  try {
    const r = await api.del(`/schedules/${encodeURIComponent(props.scheduleId)}`, true)
    toast(t('cal.cancelCreated', { suffix: r?.confirmationId ? t('common.withId', { id: r.confirmationId }) : '' }))
    emit('submitted', { type: 'cancel', confirmationId: String(r?.confirmationId || '') })
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    submitting.value = false
  }
}

async function deleteSchedule() {
  if (!detail.value || submitting.value) return
  if (!window.confirm(t('cal.deleteEventConfirm', { title: detail.value.title || '' }))) return
  submitting.value = true
  try {
    await api.del(`/schedules/${encodeURIComponent(props.scheduleId)}/permanent`, true)
    toast(t('cal.deleteEventDone'))
    emit('deleted')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    submitting.value = false
  }
}

function viewMeeting() {
  if (!relatedMeetingId.value) return
  emit('close')
  router.push({ path: '/meeting', query: { meetingId: relatedMeetingId.value } })
}
</script>

<template>
  <div class="sched-pop card" :style="popStyle" @click.stop>
    <div class="pop-head">
      <div style="min-width: 0">
        <div class="pop-title">{{ title }}</div>
        <div class="pop-tags">
          <span class="tag" :class="statusClass">{{ statusLabel }}</span>
          <span class="tag priority-tag" :class="priorityClass(effectivePriority)">{{ t('cal.priorityText', { level: priorityLabel(effectivePriority) }) }}</span>
          <span v-if="detail?.version !== undefined" class="tag tag-gray">v{{ detail.version }}</span>
        </div>
      </div>
      <button type="button" class="pop-close" :aria-label="t('common.close')" @click="emit('close')">✕</button>
    </div>

    <div class="pop-scroll">
      <div v-if="loading" class="pop-loading">{{ t('cal.loadingDetail') }}</div>
      <div v-else-if="loadError" class="pop-loading">
        {{ t('cal.detailLoadFailed') }}
        <button type="button" class="link-btn" @click="load">{{ t('common.retry') }}</button>
      </div>

      <div class="pop-body">
        <div class="pop-row">
          <span class="pop-label">{{ t('cal.lblTime') }}</span>
          <span class="pop-value">{{ timeText }}</span>
        </div>
        <div class="pop-row">
          <span class="pop-label">{{ t('cal.lblOrganizer') }}</span>
          <span class="pop-value pop-org">
            <UserAvatar :name="orgName" :size="22" />
            <span>{{ orgName }}</span>
          </span>
        </div>
        <div class="pop-row">
          <span class="pop-label">{{ t('cal.lblAttendees') }}</span>
          <div class="pop-value">
            <template v-if="attendees.length">
              <div class="pop-attendees">
                <span v-for="(a, i) in attendees" :key="`${a.userId || a.name}-${i}`" class="attendee-chip">
                  {{ a.name || a.userId || t('common.member') }}
                  <em v-if="a.status">{{ attendeeStatusLabel(a.status) }}</em>
                </span>
              </div>
              <div class="pop-sub">{{ t('cal.attendeeCount', { count: attendeeCount }) }}</div>
              <div v-if="unconfirmedNames.length" class="pop-sub pop-unconfirmed">
                {{ t('cal.unconfirmedMembers', { names: unconfirmedNames.join('、') }) }}
              </div>
            </template>
            <template v-else>{{ t('cal.attendeeCount', { count: attendeeCount }) }}<template v-if="!detail">{{ t('cal.attendeesHint') }}</template></template>
          </div>
        </div>
        <div class="pop-row">
          <span class="pop-label">{{ t('cal.lblLocation') }}</span>
          <span class="pop-value">{{ locationText }}</span>
        </div>
        <div class="pop-row">
          <span class="pop-label">{{ t('cal.lblReminder') }}</span>
          <span class="pop-value">{{ reminderText }}</span>
        </div>
        <div class="pop-row">
          <span class="pop-label">{{ t('cal.lblSource') }}</span>
          <span class="pop-value">
            {{ scheduleSourceLabel(current.source) }} · {{ scheduleSyncLabel(current.syncStatus) }}
          </span>
        </div>
        <div v-if="hasDescription && detail?.description" class="pop-row">
          <span class="pop-label">{{ t('cal.lblDescription') }}</span>
          <span class="pop-value pop-desc">{{ detail.description }}</span>
        </div>
        <div v-if="relatedMeetingId" class="pop-row">
          <span class="pop-label">{{ t('cal.lblMeeting') }}</span>
          <span class="pop-value">
            <button type="button" class="link-btn" @click="viewMeeting">{{ t('cal.viewMeeting') }}</button>
          </span>
        </div>
      </div>

      <!-- 改期 / 编辑表单 -->
      <div v-if="editing && canManageSchedule" class="pop-edit">
        <div class="form-row" style="margin-bottom: 8px">
          <div class="form-item">
            <label>{{ t('cal.startTime') }}</label>
            <input v-model="form.start" type="datetime-local" />
          </div>
          <div class="form-item">
            <label>{{ t('cal.endTime') }}</label>
            <input v-model="form.end" type="datetime-local" />
          </div>
        </div>
        <div class="form-row" style="margin-bottom: 8px">
          <div class="form-item">
            <label>{{ t('cal.roomLabel') }}</label>
            <select v-model="form.location">
              <option value="">{{ t('cal.unset') }}</option>
              <option v-for="name in locationOptions" :key="name" :value="name">{{ name }}</option>
            </select>
          </div>
          <div class="form-item">
            <label>{{ t('common.priority') }}</label>
            <select v-model="form.priority">
              <option value="LOW">{{ t('labels.priLow') }}</option>
              <option value="MEDIUM">{{ t('labels.priMedium') }}</option>
              <option value="HIGH">{{ t('labels.priHigh') }}</option>
              <option value="URGENT">{{ t('labels.priUrgent') }}</option>
            </select>
          </div>
        </div>
        <div class="form-item" style="margin-bottom: 8px">
          <label>{{ t('cal.reminderTitle') }}</label>
          <div style="display: flex; gap: 8px; align-items: center">
            <select v-model="form.reminderChoice" style="flex: 1">
              <option value="10">{{ t('cal.reminder10') }}</option>
              <option value="15">{{ t('cal.reminder15') }}</option>
              <option value="20">{{ t('cal.reminder20') }}</option>
              <option value="custom">{{ t('cal.reminderCustomOpt') }}</option>
            </select>
            <input
              v-if="form.reminderChoice === 'custom'"
              v-model="form.reminderCustom"
              type="number"
              min="0"
              max="1440"
              :placeholder="t('cal.reminderMinutesPh')"
              style="width: 100px"
            />
          </div>
        </div>
        <div v-if="hasDescription" class="form-item" style="margin-bottom: 8px">
          <label>{{ t('common.description') }}</label>
          <textarea v-model="form.description" class="chat-input" style="width: 100%; min-height: 52px; padding: 8px 10px" maxlength="1000" :placeholder="t('cal.descOptional')"></textarea>
        </div>
        <div v-if="editConflicts.length" class="conflict-box">
          <div v-for="(c, i) in editConflicts" :key="i">⚠️ {{ c }}</div>
        </div>
        <div class="pop-edit-actions">
          <button type="button" class="btn btn-primary btn-sm" :disabled="submitting" @click="submitEdit">
            {{ submitting ? t('common.submitting') : t('cal.submitReschedule') }}
          </button>
          <button type="button" class="btn btn-ghost btn-sm" :disabled="submitting" @click="editing = false">{{ t('common.cancel') }}</button>
        </div>
        <div class="pop-hint">{{ t('cal.editHint') }}</div>
      </div>

      <div v-else-if="canManageSchedule" class="pop-actions">
        <button type="button" class="btn btn-ghost btn-sm" :disabled="!detail" @click="startEdit">{{ t('cal.rescheduleEdit') }}</button>
        <button
          type="button"
          class="btn btn-danger-ghost btn-sm"
          :disabled="!detail || status === 'CANCELLED' || submitting"
          @click="cancelSchedule"
        >
          {{ t('cal.cancelEvent') }}
        </button>
        <button
          type="button"
          class="btn btn-danger btn-sm"
          :disabled="!detail || submitting"
          @click="deleteSchedule"
        >
          {{ t('cal.deleteEvent') }}
        </button>
      </div>
    </div>
  </div>
</template>
