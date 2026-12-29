<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { toast } from '../../composables/useToast'
import { api } from '../../api/http'
import { formatGmtLocal, gmtToLocalInfo, localDateStr, localToGmt } from '../../utils/date'
import { normalizePriority } from '../../utils/labels'
import { t } from '../../i18n'

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'created', payload: { confirmationId: string }): void
}>()

interface DraftAttendee {
  userId: string
  name: string
  email: string
  matchedFlag: boolean
  ambiguous?: boolean
}

interface DirectoryUser {
  userId: string
  name: string
  email: string
}

interface RoomOption {
  roomId: string
  name: string
}

const draftText = ref('')
/** 打开抽屉即可直接填写；默认今天 09:00–10:00 */
const draft = reactive({
  title: '',
  date: localDateStr(),
  start: '09:00',
  end: '10:00',
  priority: 'MEDIUM',
  description: '',
  location: '',
  roomId: '',
  /** 提前提醒：默认 10 分钟，可选 15 / 20，或选“自定义”手填分钟数 */
  reminderChoice: '10',
  reminderCustom: '',
})
/** 会议位置下拉选项（来自 meeting_room 字典） */
const roomOptions = ref<RoomOption[]>([])
/** 结构化参与人：已匹配（matchedFlag=true）提交 attendeeUserIds；未匹配/歧义仅展示与提示 */
const draftAttendees = ref<DraftAttendee[]>([])
const peopleKeyword = ref('')
const peopleCandidates = ref<DirectoryUser[]>([])
const searchingPeople = ref(false)
const unmatchedNames = computed(() =>
  draftAttendees.value.filter((a) => !a.matchedFlag && !a.ambiguous).map((a) => a.name || a.userId),
)
const ambiguousNames = computed(() => draftAttendees.value.filter((a) => a.ambiguous).map((a) => a.name || a.userId))

const loading = ref(false)
const draftId = ref('')
const draftVersion = ref(0)
const draftStatus = ref('')
const conflicts = ref<any[]>([])
const alternatives = ref<any[]>([])
const missingFields = ref<string[]>([])

function browserTimeZone(): string {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai'
  } catch {
    return 'Asia/Shanghai'
  }
}

/** 用服务端草稿覆盖当前表单（智能解析结果或保存后的重检结果） */
function applyDraft(d: any) {
  draftId.value = String(d?.draftId || '')
  draftVersion.value = Number(d?.version || 0)
  draftStatus.value = String(d?.status || '')
  conflicts.value = d?.conflicts || []
  alternatives.value = d?.alternatives || []
  missingFields.value = d?.missingFields || []
  const s = gmtToLocalInfo(d?.startTime || '')
  const e = gmtToLocalInfo(d?.endTime || '')
  draft.title = d?.title || ''
  draft.date = s?.date || ''
  draft.start = s?.time || ''
  draft.end = e?.time || ''
  draft.location = d?.location || ''
  draft.roomId = d?.roomId || ''
  // 后端尚未支持 priority/description 时保留当前表单值（字段上线后自动回显服务端值）
  if (d && Object.prototype.hasOwnProperty.call(d, 'priority')) draft.priority = normalizePriority(d.priority)
  if (d && Object.prototype.hasOwnProperty.call(d, 'description')) draft.description = d.description || ''
  const list: any[] = Array.isArray(d?.attendees) ? d.attendees : []
  draftAttendees.value = list.map((a: any) => ({
    userId: String(a?.userId || ''),
    name: String(a?.name || a?.userId || ''),
    email: String(a?.email || ''),
    matchedFlag: Boolean(a?.matchedFlag),
    ambiguous: Boolean(a?.ambiguous),
  }))
  const reminderList: number[] = Array.isArray(d?.reminderMinutes)
    ? d.reminderMinutes.filter((v: any) => Number.isInteger(v) && v >= 0 && v <= 1440)
    : []
  // 解析未包含提醒时保留当前选择（新建默认 10 分钟）
  if (reminderList.length) setReminderFromMinutes(reminderList[0])
  peopleKeyword.value = ''
  peopleCandidates.value = []
}

/** 将提醒分钟数回显到“提前提醒”下拉/自定义输入 */
function setReminderFromMinutes(minutes: number) {
  if (minutes === 10 || minutes === 15 || minutes === 20) {
    draft.reminderChoice = String(minutes)
    draft.reminderCustom = ''
  } else {
    draft.reminderChoice = 'custom'
    draft.reminderCustom = String(minutes)
  }
}

/** 读取当前表单的提前提醒分钟数（0~1440 整数），非法返回 null */
function currentReminderMinutes(): number | null {
  if (draft.reminderChoice === 'custom') {
    const raw = String(draft.reminderCustom ?? '').trim()
    if (!/^\d{1,4}$/.test(raw)) return null
    const n = Number(raw)
    return n >= 0 && n <= 1440 ? n : null
  }
  const n = Number(draft.reminderChoice)
  return Number.isInteger(n) && n >= 0 && n <= 1440 ? n : null
}

function matchedAttendeeIds(): string[] {
  return Array.from(
    new Set(draftAttendees.value.filter((a) => a.matchedFlag && a.userId).map((a) => a.userId)),
  ).slice(0, 50)
}

/** 智能解析：提交自然语言生成草稿并覆盖表单内容（含冲突检测） */
async function parseDraft() {
  if (loading.value) return
  if (!draftText.value.trim()) return toast(t('cal.parseEmpty'))
  loading.value = true
  try {
    const d = await api.post(
      '/schedule_drafts',
      { text: draftText.value.trim(), timeZone: browserTimeZone() },
      true,
    )
    applyDraft(d)
    const conflictTip = conflicts.value.length ? t('cal.conflictClause', { count: conflicts.value.length }) : ''
    const unmatchedCount = draftAttendees.value.filter((a) => !a.matchedFlag).length
    const attendeeTip = unmatchedCount ? t('cal.unmatchedClause', { count: unmatchedCount }) : ''
    toast(t('cal.parseDone') + conflictTip + attendeeTip)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    loading.value = false
  }
}

/** 尚未生成草稿时：按表单结构化字段一步创建日程（内部生成草稿并检测冲突，READY 时直接提交创建） */
async function createFromForm() {
  if (loading.value) return
  if (draftId.value) return forceCreate()
  if (!draft.title.trim()) return toast(t('cal.titleRequiredInput'))
  if (!draft.date || !draft.start || !draft.end) return toast(t('cal.datetimeRequired'))
  const reminderMinutes = currentReminderMinutes()
  if (reminderMinutes === null) return toast(t('cal.reminderInvalid'))
  const startTime = localToGmt(draft.date, draft.start)
  const endTime = localToGmt(draft.date, draft.end)
  if (!startTime || !endTime || endTime <= startTime) {
    return toast(t('cal.endAfterStart'))
  }
  loading.value = true
  try {
    const d = await api.post(
      '/schedule_drafts',
      {
        title: draft.title.trim(),
        startTime,
        endTime,
        priority: draft.priority,
        description: draft.description,
        location: draft.location.trim(),
        roomId: draft.roomId || '',
        reminderMinutes: [reminderMinutes],
        attendeeUserIds: matchedAttendeeIds(),
        timeZone: browserTimeZone(),
      },
      true,
    )
    applyDraft(d)
    if (draftStatus.value !== 'READY') {
      const conflictTip = conflicts.value.length ? t('cal.conflictColon', { count: conflicts.value.length }) : ''
      const missingTip = missingFields.value.length ? t('cal.missingColon', { fields: missingFields.value.join(', ') }) : ''
      toast(t('cal.cannotCreate', { details: conflictTip + missingTip }))
      return
    }
    await submitCreate()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    loading.value = false
  }
}

/** 由草稿编辑表单构造 PUT 请求体：标题 / 时间（GMT）/ 已匹配参与人 / 优先级 / 描述 / 地点 */
function buildDraftPayload(): Record<string, any> | null {
  if (!draft.date || !draft.start || !draft.end) return null
  const reminderMinutes = currentReminderMinutes()
  if (reminderMinutes === null) return null
  const startTime = localToGmt(draft.date, draft.start)
  const endTime = localToGmt(draft.date, draft.end)
  if (!startTime || !endTime || endTime <= startTime) return null
  return {
    version: draftVersion.value,
    title: draft.title,
    startTime,
    endTime,
    attendeeUserIds: matchedAttendeeIds(),
    priority: draft.priority,
    description: draft.description,
    location: draft.location,
    roomId: draft.roomId || '',
    reminderMinutes: [reminderMinutes],
  }
}

/** 保存草稿编辑（标题/起止时间/参与人/优先级/描述/地点）并重新检测；409/A0430 由拦截器提示 */
async function saveDraft(silent = false): Promise<boolean> {
  if (!draftId.value) {
    toast(t('cal.saveDraftFirst'))
    return false
  }
  const payload = buildDraftPayload()
  if (!payload) {
    if (currentReminderMinutes() === null) {
      toast(t('cal.reminderInvalid'))
    } else {
      toast(t('cal.datetimeFull'))
    }
    return false
  }
  try {
    const d = await api.put(`/schedule_drafts/${draftId.value}`, payload, true)
    applyDraft(d)
    if (!silent) toast(t('cal.draftSaved', { status: draftStatus.value }))
    return true
  } catch {
    /* 错误提示由请求拦截器统一给出（版本冲突 A0430 时请重新解析草稿） */
    return false
  }
}

/** 按建议时间修改草稿并重新检测（连同当前表单编辑与参与人一起提交） */
async function adoptSuggested() {
  if (!draftId.value) return toast(t('cal.saveDraftFirst'))
  const alt = alternatives.value[0]
  if (!alt) return toast(t('cal.noAlternative'))
  const s = gmtToLocalInfo(alt.startTime || '')
  const e = gmtToLocalInfo(alt.endTime || '')
  if (!s || !e) return toast(t('cal.badAlternative'))
  draft.date = s.date
  draft.start = s.time
  draft.end = e.time
  const saved = await saveDraft(true)
  if (saved) toast(t('cal.adoptToast', { range: `${s.date} ${s.time} – ${e.time}`, status: draftStatus.value }))
}

/** 提交创建日程（返回确认单，到日程管理「待我确认」确认）：对未匹配参与人确认后提交 */
async function submitCreate() {
  if (!draftId.value) return
  const unmatched = draftAttendees.value.filter((a) => !a.matchedFlag).map((a) => a.name || a.userId)
  if (unmatched.length) {
    const ok = window.confirm(t('cal.unmatchedCreateConfirm', { names: unmatched.join(', ') }))
    if (!ok) return
  }
  const d = await api.post('/schedules', { draftId: draftId.value }, true)
  toast(t('cal.createConfirmCreated', { suffix: d?.confirmationId ? t('common.withId', { id: d.confirmationId }) : '' }))
  emit('created', { confirmationId: String(d?.confirmationId || '') })
  emit('close')
}

/** 已有草稿时：先保存当前编辑，再提交创建 */
async function forceCreate() {
  if (!draftId.value) return toast(t('cal.fillInfoFirst'))
  if (loading.value) return
  loading.value = true
  try {
    const saved = await saveDraft(true)
    if (!saved) return
    await submitCreate()
  } catch {
    /* 冲突或草稿状态不符合要求时后端会返回业务错误，拦截器已提示 */
  } finally {
    loading.value = false
  }
}

let peopleTimer: ReturnType<typeof setTimeout> | null = null

/** 参与人选择器：输入防抖后检索当前租户在职成员（姓名/邮箱） */
function onPeopleInput() {
  if (peopleTimer) clearTimeout(peopleTimer)
  peopleTimer = setTimeout(() => {
    void searchPeople()
  }, 300)
}

async function searchPeople() {
  const kw = peopleKeyword.value.trim()
  if (!kw) {
    peopleCandidates.value = []
    return
  }
  searchingPeople.value = true
  try {
    const list = await api.get('/directory/users', { keyword: kw, size: 10 })
    peopleCandidates.value = Array.isArray(list) ? list : []
  } catch {
    peopleCandidates.value = []
  } finally {
    searchingPeople.value = false
  }
}

/** 选中候选成员加入参与人（已匹配，提交时进入 attendeeUserIds） */
function addAttendee(u: DirectoryUser) {
  if (draftAttendees.value.length >= 50) return toast(t('cal.maxAttendees'))
  if (draftAttendees.value.some((a) => a.matchedFlag && a.userId === u.userId)) {
    return toast(t('cal.attendeeExists'))
  }
  draftAttendees.value.push({
    userId: String(u.userId || ''),
    name: String(u.name || u.email || ''),
    email: String(u.email || ''),
    matchedFlag: true,
    ambiguous: false,
  })
  peopleKeyword.value = ''
  peopleCandidates.value = []
}

function removeAttendee(index: number) {
  draftAttendees.value.splice(index, 1)
}

/** 加载会议位置字典（meeting_room）作为下拉选项 */
async function loadRooms() {
  try {
    const list = await api.get('/meeting_rooms')
    roomOptions.value = (Array.isArray(list) ? list : [])
      .map((r: any) => ({ roomId: String(r?.roomId || ''), name: String(r?.name || '') }))
      .filter((r: RoomOption) => r.roomId && r.name)
  } catch {
    roomOptions.value = []
  }
}

/** 选择会议位置后同步地点文本（与地点同名，便于飞书日历展示） */
function onRoomChange() {
  const room = roomOptions.value.find((r) => r.roomId === draft.roomId)
  draft.location = room ? room.name : ''
}

onMounted(() => {
  void loadRooms()
})

onBeforeUnmount(() => {
  if (peopleTimer) clearTimeout(peopleTimer)
})
</script>

<template>
  <div class="drawer-mask" @click.self="emit('close')">
    <aside class="drawer-panel drawer-panel-create">
      <div class="drawer-head">
        <div class="drawer-title">{{ t('cal.createTitle') }}</div>
        <button type="button" class="pop-close" :aria-label="t('common.close')" @click="emit('close')">✕</button>
      </div>

      <div class="drawer-body">
        <div class="form-item" style="margin-bottom: 8px">
          <label>{{ t('cal.smartParse') }}</label>
          <textarea
            v-model="draftText"
            class="chat-input"
            style="width: 100%; min-height: 56px"
            maxlength="500"
            :placeholder="t('cal.smartParsePh')"
          ></textarea>
        </div>
        <button
          class="btn btn-ghost"
          style="width: 100%; margin-bottom: 12px"
          :disabled="loading"
          @click="parseDraft"
        >
          {{ loading ? t('cal.parsing') : t('cal.parseContent') }}
        </button>

        <div class="drawer-section-title">
          {{ draftId ? t('cal.draftPending') : t('cal.eventInfo') }}
          <span v-if="draftId" class="draft-ver">{{ draftStatus }} · v{{ draftVersion }}</span>
        </div>

        <div class="form-row" style="margin-bottom: 10px">
          <div class="form-item">
            <label>{{ t('common.title') }}</label>
            <input v-model="draft.title" maxlength="100" :placeholder="t('cal.titlePh')" />
          </div>
          <div class="form-item">
            <label>{{ t('cal.date') }}</label>
            <input v-model="draft.date" type="date" />
          </div>
        </div>
        <div class="form-row" style="margin-bottom: 10px">
          <div class="form-item">
            <label>{{ t('cal.start') }}</label>
            <input v-model="draft.start" type="time" />
          </div>
          <div class="form-item">
            <label>{{ t('cal.end') }}</label>
            <input v-model="draft.end" type="time" />
          </div>
          <div class="form-item">
            <label>{{ t('common.priority') }}</label>
            <select v-model="draft.priority">
              <option value="LOW">{{ t('labels.priLow') }}</option>
              <option value="MEDIUM">{{ t('labels.priMedium') }}</option>
              <option value="HIGH">{{ t('labels.priHigh') }}</option>
              <option value="URGENT">{{ t('labels.priUrgent') }}</option>
            </select>
          </div>
        </div>
        <div class="form-item" style="margin-bottom: 10px">
          <label>{{ t('cal.roomLabel') }}</label>
          <select v-model="draft.roomId" @change="onRoomChange">
            <option value="">{{ t('cal.unset') }}</option>
            <option v-for="r in roomOptions" :key="r.roomId" :value="r.roomId">{{ r.name }}</option>
          </select>
        </div>
        <div class="form-item" style="margin-bottom: 10px">
          <label>{{ t('cal.reminderTitle') }}</label>
          <div style="display: flex; gap: 8px; align-items: center">
            <select v-model="draft.reminderChoice" style="flex: 1">
              <option value="10">{{ t('cal.reminder10') }}</option>
              <option value="15">{{ t('cal.reminder15') }}</option>
              <option value="20">{{ t('cal.reminder20') }}</option>
              <option value="custom">{{ t('cal.reminderCustomOpt') }}</option>
            </select>
            <input
              v-if="draft.reminderChoice === 'custom'"
              v-model="draft.reminderCustom"
              type="number"
              min="0"
              max="1440"
              :placeholder="t('cal.reminderMinutesPh')"
              style="width: 110px"
            />
          </div>
        </div>
        <div class="form-item" style="margin-bottom: 10px">
          <label>{{ t('cal.descRemark') }}</label>
          <textarea
            v-model="draft.description"
            class="chat-input"
            style="width: 100%; min-height: 48px; padding: 8px 10px"
            maxlength="1000"
            :placeholder="t('cal.descRemarkPh')"
          ></textarea>
        </div>

        <div class="form-item" style="margin-bottom: 10px">
          <label>{{ t('cal.attendees') }}</label>
          <div v-if="draftAttendees.length" class="attendee-list">
            <span
              v-for="(a, i) in draftAttendees"
              :key="`${a.userId || a.name}-${i}`"
              class="tag"
              :class="a.matchedFlag ? 'tag-blue' : a.ambiguous ? 'tag-orange' : 'tag-red'"
              :title="a.matchedFlag ? a.email || a.name : t('cal.unmatchedTip')"
            >
              {{ a.matchedFlag ? a.name || a.userId : `${a.name}${a.ambiguous ? t('cal.ambiguousTag') : t('cal.unmatchedTag')}` }}
              <span class="chip-x" @click="removeAttendee(i)">✕</span>
            </span>
          </div>
          <div style="display: flex; gap: 6px">
            <input
              v-model="peopleKeyword"
              :placeholder="t('cal.searchPeoplePh')"
              style="flex: 1"
              @input="onPeopleInput"
              @keyup.enter="searchPeople"
            />
            <button class="btn btn-ghost btn-sm" :disabled="searchingPeople" @click="searchPeople">
              {{ searchingPeople ? t('common.searching') : t('common.search') }}
            </button>
          </div>
          <div v-if="peopleCandidates.length" class="people-candidates card">
            <div v-for="u in peopleCandidates" :key="u.userId" class="people-candidate" @click="addAttendee(u)">
              <span>{{ u.name || u.email }} <span style="color: var(--text-3)">{{ u.email }}</span></span>
              <span style="color: var(--primary)">＋</span>
            </div>
          </div>
          <div v-if="unmatchedNames.length" class="hint-error">
            {{ t('cal.unmatchedNames', { names: unmatchedNames.join(', ') }) }}
          </div>
          <div v-if="ambiguousNames.length" class="hint-warn">
            {{ t('cal.ambiguousNames', { names: ambiguousNames.join(', ') }) }}
          </div>
        </div>

        <template v-if="draftId">
          <div class="conflict-box">
            <template v-if="conflicts.length">
              <div>
                <div v-for="(c, i) in conflicts" :key="i" class="conflict-row">
                  ⚠️
                  <span class="conflict-tag" :class="c.conflictType === 'ROOM_BUSY' ? 'conflict-room' : 'conflict-person'">
                    {{ c.conflictType === 'ROOM_BUSY' ? t('cal.conflictRoomTag') : t('cal.conflictPersonTag') }}
                  </span>
                  {{ c.description || t('cal.conflictDetected') }}
                </div>
                <div v-if="alternatives.length" style="margin-top: 6px">
                  {{ t('cal.suggestPrefix') }}<b>{{ formatGmtLocal(alternatives[0].startTime) }} – {{ formatGmtLocal(alternatives[0].endTime) }}</b>{{ t('cal.suggestSuffix') }}
                </div>
              </div>
            </template>
            <template v-else-if="missingFields.length">{{ t('cal.missingFields', { fields: missingFields.join(', ') }) }}</template>
            <template v-else>{{ t('cal.noConflict') }}</template>
          </div>

          <div class="drawer-actions" style="margin-top: 12px">
            <button class="btn btn-ghost btn-sm" @click="saveDraft()">{{ t('cal.saveRecheck') }}</button>
            <button v-if="alternatives.length" class="btn btn-primary btn-sm" @click="adoptSuggested">{{ t('cal.adoptSuggested') }}</button>
            <button
              class="btn btn-sm"
              :class="draftStatus === 'READY' ? 'btn-primary' : 'btn-ghost'"
              @click="forceCreate"
            >
              {{ draftStatus === 'READY' ? t('cal.createTitle') : t('cal.createAnyway') }}
            </button>
          </div>
        </template>
        <template v-else>
          <button
            class="btn btn-primary"
            style="width: 100%; margin-top: 12px"
            :disabled="loading"
            @click="createFromForm"
          >
            {{ loading ? t('common.creating') : t('cal.createTitle') }}
          </button>
        </template>
      </div>
    </aside>
  </div>
</template>
