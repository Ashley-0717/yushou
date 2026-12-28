import { reactive, watch } from 'vue'

/**
 * 外观设置（用户中心 → 外观设置）：主题色、界面字体、字体大小、行距。
 * - 通过 CSS 变量全局生效：--primary / --primary-light / --primary-dark / --primary-rgb、
 *   --app-font、--fs（字号缩放系数）、--lh（行距缩放系数）；
 * - 仅保存在当前浏览器 localStorage（后端暂未提供外观偏好字段），不进服务端偏好。
 */
export interface AppearanceState {
  /** 主题色（#rrggbb） */
  themeColor: string
  /** 字体方案 key：system / yahei / serif / kai */
  fontFamily: string
  /** 字号方案 key：sm / md / lg / xl */
  fontSize: string
  /** 行距方案 key：compact / normal / relaxed / loose */
  lineHeight: string
}

export interface ThemePreset {
  key: string
  color: string
  labelKey: string
}

export interface FontOption {
  key: string
  stack: string
  labelKey: string
  subKey: string
}

export interface ScaleOption {
  key: string
  scale: number
  labelKey: string
}

export const THEME_PRESETS: ThemePreset[] = [
  { key: 'blue', color: '#2563eb', labelKey: 'profile.themeBlue' },
  { key: 'violet', color: '#7c3aed', labelKey: 'profile.themeViolet' },
  { key: 'green', color: '#059669', labelKey: 'profile.themeGreen' },
  { key: 'orange', color: '#ea580c', labelKey: 'profile.themeOrange' },
  { key: 'rose', color: '#e11d48', labelKey: 'profile.themeRose' },
  { key: 'teal', color: '#0d9488', labelKey: 'profile.themeTeal' },
]

export const FONT_OPTIONS: FontOption[] = [
  {
    key: 'system',
    stack: '"PingFang SC","Microsoft YaHei","Segoe UI",sans-serif',
    labelKey: 'profile.fontSystem',
    subKey: 'profile.fontSystemSub',
  },
  {
    key: 'yahei',
    stack: '"Microsoft YaHei","Microsoft YaHei UI","PingFang SC","Helvetica Neue",Arial,sans-serif',
    labelKey: 'profile.fontYahei',
    subKey: 'profile.fontYaheiSub',
  },
  {
    key: 'serif',
    stack: '"Songti SC","SimSun","Noto Serif SC",Georgia,"Times New Roman",serif',
    labelKey: 'profile.fontSerif',
    subKey: 'profile.fontSerifSub',
  },
  {
    key: 'kai',
    stack: '"Kaiti SC","KaiTi","STKaiti","FangSong","Songti SC",serif',
    labelKey: 'profile.fontKai',
    subKey: 'profile.fontKaiSub',
  },
]

export const FONT_SIZE_OPTIONS: ScaleOption[] = [
  { key: 'sm', scale: 0.92, labelKey: 'profile.sizeSm' },
  { key: 'md', scale: 1, labelKey: 'profile.sizeMd' },
  { key: 'lg', scale: 1.08, labelKey: 'profile.sizeLg' },
  { key: 'xl', scale: 1.16, labelKey: 'profile.sizeXl' },
]

export const LINE_HEIGHT_OPTIONS: ScaleOption[] = [
  { key: 'compact', scale: 0.9, labelKey: 'profile.lhCompact' },
  { key: 'normal', scale: 1, labelKey: 'profile.lhNormal' },
  { key: 'relaxed', scale: 1.14, labelKey: 'profile.lhRelaxed' },
  { key: 'loose', scale: 1.28, labelKey: 'profile.lhLoose' },
]

export const DEFAULT_APPEARANCE: AppearanceState = {
  themeColor: THEME_PRESETS[0].color,
  fontFamily: FONT_OPTIONS[0].key,
  fontSize: 'md',
  lineHeight: 'normal',
}

const APPEARANCE_KEY = 'yushou_appearance'
const HEX_RE = /^#[0-9a-fA-F]{6}$/

function normalizeHex(input: unknown): string | null {
  if (typeof input !== 'string') return null
  let v = input.trim().toLowerCase()
  if (/^#[0-9a-f]{3}$/.test(v)) {
    v = `#${v[1]}${v[1]}${v[2]}${v[2]}${v[3]}${v[3]}`
  }
  return HEX_RE.test(v) ? v : null
}

function hexToRgb(hex: string): [number, number, number] {
  const v = normalizeHex(hex) || DEFAULT_APPEARANCE.themeColor
  return [parseInt(v.slice(1, 3), 16), parseInt(v.slice(3, 5), 16), parseInt(v.slice(5, 7), 16)]
}

function rgbToHex(r: number, g: number, b: number): string {
  const toHex = (n: number) => Math.max(0, Math.min(255, Math.round(n))).toString(16).padStart(2, '0')
  return `#${toHex(r)}${toHex(g)}${toHex(b)}`
}

/** 与目标颜色混合：weight=目标色占比（0~1） */
function mixHex(hex: string, target: string, weight: number): string {
  const [r1, g1, b1] = hexToRgb(hex)
  const [r2, g2, b2] = hexToRgb(target)
  return rgbToHex(r1 + (r2 - r1) * weight, g1 + (g2 - g1) * weight, b1 + (b2 - b1) * weight)
}

function findOption<T extends { key: string }>(list: T[], key: unknown, fallback: T): T {
  return list.find((item) => item.key === key) || fallback
}

function loadAppearance(): AppearanceState {
  try {
    const raw = localStorage.getItem(APPEARANCE_KEY)
    if (!raw) return { ...DEFAULT_APPEARANCE }
    const parsed = JSON.parse(raw) as Partial<AppearanceState>
    return {
      themeColor: normalizeHex(parsed.themeColor) || DEFAULT_APPEARANCE.themeColor,
      fontFamily: findOption(FONT_OPTIONS, parsed.fontFamily, FONT_OPTIONS[0]).key,
      fontSize: findOption(FONT_SIZE_OPTIONS, parsed.fontSize, FONT_SIZE_OPTIONS[1]).key,
      lineHeight: findOption(LINE_HEIGHT_OPTIONS, parsed.lineHeight, LINE_HEIGHT_OPTIONS[1]).key,
    }
  } catch {
    return { ...DEFAULT_APPEARANCE }
  }
}

const appearance = reactive<AppearanceState>(loadAppearance())

function resolveFontStack(key: string): string {
  return findOption(FONT_OPTIONS, key, FONT_OPTIONS[0]).stack
}

/** 把当前外观设置写入根元素 CSS 变量，全局立即生效 */
export function applyAppearance(): void {
  if (typeof document === 'undefined') return
  const root = document.documentElement.style
  const color = normalizeHex(appearance.themeColor) || DEFAULT_APPEARANCE.themeColor
  const [r, g, b] = hexToRgb(color)
  root.setProperty('--primary', color)
  root.setProperty('--primary-rgb', `${r}, ${g}, ${b}`)
  root.setProperty('--primary-dark', mixHex(color, '#000000', 0.16))
  root.setProperty('--primary-light', mixHex(color, '#ffffff', 0.9))
  root.setProperty('--app-font', resolveFontStack(appearance.fontFamily))
  const fs = findOption(FONT_SIZE_OPTIONS, appearance.fontSize, FONT_SIZE_OPTIONS[1]).scale
  const lh = findOption(LINE_HEIGHT_OPTIONS, appearance.lineHeight, LINE_HEIGHT_OPTIONS[1]).scale
  root.setProperty('--fs', String(fs))
  root.setProperty('--lh', String(lh))
}

function persistAppearance(): void {
  try {
    localStorage.setItem(APPEARANCE_KEY, JSON.stringify({ ...appearance }))
  } catch {
    /* 忽略存储失败 */
  }
}

watch(
  appearance,
  () => {
    applyAppearance()
    persistAppearance()
  },
  { deep: true },
)

export function resetAppearance(): void {
  Object.assign(appearance, DEFAULT_APPEARANCE)
  applyAppearance()
  persistAppearance()
}

/** 应用启动时调用：确保首屏即应用已保存的外观设置 */
export function initAppearance(): void {
  applyAppearance()
}

export function useAppearance() {
  return {
    appearance,
    applyAppearance,
    resetAppearance,
    initAppearance,
  }
}
