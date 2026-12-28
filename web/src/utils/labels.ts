/** 枚举标签与样式类：日程、待办、确认单统一展示口径（文案随界面语言切换） */
import { t } from '../i18n'

export type Priority = 'LOW' | 'MEDIUM' | 'HIGH' | 'URGENT'

export function normalizePriority(p?: string | null): Priority {
  const v = String(p || '').toUpperCase()
  return v === 'LOW' || v === 'HIGH' || v === 'URGENT' ? v : 'MEDIUM'
}

export function priorityLabel(p?: string | null): string {
  const key: Record<Priority, string> = {
    LOW: 'labels.priLow',
    MEDIUM: 'labels.priMedium',
    HIGH: 'labels.priHigh',
    URGENT: 'labels.priUrgent',
  }
  return t(key[normalizePriority(p)])
}

export function priorityClass(p?: string | null): string {
  return `pri-${normalizePriority(p).toLowerCase()}`
}

export function workStatusLabel(s?: string | null): string {
  const map: Record<string, string> = {
    TODO: 'labels.workTodo',
    DOING: 'labels.workDoing',
    DONE: 'labels.workDone',
    CANCELLED: 'labels.workCancelled',
  }
  const key = map[String(s || '').toUpperCase()]
  return key ? t(key) : String(s || '—')
}

export function workStatusClass(s?: string | null): string {
  if (s === 'DONE') return 'tag-green'
  if (s === 'DOING') return 'tag-blue'
  if (s === 'CANCELLED') return 'tag-gray'
  return 'tag-orange'
}

export function workSyncLabel(s?: string | null): string {
  const map: Record<string, string> = {
    NOT_SYNCED: 'labels.syncNotSynced',
    PENDING_CONFIRM: 'labels.syncPendingConfirm',
    PENDING_SYNC: 'labels.syncPendingSync',
    SYNCING: 'labels.syncSyncing',
    SYNCED: 'labels.syncSynced',
    SYNC_FAILED: 'labels.syncFailed',
  }
  const key = map[String(s || '').toUpperCase()]
  return key ? t(key) : s ? String(s) : t('labels.syncNotSynced')
}

export function sourceTypeLabel(s?: string | null): string {
  const map: Record<string, string> = {
    MANUAL: 'labels.srcManual',
    MEETING_MINUTES: 'labels.srcMeetingMinutes',
    CONVERSATION: 'labels.srcConversation',
    CONVERSATION_MESSAGE: 'labels.srcConversation',
    DOCUMENT: 'labels.srcDocument',
    MESSAGE: 'labels.srcMessage',
  }
  const key = map[String(s || '').toUpperCase()]
  return key ? t(key) : s ? String(s) : t('labels.srcDefault')
}

export function sourceTypeClass(s?: string | null): string {
  if (s === 'MEETING_MINUTES') return 'tag-blue'
  if (s === 'CONVERSATION' || s === 'CONVERSATION_MESSAGE') return 'tag-purple'
  if (s === 'DOCUMENT') return 'tag-green'
  return 'tag-gray'
}

export function confirmationTypeLabel(c?: string | null): string {
  const map: Record<string, string> = {
    CALENDAR_CREATE: 'labels.confCalendarCreate',
    CALENDAR_UPDATE: 'labels.confCalendarUpdate',
    CALENDAR_DELETE: 'labels.confCalendarDelete',
    WORK_ITEM_SYNC: 'labels.confWorkItemSync',
    MINUTES_DISTRIBUTE: 'labels.confMinutesDistribute',
    MESSAGE_SEND: 'labels.confMessageSend',
    DOCUMENT_DELETE: 'labels.confDocumentDelete',
    APPROVAL_SUBMIT: 'labels.confApprovalSubmit',
    CALENDAR_INVITE: 'labels.confCalendarInvite',
  }
  const key = map[String(c || '').toUpperCase()]
  return key ? t(key) : c ? String(c) : t('labels.confDefault')
}

export function attendeeStatusLabel(s?: string | null): string {
  const map: Record<string, string> = {
    INVITED: 'labels.attInvited',
    PENDING: 'labels.attInvited',
    ACCEPTED: 'labels.attAccepted',
    DECLINED: 'labels.attDeclined',
    TENTATIVE: 'labels.attTentative',
    NEEDS_ACTION: 'labels.attInvited',
  }
  const key = map[String(s || '').toUpperCase()]
  return key ? t(key) : s ? String(s) : ''
}

export function scheduleSourceLabel(s?: string | null): string {
  return String(s || '').toUpperCase() === 'FEISHU' ? t('labels.srcFeishu') : t('labels.srcPlatform')
}

export function scheduleSyncLabel(s?: string | null): string {
  const map: Record<string, string> = {
    PENDING_CONFIRM: 'labels.syncPendingConfirm',
    SYNCED: 'labels.syncSynced',
    SYNC_FAILED: 'labels.syncFailed',
    NOT_SYNCED: 'labels.syncNotSynced',
  }
  const key = map[String(s || '').toUpperCase()]
  return key ? t(key) : s ? String(s) : t('labels.syncNotSynced')
}

const ROLE_KEYS: Record<string, string> = {
  EMPLOYEE: 'profile.roleEmployee',
  DEPT_MANAGER: 'profile.roleDeptManager',
  EXECUTIVE: 'profile.roleExecutive',
  PLATFORM_ADMIN: 'profile.rolePlatformAdmin',
  KB_ADMIN: 'profile.roleKbAdmin',
  SECURITY_AUDITOR: 'profile.roleSecurityAuditor',
}

/** 角色编码 → 展示名称（未知编码原样回退） */
export function roleLabel(code?: string | null): string {
  const key = ROLE_KEYS[String(code || '').toUpperCase()]
  return key ? t(key) : String(code || '')
}

/** 多角色依次翻译（保持后端返回顺序） */
export function roleLabels(roles?: string[] | null): string[] {
  return (roles || []).map((r) => roleLabel(r)).filter(Boolean)
}

/** 窄区域展示的主身份：按权限从高到低取第一个已知角色 */
const ROLE_PRIORITY = ['PLATFORM_ADMIN', 'EXECUTIVE', 'DEPT_MANAGER', 'KB_ADMIN', 'SECURITY_AUDITOR', 'EMPLOYEE']

export function primaryRoleLabel(roles?: string[] | null): string {
  const list = (roles || []).map((r) => String(r || '').toUpperCase()).filter(Boolean)
  const primary = ROLE_PRIORITY.find((code) => list.includes(code)) || list[0] || ''
  return primary ? roleLabel(primary) : ''
}
