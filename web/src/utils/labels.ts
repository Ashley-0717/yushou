/** 枚举中文标签与样式类：日程、待办、确认单统一展示口径 */

export type Priority = 'LOW' | 'MEDIUM' | 'HIGH' | 'URGENT'

export function normalizePriority(p?: string | null): Priority {
  const v = String(p || '').toUpperCase()
  return v === 'LOW' || v === 'HIGH' || v === 'URGENT' ? v : 'MEDIUM'
}

export function priorityLabel(p?: string | null): string {
  return { LOW: '低', MEDIUM: '中', HIGH: '高', URGENT: '紧急' }[normalizePriority(p)]
}

export function priorityClass(p?: string | null): string {
  return `pri-${normalizePriority(p).toLowerCase()}`
}

export function workStatusLabel(s?: string | null): string {
  return { TODO: '待办', DOING: '进行中', DONE: '已完成', CANCELLED: '已取消' }[String(s || '').toUpperCase()] || String(s || '—')
}

export function workStatusClass(s?: string | null): string {
  if (s === 'DONE') return 'tag-green'
  if (s === 'DOING') return 'tag-blue'
  if (s === 'CANCELLED') return 'tag-gray'
  return 'tag-orange'
}

export function workSyncLabel(s?: string | null): string {
  const map: Record<string, string> = {
    NOT_SYNCED: '未同步',
    PENDING_CONFIRM: '待确认',
    PENDING_SYNC: '待同步',
    SYNCING: '同步中',
    SYNCED: '已同步',
    SYNC_FAILED: '同步失败',
  }
  return map[String(s || '').toUpperCase()] || String(s || '未同步')
}

export function sourceTypeLabel(s?: string | null): string {
  const map: Record<string, string> = {
    MANUAL: '手动创建',
    MEETING_MINUTES: '会议纪要提取',
    CONVERSATION: '对话提取',
    CONVERSATION_MESSAGE: '对话提取',
    DOCUMENT: '文档提取',
    MESSAGE: '消息提取',
  }
  return map[String(s || '').toUpperCase()] || String(s || '业务待办')
}

export function sourceTypeClass(s?: string | null): string {
  if (s === 'MEETING_MINUTES') return 'tag-blue'
  if (s === 'CONVERSATION' || s === 'CONVERSATION_MESSAGE') return 'tag-purple'
  if (s === 'DOCUMENT') return 'tag-green'
  return 'tag-gray'
}

export function confirmationTypeLabel(t?: string | null): string {
  const map: Record<string, string> = {
    CALENDAR_CREATE: '创建日程',
    CALENDAR_UPDATE: '修改日程',
    CALENDAR_DELETE: '取消日程',
    WORK_ITEM_SYNC: '同步待办',
    MINUTES_DISTRIBUTE: '分发纪要',
    MESSAGE_SEND: '发送消息',
    DOCUMENT_DELETE: '删除文档',
    APPROVAL_SUBMIT: '提交审批',
    CALENDAR_INVITE: '日程邀请',
  }
  return map[String(t || '').toUpperCase()] || String(t || '待确认事项')
}

export function attendeeStatusLabel(s?: string | null): string {
  const map: Record<string, string> = {
    INVITED: '待回复',
    PENDING: '待回复',
    ACCEPTED: '已接受',
    DECLINED: '已拒绝',
    TENTATIVE: '待定',
    NEEDS_ACTION: '待回复',
  }
  return map[String(s || '').toUpperCase()] || (s ? String(s) : '')
}

export function scheduleSourceLabel(s?: string | null): string {
  return String(s || '').toUpperCase() === 'FEISHU' ? '飞书日历' : '平台创建'
}

export function scheduleSyncLabel(s?: string | null): string {
  const map: Record<string, string> = {
    PENDING_CONFIRM: '待确认',
    SYNCED: '已同步',
    SYNC_FAILED: '同步失败',
    NOT_SYNCED: '未同步',
  }
  return map[String(s || '').toUpperCase()] || String(s || '未同步')
}
