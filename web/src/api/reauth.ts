import { reactive } from 'vue'

const REAUTH_KEY = 'yushou_reauth'
/** 令牌临近过期时提前视为失效，避免临界请求被服务端拒绝 */
const EXPIRY_MARGIN_MS = 5000

export interface ReauthState {
  token: string
  expiresAt: number
}

function restore(): ReauthState {
  try {
    const raw = sessionStorage.getItem(REAUTH_KEY)
    if (raw) {
      const parsed = JSON.parse(raw)
      if (typeof parsed?.token === 'string' && typeof parsed?.expiresAt === 'number' && parsed.expiresAt > Date.now()) {
        return { token: parsed.token, expiresAt: parsed.expiresAt }
      }
    }
  } catch {
    /* sessionStorage 不可用或数据损坏：视为未验证 */
  }
  return { token: '', expiresAt: 0 }
}

/** 二次验证令牌状态（仅存当前标签页会话，关闭标签页即失效） */
export const reauthState = reactive<ReauthState>(restore())

export function setReauthToken(token: string, expiresInSeconds: number): void {
  const ttlMs = Math.max(10, expiresInSeconds || 300) * 1000
  reauthState.token = token
  reauthState.expiresAt = Date.now() + ttlMs - EXPIRY_MARGIN_MS
  try {
    sessionStorage.setItem(REAUTH_KEY, JSON.stringify({ token: reauthState.token, expiresAt: reauthState.expiresAt }))
  } catch {
    /* ignore */
  }
}

export function clearReauth(): void {
  reauthState.token = ''
  reauthState.expiresAt = 0
  try {
    sessionStorage.removeItem(REAUTH_KEY)
  } catch {
    /* ignore */
  }
}

/** 当前可用的二次验证令牌；已过期或不存在返回空串 */
export function currentReauthToken(): string {
  if (reauthState.token && Date.now() < reauthState.expiresAt) return reauthState.token
  if (reauthState.token) clearReauth()
  return ''
}
