<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ReminderPanel from '../components/calendar/ReminderPanel.vue'
import ScheduleCreateDrawer from '../components/calendar/ScheduleCreateDrawer.vue'
import SchedulePopover from '../components/calendar/SchedulePopover.vue'
import DuePopover from '../components/calendar/DuePopover.vue'
import WorkItemDrawer from '../components/calendar/WorkItemDrawer.vue'
import YearView from '../components/calendar/YearView.vue'
import { api } from '../api/http'
import { useUser } from '../composables/useUser'
import { toast } from '../composables/useToast'
import {
  addDays,
  formatGmtTime,
  gmtToLocalInfo,
  isValidIsoDate,
  isoWeekOf,
  localDateStr,
  localToGmt,
  monthCoverRange,
  monthGridDays,
  pad2,
  parseGmt,
  parseIsoDate,
  startOfWeekIso,
} from '../utils/date'
import { normalizePriority, priorityClass, priorityLabel } from '../utils/labels'
import { t } from '../i18n'

type ViewKey = 'week' | 'month' | 'year'

interface CalItem {
  scheduleId: string
  title: string
  startTime: string
  endTime: string
  priority: string
  status: string
  organizerName: string
  location: string
  roomName: string
  source: string
  syncStatus: string
  attendeeCount: number
  /** 当前用户作为参会人的回复状态：INVITED / ACCEPTED / DECLINED，非参会人为空 */
  inviteStatus: string
  /** 尚未回复（未确认）的受邀人数 */
  unconfirmedCount: number
}

interface CalendarData {
  view: string
  rangeStart: string
  rangeEnd: string
  total: number
  truncated: boolean
  monthlyCounts: Record<string, number>
  dailyCounts: Record<string, number>
  items: CalItem[]
}

interface PopoverState {
  item: CalItem
  x: number
  y: number
}

const route = useRoute()
const router = useRouter()
const { hasPermission } = useUser()
/** 创建日程需 schedule:manage，无权限不展示入口 */
const canManageSchedule = computed(() => hasPermission('schedule:manage'))

const views: Array<{ key: ViewKey; labelKey: string }> = [
  { key: 'week', labelKey: 'cal.viewWeek' },
  { key: 'month', labelKey: 'cal.viewMonth' },
  { key: 'year', labelKey: 'cal.viewYear' },
]
const monthWeekNames = ['year.w1', 'year.w2', 'year.w3', 'year.w4', 'year.w5', 'year.w6', 'year.w7']
const dayNames = ['cal.wd1', 'cal.wd2', 'cal.wd3', 'cal.wd4', 'cal.wd5', 'cal.wd6', 'cal.wd7']

function browserTimeZone(): string {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai'
  } catch {
    return 'Asia/Shanghai'
  }
}

function emptyCalendar(): CalendarData {
  return {
    view: 'MONTH',
    rangeStart: '',
    rangeEnd: '',
    total: 0,
    truncated: false,
    monthlyCounts: {},
    dailyCounts: {},
    items: [],
  }
}

const view = ref<ViewKey>('month')
const anchor = ref(localDateStr())
const todayIso = ref(localDateStr())
const timeZone = ref(browserTimeZone())

const loading = ref(false)
const calError = ref('')
const calendar = ref<CalendarData>(emptyCalendar())
/** null=未探测；true=后端日历聚合接口可用；false=降级走 11.4 列表接口 */
const calendarApiAvailable = ref<boolean | null>(null)

const expandedDates = ref<string[]>([])
const dueItems = ref<any[]>([])
const showCreate = ref(false)
const popover = ref<PopoverState | null>(null)
const duePopover = ref<{ date: string; x: number; y: number } | null>(null)
const activeWorkItemId = ref('')
const reminderRef = ref<InstanceType<typeof ReminderPanel> | null>(null)
/** 从工作台日程点进来时带 scheduleId，定位并打开对应日程详情后清理该参数 */
let lastFocusedScheduleId = ''

function initFromQuery() {
  const qv = route.query.view
  if (typeof qv === 'string' && (qv === 'week' || qv === 'month' || qv === 'year')) view.value = qv
  const qd = route.query.date
  anchor.value = typeof qd === 'string' && isValidIsoDate(qd) ? qd : localDateStr()
}
initFromQuery()

const anchorDate = computed(() => parseIsoDate(anchor.value))
const anchorYear = computed(() => anchorDate.value.getFullYear())
const anchorMonth = computed(() => anchorDate.value.getMonth() + 1)

const weekDays = computed(() => {
  const start = startOfWeekIso(anchor.value)
  return dayNames.map((key, i) => {
    const iso = addDays(start, i)
    const d = parseIsoDate(iso)
    return {
      name: t(key),
      iso,
      monthDay: `${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`,
      isToday: iso === todayIso.value,
    }
  })
})

const monthCells = computed(() => {
  return monthGridDays(anchor.value).map((iso) => {
    const d = parseIsoDate(iso)
    return {
      iso,
      day: d.getDate(),
      inMonth: d.getFullYear() === anchorYear.value && d.getMonth() + 1 === anchorMonth.value,
      isToday: iso === todayIso.value,
    }
  })
})

const periodTitle = computed(() => {
  if (view.value === 'week') {
    const wk = isoWeekOf(anchor.value)
    return t('cal.weekTitle', { year: wk.year, week: wk.week })
  }
  if (view.value === 'month') {
    return t('cal.monthTitle', { year: anchorYear.value, month: t(`year.m${anchorMonth.value}`) })
  }
  return t('cal.yearTitle', { year: anchorYear.value })
})

const periodSub = computed(() => {
  if (view.value === 'week') {
    const first = parseIsoDate(weekDays.value[0].iso)
    const last = parseIsoDate(weekDays.value[6].iso)
    const fmt = (d: Date) => t('cal.monthDay', { m: d.getMonth() + 1, d: d.getDate() })
    return `${fmt(first)} – ${fmt(last)}`
  }
  if (view.value === 'year' && !loading.value) return t('cal.yearTotal', { count: calendar.value.total })
  return ''
})

const eventsByDate = computed<Record<string, CalItem[]>>(() => {
  const map: Record<string, CalItem[]> = {}
  for (const it of calendar.value.items) {
    const info = gmtToLocalInfo(it.startTime)
    if (!info) continue
    if (!map[info.date]) map[info.date] = []
    map[info.date].push(it)
  }
  for (const key of Object.keys(map)) {
    map[key].sort((a, b) => a.startTime.localeCompare(b.startTime))
  }
  return map
})

const dueByDate = computed<Record<string, number>>(() => {
  const map: Record<string, number> = {}
  for (const w of dueItems.value) {
    if (!w?.dueTime) continue
    const st = String(w.status || '').toUpperCase()
    if (st === 'DONE' || st === 'CANCELLED') continue
    const info = gmtToLocalInfo(w.dueTime)
    if (info) map[info.date] = (map[info.date] || 0) + 1
  }
  return map
})

function eventsOf(iso: string): CalItem[] {
  return eventsByDate.value[iso] || []
}

function dueCount(iso: string): number {
  return dueByDate.value[iso] || 0
}

function visibleEvents(iso: string, limit: number): CalItem[] {
  const list = eventsOf(iso)
  return expandedDates.value.includes(iso) ? list : list.slice(0, limit)
}

function isExpanded(iso: string): boolean {
  return expandedDates.value.includes(iso)
}

function toggleExpand(iso: string) {
  if (expandedDates.value.includes(iso)) {
    expandedDates.value = expandedDates.value.filter((d) => d !== iso)
  } else {
    expandedDates.value = [...expandedDates.value, iso]
  }
}

/** 已过结束时间的有效日程视为已完成（不再提示未确认，详情仍保留参会人回复状态） */
function isEventCompleted(ev: CalItem): boolean {
  if (String(ev.status || '').toUpperCase() === 'CANCELLED') return false
  const end = parseGmt(ev.endTime)
  return !!end && end.getTime() < Date.now()
}

/** 未删除、未到期、仍有未确认参会人（或当前用户待回复）时展示未确认提示 */
function hasPendingBadge(ev: CalItem): boolean {
  if (String(ev.status || '').toUpperCase() !== 'ACTIVE') return false
  if (isEventCompleted(ev)) return false
  return ev.inviteStatus === 'INVITED' || ev.unconfirmedCount > 0
}

function pendingBadgeText(ev: CalItem): string {
  if (ev.inviteStatus === 'INVITED') return `⏳ ${t('cal.invitePending')}`
  return `⏳ ${t('cal.membersUnconfirmed', { count: ev.unconfirmedCount })}`
}

function evTitle(ev: CalItem): string {
  const time = `${formatGmtTime(ev.startTime)}${ev.endTime ? `–${formatGmtTime(ev.endTime)}` : ''}`
  const completed = isEventCompleted(ev)
  const invite = ev.inviteStatus === 'INVITED'
    ? t('cal.invitePending')
    : ev.inviteStatus === 'DECLINED'
      ? t('labels.attDeclined')
      : (hasPendingBadge(ev) ? t('cal.membersUnconfirmed', { count: ev.unconfirmedCount }) : '')
  const state = ev.status === 'CANCELLED' ? t('labels.workCancelled') : completed ? t('cal.statusCompleted') : ''
  const extra = [ev.location || ev.roomName, t('cal.priorityText', { level: priorityLabel(ev.priority) }), invite, state]
    .filter(Boolean)
    .join(' · ')
  return `${ev.title} · ${time}${extra ? ` · ${extra}` : ''}`
}

function openPopover(ev: CalItem, e: MouseEvent) {
  duePopover.value = null
  const el = e.currentTarget as HTMLElement | null
  const rect = el ? el.getBoundingClientRect() : { left: 120, bottom: 120 }
  popover.value = { item: ev, x: rect.left, y: rect.bottom + 6 }
}

/** 某天到期的未完成待办（与日历角标计数口径一致） */
function dueItemsOf(date: string): any[] {
  return dueItems.value.filter((w) => {
    if (!w?.dueTime) return false
    const st = String(w.status || '').toUpperCase()
    if (st === 'DONE' || st === 'CANCELLED') return false
    return gmtToLocalInfo(w.dueTime)?.date === date
  })
}

const DUE_PRIORITY_RANK: Record<string, number> = { LOW: 1, MEDIUM: 2, HIGH: 3, URGENT: 4 }

/** 当天未完成待办中的最高等级：用于日历待办图标配色与动效 */
function duePriority(date: string): string {
  let best = 'MEDIUM'
  let rank = 0
  for (const w of dueItemsOf(date)) {
    const p = normalizePriority(w.priority)
    const r = DUE_PRIORITY_RANK[p] || 2
    if (r > rank) {
      rank = r
      best = p
    }
  }
  return best
}

/** 点击日历上的待办角标：在主窗口弹出浮动待办详情，不再切到侧边栏 */
function openDuePopover(date: string, e: MouseEvent) {
  const el = e.currentTarget as HTMLElement | null
  const rect = el ? el.getBoundingClientRect() : { left: 120, bottom: 120 }
  popover.value = null
  duePopover.value = { date, x: rect.left, y: rect.bottom + 6 }
}

function openWorkItemDetail(id: string) {
  duePopover.value = null
  activeWorkItemId.value = id
}

async function onWorkItemChanged() {
  await reminderRef.value?.refresh()
  void loadCalendar()
}

function syncQuery() {
  // 保留跳转带入的 scheduleId / panel，避免补全 view/date 时把它们冲掉
  const query: Record<string, string> = { view: view.value, date: anchor.value }
  if (typeof route.query.scheduleId === 'string' && route.query.scheduleId) query.scheduleId = route.query.scheduleId
  if (typeof route.query.panel === 'string' && route.query.panel) query.panel = route.query.panel
  const same = route.path === '/calendar'
    && route.query.view === query.view
    && route.query.date === query.date
    && (route.query.scheduleId || '') === (query.scheduleId || '')
    && (route.query.panel || '') === (query.panel || '')
  if (same) return
  void router.replace({ path: '/calendar', query })
}

function switchViewAt(nextView: ViewKey, iso: string) {
  view.value = nextView
  anchor.value = iso
  expandedDates.value = []
  popover.value = null
  duePopover.value = null
  syncQuery()
  void loadCalendar()
}

function setView(next: ViewKey) {
  if (view.value === next) return
  switchViewAt(next, anchor.value)
}

function shift(dir: number) {
  if (view.value === 'week') {
    switchViewAt('week', addDays(anchor.value, dir * 7))
    return
  }
  const cur = parseIsoDate(anchor.value)
  if (view.value === 'month') {
    const target = new Date(cur.getFullYear(), cur.getMonth() + dir, 1)
    const lastDay = new Date(target.getFullYear(), target.getMonth() + 1, 0).getDate()
    target.setDate(Math.min(cur.getDate(), lastDay))
    switchViewAt('month', localDateStr(target))
    return
  }
  const target = new Date(cur.getFullYear() + dir, cur.getMonth(), 1)
  const lastDay = new Date(target.getFullYear(), target.getMonth() + 1, 0).getDate()
  target.setDate(Math.min(cur.getDate(), lastDay))
  switchViewAt('year', localDateStr(target))
}

function goToday() {
  todayIso.value = localDateStr()
  switchViewAt(view.value, todayIso.value)
}

function onYearSelect(iso: string) {
  switchViewAt('month', iso)
}

function normalizeCounts(raw: any): Record<string, number> {
  const out: Record<string, number> = {}
  if (raw && typeof raw === 'object') {
    for (const [k, v] of Object.entries(raw)) out[k] = Number(v) || 0
  }
  return out
}

function normalizeItem(raw: any): CalItem {
  return {
    scheduleId: String(raw?.scheduleId || ''),
    title: String(raw?.title || t('cal.event')),
    startTime: String(raw?.startTime || ''),
    endTime: String(raw?.endTime || ''),
    priority: normalizePriority(raw?.priority),
    status: String(raw?.status || 'ACTIVE'),
    organizerName: String(raw?.organizerName || ''),
    location: String(raw?.location || ''),
    roomName: String(raw?.roomName || ''),
    source: String(raw?.source || 'PLATFORM'),
    syncStatus: String(raw?.syncStatus || ''),
    attendeeCount: Number(raw?.attendeeCount ?? (Array.isArray(raw?.attendees) ? raw.attendees.length : 0)),
    inviteStatus: String(raw?.inviteStatus || '').toUpperCase(),
    unconfirmedCount: Number(raw?.unconfirmedCount || 0),
  }
}

function normalizeCalendar(d: any, v: ViewKey): CalendarData {
  const items: CalItem[] = Array.isArray(d?.items) ? d.items.map(normalizeItem) : []
  return {
    view: String(d?.view || v.toUpperCase()),
    rangeStart: String(d?.rangeStart || ''),
    rangeEnd: String(d?.rangeEnd || ''),
    total: Number(d?.total ?? items.length),
    truncated: Boolean(d?.truncated),
    monthlyCounts: normalizeCounts(d?.monthlyCounts),
    dailyCounts: normalizeCounts(d?.dailyCounts),
    items: v === 'year' ? [] : items,
  }
}

function errorText(e: any): string {
  const body = e?.response?.data
  return body?.userTip || body?.errorMessage || e?.message || t('cal.loadFailed')
}

async function fetchScheduleRange(startLocal: string, endLocal: string): Promise<any[]> {
  try {
    const d = await api.get(
      '/schedules',
      {
        startTime: localToGmt(startLocal, '00:00'),
        endTime: localToGmt(endLocal, '00:00'),
        pageSize: 100,
      },
      { silent: true },
    )
    return Array.isArray(d?.list) ? d.list : []
  } catch (e) {
    throw new Error(errorText(e))
  }
}

function buildDataFromItems(viewKey: ViewKey, startLocal: string, endLocal: string, rawItems: any[]): CalendarData {
  const all = rawItems
    .map(normalizeItem)
    .filter((it) => {
      const info = gmtToLocalInfo(it.startTime)
      return !!info && info.date >= startLocal && info.date < endLocal
    })
  const dailyCounts: Record<string, number> = {}
  for (const it of all) {
    const info = gmtToLocalInfo(it.startTime)
    if (info) dailyCounts[info.date] = (dailyCounts[info.date] || 0) + 1
  }
  const monthlyCounts: Record<string, number> = {}
  if (viewKey === 'year') {
    for (let m = 1; m <= 12; m += 1) monthlyCounts[pad2(m)] = 0
    for (const [date, count] of Object.entries(dailyCounts)) {
      const mm = date.slice(5, 7)
      if (monthlyCounts[mm] !== undefined) monthlyCounts[mm] += count
    }
  }
  return {
    view: viewKey.toUpperCase(),
    rangeStart: localToGmt(startLocal, '00:00'),
    rangeEnd: localToGmt(endLocal, '00:00'),
    total: all.length,
    truncated: false,
    monthlyCounts,
    dailyCounts,
    items: viewKey === 'year' ? [] : all,
  }
}

/** 后端日历聚合接口未上线时的降级查询：复用 11.4 列表接口（单次跨度 ≤62 天） */
async function fallbackCalendar(v: ViewKey, date: string): Promise<CalendarData> {
  if (v === 'week') {
    const start = startOfWeekIso(date)
    const end = addDays(start, 7)
    return buildDataFromItems('week', start, end, await fetchScheduleRange(start, end))
  }
  if (v === 'month') {
    const range = monthCoverRange(date)
    return buildDataFromItems('month', range.start, range.end, await fetchScheduleRange(range.start, range.end))
  }
  const y = parseIsoDate(date).getFullYear()
  const yearStart = `${y}-01-01`
  const nextYearStart = `${y + 1}-01-01`
  const windows: Array<{ start: string; end: string }> = []
  let cur = yearStart
  while (cur < nextYearStart) {
    let end = cur
    for (let i = 0; i < 61 && end < nextYearStart; i += 1) end = addDays(end, 1)
    windows.push({ start: cur, end })
    cur = end
  }
  const lists = await Promise.all(windows.map((w) => fetchScheduleRange(w.start, w.end)))
  const seen = new Set<string>()
  const merged: any[] = []
  for (const it of lists.flat()) {
    const id = String(it?.scheduleId || '')
    if (!id || seen.has(id)) continue
    seen.add(id)
    merged.push(it)
  }
  return buildDataFromItems('year', yearStart, nextYearStart, merged)
}

async function fetchCalendar(v: ViewKey, date: string): Promise<CalendarData> {
  if (calendarApiAvailable.value !== false) {
    try {
      const d = await api.get(
        '/schedules/calendar',
        { view: v.toUpperCase(), anchorDate: date, timeZone: timeZone.value },
        { silent: true },
      )
      calendarApiAvailable.value = true
      return normalizeCalendar(d, v)
    } catch {
      calendarApiAvailable.value = false
    }
  }
  return fallbackCalendar(v, date)
}

let reqSeq = 0
async function loadCalendar() {
  const seq = ++reqSeq
  loading.value = true
  calError.value = ''
  try {
    const data = await fetchCalendar(view.value, anchor.value)
    if (seq !== reqSeq) return
    calendar.value = data
    await nextTick()
    if (seq === reqSeq) await openScheduleFromQuery()
  } catch (e: any) {
    if (seq !== reqSeq) return
    calendar.value = emptyCalendar()
    calError.value = (e?.message as string) || t('cal.loadFailed')
  } finally {
    if (seq === reqSeq) loading.value = false
  }
}

/** 清理地址栏上的 scheduleId（打开详情后调用，避免刷新/重载反复弹窗） */
function clearScheduleQuery() {
  if (typeof route.query.scheduleId !== 'string') return
  const query: Record<string, string> = { view: view.value, date: anchor.value }
  if (typeof route.query.panel === 'string') query.panel = route.query.panel
  void router.replace({ path: '/calendar', query })
}

/** 从工作台「今日日程」跳转过来：定位那天/那周的日程并自动打开详情浮层 */
async function openScheduleFromQuery() {
  const targetId = typeof route.query.scheduleId === 'string' ? route.query.scheduleId : ''
  if (!targetId || lastFocusedScheduleId === targetId) return
  lastFocusedScheduleId = targetId
  const ev = calendar.value.items.find(it => it.scheduleId === targetId)
  if (!ev) {
    toast(t('cal.scheduleNotFound'))
    clearScheduleQuery()
    return
  }
  const info = gmtToLocalInfo(ev.startTime)
  if (info && !expandedDates.value.includes(info.date)) {
    expandedDates.value = [...expandedDates.value, info.date]
  }
  await nextTick()
  const el = document.querySelector<HTMLElement>(`[data-schedule-id="${targetId}"]`)
  if (el) el.scrollIntoView({ block: 'center', behavior: 'smooth' })
  const rect = el?.getBoundingClientRect()
  popover.value = {
    item: ev,
    x: rect ? Math.max(12, Math.min(rect.left, window.innerWidth - 380)) : 120,
    y: rect ? rect.bottom + 6 : 120,
  }
  duePopover.value = null
  clearScheduleQuery()
}

async function onPopoverSubmitted() {
  popover.value = null
  await loadCalendar()
  reminderRef.value?.openTab('confirm')
  reminderRef.value?.refresh()
}

async function onPopoverRefreshConfirm() {
  await loadCalendar()
  reminderRef.value?.openTab('confirm')
  reminderRef.value?.refresh()
}

async function onPopoverDeleted() {
  popover.value = null
  await loadCalendar()
  reminderRef.value?.refresh()
}

async function onCreated() {
  await loadCalendar()
  reminderRef.value?.openTab('confirm')
  reminderRef.value?.refresh()
}

function onCalendarChanged() {
  void loadCalendar()
}

function onWorkItemsChanged(items: any[]) {
  dueItems.value = Array.isArray(items) ? items : []
}

function onDocClick() {
  popover.value = null
  duePopover.value = null
}

function onKeydown(e: KeyboardEvent) {
  if (e.key !== 'Escape') return
  if (showCreate.value) showCreate.value = false
  else if (activeWorkItemId.value) activeWorkItemId.value = ''
  else if (duePopover.value) duePopover.value = null
  else if (popover.value) popover.value = null
}

watch(
  () => [route.query.view, route.query.date],
  () => {
    if (route.path !== '/calendar') return
    const rawView = route.query.view
    const rawDate = route.query.date
    const nextView =
      typeof rawView === 'string' && (rawView === 'week' || rawView === 'month' || rawView === 'year')
        ? (rawView as ViewKey)
        : view.value
    const nextDate = typeof rawDate === 'string' && isValidIsoDate(rawDate) ? rawDate : anchor.value
    if (nextView !== view.value || nextDate !== anchor.value) {
      view.value = nextView
      anchor.value = nextDate
      expandedDates.value = []
      void loadCalendar()
    }
  },
)

watch(
  () => route.query.scheduleId,
  (id) => {
    if (typeof id !== 'string' || !id) {
      lastFocusedScheduleId = ''
      return
    }
    if (route.path !== '/calendar') return
    // 地址同时带了不同的视图/日期：交给上面那个监听先换数据，loadCalendar 末尾会调用 openScheduleFromQuery
    const rawView = route.query.view
    const rawDate = route.query.date
    const viewChanged = (rawView === 'week' || rawView === 'month' || rawView === 'year') && rawView !== view.value
    const dateChanged = typeof rawDate === 'string' && isValidIsoDate(rawDate) && rawDate !== anchor.value
    if (viewChanged || dateChanged) return
    if (calendar.value.items.some(it => it.scheduleId === id)) void openScheduleFromQuery()
    else void loadCalendar()
  },
)

watch(
  () => route.query.panel,
  (panel) => {
    if (panel === 'todo') reminderRef.value?.openTab('work')
  },
)

onMounted(() => {
  todayIso.value = localDateStr()
  timeZone.value = browserTimeZone()
  syncQuery()
  document.addEventListener('click', onDocClick)
  document.addEventListener('keydown', onKeydown)
  void loadCalendar()
  if (route.query.panel === 'todo') reminderRef.value?.openTab('work')
})

onBeforeUnmount(() => {
  document.removeEventListener('click', onDocClick)
  document.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <section class="page active cal-page">
    <div class="cal-layout">
      <div class="cal-main">
        <!-- 工具栏 -->
        <div class="card cal-toolbar">
          <div class="cal-nav">
            <button type="button" class="btn btn-ghost btn-sm cal-nav-btn" :title="t('cal.prevPeriod')" @click="shift(-1)">‹</button>
            <button type="button" class="btn btn-ghost btn-sm" @click="goToday">{{ t('cal.today') }}</button>
            <button type="button" class="btn btn-ghost btn-sm cal-nav-btn" :title="t('cal.nextPeriod')" @click="shift(1)">›</button>
            <div class="cal-period">
              <div class="cal-period-title">{{ periodTitle }}</div>
              <div v-if="periodSub" class="cal-period-sub">{{ periodSub }}</div>
            </div>
          </div>
          <div class="cal-toolbar-right">
            <div class="cal-seg" role="tablist" :aria-label="t('cal.viewSwitchAria')">
              <button
                v-for="v in views"
                :key="v.key"
                type="button"
                class="cal-seg-btn"
                :class="{ active: view === v.key }"
                @click="setView(v.key)"
              >
                {{ t(v.labelKey) }}
              </button>
            </div>
            <button v-if="canManageSchedule" type="button" class="btn btn-primary btn-sm" @click="showCreate = true">{{ t('cal.createEventBtn') }}</button>
          </div>
        </div>

        <!-- 错误态 -->
        <div v-if="calError" class="card card-pad cal-state">
          <div class="empty-hint" style="padding: 12px 0">{{ calError }}</div>
          <button type="button" class="btn btn-ghost btn-sm" @click="loadCalendar">{{ t('common.retry') }}</button>
        </div>

        <template v-else>
          <!-- 周视图 -->
          <div v-if="view === 'week'" class="card card-pad cal-view-card">
            <div class="week-grid">
              <div v-for="d in weekDays" :key="d.iso" class="week-col" :class="{ today: d.isToday }">
                <div class="week-head">
                  <span class="week-name">{{ d.name }}</span>
                  <span class="week-date">{{ d.monthDay }}</span>
                </div>
                <div class="week-cell">
                  <button
                    v-for="ev in visibleEvents(d.iso, 6)"
                    :key="ev.scheduleId"
                    :data-schedule-id="ev.scheduleId"
                    type="button"
                    class="cal-ev"
                    :class="[priorityClass(ev.priority), { cancelled: ev.status === 'CANCELLED', pending: hasPendingBadge(ev), declined: ev.inviteStatus === 'DECLINED', completed: isEventCompleted(ev) }]"
                    :title="evTitle(ev)"
                    @click.stop="openPopover(ev, $event)"
                  >
                    <span class="cal-ev-time">{{ formatGmtTime(ev.startTime) }}</span>
                    <span class="cal-ev-title">{{ ev.title }}</span>
                    <span v-if="hasPendingBadge(ev)" class="cal-ev-pending">{{ pendingBadgeText(ev) }}</span>
                    <span v-else-if="isEventCompleted(ev)" class="cal-ev-done">✓ {{ t('cal.statusCompleted') }}</span>
                    <span v-else-if="ev.inviteStatus === 'DECLINED'" class="cal-ev-declined">✕ {{ t('labels.attDeclined') }}</span>
                  </button>
                  <button
                    v-if="eventsOf(d.iso).length > 6"
                    type="button"
                    class="cal-more"
                    @click="toggleExpand(d.iso)"
                  >
                    {{ isExpanded(d.iso) ? t('cal.collapse') : t('cal.more', { count: eventsOf(d.iso).length - 6 }) }}
                  </button>
                  <button
                    v-if="dueCount(d.iso)"
                    type="button"
                    class="cal-due"
                    :class="[priorityClass(duePriority(d.iso)), { overdue: d.iso < todayIso }]"
                    :title="t('cal.dueTitle')"
                    @click.stop="openDuePopover(d.iso, $event)"
                  >
                    <span class="cal-due-ico" aria-hidden="true">
                      <svg v-if="duePriority(d.iso) === 'URGENT'" viewBox="0 0 24 24" fill="currentColor"><path d="M13 2 4 14h7l-1 8 9-12h-7l1-8Z"/></svg>
                      <svg v-else-if="duePriority(d.iso) === 'HIGH'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M19.1 4.9 17 7M7 17l-2.1 2.1"/><circle cx="12" cy="12" r="3.2" fill="currentColor" stroke="none"/></svg>
                      <svg v-else-if="duePriority(d.iso) === 'LOW'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="7.5"/><path d="M12 8v4l2.5 1.6"/></svg>
                      <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="8"/><path d="m8.5 12.5 2.5 2.5 4.5-5"/></svg>
                    </span>
                    <span class="cal-due-txt">{{ t('cal.dueBadge', { count: dueCount(d.iso) }) }}</span>
                  </button>
                  <div v-if="!eventsOf(d.iso).length && !dueCount(d.iso)" class="cal-empty">—</div>
                </div>
              </div>
            </div>
            <div v-if="loading" class="cal-loading">{{ t('common.loading') }}</div>
            <div v-else-if="calendar.total === 0" class="cal-empty-hint">{{ t('cal.weekEmpty') }}</div>
            <div v-if="calendar.truncated" class="cal-note">{{ t('cal.truncated', { count: calendar.items.length }) }}</div>
          </div>

          <!-- 月视图 -->
          <div v-else-if="view === 'month'" class="card card-pad cal-view-card">
            <div class="month-grid">
              <div v-for="w in monthWeekNames" :key="w" class="month-head">{{ t(w) }}</div>
              <div v-for="c in monthCells" :key="c.iso" class="month-cell" :class="{ out: !c.inMonth, today: c.isToday }">
                <div class="month-cell-head">
                  <button
                    type="button"
                    class="month-day"
                    :title="t('cal.viewWeekOf', { iso: c.iso })"
                    @click="switchViewAt('week', c.iso)"
                  >
                    {{ c.day }}
                  </button>
                  <button
                    v-if="dueCount(c.iso)"
                    type="button"
                    class="month-due"
                    :class="priorityClass(duePriority(c.iso))"
                    :title="t('cal.dueTodayTitle')"
                    @click.stop="openDuePopover(c.iso, $event)"
                  >
                    <span class="cal-due-ico" aria-hidden="true">
                      <svg v-if="duePriority(c.iso) === 'URGENT'" viewBox="0 0 24 24" fill="currentColor"><path d="M13 2 4 14h7l-1 8 9-12h-7l1-8Z"/></svg>
                      <svg v-else-if="duePriority(c.iso) === 'HIGH'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><path d="M12 2v3M12 19v3M2 12h3M19 12h3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M19.1 4.9 17 7M7 17l-2.1 2.1"/><circle cx="12" cy="12" r="3.2" fill="currentColor" stroke="none"/></svg>
                      <svg v-else-if="duePriority(c.iso) === 'LOW'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><circle cx="12" cy="12" r="7.5"/><path d="M12 8v4l2.5 1.6"/></svg>
                      <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="12" r="8"/><path d="m8.5 12.5 2.5 2.5 4.5-5"/></svg>
                    </span>
                    <span>{{ dueCount(c.iso) }}</span>
                  </button>
                </div>
                <button
                  v-for="ev in visibleEvents(c.iso, 3)"
                  :key="ev.scheduleId"
                  :data-schedule-id="ev.scheduleId"
                  type="button"
                  class="cal-ev cal-ev-sm"
                  :class="[priorityClass(ev.priority), { cancelled: ev.status === 'CANCELLED', pending: hasPendingBadge(ev), declined: ev.inviteStatus === 'DECLINED', completed: isEventCompleted(ev) }]"
                  :title="evTitle(ev)"
                  @click.stop="openPopover(ev, $event)"
                >
                  <span class="cal-ev-time">{{ formatGmtTime(ev.startTime) }}</span>
                  <span class="cal-ev-title">{{ ev.title }}</span>
                  <span v-if="hasPendingBadge(ev)" class="cal-ev-pending">{{ pendingBadgeText(ev) }}</span>
                    <span v-else-if="isEventCompleted(ev)" class="cal-ev-done">✓ {{ t('cal.statusCompleted') }}</span>
                  <span v-else-if="ev.inviteStatus === 'DECLINED'" class="cal-ev-declined">✕ {{ t('labels.attDeclined') }}</span>
                </button>
                <button
                  v-if="eventsOf(c.iso).length > 3"
                  type="button"
                  class="cal-more"
                  @click="toggleExpand(c.iso)"
                >
                  {{ isExpanded(c.iso) ? t('cal.collapse') : t('cal.more', { count: eventsOf(c.iso).length - 3 }) }}
                </button>
              </div>
            </div>
            <div v-if="loading" class="cal-loading">{{ t('common.loading') }}</div>
            <div v-if="calendar.truncated" class="cal-note">{{ t('cal.truncated', { count: calendar.items.length }) }}</div>
          </div>

          <!-- 年视图 -->
          <template v-else>
            <YearView
              :year="anchorYear"
              :daily-counts="calendar.dailyCounts"
              :monthly-counts="calendar.monthlyCounts"
              :today="todayIso"
              @select-date="onYearSelect"
            />
            <div v-if="loading" class="cal-loading">{{ t('common.loading') }}</div>
          </template>
        </template>
      </div>

      <!-- 右侧：待我确认 / 我的待办 -->
      <aside class="cal-side">
        <ReminderPanel
          ref="reminderRef"
          @calendar-changed="onCalendarChanged"
          @work-items-changed="onWorkItemsChanged"
        />
      </aside>
    </div>

    <ScheduleCreateDrawer v-if="showCreate" @close="showCreate = false" @created="onCreated" />
    <SchedulePopover
      v-if="popover"
      :schedule-id="popover.item.scheduleId"
      :item="popover.item"
      :x="popover.x"
      :y="popover.y"
      @close="popover = null"
      @submitted="onPopoverSubmitted"
      @refresh-confirm="onPopoverRefreshConfirm"
      @deleted="onPopoverDeleted"
    />
    <DuePopover
      v-if="duePopover"
      :date="duePopover.date"
      :items="dueItemsOf(duePopover.date)"
      :x="duePopover.x"
      :y="duePopover.y"
      @close="duePopover = null"
      @detail="openWorkItemDetail"
    />
    <WorkItemDrawer
      v-if="activeWorkItemId"
      :work-item-id="activeWorkItemId"
      @close="activeWorkItemId = ''"
      @changed="onWorkItemChanged"
    />
  </section>
</template>
