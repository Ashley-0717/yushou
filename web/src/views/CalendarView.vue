<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

const p2 = (n: number) => String(n).padStart(2, '0')

function buildWeek() {
  const now = new Date()
  const day = now.getDay()
  const offset = day === 0 ? -6 : 1 - day
  const monday = new Date(now.getFullYear(), now.getMonth(), now.getDate() + offset)
  const names = ['周一', '周二', '周三', '周四', '周五']
  return names.map((name, i) => {
    const d = new Date(monday.getFullYear(), monday.getMonth(), monday.getDate() + i)
    return {
      name,
      date: `${p2(d.getMonth() + 1)}-${p2(d.getDate())}`,
      iso: `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`,
    }
  })
}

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

const draftText = ref('')
const draft = ref({
  title: '',
  date: '',
  start: '',
  end: '',
})
/** 结构化参与人：已匹配（matchedFlag=true）提交 attendeeUserIds；未匹配/歧义仅展示与提示 */
const draftAttendees = ref<DraftAttendee[]>([])
/** 参与人选择器（人员检索 GET /directory/users） */
const peopleKeyword = ref('')
const peopleCandidates = ref<DirectoryUser[]>([])
const searchingPeople = ref(false)
const unmatchedNames = computed(() =>
  draftAttendees.value.filter((a) => !a.matchedFlag && !a.ambiguous).map((a) => a.name || a.userId),
)
const ambiguousNames = computed(() =>
  draftAttendees.value.filter((a) => a.ambiguous).map((a) => a.name || a.userId),
)

const weekDays = buildWeek()

interface CalEvent {
  text: string
  cls: string
  scheduleId?: string
}

const events = ref<CalEvent[][]>(weekDays.map(() => []))
const weekLoaded = ref(false)

const loading = ref(false)
const draftId = ref('')
const draftVersion = ref(0)
const draftStatus = ref('')
const conflicts = ref<any[]>([])
const alternatives = ref<any[]>([])
const missingFields = ref<string[]>([])
const currentUserId = ref('')
const rooms = ref<any[]>([])
const selectedSchedule = ref<any>(null)

/** GMT 字符串（yyyy-MM-dd HH:mm:ss）→ 本地日期与时间（浏览器时区） */
function gmtToLocal(gmt: string) {
  const d = new Date(String(gmt).replace(' ', 'T') + 'Z')
  if (Number.isNaN(d.getTime())) return null
  return {
    date: `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`,
    time: `${p2(d.getHours())}:${p2(d.getMinutes())}`,
    monthDay: `${p2(d.getMonth() + 1)}-${p2(d.getDate())}`,
  }
}

/** 本地日期 + 时间 → GMT 字符串（yyyy-MM-dd HH:mm:ss） */
function localToGmt(date: string, time: string) {
  const d = new Date(`${date}T${time}:00`)
  if (Number.isNaN(d.getTime())) return ''
  return d.toISOString().slice(0, 19).replace('T', ' ')
}

function nextDayIso(iso: string) {
  const d = new Date(`${iso}T00:00:00`)
  d.setDate(d.getDate() + 1)
  return `${d.getFullYear()}-${p2(d.getMonth() + 1)}-${p2(d.getDate())}`
}

/** 本周查询窗口（本地周一 00:00 ~ 周六 00:00） */
function weekRange() {
  const first = weekDays[0].iso
  const last = weekDays[weekDays.length - 1].iso
  return {
    startTime: localToGmt(first, '00:00'),
    endTime: localToGmt(nextDayIso(last), '00:00'),
  }
}

function applyDraft(d: any) {
  draftId.value = String(d?.draftId || '')
  draftVersion.value = Number(d?.version || 0)
  draftStatus.value = String(d?.status || '')
  conflicts.value = d?.conflicts || []
  alternatives.value = d?.alternatives || []
  missingFields.value = d?.missingFields || []
  const s = gmtToLocal(d?.startTime || '')
  const e = gmtToLocal(d?.endTime || '')
  draft.value = {
    title: d?.title || '',
    date: s?.date || '',
    start: s?.time || '',
    end: e?.time || '',
  }
  const list: any[] = Array.isArray(d?.attendees) ? d.attendees : []
  draftAttendees.value = list.map((a: any) => ({
    userId: String(a?.userId || ''),
    name: String(a?.name || a?.userId || ''),
    email: String(a?.email || ''),
    matchedFlag: Boolean(a?.matchedFlag),
    ambiguous: Boolean(a?.ambiguous),
  }))
  peopleKeyword.value = ''
  peopleCandidates.value = []
}

/** 创建日程草稿（自然语言解析 + 冲突检测） */
async function parseDraft() {
  if (loading.value) return
  if (!draftText.value.trim()) {
    toast('请先描述日程内容')
    return
  }
  loading.value = true
  try {
    const d = await api.post('/schedule_drafts', { text: draftText.value.trim(), timeZone: 'Asia/Shanghai' }, true)
    applyDraft(d)
    const conflictTip = conflicts.value.length ? `，冲突 ${conflicts.value.length} 项` : ''
    const unmatchedCount = draftAttendees.value.filter((a) => !a.matchedFlag).length
    const attendeeTip = unmatchedCount ? `，${unmatchedCount} 位参与人未匹配` : ''
    toast(`草稿已生成${conflictTip}${attendeeTip}`)
    await loadWeek()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    loading.value = false
  }
}

/** 由草稿编辑表单构造 PUT 请求体：title / 时间（GMT 字符串）/ 已匹配参与人 userId（去重、上限 50） */
function buildDraftPayload(): Record<string, any> | null {
  if (!draft.value.date || !draft.value.start || !draft.value.end) return null
  const startTime = localToGmt(draft.value.date, draft.value.start)
  const endTime = localToGmt(draft.value.date, draft.value.end)
  if (!startTime || !endTime) return null
  const ids = Array.from(
    new Set(draftAttendees.value.filter((a) => a.matchedFlag && a.userId).map((a) => a.userId)),
  ).slice(0, 50)
  return {
    version: draftVersion.value,
    title: draft.value.title,
    startTime,
    endTime,
    attendeeUserIds: ids,
  }
}

/** 保存草稿编辑（标题/起止时间/参与人）并重新检测；409/A0430 由拦截器提示 */
async function saveDraft(silent = false): Promise<boolean> {
  if (!draftId.value) {
    toast('请先点击「解析并生成草稿」')
    return false
  }
  const payload = buildDraftPayload()
  if (!payload) {
    toast('请先填写完整的日期与起止时间')
    return false
  }
  try {
    const d = await api.put(`/schedule_drafts/${draftId.value}`, payload, true)
    applyDraft(d)
    if (!silent) toast(`草稿已保存并重新检测：${draftStatus.value}`)
    return true
  } catch {
    /* 错误提示由请求拦截器统一给出（版本冲突 A0430 时请重新解析草稿） */
    return false
  }
}

/** 按建议时间修改草稿并重新检测（连同当前表单编辑与参与人一起提交） */
async function adoptSuggested() {
  if (!draftId.value) return toast('请先点击「解析并生成草稿」')
  const alt = alternatives.value[0]
  if (!alt) return toast('当前没有可用的建议时间，可直接编辑表单后重新解析')
  const s = gmtToLocal(alt.startTime || '')
  const e = gmtToLocal(alt.endTime || '')
  if (!s || !e) return toast('建议时间格式异常')
  draft.value.date = s.date
  draft.value.start = s.time
  draft.value.end = e.time
  const saved = await saveDraft(true)
  if (saved) toast(`已按建议时间重新检测：${draftStatus.value}`)
}

/** 提交创建日程（返回确认单，到待办提醒确认）：先保存当前编辑，再对未匹配参与人确认后提交 */
async function forceCreate() {
  if (!draftId.value) return toast('请先点击「解析并生成草稿」')
  const saved = await saveDraft(true)
  if (!saved) return
  const unmatched = draftAttendees.value.filter((a) => !a.matchedFlag).map((a) => a.name || a.userId)
  if (unmatched.length) {
    const ok = window.confirm(
      `以下参与人未匹配到平台成员，创建日程时将不会邀请：${unmatched.join('、')}。是否继续？`,
    )
    if (!ok) return
  }
  try {
    const d = await api.post('/schedules', { draftId: draftId.value }, true)
    toast(`创建日程确认单已生成${d?.confirmationId ? `：${d.confirmationId}` : ''}，请到待办提醒确认`)
    await loadWeek()
  } catch {
    /* 冲突或草稿状态不符合要求时后端会返回业务错误，拦截器已提示 */
  }
}

let peopleTimer: ReturnType<typeof setTimeout> | null = null

/** 参与人选择器：输入防抖后检索当前租户在职成员（姓名/邮箱） */
function onPeopleInput() {
  if (peopleTimer) clearTimeout(peopleTimer)
  peopleTimer = setTimeout(() => {
    searchPeople()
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
  if (draftAttendees.value.length >= 50) return toast('参与人最多 50 人')
  if (draftAttendees.value.some((a) => a.matchedFlag && a.userId === u.userId)) {
    return toast('该成员已在参与人中')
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

/** 查询本周日程并刷新周视图 */
async function loadWeek() {
  try {
    const d = await api.get('/schedules', { ...weekRange(), pageSize: 50 })
    const list: any[] = d?.list || []
    const grid: CalEvent[][] = weekDays.map(() => [])
    list.forEach((s: any) => {
      const loc = gmtToLocal(s.startTime || '')
      if (!loc) return
      const idx = weekDays.findIndex((w) => w.date === loc.monthDay)
      if (idx < 0) return
      grid[idx].push({
        text: `${s.title || '日程'} ${loc.time}`,
        cls: s.status === 'CANCELLED' ? 'dashed' : '',
        scheduleId: String(s.scheduleId || ''),
      })
    })
    events.value = grid
  } catch {
    events.value = weekDays.map(() => [])
  } finally {
    weekLoaded.value = true
  }
}

/** 忙闲查询 */
async function loadFreeBusy() {
  if (!currentUserId.value) await loadCurrentUser()
  if (!currentUserId.value) return
  try {
    const d = await api.get('/free_busy', {
      userIds: currentUserId.value,
      ...weekRange(),
    })
    const u = (d?.users || [])[0]
    toast(`忙闲查询完成：忙碌 ${(u?.busy || []).length} 段`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 会议室可用性 */
async function loadRooms() {
  try {
    const d = await api.get('/meeting_rooms/availability', weekRange())
    rooms.value = d?.rooms || []
    toast(`会议室可用性：共 ${rooms.value.length} 间`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 周视图刷新：日程 / 忙闲 / 会议室 */
async function refreshCalendar() {
  await loadWeek()
  await loadFreeBusy()
  await loadRooms()
}

/** 日程详情 */
async function openDetail(ev: CalEvent) {
  if (!ev.scheduleId) return
  try {
    const d = await api.get(`/schedules/${ev.scheduleId}`)
    selectedSchedule.value = d
    toast(`已加载日程详情：${d?.title || ''}`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 修改日程（改期 1 小时，生成确认单） */
async function updateSchedule() {
  const s = selectedSchedule.value
  if (!s) return
  const start = gmtToLocal(s.startTime)
  const end = gmtToLocal(s.endTime)
  if (!start || !end) return toast('日程时间格式异常')
  const shift = (date: string, time: string, hours: number) => {
    const d = new Date(`${date}T${time}:00`)
    d.setHours(d.getHours() + hours)
    return d.toISOString().slice(0, 19).replace('T', ' ')
  }
  try {
    const d = await api.put(
      `/schedules/${s.scheduleId}`,
      { version: s.version, startTime: shift(start.date, start.time, 1), endTime: shift(end.date, end.time, 1) },
      true,
    )
    toast(`改期确认单已生成${d?.confirmationId ? `：${d.confirmationId}` : ''}，请到待办提醒确认`)
    selectedSchedule.value = null
    await loadWeek()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 取消日程（生成确认单） */
async function cancelSchedule() {
  const s = selectedSchedule.value
  if (!s) return
  try {
    const d = await api.del(`/schedules/${s.scheduleId}`, true)
    toast(`取消日程确认单已生成${d?.confirmationId ? `：${d.confirmationId}` : ''}，请到待办提醒确认`)
    selectedSchedule.value = null
    await loadWeek()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function loadCurrentUser() {
  try {
    const d = await api.get('/auth/me')
    currentUserId.value = String(d?.user?.userId || '')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

onMounted(() => {
  loadCurrentUser()
  loadWeek()
})
</script>

<template>
  <section class="page active">
    <div class="cal-wrap">
      <div>
        <div class="card card-pad">
          <div class="card-title">智能创建日程</div>
          <textarea
            v-model="draftText"
            class="chat-input"
            style="width: 100%; min-height: 60px"
            placeholder="用自然语言描述，例如：下周三下午两点和产品部评审 Q4 方案"
          ></textarea>
          <button class="btn btn-primary" style="margin-top: 10px; width: 100%" :disabled="loading" @click="parseDraft">
            {{ loading ? '解析中…' : '解析并生成草稿' }}
          </button>
        </div>

        <div class="card card-pad" style="margin-top: 16px">
          <div class="card-title">
            日程草稿 · 待确认
            <span v-if="draftId" class="more">{{ draftStatus }} · v{{ draftVersion }}</span>
          </div>
          <div class="form-row">
            <div class="form-item">
              <label>标题</label>
              <input v-model="draft.title" placeholder="解析后自动填入" />
            </div>
            <div class="form-item">
              <label>日期</label>
              <input v-model="draft.date" placeholder="YYYY-MM-DD" />
            </div>
          </div>
          <div class="form-row">
            <div class="form-item">
              <label>开始</label>
              <input v-model="draft.start" type="time" />
            </div>
            <div class="form-item">
              <label>结束</label>
              <input v-model="draft.end" type="time" />
            </div>
          </div>
          <div class="form-item" style="margin-bottom: 10px">
            <label>参与人</label>
            <div v-if="draftAttendees.length" style="display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 6px">
              <span
                v-for="(a, i) in draftAttendees"
                :key="`${a.userId || a.name}-${i}`"
                class="tag"
                :class="a.matchedFlag ? 'tag-blue' : a.ambiguous ? 'tag-orange' : 'tag-red'"
                :title="a.matchedFlag ? a.email || a.name : '未匹配参与人不参与冲突检测，提交创建时不邀请'"
              >
                {{ a.matchedFlag ? a.name || a.userId : `${a.name}${a.ambiguous ? '（同名待确认）' : '（未匹配）'}` }}
                <span style="margin-left: 4px; cursor: pointer" @click="removeAttendee(i)">✕</span>
              </span>
            </div>
            <div style="display: flex; gap: 6px">
              <input
                v-model="peopleKeyword"
                placeholder="搜索姓名或邮箱添加参与人"
                style="flex: 1"
                @input="onPeopleInput"
                @keyup.enter="searchPeople"
              />
              <button class="btn btn-ghost btn-sm" :disabled="searchingPeople" @click="searchPeople">
                {{ searchingPeople ? '搜索中…' : '搜索' }}
              </button>
            </div>
            <div
              v-if="peopleCandidates.length"
              class="card"
              style="margin-top: 6px; padding: 6px; max-height: 180px; overflow: auto"
            >
              <div
                v-for="u in peopleCandidates"
                :key="u.userId"
                style="padding: 4px 6px; cursor: pointer; font-size: 12.5px; display: flex; justify-content: space-between; gap: 8px"
                @click="addAttendee(u)"
              >
                <span>{{ u.name || u.email }} <span style="color: var(--text-3)">{{ u.email }}</span></span>
                <span style="color: var(--primary)">＋</span>
              </div>
            </div>
            <div v-if="unmatchedNames.length" style="font-size: 11.5px; color: var(--red); margin-top: 6px">
              以下参与人未找到对应成员：{{ unmatchedNames.join('、') }}，请选择或移除
            </div>
            <div v-else-if="ambiguousNames.length" style="font-size: 11.5px; color: var(--orange); margin-top: 6px">
              存在同名成员（{{ ambiguousNames.join('、') }}），请搜索选择具体成员或移除
            </div>
          </div>
          <div class="conflict-box">
            <template v-if="conflicts.length">
              <div v-for="(c, i) in conflicts" :key="i">
                ⚠️ {{ c.description || '检测到冲突' }}<template v-if="c.attendeeName">（{{ c.attendeeName }}）</template>
              </div>
              <div v-if="alternatives.length" style="margin-top: 6px">
                建议改至 <b>{{ alternatives[0].startTime }} – {{ alternatives[0].endTime }}</b>（GMT）
              </div>
            </template>
            <template v-else-if="missingFields.length">
              ⚠️ 缺失必填字段：{{ missingFields.join('、') }}
            </template>
            <template v-else-if="draftId">
              未检测到时间冲突
            </template>
            <template v-else>
              输入日程描述并点击「解析并生成草稿」后，将在此显示冲突与缺失字段提示
            </template>
          </div>
          <div style="display: flex; gap: 8px; margin-top: 12px; flex-wrap: wrap">
            <button class="btn btn-ghost btn-sm" @click="saveDraft()">保存并重新检测</button>
            <button class="btn btn-primary btn-sm" @click="adoptSuggested">采用建议时间</button>
            <button class="btn btn-ghost btn-sm" @click="forceCreate">仍按原时间创建</button>
          </div>
        </div>

        <!-- 日程详情面板 -->
        <div v-if="selectedSchedule" class="card card-pad" style="margin-top: 16px">
          <div class="card-title">
            日程详情
            <span class="more" @click="selectedSchedule = null">✕ 关闭</span>
          </div>
          <div style="font-size: 13px; line-height: 1.9; color: var(--text-2)">
            <div><b>{{ selectedSchedule.title }}</b></div>
            <div>{{ selectedSchedule.startTime }} ~ {{ selectedSchedule.endTime }}（GMT）</div>
            <div>地点：{{ selectedSchedule.location || '—' }} · 状态：{{ selectedSchedule.status }}</div>
          </div>
          <div style="display: flex; gap: 8px; margin-top: 12px">
            <button class="btn btn-ghost btn-sm" @click="updateSchedule">改期 +1 小时</button>
            <button class="btn btn-ghost btn-sm" @click="cancelSchedule">取消日程</button>
          </div>
        </div>
      </div>

      <div class="card card-pad">
        <div class="card-title">
          本周日程
          <span class="more" @click="refreshCalendar">周视图 ▾</span>
        </div>
        <div class="cal-grid">
          <div v-for="d in weekDays" :key="d.date" class="cal-head">
            {{ d.name }}
            <span class="d">{{ d.date }}</span>
          </div>
          <div v-for="(dayEvents, i) in events" :key="i" class="cal-cell">
            <div
              v-for="ev in dayEvents"
              :key="ev.text"
              class="ev"
              :class="ev.cls"
              @click="openDetail(ev)"
            >
              {{ ev.text }}
            </div>
          </div>
        </div>
        <div v-if="weekLoaded && !events.some(d => d.length)" class="empty-hint" style="text-align: center; margin-top: 12px">
          本周暂无日程
        </div>
      </div>
    </div>
  </section>
</template>
