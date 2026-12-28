<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import AvatarUploader from '../components/AvatarUploader.vue'
import UserAvatar from '../components/UserAvatar.vue'
import { toast } from '../composables/useToast'
import { useReauth } from '../composables/useReauth'
import { useUser } from '../composables/useUser'
import { api } from '../api/http'
import { formatGmtLocal } from '../utils/date'

const router = useRouter()
const { user, tenant, session, loadMe, setUser, logout } = useUser()
const { verified, remainingText, verifying, verify, reset: resetReauth } = useReauth()

type TabKey = 'profile' | 'preferences' | 'security'
const tabs: Array<{ key: TabKey; label: string }> = [
  { key: 'profile', label: '基本资料' },
  { key: 'preferences', label: '偏好设置' },
  { key: 'security', label: '账号与安全' },
]
const activeTab = ref<TabKey>('profile')

const roleLabels: Record<string, string> = {
  EMPLOYEE: '员工',
  DEPT_MANAGER: '部门主管',
  EXECUTIVE: '高管',
  PLATFORM_ADMIN: '平台管理员',
  KB_ADMIN: '知识库管理员',
  SECURITY_AUDITOR: '安全审计员',
}

/* ===== 基本资料 ===== */
const nameInput = ref('')
const savingProfile = ref(false)
const uploadingAvatar = ref(false)
/** null=未修改；''=清除头像；其他=新上传的 avatarFileId */
const pendingAvatarFileId = ref<string | null>(null)
const pendingAvatarPreview = ref('')

const displayAvatarUrl = computed(() => {
  if (pendingAvatarFileId.value === '') return ''
  return pendingAvatarPreview.value || user.value?.avatarUrl || ''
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
      toast('头像上传失败：未返回文件 ID')
      return
    }
    revokePendingPreview()
    pendingAvatarPreview.value = previewUrl
    pendingAvatarFileId.value = String(meta.fileId)
    toast('头像已上传，点击「保存资料」后生效')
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

async function saveProfile() {
  if (savingProfile.value) return
  const name = nameInput.value.trim()
  if (!name) return toast('显示名称不能为空')
  if (name.length > 64) return toast('显示名称不能超过 64 个字符')
  // eslint-disable-next-line no-control-regex
  if (/[\u0000-\u001f\u007f]/.test(name)) return toast('显示名称不能包含控制字符')

  const payload: Record<string, any> = {}
  if (name !== (user.value?.name || '')) payload.name = name
  if (pendingAvatarFileId.value !== null) payload.avatarFileId = pendingAvatarFileId.value
  if (!Object.keys(payload).length) return toast('没有需要保存的修改')

  savingProfile.value = true
  try {
    const updated = await api.put('/users/me/profile', payload, true)
    setUser(updated || { name, avatarUrl: pendingAvatarFileId.value === '' ? '' : user.value?.avatarUrl })
    if (updated?.name) nameInput.value = updated.name
    pendingAvatarFileId.value = null
    revokePendingPreview()
    toast('资料已保存')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    savingProfile.value = false
  }
}

/* ===== 偏好设置 ===== */
interface PrefForm {
  language: string
  timeZone: string
  inApp: boolean
  feishuIm: boolean
  email: boolean
  quietEnabled: boolean
  quietStart: string
  quietEnd: string
}

const pref = reactive<PrefForm>({
  language: 'zh-CN',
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

const commonTimeZones: Array<{ value: string; label: string }> = [
  { value: 'Asia/Shanghai', label: 'Asia/Shanghai（北京 / 上海，UTC+8）' },
  { value: 'Asia/Hong_Kong', label: 'Asia/Hong_Kong（香港）' },
  { value: 'Asia/Tokyo', label: 'Asia/Tokyo（东京，UTC+9）' },
  { value: 'Asia/Singapore', label: 'Asia/Singapore（新加坡）' },
  { value: 'Asia/Seoul', label: 'Asia/Seoul（首尔）' },
  { value: 'Asia/Dubai', label: 'Asia/Dubai（迪拜，UTC+4）' },
  { value: 'Europe/London', label: 'Europe/London（伦敦）' },
  { value: 'Europe/Paris', label: 'Europe/Paris（巴黎）' },
  { value: 'Europe/Berlin', label: 'Europe/Berlin（柏林）' },
  { value: 'America/New_York', label: 'America/New_York（纽约）' },
  { value: 'America/Chicago', label: 'America/Chicago（芝加哥）' },
  { value: 'America/Los_Angeles', label: 'America/Los_Angeles（洛杉矶）' },
  { value: 'Australia/Sydney', label: 'Australia/Sydney（悉尼）' },
  { value: 'UTC', label: 'UTC（协调世界时）' },
]
const timeZoneOptions = computed(() => {
  const list = [...commonTimeZones]
  const current = pref.timeZone
  if (current && !list.some((z) => z.value === current)) list.unshift({ value: current, label: current })
  return list
})

function applyPreferences(d: any) {
  const ch = d?.notificationChannels || {}
  const qh = d?.quietHours || {}
  pref.language = typeof d?.language === 'string' && d.language ? d.language : 'zh-CN'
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

async function savePreferences() {
  if (savingPref.value) return
  if (!/^([01]\d|2[0-3]):[0-5]\d$/.test(pref.quietStart) || !/^([01]\d|2[0-3]):[0-5]\d$/.test(pref.quietEnd)) {
    return toast('免打扰时段格式应为 HH:mm')
  }
  savingPref.value = true
  try {
    const d = await api.put(
      '/users/me/preferences',
      {
        language: pref.language,
        timeZone: pref.timeZone,
        notificationChannels: { inApp: pref.inApp, feishuIm: pref.feishuIm, email: pref.email },
        quietHours: { enabled: pref.quietEnabled, start: pref.quietStart, end: pref.quietEnd },
      },
      true,
    )
    applyPreferences(d)
    toast('偏好设置已保存')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    savingPref.value = false
  }
}

/* ===== 账号与安全 ===== */
async function onVerify() {
  try {
    await verify()
    toast('二次验证已通过，当前标签页内有效')
  } catch (e: any) {
    toast(e?.message || '二次验证未完成')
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

const roleText = computed(() => {
  const roles = user.value?.roles || []
  return roles.map((r) => roleLabels[r] || r)
})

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
    <div class="card profile-head">
      <UserAvatar :name="user?.name" :url="displayAvatarUrl" :size="68" />
      <div class="profile-head-main">
        <div class="profile-name">{{ user?.name || '未加载' }}</div>
        <div class="profile-sub">
          <span>{{ user?.email || '—' }}</span>
          <span v-if="user?.deptName">· {{ user.deptName }}</span>
          <span v-if="tenant?.name || user?.tenantName">· {{ tenant?.name || user?.tenantName }}</span>
        </div>
        <div class="profile-roles">
          <span v-for="r in roleText" :key="r" class="tag tag-blue">{{ r }}</span>
          <span v-if="!roleText.length" class="tag tag-gray">暂无角色</span>
        </div>
      </div>
      <div class="profile-tabs">
        <button
          v-for="t in tabs"
          :key="t.key"
          type="button"
          class="profile-tab"
          :class="{ active: activeTab === t.key }"
          @click="activeTab = t.key"
        >
          {{ t.label }}
        </button>
      </div>
    </div>

    <!-- 基本资料 -->
    <div v-if="activeTab === 'profile'" class="card card-pad profile-body">
      <div class="card-title">头像</div>
      <AvatarUploader
        :name="user?.name"
        :url="displayAvatarUrl"
        :uploading="uploadingAvatar"
        :can-clear="!!displayAvatarUrl"
        @cropped="onAvatarCropped"
        @clear="onClearAvatar"
      />
      <div v-if="pendingAvatarFileId === ''" class="profile-tip">已标记清除头像，点击「保存资料」后生效。</div>
      <div v-else-if="pendingAvatarFileId" class="profile-tip">新头像已上传，点击「保存资料」后生效。</div>

      <div class="profile-divider"></div>

      <div class="card-title">资料</div>
      <div class="form-row">
        <div class="form-item">
          <label>显示名称 <span class="form-hint-inline">（1～64 字符）</span></label>
          <input v-model="nameInput" maxlength="64" placeholder="请输入显示名称" />
        </div>
        <div class="form-item">
          <label>邮箱</label>
          <input :value="user?.email || ''" disabled />
        </div>
      </div>
      <div class="form-row">
        <div class="form-item">
          <label>部门</label>
          <input :value="user?.deptName || ''" disabled />
        </div>
        <div class="form-item">
          <label>租户</label>
          <input :value="tenant?.name || user?.tenantName || ''" disabled />
        </div>
      </div>
      <div class="form-item">
        <label>角色</label>
        <div class="profile-roles">
          <span v-for="r in roleText" :key="r" class="tag tag-gray">{{ r }}</span>
          <span v-if="!roleText.length" class="empty-inline">—</span>
        </div>
      </div>
      <div class="profile-readonly-note">邮箱、部门、租户与角色来自飞书组织目录，不支持自助修改。</div>

      <div class="profile-actions">
        <button class="btn btn-primary" :disabled="savingProfile || uploadingAvatar" @click="saveProfile">
          {{ savingProfile ? '保存中…' : '保存资料' }}
        </button>
      </div>
    </div>

    <!-- 偏好设置 -->
    <div v-else-if="activeTab === 'preferences'" class="card card-pad profile-body">
      <div class="card-title">
        偏好设置
        <span class="more" @click="loadPreferences">{{ loadingPref ? '加载中…' : '↻ 重新加载' }}</span>
      </div>
      <div class="form-row">
        <div class="form-item">
          <label>界面语言</label>
          <select v-model="pref.language">
            <option value="zh-CN">简体中文（zh-CN）</option>
            <option value="en-US">English（en-US）</option>
          </select>
        </div>
        <div class="form-item">
          <label>时区（用于自然语言时间解析与展示）</label>
          <select v-model="pref.timeZone">
            <option v-for="z in timeZoneOptions" :key="z.value" :value="z.value">{{ z.label }}</option>
          </select>
        </div>
      </div>

      <div class="profile-section-title">通知渠道</div>
      <div class="pref-checks">
        <label class="pref-check"><input v-model="pref.inApp" type="checkbox" /> 站内信</label>
        <label class="pref-check"><input v-model="pref.feishuIm" type="checkbox" /> 飞书消息</label>
        <label class="pref-check"><input v-model="pref.email" type="checkbox" /> 邮件</label>
      </div>

      <div class="profile-section-title">免打扰时段</div>
      <label class="pref-check" style="margin-bottom: 10px">
        <input v-model="pref.quietEnabled" type="checkbox" /> 开启免打扰
      </label>
      <div class="form-row" :class="{ disabled: !pref.quietEnabled }">
        <div class="form-item">
          <label>开始时间</label>
          <input v-model="pref.quietStart" type="time" :disabled="!pref.quietEnabled" />
        </div>
        <div class="form-item">
          <label>结束时间</label>
          <input v-model="pref.quietEnd" type="time" :disabled="!pref.quietEnabled" />
        </div>
      </div>
      <div class="profile-readonly-note">免打扰时段内仅保留站内信提醒，不发送飞书消息与邮件（以服务端策略为准）。</div>

      <div class="profile-actions">
        <button class="btn btn-primary" :disabled="savingPref || loadingPref" @click="savePreferences">
          {{ savingPref ? '保存中…' : '保存偏好' }}
        </button>
        <button class="btn btn-ghost" :disabled="loadingPref" @click="loadPreferences">恢复已保存值</button>
      </div>
    </div>

    <!-- 账号与安全 -->
    <div v-else class="card card-pad profile-body">
      <div class="card-title">登录方式</div>
      <div class="security-row">
        <div>
          <div class="security-label">飞书单点登录（OIDC）</div>
          <div class="security-desc">当前账号通过企业飞书授权登录，密码由飞书管理，平台不保存登录密码。</div>
        </div>
        <span class="tag tag-green">已绑定</span>
      </div>

      <div class="profile-divider"></div>

      <div class="card-title">二次验证</div>
      <div class="security-row">
        <div>
          <div class="security-label">敏感操作二次验证（飞书授权）</div>
          <div class="security-desc">
            审批、成员开通等高危操作前需完成一次飞书二次验证；令牌仅当前标签页有效、一次性使用（约 5 分钟）。
          </div>
        </div>
        <span v-if="verified" class="tag tag-green">已验证 · 剩余 {{ remainingText }}</span>
        <span v-else class="tag tag-gray">未验证</span>
      </div>
      <div class="profile-actions" style="margin-top: 10px">
        <button class="btn btn-ghost btn-sm" :disabled="verifying" @click="onVerify">
          {{ verifying ? '验证中…' : verified ? '重新验证' : '开始二次验证' }}
        </button>
        <button v-if="verified" class="btn btn-ghost btn-sm" @click="resetReauth">清除验证状态</button>
      </div>

      <div class="profile-divider"></div>

      <div class="card-title">当前登录</div>
      <div class="security-grid">
        <div><span class="security-k">登录时间</span><span>{{ session?.loginAt ? formatGmtLocal(session.loginAt) : '—' }}</span></div>
        <div><span class="security-k">登录过期时间</span><span>{{ session?.expiresAt ? formatGmtLocal(session.expiresAt) : '—' }}</span></div>
        <div><span class="security-k">会话版本</span><span>{{ session?.sessionVersion ?? user?.sessionVersion ?? '—' }}</span></div>
        <div><span class="security-k">用户 ID</span><span>{{ user?.userId || '—' }}</span></div>
      </div>

      <div class="profile-divider"></div>

      <div class="card-title">退出登录</div>
      <div class="security-desc" style="margin-bottom: 10px">退出后需重新通过飞书授权登录，当前标签页的二次验证令牌同时失效。</div>
      <button class="btn btn-danger-ghost" :disabled="loggingOut" @click="onLogout">
        {{ loggingOut ? '退出中…' : '退出登录' }}
      </button>
    </div>
  </section>
</template>
