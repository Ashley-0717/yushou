import { reactive } from 'vue'

/** 审计台顶栏与该页共享的只读状态（最后查询时间） */
export const auditStatus = reactive({
  lastQueryAt: '',
})

export function markAuditQuery() {
  const d = new Date()
  const p = (n: number) => String(n).padStart(2, '0')
  auditStatus.lastQueryAt = `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`
}
