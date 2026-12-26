<script setup lang="ts">
import { onMounted, ref } from 'vue'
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

const draftText = ref('')
const draft = ref({
  title: '',
  date: '',
  start: '',
  end: '',
  people: '',
})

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
    people: Array.isArray(d?.attendees) ? d.attendees.map((a: any) => a.name || a.userId).join('、') : '',
  }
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
    toast(`草稿已生成${conflictTip}`)
    await loadWeek()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    loading.value = false
  }
}

/** 按建议时间修改草稿并重新检测 */
async function adoptSuggested() {
  if (!draftId.value) return toast('请先点击「解析并生成草稿」')
  const alt = alternatives.value[0]
  if (!alt) return toast('当前没有可用的建议时间，可直接编辑表单后重新解析')
  try {
    const d = await api.put(
      `/schedule_drafts/${draftId.value}`,
      { version: draftVersion.value, startTime: alt.startTime, endTime: alt.endTime },
      true,
    )
    applyDraft(d)
    toast(`已按建议时间重新检测：${draftStatus.value}`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 提交创建日程（返回确认单，到待办提醒确认） */
async function forceCreate() {
  if (!draftId.value) return toast('请先点击「解析并生成草稿」')
  try {
    const d = await api.post('/schedules', { draftId: draftId.value }, true)
    toast(`创建日程确认单已生成${d?.confirmationId ? `：${d.confirmationId}` : ''}，请到待办提醒确认`)
    await loadWeek()
  } catch {
    /* 冲突或草稿状态不符合要求时后端会返回业务错误，拦截器已提示 */
  }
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
            <input v-model="draft.people" placeholder="解析后自动填入" />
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
          <div style="display: flex; gap: 8px; margin-top: 12px">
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
