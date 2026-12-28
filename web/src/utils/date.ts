/**
 * 前端日期时间工具：接口时间统一为 GMT 字符串 yyyy-MM-dd HH:mm:ss（按 UTC 解析），
 * 页面展示与输入按浏览器本地时区换算；日历锚点日期为本地自然日 yyyy-MM-dd。
 */

export function pad2(n: number): string {
  return String(n).padStart(2, '0')
}

/** 本地自然日 yyyy-MM-dd */
export function localDateStr(d: Date = new Date()): string {
  return `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
}

/** 解析 yyyy-MM-dd 为本地零点 Date */
export function parseIsoDate(iso: string): Date {
  const [y, m, d] = String(iso || '').split('-').map(Number)
  if (!y || !m || !d) return new Date()
  return new Date(y, m - 1, d)
}

export function isValidIsoDate(iso: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(iso)) return false
  const d = parseIsoDate(iso)
  return localDateStr(d) === iso
}

/** 本地日期加减天数 */
export function addDays(iso: string, n: number): string {
  const d = parseIsoDate(iso)
  d.setDate(d.getDate() + n)
  return localDateStr(d)
}

/** 锚点所在周的周一 */
export function startOfWeekIso(iso: string): string {
  const d = parseIsoDate(iso)
  const offset = (d.getDay() + 6) % 7
  d.setDate(d.getDate() - offset)
  return localDateStr(d)
}

/** 锚点所在月首日所在周的周一（月视图网格起点） */
export function monthGridStart(iso: string): string {
  const d = parseIsoDate(iso)
  const first = `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-01`
  return startOfWeekIso(first)
}

/** 月视图 6 行 × 7 列网格（42 天）的本地日期列表 */
export function monthGridDays(iso: string): string[] {
  const start = monthGridStart(iso)
  return Array.from({ length: 42 }, (_, i) => addDays(start, i))
}

/** 月视图数据范围：锚点月首尾所在完整周 [start, end)，35 或 42 天，与后端 MONTH 口径一致 */
export function monthCoverRange(iso: string): { start: string; end: string } {
  const d = parseIsoDate(iso)
  const first = `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-01`
  const last = localDateStr(new Date(d.getFullYear(), d.getMonth() + 1, 0))
  return {
    start: startOfWeekIso(first),
    end: addDays(startOfWeekIso(last), 7),
  }
}

/** 解析 GMT 字符串为 Date；兼容空格/T 分隔且无时区标记的契约格式 */
export function parseGmt(gmt?: string | null): Date | null {
  if (!gmt) return null
  const raw = String(gmt).trim()
  if (!raw) return null
  let iso = raw
  if (/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}(:\d{2})?$/.test(raw)) {
    iso = `${raw.replace(' ', 'T')}Z`
  } else if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2})?$/.test(raw)) {
    iso = `${raw}Z`
  }
  const d = new Date(iso)
  return Number.isNaN(d.getTime()) ? null : d
}

/** Date → GMT 契约字符串 yyyy-MM-dd HH:mm:ss */
export function formatGmt(d: Date): string {
  return d.toISOString().slice(0, 19).replace('T', ' ')
}

export interface LocalTimeInfo {
  date: string
  time: string
  monthDay: string
  datetimeLocal: string
}

/** GMT → 本地时区信息 */
export function gmtToLocalInfo(gmt?: string | null): LocalTimeInfo | null {
  const d = parseGmt(gmt)
  if (!d) return null
  const date = `${d.getFullYear()}-${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`
  const time = `${pad2(d.getHours())}:${pad2(d.getMinutes())}`
  return {
    date,
    time,
    monthDay: `${pad2(d.getMonth() + 1)}-${pad2(d.getDate())}`,
    datetimeLocal: `${date}T${time}`,
  }
}

/** 本地日期 + HH:mm(:ss) → GMT 契约字符串 */
export function localToGmt(date: string, time = '00:00'): string {
  if (!date) return ''
  const t = time.length === 5 ? `${time}:00` : time
  const d = new Date(`${date}T${t}`)
  if (Number.isNaN(d.getTime())) return ''
  return formatGmt(d)
}

/** datetime-local 输入值（yyyy-MM-ddTHH:mm）→ GMT 契约字符串 */
export function localInputToGmt(v?: string | null): string {
  if (!v) return ''
  const s = v.length === 16 ? `${v}:00` : v
  const d = new Date(s)
  if (Number.isNaN(d.getTime())) return ''
  return formatGmt(d)
}

/** GMT → datetime-local 输入值（yyyy-MM-ddTHH:mm） */
export function gmtToLocalInput(gmt?: string | null): string {
  return gmtToLocalInfo(gmt)?.datetimeLocal || ''
}

/** GMT → 本地文本 yyyy-MM-dd HH:mm */
export function formatGmtLocal(gmt?: string | null): string {
  const info = gmtToLocalInfo(gmt)
  return info ? `${info.date} ${info.time}` : String(gmt || '')
}

/** GMT → 本地日期 yyyy-MM-dd */
export function formatGmtDate(gmt?: string | null): string {
  return gmtToLocalInfo(gmt)?.date || ''
}

/** GMT → 本地 MM-DD HH:mm */
export function formatGmtMonthDayTime(gmt?: string | null): string {
  const info = gmtToLocalInfo(gmt)
  return info ? `${info.monthDay} ${info.time}` : ''
}

/** GMT → 本地 HH:mm */
export function formatGmtTime(gmt?: string | null): string {
  return gmtToLocalInfo(gmt)?.time || ''
}

/** GMT → 本地 MM-DD */
export function formatGmtMonthDay(gmt?: string | null): string {
  return gmtToLocalInfo(gmt)?.monthDay || ''
}

/** 两个 GMT 时间之间的分钟数（向下取整） */
export function durationMinutes(startGmt?: string | null, endGmt?: string | null): number {
  const s = parseGmt(startGmt)
  const e = parseGmt(endGmt)
  if (!s || !e) return 0
  return Math.max(0, Math.round((e.getTime() - s.getTime()) / 60000))
}

/** ISO 周（周一为一周起点），返回周所属年份与周序号 */
export function isoWeekOf(iso: string): { year: number; week: number } {
  const d = parseIsoDate(iso)
  const target = new Date(d.getFullYear(), d.getMonth(), d.getDate())
  const dayNr = (target.getDay() + 6) % 7
  target.setDate(target.getDate() - dayNr + 3)
  const firstThursday = new Date(target.getFullYear(), 0, 4)
  const fDay = (firstThursday.getDay() + 6) % 7
  firstThursday.setDate(firstThursday.getDate() - fDay + 3)
  const week = 1 + Math.round((target.getTime() - firstThursday.getTime()) / (7 * 86400000))
  return { year: target.getFullYear(), week }
}
