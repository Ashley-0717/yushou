<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import UserAvatar from '../UserAvatar.vue'
import { toast } from '../../composables/useToast'
import { api } from '../../api/http'
import {
  durationMinutes,
  gmtToLocalInfo,
  gmtToLocalInput,
  localInputToGmt,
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
}>()

const router = useRouter()

const detail = ref<any>(null)
const loading = ref(false)
const loadError = ref(false)
const editing = ref(false)
const submitting = ref(false)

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
const title = computed(() => current.value.title || '日程详情')
const status = computed(() => String(current.value.status || 'ACTIVE'))
const effectivePriority = computed(() => normalizePriority(current.value.priority))
const hasDescription = computed(() => !!detail.value && Object.prototype.hasOwnProperty.call(detail.value, 'description'))
const relatedMeetingId = computed(() => String(detail.value?.relatedMeetingId || ''))
const attendees = computed<any[]>(() => (Array.isArray(detail.value?.attendees) ? detail.value.attendees : []))

const statusLabel = computed(() => (status.value === 'CANCELLED' ? '已取消' : '生效中'))
const statusClass = computed(() => (status.value === 'CANCELLED' ? 'tag-gray' : 'tag-green'))

const timeText = computed(() => {
  const s = gmtToLocalInfo(current.value.startTime)
  const e = gmtToLocalInfo(current.value.endTime)
  if (!s || !e) return '—'
  const range = s.date === e.date ? `${s.date} ${s.time} – ${e.time}` : `${s.date} ${s.time} – ${e.date} ${e.time}`
  const mins = durationMinutes(current.value.startTime, current.value.endTime)
  if (!mins) return range
  const dur = mins >= 60 ? `${Math.floor(mins / 60)} 小时${mins % 60 ? ` ${mins % 60} 分钟` : ''}` : `${mins} 分钟`
  return `${range}（${dur}）`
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
  if (!Array.isArray(list) || !list.length) return '提前 20 分钟'
  return `提前 ${list.join(' / ')} 分钟`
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
  if (!startTime || !endTime) return toast('请填写完整的开始与结束时间')
  if (endTime <= startTime) return toast('结束时间必须晚于开始时间')
  const reminder = currentReminderMinutes()
  if (reminder === null) return toast('提前提醒请填写 0～1440 之间的整数（分钟）')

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
    toast(`改期确认单已生成${r?.confirmationId ? `：${r.confirmationId}` : ''}，请在日程管理「待我确认」中确认`)
    emit('submitted', { type: 'update', confirmationId: String(r?.confirmationId || '') })
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    submitting.value = false
  }
}

async function cancelSchedule() {
  if (!detail.value || submitting.value) return
  if (!window.confirm(`确定取消日程「${detail.value.title || ''}」吗？将生成取消确认单，需在「待我确认」中批准后生效。`)) return
  submitting.value = true
  try {
    const r = await api.del(`/schedules/${encodeURIComponent(props.scheduleId)}`, true)
    toast(`取消日程确认单已生成${r?.confirmationId ? `：${r.confirmationId}` : ''}，请在日程管理「待我确认」中确认`)
    emit('submitted', { type: 'cancel', confirmationId: String(r?.confirmationId || '') })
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
          <span class="tag priority-tag" :class="priorityClass(effectivePriority)">优先级 {{ priorityLabel(effectivePriority) }}</span>
          <span v-if="detail?.version !== undefined" class="tag tag-gray">v{{ detail.version }}</span>
        </div>
      </div>
      <button type="button" class="pop-close" aria-label="关闭" @click="emit('close')">✕</button>
    </div>

    <div class="pop-scroll">
      <div v-if="loading" class="pop-loading">正在加载完整详情…</div>
      <div v-else-if="loadError" class="pop-loading">
        完整详情加载失败
        <button type="button" class="link-btn" @click="load">重试</button>
      </div>

      <div class="pop-body">
        <div class="pop-row">
          <span class="pop-label">时间</span>
          <span class="pop-value">{{ timeText }}</span>
        </div>
        <div class="pop-row">
          <span class="pop-label">发起人</span>
          <span class="pop-value pop-org">
            <UserAvatar :name="orgName" :size="22" />
            <span>{{ orgName }}</span>
          </span>
        </div>
        <div class="pop-row">
          <span class="pop-label">参与人</span>
          <div class="pop-value">
            <template v-if="attendees.length">
              <div class="pop-attendees">
                <span v-for="(a, i) in attendees" :key="`${a.userId || a.name}-${i}`" class="attendee-chip">
                  {{ a.name || a.userId || '成员' }}
                  <em v-if="a.status">{{ attendeeStatusLabel(a.status) }}</em>
                </span>
              </div>
              <div class="pop-sub">共 {{ attendeeCount }} 人</div>
            </template>
            <template v-else>共 {{ attendeeCount }} 人<template v-if="!detail">（详情加载后显示名单）</template></template>
          </div>
        </div>
        <div class="pop-row">
          <span class="pop-label">地点</span>
          <span class="pop-value">{{ locationText }}</span>
        </div>
        <div class="pop-row">
          <span class="pop-label">提醒</span>
          <span class="pop-value">{{ reminderText }}</span>
        </div>
        <div class="pop-row">
          <span class="pop-label">来源</span>
          <span class="pop-value">
            {{ scheduleSourceLabel(current.source) }} · {{ scheduleSyncLabel(current.syncStatus) }}
          </span>
        </div>
        <div v-if="hasDescription && detail?.description" class="pop-row">
          <span class="pop-label">描述</span>
          <span class="pop-value pop-desc">{{ detail.description }}</span>
        </div>
        <div v-if="relatedMeetingId" class="pop-row">
          <span class="pop-label">会议</span>
          <span class="pop-value">
            <button type="button" class="link-btn" @click="viewMeeting">查看会议纪要 →</button>
          </span>
        </div>
      </div>

      <!-- 改期 / 编辑表单 -->
      <div v-if="editing" class="pop-edit">
        <div class="form-row" style="margin-bottom: 8px">
          <div class="form-item">
            <label>开始时间</label>
            <input v-model="form.start" type="datetime-local" />
          </div>
          <div class="form-item">
            <label>结束时间</label>
            <input v-model="form.end" type="datetime-local" />
          </div>
        </div>
        <div class="form-row" style="margin-bottom: 8px">
          <div class="form-item">
            <label>会议位置</label>
            <select v-model="form.location">
              <option value="">不指定</option>
              <option v-for="name in locationOptions" :key="name" :value="name">{{ name }}</option>
            </select>
          </div>
          <div class="form-item">
            <label>优先级</label>
            <select v-model="form.priority">
              <option value="LOW">低</option>
              <option value="MEDIUM">中</option>
              <option value="HIGH">高</option>
              <option value="URGENT">紧急</option>
            </select>
          </div>
        </div>
        <div class="form-item" style="margin-bottom: 8px">
          <label>提前提醒</label>
          <div style="display: flex; gap: 8px; align-items: center">
            <select v-model="form.reminderChoice" style="flex: 1">
              <option value="10">提前 10 分钟</option>
              <option value="15">提前 15 分钟</option>
              <option value="20">提前 20 分钟</option>
              <option value="custom">自定义</option>
            </select>
            <input
              v-if="form.reminderChoice === 'custom'"
              v-model="form.reminderCustom"
              type="number"
              min="0"
              max="1440"
              placeholder="分钟数"
              style="width: 100px"
            />
          </div>
        </div>
        <div v-if="hasDescription" class="form-item" style="margin-bottom: 8px">
          <label>描述</label>
          <textarea v-model="form.description" class="chat-input" style="width: 100%; min-height: 52px; padding: 8px 10px" maxlength="1000" placeholder="日程描述（可选）"></textarea>
        </div>
        <div class="pop-edit-actions">
          <button type="button" class="btn btn-primary btn-sm" :disabled="submitting" @click="submitEdit">
            {{ submitting ? '提交中…' : '提交改期' }}
          </button>
          <button type="button" class="btn btn-ghost btn-sm" :disabled="submitting" @click="editing = false">取消</button>
        </div>
        <div class="pop-hint">提交后生成确认单，请到右侧「待我确认」批准后生效。</div>
      </div>

      <div v-else class="pop-actions">
        <button type="button" class="btn btn-ghost btn-sm" :disabled="!detail" @click="startEdit">改期 / 编辑</button>
        <button
          type="button"
          class="btn btn-danger-ghost btn-sm"
          :disabled="!detail || status === 'CANCELLED' || submitting"
          @click="cancelSchedule"
        >
          取消日程
        </button>
      </div>
    </div>
  </div>
</template>
