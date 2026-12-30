import axios from 'axios'
import { reactive } from 'vue'
import { toast } from '../composables/useToast'
import { clearReauth } from './reauth'
import { t } from '../i18n'

const http = axios.create({
  baseURL: '/api',
  timeout: 30000,
})

/** 接口联调日志：前端任意点击触发的请求都会记录在此，顶栏可实时查看 */
export interface ApiLogEntry {
  method: string
  path: string
  code: string
  message: string
  ms: number
  time: string
}

export const apiLog = reactive({
  last: null as ApiLogEntry | null,
  entries: [] as ApiLogEntry[],
  total: 0,
})

function record(method: string, path: string, code: string, message: string, ms: number) {
  const entry: ApiLogEntry = {
    method,
    path,
    code,
    message,
    ms,
    time: new Date().toLocaleTimeString('zh-CN', { hour12: false }),
  }
  apiLog.last = entry
  apiLog.total += 1
  apiLog.entries.unshift(entry)
  if (apiLog.entries.length > 30) apiLog.entries.pop()
}

function idemHeaders(idempotent: boolean): Record<string, string> {
  return idempotent ? { 'Idempotency-Key': crypto.randomUUID() } : {}
}

const TOKEN_KEY = 'yushou_token'
const REFRESH_KEY = 'yushou_refresh_token'
const USER_KEY = 'yushou_user'

http.interceptors.request.use((cfg) => {
  if (!(cfg as any).__skipAuth) {
    const token = localStorage.getItem(TOKEN_KEY)
    if (token) cfg.headers.Authorization = `Bearer ${token}`
  }
  ;(cfg as any).__start = Date.now()
  return cfg
})

/** 登录态失效（A0201 未登录/过期 / A0202 凭证无效）时清本地态并引导登录 */
function redirectToLogin(code: string, skip = false): boolean {
  if (skip || (code !== 'A0201' && code !== 'A0202') || window.location.pathname === '/login') return false
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(REFRESH_KEY)
  localStorage.removeItem(USER_KEY)
  const redirect = window.location.pathname + window.location.search
  const query = new URLSearchParams({ reason: 'expired' })
  if (redirect !== '/') query.set('redirect', redirect)
  window.location.assign('/login?' + query.toString())
  return true
}

/** 单例刷新：避免并发请求同时消费一次性 refreshToken 导致互相踢下线 */
let refreshing: Promise<string> | null = null
function refreshSession(refreshToken: string): Promise<string> {
  if (!refreshing) {
    refreshing = http.post('/auth/refresh', { refreshToken }, {
      __skipAuth: true,
      __isRefresh: true,
      __skipRedirect: true,
    } as any).then((body: any) => {
      if (!body?.accessToken || !body?.refreshToken) {
        throw new Error('refresh response missing tokens')
      }
      localStorage.setItem(TOKEN_KEY, body.accessToken)
      localStorage.setItem(REFRESH_KEY, body.refreshToken)
      return body.accessToken as string
    }).finally(() => {
      refreshing = null
    })
  }
  return refreshing
}

interface ReplayResult {
  handled: boolean
  redirected: boolean
  data?: any
}

/** accessToken 过期时静默续期并重放原请求；仅当 refreshToken 失效才要求重新登录 */
async function replayAfterRefresh(cfg: any): Promise<ReplayResult> {
  if (cfg?.__retryAfterRefresh || cfg?.__isRefresh) {
    return { handled: false, redirected: false }
  }
  const refreshToken = localStorage.getItem(REFRESH_KEY)
  if (!refreshToken) return { handled: false, redirected: false }

  let nextToken: string
  try {
    nextToken = await refreshSession(refreshToken)
  } catch {
    return { handled: true, redirected: redirectToLogin('A0201') }
  }
  cfg.__retryAfterRefresh = true
  cfg.headers = cfg.headers || {}
  cfg.headers.Authorization = `Bearer ${nextToken}`
  return { handled: true, redirected: false, data: await http.request(cfg) }
}

http.interceptors.response.use(
  async (res) => {
    const body = res.data
    const cfg = res.config as any
    const ms = cfg.__start ? Date.now() - cfg.__start : 0
    const method = (cfg.method || 'get').toUpperCase()
    const path = cfg.url || ''
    if (body && typeof body.errorCode === 'string' && body.errorCode !== '00000') {
      record(method, path, body.errorCode, body.errorMessage || t('http.requestFailed'), ms)
      if (body.errorCode === 'A0201') {
        const replay = await replayAfterRefresh(cfg)
        if (replay.handled) {
          if (replay.redirected) return Promise.reject(new Error(t('http.expired')))
          return replay.data
        }
      }
      if (body.errorCode === 'A0340') {
        // 二次验证令牌缺失/过期/已使用：清掉本地令牌状态，页面会回到「未验证」
        clearReauth()
      }
      if (!redirectToLogin(body.errorCode, cfg.__skipRedirect) && !cfg.__silent) {
        toast(body.userTip || body.errorMessage || t('http.requestFailed'))
      }
      const bizErr = new Error(body.errorMessage || t('http.requestFailed'))
      ;(bizErr as any).errorCode = body.errorCode
      return Promise.reject(bizErr)
    }
    record(method, path, '00000', 'success', ms)
    // 统一响应体解包：业务侧直接拿 data
    return body && typeof body === 'object' && 'data' in body ? body.data : body
  },
  async (err) => {
    const cfg = err.config as any
    const ms = cfg?.__start ? Date.now() - cfg.__start : 0
    const body = err.response?.data
    const code = body?.errorCode || `HTTP ${err.response?.status || 'ERR'}`
    record((cfg?.method || 'get').toUpperCase(), cfg?.url || '', String(code), body?.errorMessage || err.message || t('http.networkError'), ms)
    if (String(code) === 'A0201' && err.response?.status === 401) {
      const replay = await replayAfterRefresh(cfg)
      if (replay.handled) {
        if (replay.redirected) return Promise.reject(err)
        return replay.data
      }
    }
    if (String(code) === 'A0340') {
      clearReauth()
    }
    if (!redirectToLogin(String(code), cfg?.__skipRedirect) && !cfg?.__silent) {
      toast(body?.userTip || body?.errorMessage || err.message || t('http.networkError'))
    }
    try {
      ;(err as any).errorCode = String(code)
    } catch {
      /* 只读错误对象时忽略 */
    }
    return Promise.reject(err)
  },
)

/**
 * 业务侧统一入口：自动带 Bearer token、自动解包 data、自动记录联调日志。
 * 写操作传 idempotent=true 会自动补 Idempotency-Key（后端 @Idempotent 要求）。
 */
export interface ApiGetOptions {
  /** 静默请求：失败时不弹全局错误提示（用于能力探测/降级查询） */
  silent?: boolean
}

export const api = {
  get<T = any>(url: string, params?: Record<string, any>, options?: ApiGetOptions): Promise<T> {
    const cfg: Record<string, any> = { params }
    if (options?.silent) cfg.__silent = true
    return http.get(url, cfg) as unknown as Promise<T>
  },
  post<T = any>(
    url: string,
    data?: any,
    idempotent = false,
    extraHeaders?: Record<string, string>,
    options?: ApiGetOptions,
  ): Promise<T> {
    const cfg: Record<string, any> = {
      headers: { ...idemHeaders(idempotent), ...(extraHeaders || {}) },
    }
    if (options?.silent) cfg.__silent = true
    return http.post(url, data, cfg) as unknown as Promise<T>
  },
  put<T = any>(
    url: string,
    data?: any,
    idempotent = false,
    extraHeaders?: Record<string, string>,
    options?: ApiGetOptions,
  ): Promise<T> {
    const cfg: Record<string, any> = {
      headers: { ...idemHeaders(idempotent), ...(extraHeaders || {}) },
    }
    if (options?.silent) cfg.__silent = true
    return http.put(url, data, cfg) as unknown as Promise<T>
  },
  del<T = any>(url: string, idempotent = false, extraHeaders?: Record<string, string>): Promise<T> {
    return http.delete(url, {
      headers: { ...idemHeaders(idempotent), ...(extraHeaders || {}) },
    }) as unknown as Promise<T>
  },
  upload<T = any>(url: string, form: FormData, idempotent = true, onProgress?: (percent: number) => void): Promise<T> {
    const cfg: Record<string, any> = {
      headers: { ...idemHeaders(idempotent), 'Content-Type': 'multipart/form-data' },
    }
    if (onProgress) {
      cfg.onUploadProgress = (e: any) => {
        if (e && e.total) {
          onProgress(Math.max(0, Math.min(100, Math.round((e.loaded / e.total) * 100))))
        }
      }
    }
    return http.post(url, form, cfg) as unknown as Promise<T>
  },
}

export default http
