import { computed, reactive } from 'vue'
import { api } from '../api/http'

export interface UserProfile {
  userId?: string
  name?: string
  avatarUrl?: string
  email?: string
  tenantId?: string
  tenantName?: string
  deptId?: string
  deptName?: string
  roles?: string[]
  permissions?: string[]
  sessionVersion?: number
}

export interface TenantInfo {
  tenantId?: string
  name?: string
  status?: string
}

export interface SessionInfo {
  loginAt?: string
  expiresAt?: string
  sessionVersion?: number
}

const state = reactive<{
  user: UserProfile | null
  tenant: TenantInfo | null
  session: SessionInfo | null
  loaded: boolean
}>({
  user: null,
  tenant: null,
  session: null,
  loaded: false,
})

let loading: Promise<UserProfile | null> | null = null

/**
 * 登录用户全局状态（5.4 /auth/me）：
 * 主布局、用户中心、头像组件共用同一份数据，资料保存后立即同步刷新，无需重新登录。
 */
export function useUser() {
  const user = computed(() => state.user)
  const tenant = computed(() => state.tenant)
  const session = computed(() => state.session)
  const userName = computed(() => state.user?.name || localStorage.getItem('yushou_user') || '')
  const avatarChar = computed(() => (userName.value ? userName.value.slice(0, 1) : '?'))
  const avatarUrl = computed(() => state.user?.avatarUrl || '')
  const canManageUsers = computed(() => {
    const roles = state.user?.roles || []
    const permissions = state.user?.permissions || []
    return roles.includes('PLATFORM_ADMIN') || permissions.includes('admin:user:write')
  })
  const permissions = computed<string[]>(() => state.user?.permissions || [])

  /** 功能权限判断：无权限的按钮/菜单直接不渲染（服务端仍独立鉴权） */
  function hasPermission(code: string): boolean {
    return permissions.value.includes(code)
  }

  function hasAnyPermission(codes: string[]): boolean {
    return codes.some((code) => permissions.value.includes(code))
  }

  async function loadMe(force = false): Promise<UserProfile | null> {
    if (state.loaded && !force && state.user) return state.user
    if (loading) return loading
    loading = api
      .get('/auth/me')
      .then((me: any) => {
        state.user = me?.user || null
        state.tenant = me?.tenant || null
        state.session = me?.session || null
        state.loaded = true
        const name = state.user?.name
        if (name) localStorage.setItem('yushou_user', name)
        return state.user
      })
      .finally(() => {
        loading = null
      })
    return loading
  }

  function setUser(patch: Partial<UserProfile> | null | undefined) {
    if (!patch) return
    state.user = { ...(state.user || {}), ...patch }
    if (patch.name) localStorage.setItem('yushou_user', patch.name)
  }

  async function logout() {
    try {
      await api.post('/auth/logout', {
        refreshToken: localStorage.getItem('yushou_refresh_token') || undefined,
      })
    } catch {
      /* 忽略：本地登录态照常清除 */
    } finally {
      localStorage.removeItem('yushou_token')
      localStorage.removeItem('yushou_refresh_token')
      localStorage.removeItem('yushou_user')
      state.user = null
      state.tenant = null
      state.session = null
      state.loaded = false
    }
  }

  return {
    state,
    user,
    tenant,
    session,
    userName,
    avatarChar,
    avatarUrl,
    canManageUsers,
    permissions,
    hasPermission,
    hasAnyPermission,
    loadMe,
    setUser,
    logout,
  }
}
