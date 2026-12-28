import { PERM } from '../../composables/useShell'

export interface ConsoleMenuGroup {
  key: string
  labelKey: string
}

export interface ConsoleMenuItem {
  path: string
  icon: string
  labelKey: string
  perm: string
  groupKey: string
}

/** 平台管理后台分组与菜单：侧栏与路由守卫共用同一份权限口径 */
export const CONSOLE_GROUPS: ConsoleMenuGroup[] = [
  { key: 'overview', labelKey: 'console.groupOverview' },
  { key: 'tenants', labelKey: 'console.groupTenants' },
  { key: 'ai', labelKey: 'console.groupAi' },
  { key: 'quality', labelKey: 'console.groupQuality' },
]

export const CONSOLE_MENUS: ConsoleMenuItem[] = [
  { path: '/admin/overview', icon: '📊', labelKey: 'console.overview', perm: PERM.metricsRead, groupKey: 'overview' },
  { path: '/admin/tenants', icon: '🏢', labelKey: 'console.tenants', perm: PERM.tenantRead, groupKey: 'tenants' },
  { path: '/admin/users', icon: '👥', labelKey: 'console.users', perm: PERM.userRead, groupKey: 'tenants' },
  { path: '/admin/models', icon: '🤖', labelKey: 'console.models', perm: PERM.modelManage, groupKey: 'ai' },
  { path: '/admin/prompts', icon: '💬', labelKey: 'console.prompts', perm: PERM.promptManage, groupKey: 'ai' },
  { path: '/admin/connectors', icon: '🔌', labelKey: 'console.connectors', perm: PERM.connectorManage, groupKey: 'ai' },
  { path: '/admin/evals', icon: '🧪', labelKey: 'console.evals', perm: PERM.evalManage, groupKey: 'quality' },
]

export function visibleConsoleMenus(perms: string[]): ConsoleMenuItem[] {
  return CONSOLE_MENUS.filter((m) => perms.includes(m.perm))
}
