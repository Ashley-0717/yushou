<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

const draftText = ref('下周三下午两点和产品部评审 Q4 方案，预计一小时')
const draft = ref({
  title: 'Q4 方案评审',
  date: '2026-12-24',
  start: '14:00',
  end: '15:00',
  people: '林晓彤、陈建国、苏晴、王浩',
})

// 与高保真原型保持一致的本周视图（周一 ~ 周五）
const weekDays = [
  { name: '周一', date: '12-22' },
  { name: '周二', date: '12-23' },
  { name: '周三', date: '12-24' },
  { name: '周四', date: '12-25' },
  { name: '周五', date: '12-26' },
]

interface CalEvent {
  text: string
  cls: string
  scheduleId?: string
}

const events = ref<CalEvent[][]>([
  [{ text: '产品需求对齐 10:00', cls: '' }],
  [
    { text: '产品评审会 14:00', cls: 'orange' },
    { text: '客户回访 16:30', cls: '' },
    { text: '部门周会 18:00', cls: 'green' },
  ],
  [{ text: 'Q4方案评审 14:00（草稿）', cls: 'dashed' }],
  [{ text: '供应商协调会 09:30', cls: 'orange' }],
  [{ text: '迭代计划评审 15:00', cls: '' }],
])

// ---- 第十一章接口接线状态 ----
const loading = ref(false)
const live = ref(false)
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
  const p = (n: number) => String(n).padStart(2, '0')
  return {
    date: `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`,
    time: `${p(d.getHours())}:${p(d.getMinutes())}`,
    monthDay: `${p(d.getMonth() + 1)}-${p(d.getDate())}`,
  }
}

/** 本地日期 + 时间 → GMT 字符串（yyyy-MM-dd HH:mm:ss），接口 2.7 统一按 GMT 传输 */
function localToGmt(date: string, time: string) {
  const d = new Date(`${date}T${time}:00`)
  if (Number.isNaN(d.getTime())) return ''
  return d.toISOString().slice(0, 19).replace('T', ' ')
}

/** 本周查询窗口（本地周一 00:00 ~ 下周一 00:00） */
function weekRange() {
  return {
    startTime: localToGmt('2026-12-22', '00:00'),
    endTime: localToGmt('2026-12-27', '00:00'),
  }
}

function applyDraft(d: any) {
  draftId.value = String(d?.draftId || '')
  draftVersion.value = Number(d?.version || 0)
  draftStatus.value = String(d?.status || '')
  conflicts.value = d?.conflicts || []
  alternatives.value = d?.alternatives || []
  missingFields.value = d?.missingFields || []
  if (d?.title) draft.value.title = d.title
  const s = gmtToLocal(d?.startTime || '')
  const e = gmtToLocal(d?.endTime || '')
  if (s) {
    draft.value.date = s.date
    draft.value.start = s.time
  }
  if (e) draft.value.end = e.time
  if (Array.isArray(d?.attendees) && d.attendees.length) {
    draft.value.people = d.attendees.map((a: any) => a.name || a.userId).join('、')
  }
}

/** 11.1 创建日程草稿（自然语言解析 + 冲突检测） */
async function parseDraft() {
  if (loading.value) return
  loading.value = true
  try {
    const d = await api.post('/schedule_drafts', { text: draftText.value, timeZone: 'Asia/Shanghai' }, true)
    applyDraft(d)
    live.value = true
    toast(`11.1 草稿已生成：${draftId.value}（${draftStatus.value}，冲突 ${conflicts.value.length} 项）`)
    await loadWeek()
  } catch {
    /* 保留原型草稿，错误由 http 拦截器提示 */
  } finally {
    loading.value = false
  }
}

/** 11.2 修改草稿并重新检测 */
async function adoptSuggested() {
  if (!draftId.value) return toast('请先点「解析并生成草稿」获得 draftId')
  const alt = alternatives.value[0]
  if (!alt) return toast('11.1 未返回候选时间，可直接编辑表单后重新解析')
  try {
    const d = await api.put(
      `/schedule_drafts/${draftId.value}`,
      { version: draftVersion.value, startTime: alt.startTime, endTime: alt.endTime },
      true,
    )
    applyDraft(d)
    toast(`11.2 已按建议时间重新检测：${draftStatus.value}`)
  } catch {
    /* 由拦截器提示 */
  }
}

/** 11.3 提交创建日程（两步确认，返回确认单） */
async function forceCreate() {
  if (!draftId.value) return toast('请先点「解析并生成草稿」获得 draftId')
  try {
    const d = await api.post('/schedules', { draftId: draftId.value }, true)
    toast(`11.3 创建日程确认单：${d?.confirmationId || ''}（到待办提醒确认）`)
    await loadWeek()
  } catch {
    /* CONFLICT/DRAFT 草稿后端会返回 A0430，属预期 */
  }
}

/** 11.4 查询日程列表并覆盖本周视图 */
async function loadWeek() {
  try {
    const d = await api.get('/schedules', { ...weekRange(), pageSize: 50 })
    live.value = true
    const list: any[] = d?.list || []
    if (!list.length) {
      toast('11.4 本周日程返回 0 条，继续展示原型视图')
      return
    }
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
    /* 由拦截器提示 */
  }
}

/** 11.8 忙闲查询 */
async function loadFreeBusy() {
  if (!currentUserId.value) await loadCurrentUser()
  if (!currentUserId.value) return
  try {
    const d = await api.get('/free_busy', {
      userIds: currentUserId.value,
      ...weekRange(),
    })
    const u = (d?.users || [])[0]
    toast(`11.8 忙闲查询完成：${u?.userName || currentUserId.value} 忙碌 ${(u?.busy || []).length} 段`)
  } catch {
    /* 由拦截器提示 */
  }
}

/** 11.9 会议室可用性 */
async function loadRooms() {
  try {
    const d = await api.get('/meeting_rooms/availability', weekRange())
    rooms.value = d?.rooms || []
    toast(`11.9 会议室可用性：${d?.sourceStatus || '—'}，共 ${rooms.value.length} 间`)
  } catch {
    /* 由拦截器提示 */
  }
}

/** 「周视图 ▾」：一次点击触发 11.4 / 11.8 / 11.9 */
async function refreshCalendar() {
  await loadWeek()
  await loadFreeBusy()
  await loadRooms()
}

/** 11.5 日程详情 */
async function openDetail(ev: CalEvent) {
  if (!ev.scheduleId) return toast(ev.text)
  try {
    const d = await api.get(`/schedules/${ev.scheduleId}`)
    selectedSchedule.value = d
    toast(`11.5 已加载日程详情：${d?.title || ev.scheduleId}`)
  } catch {
    /* 由拦截器提示 */
  }
}

/** 11.6 修改日程（改期 1 小时，两步确认） */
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
    toast(`11.6 改期确认单：${d?.confirmationId || ''}`)
    selectedSchedule.value = null
    await loadWeek()
  } catch {
    /* 由拦截器提示 */
  }
}

/** 11.7 取消日程（两步确认） */
async function cancelSchedule() {
  const s = selectedSchedule.value
  if (!s) return
  try {
    const d = await api.del(`/schedules/${s.scheduleId}`, true)
    toast(`11.7 取消日程确认单：${d?.confirmationId || ''}`)
    selectedSchedule.value = null
    await loadWeek()
  } catch {
    /* 由拦截器提示 */
  }
}

async function loadCurrentUser() {
  try {
    const d = await api.get('/auth/me')
    currentUserId.value = String(d?.user?.userId || '')
  } catch {
    /* 由拦截器提示 */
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
            解析并生成草稿（11.1）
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
              <input v-model="draft.title" />
            </div>
            <div class="form-item">
              <label>日期</label>
              <input v-model="draft.date" />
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
            <label>参与人（已按「产品部」解析）</label>
            <input v-model="draft.people" />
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
            <template v-else>
              ⚠️ 检测到冲突：你 14:30 有「客户回访」日程。建议改至 <b>15:00–16:00</b> 或 <b>明天 10:00</b>。
            </template>
          </div>
          <div style="display: flex; gap: 8px; margin-top: 12px">
            <button class="btn btn-primary btn-sm" @click="adoptSuggested">采用建议时间（11.2）</button>
            <button class="btn btn-ghost btn-sm" @click="forceCreate">仍按原时间创建（11.3）</button>
          </div>
        </div>

        <!-- 11.5 / 11.6 / 11.7 日程详情面板 -->
        <div v-if="selectedSchedule" class="card card-pad" style="margin-top: 16px">
          <div class="card-title">
            日程详情（11.5）
            <span class="more" @click="selectedSchedule = null">✕ 关闭</span>
          </div>
          <div style="font-size: 13px; line-height: 1.9; color: var(--text-2)">
            <div><b>{{ selectedSchedule.title }}</b></div>
            <div>{{ selectedSchedule.startTime }} ~ {{ selectedSchedule.endTime }}（GMT）</div>
            <div>地点：{{ selectedSchedule.location || '—' }} · 状态：{{ selectedSchedule.status }}</div>
          </div>
          <div style="display: flex; gap: 8px; margin-top: 12px">
            <button class="btn btn-ghost btn-sm" @click="updateSchedule">改期 +1 小时（11.6）</button>
            <button class="btn btn-ghost btn-sm" @click="cancelSchedule">取消日程（11.7）</button>
          </div>
        </div>
      </div>

      <div class="card card-pad">
        <div class="card-title">
          本周日程
          <span class="more" @click="refreshCalendar">周视图 ▾（11.4/11.8/11.9）</span>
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
      </div>
    </div>
  </section>
</template>
