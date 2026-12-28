import { computed, ref } from 'vue'
import http, { api } from '../api/http'
import { enUS, zhCN } from '../i18n/messages'

export type Locale = 'zh-CN' | 'en-US'

export interface LocaleOption {
  value: Locale
  /** 语言自称，不随界面语言变化 */
  nativeName: string
  /** 副标题（英文名） */
  nativeSub: string
  /** 顶栏切换按钮简写 */
  short: string
}

export const LOCALES: LocaleOption[] = [
  { value: 'zh-CN', nativeName: '简体中文', nativeSub: 'Chinese (Simplified)', short: '中' },
  { value: 'en-US', nativeName: 'English', nativeSub: 'English (US)', short: 'EN' },
]

const LANG_KEY = 'yushou_lang'
/** 本机语言改动尚未同步到服务端（如登录页切换、同步失败）时置 1，登录后优先推送本机语言 */
const LANG_DIRTY_KEY = 'yushou_lang_dirty'

function isLocale(v: unknown): v is Locale {
  return v === 'zh-CN' || v === 'en-US'
}

function readInitialLocale(): Locale {
  try {
    const saved = localStorage.getItem(LANG_KEY)
    if (isLocale(saved)) return saved
  } catch {
    /* localStorage 不可用时使用默认值 */
  }
  return 'zh-CN'
}

const locale = ref<Locale>(readInitialLocale())

if (typeof document !== 'undefined') {
  document.documentElement.lang = locale.value
}

/** 当前生效的文案字典（随 locale 响应式变化） */
const dict = computed(() => (locale.value === 'en-US' ? enUS : zhCN))

/** 当前语言名（用于原生语言名展示等） */
const currentLocaleOption = computed(() => LOCALES.find((l) => l.value === locale.value) || LOCALES[0])

function interpolate(text: string, params?: Record<string, string | number>): string {
  if (!params) return text
  return text.replace(/\{(\w+)\}/g, (match, key: string) =>
    Object.prototype.hasOwnProperty.call(params, key) ? String(params[key]) : match,
  )
}

/**
 * 取文案：键不存在时依次回退 zh-CN → 原键名，避免漏翻时页面空白。
 * 读取 locale.value，因此在模板/computed 中使用时具备响应式。
 */
export function t(key: string, params?: Record<string, string | number>): string {
  const value = dict.value[key] ?? zhCN[key] ?? key
  return interpolate(value, params)
}

export interface SetLocaleOptions {
  /** 是否把语言写入 localStorage（默认 true） */
  persistLocal?: boolean
  /** 是否同步到服务端个人偏好（默认 false；顶栏/用户中心切换时传 true） */
  syncRemote?: boolean
  /** 是否标记为“待同步”（登录页无登录态切换时传 true，登录后优先推送本机语言） */
  markDirty?: boolean
}

/**
 * 切换界面语言：立即更新本地状态与 <html lang>，可选静默同步到 5.7 偏好接口。
 * 返回 false 仅表示远端同步失败（本地已生效）。
 */
export async function setLocale(next: Locale, options: SetLocaleOptions = {}): Promise<boolean> {
  const { persistLocal = true, syncRemote = false, markDirty = false } = options
  locale.value = next
  if (typeof document !== 'undefined') document.documentElement.lang = next
  if (persistLocal) {
    try {
      localStorage.setItem(LANG_KEY, next)
      if (markDirty) localStorage.setItem(LANG_DIRTY_KEY, '1')
    } catch {
      /* 忽略存储失败 */
    }
  }
  if (!syncRemote) return true
  try {
    const key =
      typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
        ? crypto.randomUUID()
        : `${Date.now()}-${Math.random().toString(36).slice(2)}`
    // 仅传 language（presence 语义，其余偏好保持不变）；静默失败，避免旧后端不支持时打扰用户
    await http.put(
      '/users/me/preferences',
      { language: next },
      { headers: { 'Idempotency-Key': key }, __silent: true } as any,
    )
    try {
      localStorage.removeItem(LANG_DIRTY_KEY)
    } catch {
      /* 忽略存储失败 */
    }
    return true
  } catch {
    try {
      localStorage.setItem(LANG_DIRTY_KEY, '1')
    } catch {
      /* 忽略存储失败 */
    }
    return false
  }
}

let remoteLoaded = false

/**
 * 登录后从服务端偏好同步界面语言（5.6）。每个会话只拉取一次；
 * 接口不存在或网络异常时保持本地语言不变。
 */
export async function syncLocaleFromServer(): Promise<void> {
  if (remoteLoaded) return
  remoteLoaded = true
  try {
    const d = await api.get('/users/me/preferences', undefined, { silent: true })
    // 本机有尚未同步的语言选择（如登录页切换）时，优先推送本机语言
    let dirty = false
    try {
      dirty = localStorage.getItem(LANG_DIRTY_KEY) === '1'
    } catch {
      /* ignore */
    }
    if (dirty) {
      const synced = await setLocale(locale.value, { syncRemote: true })
      if (synced) return
    }
    if (isLocale(d?.language)) {
      await setLocale(d.language, { syncRemote: false })
    }
  } catch {
    /* 旧后端未提供偏好接口时保持本地语言 */
  }
}

/** 退出登录后允许下次登录重新拉取服务端语言偏好 */
export function resetLocaleRemoteFlag(): void {
  remoteLoaded = false
}

export function useI18n() {
  return {
    locale,
    currentLocaleOption,
    t,
    setLocale,
    syncLocaleFromServer,
    resetLocaleRemoteFlag,
  }
}
