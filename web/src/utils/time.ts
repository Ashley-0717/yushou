/**
 * 后端时间统一为 UTC `yyyy-MM-dd HH:mm:ss`（无时区后缀），前端展示时转换为浏览器本地时区。
 * 兼容带 Z / 时区偏移的 ISO 字符串；无法解析时原样截断返回，避免页面空白。
 */
export function formatLocalTime(value: string, options?: { seconds?: boolean }): string {
  const raw = (value || '').trim()
  if (!raw) return '—'
  let iso = raw.replace(' ', 'T')
  const hasZone = /(?:Z|[+-]\d{2}:?\d{2})$/i.test(iso)
  if (!hasZone) iso += 'Z'
  const d = new Date(iso)
  if (Number.isNaN(d.getTime())) {
    const fallback = raw.replace('T', ' ')
    return fallback.length >= 16 ? fallback.slice(0, 16) : fallback
  }
  const pad = (n: number) => String(n).padStart(2, '0')
  const base = `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}`
  return options?.seconds ? `${base}:${pad(d.getSeconds())}` : base
}
