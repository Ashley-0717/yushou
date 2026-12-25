import axios from 'axios'
import { reactive } from 'vue'
import { ElMessage } from 'element-plus'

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

http.interceptors.request.use((cfg) => {
  const token = localStorage.getItem('yushou_token')
  if (token) cfg.headers.Authorization = `Bearer ${token}`
  ;(cfg as any).__start = Date.now()
  return cfg
})

/** 登录态失效（A0201 未登录 / A0202 凭证无效）时清本地态并引导登录 */
function redirectToLogin(code: string): boolean {
  if ((code !== 'A0201' && code !== 'A0202') || window.location.pathname === '/login') return false
  localStorage.removeItem('yushou_token')
  localStorage.removeItem('yushou_user')
  const redirect = window.location.pathname + window.location.search
  window.location.assign('/login?redirect=' + encodeURIComponent(redirect))
  return true
}

http.interceptors.response.use(
  (res) => {
    const body = res.data
    const cfg = res.config as any
    const ms = cfg.__start ? Date.now() - cfg.__start : 0
    const method = (cfg.method || 'get').toUpperCase()
    const path = cfg.url || ''
    if (body && typeof body.errorCode === 'string' && body.errorCode !== '00000') {
      record(method, path, body.errorCode, body.errorMessage || '请求失败', ms)
      if (!redirectToLogin(body.errorCode)) {
        ElMessage.error(body.userTip || body.errorMessage || '请求失败')
      }
      return Promise.reject(new Error(body.errorMessage))
    }
    record(method, path, '00000', 'success', ms)
    // 统一响应体解包：业务侧直接拿 data
    return body && typeof body === 'object' && 'data' in body ? body.data : body
  },
  (err) => {
    const cfg = err.config as any
    const ms = cfg?.__start ? Date.now() - cfg.__start : 0
    const body = err.response?.data
    const code = body?.errorCode || `HTTP ${err.response?.status || 'ERR'}`
    record((cfg?.method || 'get').toUpperCase(), cfg?.url || '', String(code), body?.errorMessage || err.message || '网络异常', ms)
    if (!redirectToLogin(String(code))) {
      ElMessage.error(body?.userTip || body?.errorMessage || err.message || '网络异常')
    }
    return Promise.reject(err)
  },
)

/**
 * 业务侧统一入口：自动带 Bearer token、自动解包 data、自动记录联调日志。
 * 写操作传 idempotent=true 会自动补 Idempotency-Key（后端 @Idempotent 要求）。
 */
export const api = {
  get<T = any>(url: string, params?: Record<string, any>): Promise<T> {
    return http.get(url, { params }) as unknown as Promise<T>
  },
  post<T = any>(url: string, data?: any, idempotent = false): Promise<T> {
    return http.post(url, data, { headers: idemHeaders(idempotent) }) as unknown as Promise<T>
  },
  put<T = any>(url: string, data?: any, idempotent = false): Promise<T> {
    return http.put(url, data, { headers: idemHeaders(idempotent) }) as unknown as Promise<T>
  },
  del<T = any>(url: string, idempotent = false): Promise<T> {
    return http.delete(url, { headers: idemHeaders(idempotent) }) as unknown as Promise<T>
  },
  upload<T = any>(url: string, form: FormData, idempotent = true): Promise<T> {
    return http.post(url, form, {
      headers: { ...idemHeaders(idempotent), 'Content-Type': 'multipart/form-data' },
    }) as unknown as Promise<T>
  },
}

export default http
