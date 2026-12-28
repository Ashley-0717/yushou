import { computed, ref } from 'vue'
import { enUS, zhCN } from './messages'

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

export const LANG_KEY = 'yushou_lang'
/** 本机语言改动尚未同步到服务端（如登录页切换、同步失败）时置 1，登录后优先推送本机语言 */
export const LANG_DIRTY_KEY = 'yushou_lang_dirty'

export function isLocale(v: unknown): v is Locale {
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

export const locale = ref<Locale>(readInitialLocale())

if (typeof document !== 'undefined') {
  document.documentElement.lang = locale.value
}

/** 当前生效的文案字典（随 locale 响应式变化） */
const dict = computed(() => (locale.value === 'en-US' ? enUS : zhCN))

/** 当前语言名（用于原生语言名展示等） */
export const currentLocaleOption = computed(() => LOCALES.find((l) => l.value === locale.value) || LOCALES[0])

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
