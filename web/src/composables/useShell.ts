import { computed } from 'vue'
import { useUser } from './useUser'

/** 管理后台权限码（与后端 AdminCodes 对齐，禁止引用已删除的 admin:tenant:manage / admin:org:manage） */
export const PERM = {
  tenantRead: 'admin:tenant:read',
  tenantWrite: 'admin:tenant:write',
  userRead: 'admin:user:read',
  userWrite: 'admin:user:write',
  roleManage: 'admin:role:manage',
  modelManage: 'admin:model:manage',
  promptManage: 'admin:prompt:manage',
  connectorManage: 'admin:connector:manage',
  evalManage: 'admin:eval:manage',
  metricsRead: 'admin:metrics:read',
  auditRead: 'admin:audit:read',
  auditExport: 'audit:export',
} as const

/** 进入平台管理后台的权限：租户/角色/模型/Prompt/连接器/评测（不含仅租户管理者的 metrics/user） */
export const CONSOLE_ENTRY_PERMS: string[] = [
  PERM.tenantRead,
  PERM.tenantWrite,
  PERM.roleManage,
  PERM.modelManage,
  PERM.promptManage,
  PERM.connectorManage,
  PERM.evalManage,
]

/** 办公工作台相关业务权限（任一即视为具备办公壳访问能力） */
export const OFFICE_PERMS: string[] = [
  'task:read',
  'task:create',
  'task:manage',
  'meeting:read',
  'meeting:manage',
  'kb:read',
  'kb:manage',
  'schedule:read',
  'schedule:manage',
  'work_item:read',
  'work_item:manage',
  'document:read',
  'document:upload',
  'document:process',
]

/** 平台管理后台各页面与所需权限（顺序即默认落地优先级） */
export const CONSOLE_PAGES: Array<{ path: string; perm: string }> = [
  { path: '/admin/overview', perm: PERM.metricsRead },
  { path: '/admin/tenants', perm: PERM.tenantRead },
  { path: '/admin/users', perm: PERM.userRead },
  { path: '/admin/models', perm: PERM.modelManage },
  { path: '/admin/prompts', perm: PERM.promptManage },
  { path: '/admin/connectors', perm: PERM.connectorManage },
  { path: '/admin/evals', perm: PERM.evalManage },
]

export const LAST_CONSOLE_KEY = 'yushou_last_console'
export type ConsoleChoice = 'platform' | 'audit'

export function canEnterConsole(perms: string[]): boolean {
  return CONSOLE_ENTRY_PERMS.some((p) => perms.includes(p))
}

export function canAccessAudit(perms: string[]): boolean {
  return perms.includes(PERM.auditRead)
}

export function canAccessOffice(perms: string[]): boolean {
  return OFFICE_PERMS.some((p) => perms.includes(p))
}

export function firstConsolePage(perms: string[]): string {
  return CONSOLE_PAGES.find((p) => perms.includes(p.perm))?.path || ''
}

export function getLastConsole(): ConsoleChoice | null {
  const v = localStorage.getItem(LAST_CONSOLE_KEY)
  return v === 'platform' || v === 'audit' ? v : null
}

export function setLastConsole(choice: ConsoleChoice) {
  localStorage.setItem(LAST_CONSOLE_KEY, choice)
}

/**
 * 登录默认落地（完全权限驱动，不写死角色名）：
 * - 仅平台管理后台 → 首个有权限的 /admin/* 页面；
 * - 仅安全审计台 → /audit/logs；
 * - 两者兼具 → 上次选择，缺省平台管理后台；
 * - 其他 → /home。
 */
export function resolveHome(perms: string[]): string {
  const consoleEntry = canEnterConsole(perms)
  const auditEntry = canAccessAudit(perms)
  if (consoleEntry && auditEntry) {
    if (getLastConsole() === 'audit') return '/audit/logs'
    return firstConsolePage(perms) || '/audit/logs'
  }
  if (consoleEntry) return firstConsolePage(perms) || '/home'
  if (auditEntry) return '/audit/logs'
  return '/home'
}

export function useShell() {
  const { permissions } = useUser()
  const perms = computed(() => permissions.value)
  const canConsole = computed(() => canEnterConsole(perms.value))
  const canAudit = computed(() => canAccessAudit(perms.value))
  const isDualShell = computed(() => canConsole.value && canAudit.value)

  function homePath(): string {
    return resolveHome(perms.value)
  }

  function consoleHomePath(): string {
    return firstConsolePage(perms.value) || '/home'
  }

  return {
    permissions: perms,
    canConsole,
    canAudit,
    isDualShell,
    homePath,
    consoleHomePath,
    setLastConsole,
  }
}
