<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AvatarUploader from '../components/AvatarUploader.vue'
import UserAvatar from '../components/UserAvatar.vue'
import { toast } from '../composables/useToast'
import { useReauth } from '../composables/useReauth'
import { useUser } from '../composables/useUser'
import { useI18n, LOCALES, type Locale } from '../composables/useI18n'
import {
  BG_PRESETS,
  BG_SCOPES,
  FONT_OPTIONS,
  FONT_SIZE_OPTIONS,
  LINE_HEIGHT_OPTIONS,
  THEME_PRESETS,
  useAppearance,
} from '../composables/useAppearance'
import { api } from '../api/http'
import { formatGmtLocal } from '../utils/date'

const route = useRoute()
const router = useRouter()
const { user, tenant, session, loadMe, setUser, logout } = useUser()
const { verified, remainingText, verifying, verify, reset: resetReauth } = useReauth()
const { t, locale, setLocale } = useI18n()
const { appearance, resetAppearance, persistAppearance } = useAppearance()

type TabKey = 'profile' | 'preferences' | 'appearance' | 'security'

const tabs = computed<Array<{ key: TabKey; ico: string; label: string }>>(() => [
  { key: 'profile', ico: '👤', label: t('profile.tabProfile') },
  { key: 'preferences', ico: '⚙️', label: t('profile.tabPreferences') },
  { key: 'appearance', ico: '🎨', label: t('profile.appearanceTab') },
  { key: 'security', ico: '🛡️', label: t('profile.tabSecurity') },
])

function tabFromQuery(): TabKey {
  const q = route.query.tab
  return q === 'preferences' || q === 'appearance' || q === 'security' ? q : 'profile'
}

const activeTab = ref<TabKey>(tabFromQuery())

function setTab(key: TabKey) {
  if (activeTab.value === key) return
  activeTab.value = key
  const query: Record<string, any> = { ...route.query }
  if (key === 'profile') delete query.tab
  else query.tab = key
  void router.replace({ query })
}

watch(
  () => route.query.tab,
  () => {
    activeTab.value = tabFromQuery()
  },
)

const roleKeyByCode: Record<string, string> = {
  EMPLOYEE: 'profile.roleEmployee',
  DEPT_MANAGER: 'profile.roleDeptManager',
  EXECUTIVE: 'profile.roleExecutive',
  PLATFORM_ADMIN: 'profile.rolePlatformAdmin',
  KB_ADMIN: 'profile.roleKbAdmin',
  SECURITY_AUDITOR: 'profile.roleSecurityAuditor',
}

const roleText = computed(() =>
  (user.value?.roles || []).map((r) => (roleKeyByCode[r] ? t(roleKeyByCode[r]) : r)),
)

const tenantName = computed(() => tenant.value?.name || user.value?.tenantName || '')

/* ===== 基本资料 ===== */
const nameInput = ref('')
const savingProfile = ref(false)
const uploadingAvatar = ref(false)
/** null=未修改；''=清除头像；其他=新上传的 avatarFileId */
const pendingAvatarFileId = ref<string | null>(null)
const pendingAvatarPreview = ref('')

/** 顶部头像即实时预览：选择新头像后立即更新，头像更换区不再重复显示头像 */
const displayAvatarUrl = computed(() => {
  if (pendingAvatarFileId.value === '') return ''
  return pendingAvatarPreview.value || user.value?.avatarUrl || ''
})

const avatarNoteKey = computed(() => {
  if (pendingAvatarFileId.value === '') return 'profile.avatarPendingClear'
  if (pendingAvatarFileId.value) return 'profile.avatarPendingUpload'
  return ''
})

const dirty = computed(() => {
  if (pendingAvatarFileId.value !== null) return true
  return nameInput.value.trim() !== (user.value?.name || '')
})

function revokePendingPreview() {
  if (pendingAvatarPreview.value) {
    URL.revokeObjectURL(pendingAvatarPreview.value)
    pendingAvatarPreview.value = ''
  }
}

async function onAvatarCropped(blob: Blob, previewUrl: string) {
  uploadingAvatar.value = true
  try {
    const form = new FormData()
    form.append('file', blob, 'avatar.jpg')
    form.append('bizType', 'AVATAR')
    const meta = await api.upload('/files', form, true)
    if (!meta?.fileId) {
      URL.revokeObjectURL(previewUrl)
      toast(t('profile.avatarUploadNoId'))
      return
    }
    revokePendingPreview()
    pendingAvatarPreview.value = previewUrl
    pendingAvatarFileId.value = String(meta.fileId)
    toast(t('profile.avatarUploaded'))
  } catch {
    URL.revokeObjectURL(previewUrl)
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    uploadingAvatar.value = false
  }
}

function onClearAvatar() {
  revokePendingPreview()
  pendingAvatarFileId.value = ''
}

function resetProfileForm() {
  nameInput.value = user.value?.name || ''
  pendingAvatarFileId.value = null
  revokePendingPreview()
}

async function saveProfile() {
  if (savingProfile.value) return
  const name = nameInput.value.trim()
  if (!name) return toast(t('profile.nameRequired'))
  if (name.length > 64) return toast(t('profile.nameTooLong'))
  // eslint-disable-next-line no-control-regex
  if (/[\u0000-\u001f\u007f]/.test(name)) return toast(t('profile.nameInvalid'))

  const payload: Record<string, any> = {}
  if (name !== (user.value?.name || '')) payload.name = name
  if (pendingAvatarFileId.value !== null) payload.avatarFileId = pendingAvatarFileId.value
  if (!Object.keys(payload).length) return toast(t('profile.noChanges'))

  savingProfile.value = true
  try {
    const updated = await api.put('/users/me/profile', payload, true)
    setUser(updated || { name, avatarUrl: pendingAvatarFileId.value === '' ? '' : user.value?.avatarUrl })
    if (updated?.name) nameInput.value = updated.name
    pendingAvatarFileId.value = null
    revokePendingPreview()
    toast(t('profile.saved'))
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    savingProfile.value = false
  }
}

/* ===== 偏好设置 ===== */
interface PrefForm {
  timeZone: string
  inApp: boolean
  feishuIm: boolean
  email: boolean
  quietEnabled: boolean
  quietStart: string
  quietEnd: string
}

const pref = reactive<PrefForm>({
  timeZone: 'Asia/Shanghai',
  inApp: true,
  feishuIm: true,
  email: false,
  quietEnabled: false,
  quietStart: '22:00',
  quietEnd: '08:00',
})
const prefLoaded = ref(false)
const loadingPref = ref(false)
const savingPref = ref(false)
const switchingLang = ref(false)

const commonTimeZones: Array<{ value: string; zh: string; en: string }> = [
  { value: 'Asia/Shanghai', zh: 'Asia/Shanghai（北京 / 上海，UTC+8）', en: 'Asia/Shanghai (Beijing / Shanghai, UTC+8)' },
  { value: 'Asia/Hong_Kong', zh: 'Asia/Hong_Kong（香港）', en: 'Asia/Hong_Kong (Hong Kong, UTC+8)' },
  { value: 'Asia/Tokyo', zh: 'Asia/Tokyo（东京，UTC+9）', en: 'Asia/Tokyo (Tokyo, UTC+9)' },
  { value: 'Asia/Singapore', zh: 'Asia/Singapore（新加坡）', en: 'Asia/Singapore (Singapore, UTC+8)' },
  { value: 'Asia/Seoul', zh: 'Asia/Seoul（首尔）', en: 'Asia/Seoul (Seoul, UTC+9)' },
  { value: 'Asia/Dubai', zh: 'Asia/Dubai（迪拜，UTC+4）', en: 'Asia/Dubai (Dubai, UTC+4)' },
  { value: 'Europe/London', zh: 'Europe/London（伦敦）', en: 'Europe/London (London)' },
  { value: 'Europe/Paris', zh: 'Europe/Paris（巴黎）', en: 'Europe/Paris (Paris)' },
  { value: 'Europe/Berlin', zh: 'Europe/Berlin（柏林）', en: 'Europe/Berlin (Berlin)' },
  { value: 'America/New_York', zh: 'America/New_York（纽约）', en: 'America/New_York (New York)' },
  { value: 'America/Chicago', zh: 'America/Chicago（芝加哥）', en: 'America/Chicago (Chicago)' },
  { value: 'America/Los_Angeles', zh: 'America/Los_Angeles（洛杉矶）', en: 'America/Los_Angeles (Los Angeles)' },
  { value: 'Australia/Sydney', zh: 'Australia/Sydney（悉尼）', en: 'Australia/Sydney (Sydney)' },
  { value: 'UTC', zh: 'UTC（协调世界时）', en: 'UTC (Coordinated Universal Time)' },
]

const timeZoneOptions = computed(() => {
  const list = commonTimeZones.map((z) => ({
    value: z.value,
    label: locale.value === 'en-US' ? z.en : z.zh,
  }))
  const current = pref.timeZone
  if (current && !list.some((z) => z.value === current)) list.unshift({ value: current, label: current })
  return list
})

function applyPreferences(d: any) {
  const ch = d?.notificationChannels || {}
  const qh = d?.quietHours || {}
  // 界面语言由 useI18n 统一管理（登录后 syncLocaleFromServer 同步本机/服务端选择），此处不回写 locale，避免竞态
  pref.timeZone = typeof d?.timeZone === 'string' && d.timeZone ? d.timeZone : 'Asia/Shanghai'
  pref.inApp = ch.inApp !== false
  pref.feishuIm = ch.feishuIm !== false
  pref.email = ch.email === true
  pref.quietEnabled = qh.enabled === true
  pref.quietStart = typeof qh.start === 'string' && qh.start ? qh.start : '22:00'
  pref.quietEnd = typeof qh.end === 'string' && qh.end ? qh.end : '08:00'
  prefLoaded.value = true
}

async function loadPreferences() {
  loadingPref.value = true
  try {
    const d = await api.get('/users/me/preferences')
    applyPreferences(d)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    loadingPref.value = false
  }
}

/** 选择界面语言：立即生效 + 静默同步 5.7 偏好（仅传 language，不影响其他未保存项） */
async function chooseLanguage(next: Locale) {
  if (switchingLang.value || locale.value === next) return
  switchingLang.value = true
  try {
    const synced = await setLocale(next, { syncRemote: true })
    toast(t(synced ? 'profile.langSwitched' : 'profile.langSaveFailed'))
  } finally {
    switchingLang.value = false
  }
}

async function savePreferences() {
  if (savingPref.value) return
  if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(pref.quietStart) || !/^([01]\d|2[0-3]):[0-5]\d$/.test(pref.quietEnd)) {
    return toast(t('profile.quietFormatErr'))
  }
  savingPref.value = true
  try {
    const d = await api.put(
      '/users/me/preferences',
      {
        language: locale.value,
        timeZone: pref.timeZone,
        notificationChannels: { inApp: pref.inApp, feishuIm: pref.feishuIm, email: pref.email },
        quietHours: { enabled: pref.quietEnabled, start: pref.quietStart, end: pref.quietEnd },
      },
      true,
    )
    applyPreferences(d)
    toast(t('profile.prefSaved'))
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    savingPref.value = false
  }
}

/* ===== 外观设置 ===== */
const isCustomTheme = computed(
  () => !THEME_PRESETS.some((p) => p.color.toLowerCase() === appearance.themeColor.toLowerCase()),
)

function onThemeColorInput(e: Event) {
  const value = (e.target as HTMLInputElement).value
  if (/^#[0-9a-fA-F]{6}$/.test(value)) appearance.themeColor = value.toLowerCase()
}

function onResetAppearance() {
  resetAppearance()
  toast(t('profile.appearanceResetDone'))
}

/* ----- 背景图 ----- */
const bgCustomAvailable = computed(() => !!appearance.bgImage)
const bgUploading = ref(false)
const BG_MAX_SOURCE = 15 * 1024 * 1024

function selectBgPreset(key: string) {
  appearance.bgPreset = key
}

function selectCustomBg() {
  if (appearance.bgImage) appearance.bgPreset = 'custom'
}

function removeCustomBg() {
  appearance.bgImage = ''
  if (appearance.bgPreset === 'custom') appearance.bgPreset = 'none'
  toast(t('profile.bgRemoved'))
}

function onBgMaskInput(e: Event) {
  const n = Number((e.target as HTMLInputElement).value)
  appearance.bgMask = Math.max(0, Math.min(80, Number.isFinite(n) ? Math.round(n / 5) * 5 : 35))
}

function readFileAsDataUrl(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader()
    reader.onload = () => resolve(String(reader.result || ''))
    reader.onerror = () => reject(new Error('read failed'))
    reader.readAsDataURL(file)
  })
}

function loadImageElement(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.onload = () => resolve(img)
    img.onerror = () => reject(new Error('decode failed'))
    img.src = src
  })
}

/** 等比缩放并转为 JPEG，控制体积保证能写入 localStorage */
async function compressBgImage(file: File, maxEdge: number, quality: number): Promise<string> {
  const dataUrl = await readFileAsDataUrl(file)
  const img = await loadImageElement(dataUrl)
  const scale = Math.min(1, maxEdge / Math.max(img.naturalWidth, img.naturalHeight, 1))
  const w = Math.max(1, Math.round(img.naturalWidth * scale))
  const h = Math.max(1, Math.round(img.naturalHeight * scale))
  const canvas = document.createElement('canvas')
  canvas.width = w
  canvas.height = h
  const ctx = canvas.getContext('2d')
  if (!ctx) return dataUrl
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, w, h)
  ctx.drawImage(img, 0, 0, w, h)
  return canvas.toDataURL('image/jpeg', quality)
}

async function onBgFileChange(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file || bgUploading.value) return
  if (!file.type.startsWith('image/')) {
    toast(t('profile.bgInvalidType'))
    return
  }
  if (file.size > BG_MAX_SOURCE) {
    toast(t('profile.bgTooLarge'))
    return
  }
  bgUploading.value = true
  try {
    let url = await compressBgImage(file, 1920, 0.84)
    if (url.length > 1_600_000) url = await compressBgImage(file, 1440, 0.78)
    if (url.length > 1_900_000) {
      toast(t('profile.bgTooLarge'))
      return
    }
    appearance.bgImage = url
    appearance.bgPreset = 'custom'
    await nextTick()
    // 背景图体积较大时 localStorage 可能写入失败：回滚并提示改用预设或更小图片
    if (!persistAppearance()) {
      appearance.bgImage = ''
      appearance.bgPreset = 'none'
      await nextTick()
      toast(t('profile.bgStorageFull'))
      return
    }
    toast(t('profile.bgUploaded'))
  } catch {
    toast(t('profile.bgUploadFailed'))
  } finally {
    bgUploading.value = false
  }
}

/* ===== 账号与安全 ===== */
async function onVerify() {
  try {
    await verify()
    toast(t('profile.verifyPassed'))
  } catch (e: any) {
    toast(e?.message || t('profile.verifyFailed'))
  }
}

const loggingOut = ref(false)
async function onLogout() {
  if (loggingOut.value) return
  loggingOut.value = true
  try {
    await logout()
    router.replace('/login')
  } finally {
    loggingOut.value = false
  }
}

onMounted(async () => {
  try {
    await loadMe(true)
  } catch {
    /* 拦截器已处理未登录跳转 */
  }
  nameInput.value = user.value?.name || ''
  void loadPreferences()
})

onBeforeUnmount(() => {
  revokePendingPreview()
})
</script>

<template>
  <section class="page active profile-page">
    <!-- 顶部个人名片 -->
    <div class="profile-hero">
      <div class="ph-glow ph-glow-a"></div>
      <div class="ph-glow ph-glow-b"></div>
      <div class="ph-main">
        <div class="ph-avatar">
          <UserAvatar :name="user?.name" :url="displayAvatarUrl" :size="76" />
          <span v-if="pendingAvatarFileId !== null" class="ph-avatar-dot" :title="t('profile.pendingSave')"></span>
        </div>
        <div class="ph-info">
          <div class="ph-name-row">
            <h2 class="ph-name">{{ user?.name || t('profile.notLoaded') }}</h2>
            <span v-if="pendingAvatarFileId !== null" class="ph-pending">● {{ t('profile.pendingSave') }}</span>
          </div>
          <div class="ph-meta">
            <span class="ph-meta-item">
              <span class="ph-meta-ico">✉</span>{{ user?.email || '—' }}
            </span>
            <span v-if="user?.deptName" class="ph-meta-item">
              <span class="ph-meta-ico">🏢</span>{{ user.deptName }}
            </span>
            <span v-if="tenantName" class="ph-meta-item">
              <span class="ph-meta-ico">🏛</span>{{ tenantName }}
            </span>
          </div>
          <div class="ph-roles">
            <span v-for="r in roleText" :key="r" class="ph-role">{{ r }}</span>
            <span v-if="!roleText.length" class="ph-role ph-role-empty">{{ t('profile.noRole') }}</span>
          </div>
        </div>
      </div>
      <div class="ph-foot">
        <span class="ph-foot-label">{{ t('profile.userId') }}</span>
        <span class="ph-foot-id">{{ user?.userId || '—' }}</span>
      </div>
    </div>

    <!-- 标签切换 -->
    <div class="profile-tabs" role="tablist">
      <button
        v-for="tab in tabs"
        :key="tab.key"
        type="button"
        role="tab"
        :aria-selected="activeTab === tab.key"
        class="profile-tab"
        :class="{ active: activeTab === tab.key }"
        @click="setTab(tab.key)"
      >
        <span class="pt-ico">{{ tab.ico }}</span>{{ tab.label }}
      </button>
    </div>

    <!-- 基本资料 -->
    <div v-if="activeTab === 'profile'" class="profile-panel">
      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-blue">🖼️</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.avatarTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.avatarDesc') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <!-- 头像本身在顶部名片实时预览，此处仅提供更换/清除操作 -->
          <AvatarUploader
            :has-avatar="!!displayAvatarUrl"
            :uploading="uploadingAvatar"
            :can-clear="!!displayAvatarUrl"
            @cropped="onAvatarCropped"
            @clear="onClearAvatar"
          />
          <div v-if="avatarNoteKey" class="p-banner p-banner-info">
            <span class="p-banner-dot"></span>{{ t(avatarNoteKey) }}
          </div>
        </div>
      </div>

      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-violet">👤</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.basicTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.basicDesc') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="p-form-grid">
            <div class="p-field">
              <label class="p-label" for="profile-name">
                {{ t('profile.displayName') }}
                <span class="p-label-hint">{{ t('profile.displayNameHint') }}</span>
              </label>
              <input
                id="profile-name"
                v-model="nameInput"
                class="p-input"
                maxlength="64"
                :placeholder="t('profile.displayNamePh')"
                @keyup.enter="saveProfile"
              />
              <div class="p-field-note">{{ t('profile.displayNameNote') }}</div>
            </div>
            <div class="p-field">
              <label class="p-label">{{ t('profile.email') }}</label>
              <div class="p-readonly">
                <span class="p-readonly-val">{{ user?.email || '—' }}</span>
                <span class="p-readonly-ico" aria-hidden="true">🔒</span>
              </div>
            </div>
            <div class="p-field">
              <label class="p-label">{{ t('profile.dept') }}</label>
              <div class="p-readonly">
                <span class="p-readonly-val">{{ user?.deptName || '—' }}</span>
                <span class="p-readonly-ico" aria-hidden="true">🔒</span>
              </div>
            </div>
            <div class="p-field">
              <label class="p-label">{{ t('profile.tenant') }}</label>
              <div class="p-readonly">
                <span class="p-readonly-val">{{ tenantName || '—' }}</span>
                <span class="p-readonly-ico" aria-hidden="true">🔒</span>
              </div>
            </div>
            <div class="p-field p-field-wide">
              <label class="p-label">{{ t('profile.roles') }}</label>
              <div class="p-roles-line">
                <span v-for="r in roleText" :key="r" class="p-role-tag">{{ r }}</span>
                <span v-if="!roleText.length" class="empty-inline">—</span>
              </div>
            </div>
          </div>
          <div class="p-note">
            <span class="p-note-ico" aria-hidden="true">ℹ</span>{{ t('profile.readonlyNote') }}
          </div>
        </div>
        <div class="p-card-foot">
          <button class="btn btn-ghost btn-sm" :disabled="savingProfile || uploadingAvatar || !dirty" @click="resetProfileForm">
            {{ t('profile.reset') }}
          </button>
          <button class="btn btn-primary" :disabled="savingProfile || uploadingAvatar" @click="saveProfile">
            {{ savingProfile ? t('profile.saving') : t('profile.saveProfile') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 偏好设置 -->
    <div v-else-if="activeTab === 'preferences'" class="profile-panel">
      <div class="p-panel-head">
        <div>
          <div class="p-panel-title">{{ t('profile.prefTitle') }}</div>
          <div class="p-panel-sub">{{ t('profile.prefDesc') }}</div>
        </div>
        <button class="btn btn-ghost btn-sm" :disabled="loadingPref" @click="loadPreferences">
          {{ loadingPref ? t('profile.loading') : t('profile.reload') }}
        </button>
      </div>

      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-blue">🌐</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.langTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.langDesc') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="lang-cards" role="radiogroup" :aria-label="t('profile.langTitle')">
            <button
              v-for="l in LOCALES"
              :key="l.value"
              type="button"
              role="radio"
              :aria-checked="locale === l.value"
              class="lang-card"
              :class="{ active: locale === l.value }"
              :disabled="switchingLang"
              @click="chooseLanguage(l.value)"
            >
              <span class="lang-card-badge" :class="{ en: l.value === 'en-US' }">{{ l.short }}</span>
              <span class="lang-card-text">
                <span class="lang-card-name">{{ l.nativeName }}</span>
                <span class="lang-card-sub">{{ l.nativeSub }}</span>
              </span>
              <span v-if="locale === l.value" class="lang-card-check" aria-hidden="true">✓</span>
            </button>
          </div>
        </div>
      </div>

      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-amber">🕒</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.timeZoneTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.timeZoneDesc') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="p-field">
            <select v-model="pref.timeZone" class="p-input p-select">
              <option v-for="z in timeZoneOptions" :key="z.value" :value="z.value">{{ z.label }}</option>
            </select>
          </div>
        </div>
      </div>

      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-green">🔔</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.notifyTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.notifyDesc') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="channel-grid">
            <label class="channel-card" :class="{ on: pref.inApp }">
              <span class="channel-ico">🔔</span>
              <span class="channel-text">
                <b>{{ t('profile.channelInApp') }}</b>
                <small>{{ t('profile.channelInAppDesc') }}</small>
              </span>
              <span class="p-switch">
                <input v-model="pref.inApp" type="checkbox" />
                <span class="p-switch-track"><span class="p-switch-thumb"></span></span>
              </span>
            </label>
            <label class="channel-card" :class="{ on: pref.feishuIm }">
              <span class="channel-ico">💬</span>
              <span class="channel-text">
                <b>{{ t('profile.channelFeishu') }}</b>
                <small>{{ t('profile.channelFeishuDesc') }}</small>
              </span>
              <span class="p-switch">
                <input v-model="pref.feishuIm" type="checkbox" />
                <span class="p-switch-track"><span class="p-switch-thumb"></span></span>
              </span>
            </label>
            <label class="channel-card" :class="{ on: pref.email }">
              <span class="channel-ico">✉️</span>
              <span class="channel-text">
                <b>{{ t('profile.channelEmail') }}</b>
                <small>{{ t('profile.channelEmailDesc') }}</small>
              </span>
              <span class="p-switch">
                <input v-model="pref.email" type="checkbox" />
                <span class="p-switch-track"><span class="p-switch-thumb"></span></span>
              </span>
            </label>
          </div>

          <div class="p-divider"></div>

          <div class="quiet-head">
            <div class="quiet-text">
              <div class="p-section-title">{{ t('profile.quietTitle') }}</div>
              <div class="p-section-desc">{{ t('profile.quietDesc') }}</div>
            </div>
            <label class="p-switch" :title="t('profile.quietEnable')">
              <input v-model="pref.quietEnabled" type="checkbox" :aria-label="t('profile.quietEnable')" />
              <span class="p-switch-track"><span class="p-switch-thumb"></span></span>
            </label>
          </div>
          <div class="quiet-row" :class="{ disabled: !pref.quietEnabled }">
            <div class="p-field">
              <label class="p-label">{{ t('profile.quietStart') }}</label>
              <input v-model="pref.quietStart" type="time" class="p-input" :disabled="!pref.quietEnabled" />
            </div>
            <span class="quiet-sep" aria-hidden="true">→</span>
            <div class="p-field">
              <label class="p-label">{{ t('profile.quietEnd') }}</label>
              <input v-model="pref.quietEnd" type="time" class="p-input" :disabled="!pref.quietEnabled" />
            </div>
          </div>
        </div>
        <div class="p-card-foot">
          <button class="btn btn-ghost btn-sm" :disabled="loadingPref || savingPref" @click="loadPreferences">
            {{ t('profile.restorePref') }}
          </button>
          <button class="btn btn-primary" :disabled="savingPref || loadingPref" @click="savePreferences">
            {{ savingPref ? t('profile.saving') : t('profile.savePref') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 外观设置 -->
    <div v-else-if="activeTab === 'appearance'" class="profile-panel">
      <div class="p-panel-head">
        <div>
          <div class="p-panel-title">{{ t('profile.appearanceTab') }}</div>
          <div class="p-panel-sub">{{ t('profile.appearanceIntro') }}</div>
        </div>
        <button class="btn btn-ghost btn-sm" @click="onResetAppearance">
          {{ t('profile.appearanceReset') }}
        </button>
      </div>

      <!-- 实时预览 -->
      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-blue">👀</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.previewTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.previewSub') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="ap-preview">
            <div class="ap-preview-text">{{ t('profile.previewDesc') }}</div>
            <div class="ap-preview-row">
              <span class="tag tag-blue">{{ t('profile.previewTag') }}</span>
              <button type="button" class="btn btn-primary btn-sm">{{ t('profile.previewBtn') }}</button>
              <button type="button" class="btn btn-ghost btn-sm">{{ t('profile.previewGhost') }}</button>
              <span class="p-switch">
                <input type="checkbox" checked disabled />
                <span class="p-switch-track"><span class="p-switch-thumb"></span></span>
              </span>
            </div>
          </div>
        </div>
      </div>

      <!-- 主题色 -->
      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-violet">🎨</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.themeTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.themeDesc') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="theme-swatches" role="radiogroup" :aria-label="t('profile.themeTitle')">
            <button
              v-for="p in THEME_PRESETS"
              :key="p.key"
              type="button"
              role="radio"
              :aria-checked="appearance.themeColor.toLowerCase() === p.color"
              class="theme-swatch"
              :class="{ active: appearance.themeColor.toLowerCase() === p.color }"
              @click="appearance.themeColor = p.color"
            >
              <span class="theme-dot" :style="{ background: p.color }">
                <span v-if="appearance.themeColor.toLowerCase() === p.color" class="theme-check">✓</span>
              </span>
              <span class="theme-name">{{ t(p.labelKey) }}</span>
            </button>
            <label class="theme-swatch theme-custom" :class="{ active: isCustomTheme }" :title="t('profile.themeCustomHint')">
              <input
                type="color"
                class="theme-color-input"
                :value="appearance.themeColor"
                :aria-label="t('profile.themeCustomHint')"
                @input="onThemeColorInput"
              />
              <span
                class="theme-dot theme-dot-custom"
                :style="{
                  background: isCustomTheme
                    ? appearance.themeColor
                    : 'conic-gradient(#ef4444,#f59e0b,#10b981,#3b82f6,#8b5cf6,#ef4444)',
                }"
              >
                <span v-if="isCustomTheme" class="theme-check">✓</span>
              </span>
              <span class="theme-name">{{ t('profile.themeCustom') }}</span>
            </label>
          </div>
        </div>
      </div>

      <!-- 背景图 -->
      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-blue">🖼️</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.bgTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.bgDesc') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="bg-presets" role="radiogroup" :aria-label="t('profile.bgTitle')">
            <button
              v-for="b in BG_PRESETS"
              :key="b.key"
              type="button"
              role="radio"
              :aria-checked="appearance.bgPreset === b.key"
              class="bg-preset"
              :class="{ active: appearance.bgPreset === b.key }"
              @click="selectBgPreset(b.key)"
            >
              <span
                class="bg-thumb"
                :class="{ 'bg-thumb-none': b.key === 'none' }"
                :style="b.css ? { backgroundImage: b.css } : undefined"
              >{{ b.key === 'none' ? '🚫' : '' }}</span>
              <span class="bg-preset-name">{{ t(b.labelKey) }}</span>
              <span v-if="appearance.bgPreset === b.key" class="bg-check">✓</span>
            </button>
            <button
              v-if="bgCustomAvailable"
              type="button"
              role="radio"
              :aria-checked="appearance.bgPreset === 'custom'"
              class="bg-preset"
              :class="{ active: appearance.bgPreset === 'custom' }"
              @click="selectCustomBg"
            >
              <span class="bg-thumb" :style="{ backgroundImage: `url(${appearance.bgImage})` }"></span>
              <span class="bg-preset-name">{{ t('profile.bgCustom') }}</span>
              <span v-if="appearance.bgPreset === 'custom'" class="bg-check">✓</span>
            </button>
          </div>

          <div class="bg-upload-row">
            <label class="btn btn-ghost btn-sm bg-upload-btn" :class="{ disabled: bgUploading }">
              <input type="file" accept="image/*" :disabled="bgUploading" @change="onBgFileChange" />
              <span>{{ bgUploading ? t('profile.bgUploading') : `🖼️ ${t('profile.bgUpload')}` }}</span>
            </label>
            <button
              v-if="bgCustomAvailable"
              type="button"
              class="btn btn-ghost btn-sm"
              :disabled="bgUploading"
              @click="removeCustomBg"
            >
              {{ t('profile.bgRemove') }}
            </button>
            <span class="bg-upload-hint">{{ t('profile.bgHint') }}</span>
          </div>

          <div class="p-divider"></div>

          <div class="p-section-title">{{ t('profile.bgScopeTitle') }}</div>
          <div
            class="seg-row seg-row-3"
            style="margin-top: 10px"
            role="radiogroup"
            :aria-label="t('profile.bgScopeTitle')"
          >
            <button
              v-for="sc in BG_SCOPES"
              :key="sc.key"
              type="button"
              role="radio"
              :aria-checked="appearance.bgScope === sc.key"
              class="seg-btn"
              :class="{ active: appearance.bgScope === sc.key }"
              @click="appearance.bgScope = sc.key"
            >
              <span class="seg-aa">{{ sc.ico }}</span>
              <span>{{ t(sc.labelKey) }}</span>
            </button>
          </div>

          <div class="p-section-title" style="margin-top: 16px">{{ t('profile.bgMaskTitle') }}</div>
          <div class="p-section-desc">{{ t('profile.bgMaskDesc') }}</div>
          <div class="bg-mask-row">
            <input
              class="ap-range"
              type="range"
              min="0"
              max="80"
              step="5"
              :value="appearance.bgMask"
              :aria-label="t('profile.bgMaskTitle')"
              @input="onBgMaskInput"
            />
            <span class="bg-mask-val">{{ appearance.bgMask }}%</span>
          </div>
        </div>
      </div>

      <!-- 界面字体 -->
      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-amber">🔤</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.fontTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.fontDesc') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="font-grid" role="radiogroup" :aria-label="t('profile.fontTitle')">
            <button
              v-for="f in FONT_OPTIONS"
              :key="f.key"
              type="button"
              role="radio"
              :aria-checked="appearance.fontFamily === f.key"
              class="font-card"
              :class="{ active: appearance.fontFamily === f.key }"
              @click="appearance.fontFamily = f.key"
            >
              <span class="font-sample" :style="{ fontFamily: f.stack }">{{ t('profile.fontPreview') }}</span>
              <span class="font-card-text">
                <b>{{ t(f.labelKey) }}</b>
                <small>{{ t(f.subKey) }}</small>
              </span>
              <span v-if="appearance.fontFamily === f.key" class="option-check">✓</span>
            </button>
          </div>
        </div>
      </div>

      <!-- 字体大小与行距 -->
      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-green">📏</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.sizeTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.sizeDesc') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="seg-row" role="radiogroup" :aria-label="t('profile.sizeTitle')">
            <button
              v-for="s in FONT_SIZE_OPTIONS"
              :key="s.key"
              type="button"
              role="radio"
              :aria-checked="appearance.fontSize === s.key"
              class="seg-btn"
              :class="{ active: appearance.fontSize === s.key }"
              @click="appearance.fontSize = s.key"
            >
              <span class="seg-aa" :style="{ fontSize: `${Math.round(14 * s.scale)}px` }">Aa</span>
              <span>{{ t(s.labelKey) }}</span>
            </button>
          </div>

          <div class="p-divider"></div>

          <div class="p-section-title">{{ t('profile.lhTitle') }}</div>
          <div class="p-section-desc">{{ t('profile.lhDesc') }}</div>
          <div class="seg-row" style="margin-top: 10px" role="radiogroup" :aria-label="t('profile.lhTitle')">
            <button
              v-for="l in LINE_HEIGHT_OPTIONS"
              :key="l.key"
              type="button"
              role="radio"
              :aria-checked="appearance.lineHeight === l.key"
              class="seg-btn"
              :class="{ active: appearance.lineHeight === l.key }"
              @click="appearance.lineHeight = l.key"
            >
              <span class="seg-lines" :style="{ gap: `${Math.max(1, Math.round(3 * l.scale))}px` }">
                <i></i><i></i><i></i>
              </span>
              <span>{{ t(l.labelKey) }}</span>
            </button>
          </div>

          <div class="p-note" style="margin-top: 16px">
            <span class="p-note-ico" aria-hidden="true">ℹ</span>{{ t('profile.appearanceLocalNote') }}
          </div>
        </div>
      </div>
    </div>

    <!-- 账号与安全 -->
    <div v-else class="profile-panel">
      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-blue">🔐</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.loginMethod') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="sec-row">
            <div class="sec-main">
              <div class="sec-title">{{ t('profile.feishuSso') }}</div>
              <div class="sec-desc">{{ t('profile.feishuSsoDesc') }}</div>
            </div>
            <span class="sec-badge sec-badge-green">✓ {{ t('profile.bound') }}</span>
          </div>

          <div class="p-divider"></div>

          <div class="sec-row">
            <div class="sec-main">
              <div class="sec-title">{{ t('profile.reauthName') }}</div>
              <div class="sec-desc">{{ t('profile.reauthDesc') }}</div>
            </div>
            <span v-if="verified" class="sec-badge sec-badge-green">
              ✓ {{ t('profile.verified', { time: remainingText }) }}
            </span>
            <span v-else class="sec-badge sec-badge-gray">{{ t('profile.unverified') }}</span>
          </div>
          <div class="sec-actions">
            <button class="btn btn-ghost btn-sm" :disabled="verifying" @click="onVerify">
              {{ verifying ? t('profile.verifying') : verified ? t('profile.reverify') : t('profile.startVerify') }}
            </button>
            <button v-if="verified" class="btn btn-ghost btn-sm" @click="resetReauth">
              {{ t('profile.clearVerify') }}
            </button>
          </div>
        </div>
      </div>

      <div class="p-card">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-violet">🖥️</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.currentLogin') }}</div>
          </div>
        </div>
        <div class="p-card-body">
          <div class="sec-tiles">
            <div class="sec-tile">
              <span class="sec-tile-label">{{ t('profile.loginAt') }}</span>
              <span class="sec-tile-val">{{ session?.loginAt ? formatGmtLocal(session.loginAt) : '—' }}</span>
            </div>
            <div class="sec-tile">
              <span class="sec-tile-label">{{ t('profile.expiresAt') }}</span>
              <span class="sec-tile-val">{{ session?.expiresAt ? formatGmtLocal(session.expiresAt) : '—' }}</span>
            </div>
            <div class="sec-tile">
              <span class="sec-tile-label">{{ t('profile.sessionVersion') }}</span>
              <span class="sec-tile-val">{{ session?.sessionVersion ?? user?.sessionVersion ?? '—' }}</span>
            </div>
            <div class="sec-tile">
              <span class="sec-tile-label">{{ t('profile.userId') }}</span>
              <span class="sec-tile-val sec-tile-mono">{{ user?.userId || '—' }}</span>
            </div>
          </div>
        </div>
      </div>

      <div class="p-card p-card-danger">
        <div class="p-card-head">
          <div class="p-card-ico p-ico-red">🚪</div>
          <div class="p-card-head-text">
            <div class="p-card-title">{{ t('profile.logoutTitle') }}</div>
            <div class="p-card-sub">{{ t('profile.logoutDesc') }}</div>
          </div>
          <button class="btn btn-danger-ghost" :disabled="loggingOut" @click="onLogout">
            {{ loggingOut ? t('profile.loggingOut') : t('profile.logout') }}
          </button>
        </div>
      </div>
    </div>
  </section>
</template>
