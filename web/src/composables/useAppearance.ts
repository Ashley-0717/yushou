import { reactive, watch } from 'vue'

/**
 * 外观设置（用户中心 → 外观设置）：主题色、背景图、界面字体、字体大小、行距。
 * - 通过 CSS 变量全局生效：--primary / --primary-light / --primary-dark / --primary-rgb、
 *   --sidebar-bg / --sidebar-bg-2 / --sidebar-text / --sidebar-image、
 *   --content-bg、--app-font、--fs（字号缩放系数）、--lh（行距缩放系数）；
 * - 仅保存在当前浏览器 localStorage（后端暂未提供外观偏好字段），不进服务端偏好。
 */
export type BgScope = 'content' | 'sidebar' | 'both'

export interface AppearanceState {
  /** 主题色（#rrggbb） */
  themeColor: string
  /** 背景图预设 key：none / aurora / mint / sunset / ocean / lavender / slate / custom */
  bgPreset: string
  /** 自定义背景图（压缩后的 data URL；空串表示未上传） */
  bgImage: string
  /** 背景图应用位置：content / sidebar / both */
  bgScope: BgScope
  /** 背景柔化遮罩强度（0~80，百分比） */
  bgMask: number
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

export interface BgPreset {
  key: string
  /** 作为 background-image 使用的渐变；none 为空串 */
  css: string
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

export const BG_PRESETS: BgPreset[] = [
  { key: 'none', css: '', labelKey: 'profile.bgNone' },
  {
    key: 'aurora',
    css: 'linear-gradient(135deg,#dbeafe 0%,#ede9fe 48%,#fce7f3 100%)',
    labelKey: 'profile.bgAurora',
  },
  {
    key: 'mint',
    css: 'linear-gradient(135deg,#ccfbf1 0%,#e0f2fe 50%,#fef9c3 100%)',
    labelKey: 'profile.bgMint',
  },
  {
    key: 'sunset',
    css: 'linear-gradient(135deg,#ffe4e6 0%,#fef3c7 52%,#e0e7ff 100%)',
    labelKey: 'profile.bgSunset',
  },
  {
    key: 'ocean',
    css: 'linear-gradient(135deg,#cffafe 0%,#dbeafe 48%,#e0e7ff 100%)',
    labelKey: 'profile.bgOcean',
  },
  {
    key: 'lavender',
    css: 'linear-gradient(135deg,#ede9fe 0%,#fae8ff 50%,#ffe4e6 100%)',
    labelKey: 'profile.bgLavender',
  },
  {
    key: 'slate',
    css: 'linear-gradient(135deg,#e2e8f0 0%,#eef2ff 50%,#f1f5f9 100%)',
    labelKey: 'profile.bgSlate',
  },
]

export const BG_SCOPES: Array<{ key: BgScope; labelKey: string; ico: string }> = [
  { key: 'content', labelKey: 'profile.bgScopeContent', ico: '🖥️' },
  { key: 'sidebar', labelKey: 'profile.bgScopeSidebar', ico: '📚' },
  { key: 'both', labelKey: 'profile.bgScopeBoth', ico: '✨' },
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
  bgPreset: 'none',
  bgImage: '',
  bgScope: 'content',
  bgMask: 35,
  fontFamily: FONT_OPTIONS[0].key,
  fontSize: 'md',
  lineHeight: 'normal',
}

const APPEARANCE_KEY = 'yushou_appearance'
const HEX_RE = /^#[0-9a-fA-F]{6}$/
const BG_SCOPE_KEYS: BgScope[] = ['content', 'sidebar', 'both']

function normalizeHex(input: unknown): string | null {
  if (typeof input !== 'string') return null
  let v = input.trim().toLowerCase()
  if (/^#[0-9a-f]{3}$/.test(v)) {
    v = `#${v[1]}${v[1]}${v[2]}${v[2]}${v[3]}${v[3]}`
  }
  return HEX_RE.test(v) ? v : null
}

function normalizeBgMask(input: unknown): number {
  const n = Number(input)
  if (!Number.isFinite(n)) return DEFAULT_APPEARANCE.bgMask
  return Math.max(0, Math.min(80, Math.round(n / 5) * 5))
}

function normalizeBgImage(input: unknown): string {
  if (typeof input !== 'string') return ''
  return input.startsWith('data:image/') ? input : ''
}

function resolveBgPreset(preset: unknown, image: string): string {
  if (preset === 'custom') return image ? 'custom' : 'none'
  return findOption(BG_PRESETS, preset, BG_PRESETS[0]).key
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
      bgPreset: resolveBgPreset(parsed.bgPreset, normalizeBgImage(parsed.bgImage)),
      bgImage: normalizeBgImage(parsed.bgImage),
      bgScope: BG_SCOPE_KEYS.includes(parsed.bgScope as BgScope)
        ? (parsed.bgScope as BgScope)
        : DEFAULT_APPEARANCE.bgScope,
      bgMask: normalizeBgMask(parsed.bgMask),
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

/** 当前是否设置了背景图（自定义图片优先于预设渐变） */
export function hasBackground(state: AppearanceState = appearance): boolean {
  if (state.bgPreset === 'custom') return !!normalizeBgImage(state.bgImage)
  return state.bgPreset !== 'none'
}

/** 把当前外观设置写入根元素 CSS 变量，全局立即生效 */
export function applyAppearance(): void {
  if (typeof document === 'undefined') return
  const el = document.documentElement
  const root = el.style
  const color = normalizeHex(appearance.themeColor) || DEFAULT_APPEARANCE.themeColor
  const [r, g, b] = hexToRgb(color)
  root.setProperty('--primary', color)
  root.setProperty('--primary-rgb', `${r}, ${g}, ${b}`)
  root.setProperty('--primary-dark', mixHex(color, '#000000', 0.16))
  root.setProperty('--primary-light', mixHex(color, '#ffffff', 0.9))
  root.setProperty('--primary-border', mixHex(color, '#ffffff', 0.68))
  root.setProperty('--logo-accent', mixHex(color, '#ffffff', 0.42))
  // 同步 Element Plus 主题变量（登录页按钮、消息提示等组件跟随主题色）
  root.setProperty('--el-color-primary', color)
  root.setProperty('--el-color-primary-dark-2', mixHex(color, '#000000', 0.16))
  ;[3, 5, 7, 8, 9].forEach((n) => {
    root.setProperty(`--el-color-primary-light-${n}`, mixHex(color, '#ffffff', n / 10))
  })

  // 侧栏配色全部由主题色派生：深色基底 + 同色系文字/悬停/选中
  root.setProperty('--sidebar-bg', mixHex(color, '#0b1220', 0.8))
  root.setProperty('--sidebar-bg-2', mixHex(color, '#0b1220', 0.64))
  root.setProperty('--sidebar-text', mixHex(color, '#ffffff', 0.86))
  root.setProperty('--sidebar-text-muted', mixHex(color, '#ffffff', 0.58))
  root.setProperty('--sidebar-text-dim', mixHex(color, '#ffffff', 0.4))
  root.setProperty('--sidebar-border', 'rgba(255,255,255,.10)')
  root.setProperty('--sidebar-hover', 'rgba(255,255,255,.09)')
  root.setProperty('--sidebar-active', color)

  // 背景图：内容区 / 侧栏 / 全部，叠加柔化遮罩保证文字可读
  const hasBg = hasBackground()
  const scope: BgScope = BG_SCOPE_KEYS.includes(appearance.bgScope)
    ? appearance.bgScope
    : DEFAULT_APPEARANCE.bgScope
  let layer = ''
  if (hasBg) {
    const custom = appearance.bgPreset === 'custom' ? normalizeBgImage(appearance.bgImage) : ''
    const preset = findOption(BG_PRESETS, appearance.bgPreset, BG_PRESETS[0])
    layer = custom ? `url("${custom}")` : preset.css
  }
  if (layer && (scope === 'content' || scope === 'both')) {
    const mask = normalizeBgMask(appearance.bgMask) / 100
    root.setProperty(
      '--content-bg',
      `linear-gradient(rgba(245,247,250,${mask}), rgba(245,247,250,${mask})), ${layer}`,
    )
  } else {
    root.removeProperty('--content-bg')
  }
  if (layer && (scope === 'sidebar' || scope === 'both')) {
    const sideMask = Math.min(0.9, 0.45 + (normalizeBgMask(appearance.bgMask) / 100) * 0.5)
    root.setProperty(
      '--sidebar-image',
      `linear-gradient(rgba(8,14,28,${sideMask}), rgba(8,14,28,${sideMask})), ${layer}`,
    )
  } else {
    root.removeProperty('--sidebar-image')
  }
  if (hasBg) el.dataset.bg = '1'
  else delete el.dataset.bg

  root.setProperty('--app-font', resolveFontStack(appearance.fontFamily))
  const fs = findOption(FONT_SIZE_OPTIONS, appearance.fontSize, FONT_SIZE_OPTIONS[1]).scale
  const lh = findOption(LINE_HEIGHT_OPTIONS, appearance.lineHeight, LINE_HEIGHT_OPTIONS[1]).scale
  root.setProperty('--fs', String(fs))
  root.setProperty('--lh', String(lh))
}

/** 持久化到 localStorage，返回是否写入成功（背景图可能超出配额） */
function persistAppearance(): boolean {
  try {
    localStorage.setItem(APPEARANCE_KEY, JSON.stringify({ ...appearance }))
    return true
  } catch {
    return false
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
    persistAppearance,
  }
}
