<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { api } from '../api/http'
import { toast } from '../composables/useToast'
import { useReauth } from '../composables/useReauth'
import { useI18n } from '../composables/useI18n'
import { useUser } from '../composables/useUser'
import { PERM } from '../composables/useShell'
import { roleLabel } from '../utils/labels'
import AdminReauthBar from '../components/AdminReauthBar.vue'
import AdminRolesPanel from './console/AdminRolesPanel.vue'

const props = withDefaults(defineProps<{ scope?: 'admin' | 'tenant' }>(), { scope: 'admin' })

interface Dept { deptId: string; name: string; parentId?: string | null; sort?: number; memberCount?: number }
interface Role { roleId?: string; code: string; name: string }
interface AdminUser {
  userId: string
  name: string
  email?: string
  deptName?: string
  roleCodes: string[]
  status: string
  sessionVersion?: number
  createdAt: string
}
interface ProvisionRequest {
  requestId: string
  name: string
  openIdMasked: string
  unionIdMasked?: string
  emailMasked: string
  tenantKey: string
  requestedAt: string
  requestCount: number
  expireAt: string
}
interface RoleDialogState {
  user: AdminUser
  roleIds: string[]
  saving: boolean
}
interface DeptDialogState {
  mode: 'create' | 'rename'
  deptId?: string
  name: string
  parentId?: string
  saving: boolean
}
interface RoleUpdateResult {
  userId: string
  roleCodes: string[]
  sessionVersion: number
}

type Tab = 'requests' | 'manual' | 'directory' | 'departments' | 'roles'

const route = useRoute()
const { t } = useI18n()
const { user: viewer, hasPermission } = useUser()
const { verify, reset: resetReauth } = useReauth()

const isTenantScope = computed(() => props.scope === 'tenant')
const canRead = computed(() => hasPermission(PERM.userRead))
const canWrite = computed(() => hasPermission(PERM.userWrite))
const canRoleManage = computed(() => !isTenantScope.value && hasPermission(PERM.roleManage))
/** 与后端 AdminUserServiceImpl 角色授予矩阵保持一致：
 *  平台管理员可授予全部角色；管理者可授予 员工/部门主管/管理者/安全审计员；部门主管仅可授予员工。 */
const EXECUTIVE_GRANTABLE_ROLES = ['EMPLOYEE', 'DEPT_MANAGER', 'EXECUTIVE', 'SECURITY_AUDITOR']
const DEPT_MANAGER_GRANTABLE_ROLES = ['EMPLOYEE']
const viewerRoles = computed<string[]>(() => viewer.value?.roles || [])
const viewerIsPlatformAdmin = computed(() => viewerRoles.value.includes('PLATFORM_ADMIN'))
/** 部门主管且不具备管理者/平台管理员更高角色：仅可查看/调整本部门员工成员，不展示待开通申请与手工开通 */
const viewerIsDeptManagerOnly = computed(
  () =>
    viewerRoles.value.includes('DEPT_MANAGER') &&
    !viewerRoles.value.includes('EXECUTIVE') &&
    !viewerRoles.value.includes('PLATFORM_ADMIN'),
)
/** 部门最小维护（新建/改名）：需要 admin:user:write，且部门主管仅能管理本部门成员，不允许维护部门 */
const canManageDepts = computed(() => canWrite.value && !viewerIsDeptManagerOnly.value)
/** 当前登录人可授予的角色编码集合；null 表示平台管理员（可授予全部角色） */
const grantableRoleCodes = computed<Set<string> | null>(() => {
  if (viewerIsPlatformAdmin.value) return null
  const codes = new Set<string>()
  if (viewerRoles.value.includes('EXECUTIVE')) EXECUTIVE_GRANTABLE_ROLES.forEach((c) => codes.add(c))
  if (viewerRoles.value.includes('DEPT_MANAGER')) DEPT_MANAGER_GRANTABLE_ROLES.forEach((c) => codes.add(c))
  return codes
})
function canGrantRole(code: string): boolean {
  const grantable = grantableRoleCodes.value
  return grantable === null || grantable.has(String(code || '').toUpperCase())
}
/** 页面上只展示当前登录人可授予的角色选项 */
const assignableRoles = computed(() => roles.value.filter((r) => canGrantRole(r.code)))
const showReauth = computed(() => canWrite.value || canRoleManage.value)

const tabs = computed<Array<{ key: Tab; label: string }>>(() => {
  const list: Array<{ key: Tab; label: string }> = []
  if ((canRead.value || canWrite.value) && !viewerIsDeptManagerOnly.value) {
    list.push({ key: 'requests', label: t('admin.tabRequests', { count: requests.value.length }) })
  }
  if (canWrite.value && !viewerIsDeptManagerOnly.value) list.push({ key: 'manual', label: t('admin.tabManual') })
  if (canRead.value || canWrite.value) list.push({ key: 'directory', label: t('admin.tabDirectory') })
  if (canManageDepts.value) list.push({ key: 'departments', label: t('admin.tabDepartments') })
  if (canRoleManage.value) list.push({ key: 'roles', label: t('admin.tabRoles') })
  return list
})

const activeTab = ref<Tab>('requests')
const viewTab = computed<Tab>(() => {
  const list = tabs.value
  if (list.some((x) => x.key === activeTab.value)) return activeTab.value
  if (list.some((x) => x.key === 'directory')) return 'directory'
  return list[0]?.key || 'directory'
})

function switchTab(key: Tab) {
  activeTab.value = key
  if (key === 'requests') void loadRequests()
  if (key === 'directory') void loadUsers()
  if (key === 'departments') void loadDepartments()
}

const form = ref({
  name: '',
  openId: '',
  unionId: '',
  email: '',
  deptId: '',
  roleIds: [] as string[],
})
const departments = ref<Dept[]>([])
const roles = ref<Role[]>([])
const users = ref<AdminUser[]>([])
const requests = ref<ProvisionRequest[]>([])
const submitting = ref(false)
const approving = ref('')
const lastResult = ref<AdminUser | null>(null)
const roleDialog = ref<RoleDialogState | null>(null)
const deptDialog = ref<DeptDialogState | null>(null)

function roleIdOf(role: Role): string {
  return role.roleId || ''
}

function roleOptionLocked(role: Role): boolean {
  return !roleIdOf(role) || !canGrantRole(role.code)
}

function canAdjustUser(u: AdminUser): boolean {
  if (!canWrite.value) return false
  const grantable = grantableRoleCodes.value
  if (grantable === null) return true
  // 与后端 requireCanManageTarget 一致：目标已有角色须全部在当前登录人可授予范围内
  return (u.roleCodes || []).every((c) => grantable.has(String(c || '').toUpperCase()))
}

function adjustLockedReason(u: AdminUser): string {
  if (!canWrite.value) return t('admin.noWritePermission')
  const codes = u.roleCodes || []
  if (!viewerIsPlatformAdmin.value && codes.includes('PLATFORM_ADMIN')) {
    return t('admin.platformAccountLocked')
  }
  if (!canAdjustUser(u)) return t('admin.roleOutOfScopeLocked')
  return ''
}

async function loadMeta() {
  // 部门与角色目录相互独立：任一接口失败（如部门 500）都不能把另一份数据一起丢掉，
  // 否则「调整角色」弹窗会误报「未加载到角色目录」。
  const [deptsRes, rolesRes] = await Promise.allSettled([
    api.get('/admin/departments'),
    api.get('/admin/roles'),
  ])
  if (deptsRes.status === 'fulfilled') {
    departments.value = deptsRes.value || []
  }
  if (rolesRes.status === 'fulfilled') {
    roles.value = rolesRes.value || []
    if (!form.value.roleIds.length) {
      // 后端 POST /api/admin/users 的 roleIds 要求数字角色 ID，缺省仅选 EMPLOYEE 对应的 roleId
      const employee = roles.value.find((r) => r.code === 'EMPLOYEE' && roleIdOf(r))
      form.value.roleIds = employee ? [roleIdOf(employee)] : []
    }
  }
}

async function loadUsers() {
  try {
    const page = await api.get('/admin/users', { pageSize: 50 })
    users.value = page?.list || []
  } catch {
    /* 拦截器已提示 */
  }
}

async function loadDepartments() {
  try {
    departments.value = (await api.get('/admin/departments')) || []
  } catch {
    /* 拦截器已提示 */
  }
}

function openCreateDept() {
  if (!canManageDepts.value) return
  deptDialog.value = { mode: 'create', name: '', parentId: '', saving: false }
}

function openRenameDept(d: Dept) {
  if (!canManageDepts.value) return
  deptDialog.value = { mode: 'rename', deptId: d.deptId, name: d.name, saving: false }
}

/** 15.2 部门最小维护：POST /api/admin/departments、PUT /api/admin/departments/{deptId} */
async function submitDept() {
  const dlg = deptDialog.value
  if (!dlg || dlg.saving) return
  const name = dlg.name.trim()
  if (!name) {
    toast(t('admin.deptNameRequired'))
    return
  }
  if (name.length > 64) {
    toast(t('admin.deptNameTooLong'))
    return
  }
  dlg.saving = true
  try {
    if (dlg.mode === 'create') {
      const body: Record<string, unknown> = { name }
      if (dlg.parentId) body.parentId = dlg.parentId
      await api.post('/admin/departments', body, true)
      toast(t('admin.deptCreated', { name }))
    } else {
      await api.put(`/admin/departments/${encodeURIComponent(dlg.deptId || '')}`, { name }, true)
      toast(t('admin.deptRenamed', { name }))
    }
    deptDialog.value = null
    await Promise.all([loadDepartments(), loadUsers()])
  } catch {
    /* 拦截器已提示 */
  } finally {
    dlg.saving = false
  }
}

async function loadRequests() {
  try {
    requests.value = (await api.get('/admin/provision_requests')) || []
  } catch {
    /* 拦截器已提示 */
  }
}

function toggleRole(roleId: string) {
  const list = form.value.roleIds
  const idx = list.indexOf(roleId)
  if (idx >= 0) list.splice(idx, 1)
  else list.push(roleId)
}

/** 取得可用的二次验证令牌；取消/弹窗被拦截等失败给出提示并返回 null */
async function ensureToken(): Promise<string | null> {
  try {
    return await verify()
  } catch (e: any) {
    toast(e?.message || t('reauth.incomplete'))
    return null
  }
}

async function approve(req: ProvisionRequest) {
  if (!canWrite.value) return
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  approving.value = req.requestId
  try {
    const created = await api.post(
      `/admin/provision_requests/${encodeURIComponent(req.requestId)}/approve`,
      {},
      true,
      { 'X-Reauth-Token': reauthToken },
    )
    toast(t('admin.approved', { name: created?.name || req.name }))
    await Promise.all([loadRequests(), loadUsers()])
  } catch {
    /* 拦截器已提示 */
  } finally {
    approving.value = ''
    // 令牌一次性消费：无论操作是否成功，服务端都已消费，前端同步清除
    resetReauth()
  }
}

async function submit() {
  if (!canWrite.value) return
  if (!form.value.name.trim() || !form.value.openId.trim()) {
    toast(t('admin.nameOpenIdRequired'))
    return
  }
  if (!form.value.roleIds.length) {
    toast(t('admin.roleRequired'))
    return
  }
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  submitting.value = true
  lastResult.value = null
  try {
    const body = {
      name: form.value.name.trim(),
      openId: form.value.openId.trim(),
      unionId: form.value.unionId.trim() || undefined,
      email: form.value.email.trim() || undefined,
      deptId: form.value.deptId || undefined,
      roleIds: form.value.roleIds,
    }
    const created = await api.post('/admin/users', body, true, {
      'X-Reauth-Token': reauthToken,
    })
    lastResult.value = created
    toast(t('admin.provisioned', { name: created?.name || form.value.name }))
    form.value.name = ''
    form.value.openId = ''
    form.value.unionId = ''
    form.value.email = ''
    await loadUsers()
  } catch {
    /* 拦截器已提示 */
  } finally {
    submitting.value = false
    resetReauth()
  }
}

function openRoleDialog(u: AdminUser) {
  if (!canAdjustUser(u)) {
    toast(adjustLockedReason(u) || t('admin.noWritePermission'))
    return
  }
  const selected = roles.value
    .filter((r) => roleIdOf(r) && (u.roleCodes || []).includes(r.code))
    .map((r) => roleIdOf(r))
  roleDialog.value = { user: u, roleIds: selected, saving: false }
}

function toggleDialogRole(role: Role) {
  const dlg = roleDialog.value
  if (!dlg || roleOptionLocked(role)) return
  const roleId = roleIdOf(role)
  const idx = dlg.roleIds.indexOf(roleId)
  if (idx >= 0) dlg.roleIds.splice(idx, 1)
  else dlg.roleIds.push(roleId)
}

async function submitRoles() {
  const dlg = roleDialog.value
  if (!dlg) return
  if (!dlg.roleIds.length) {
    toast(t('admin.keepOneRole'))
    return
  }
  if (dlg.user.sessionVersion === undefined) {
    toast(t('admin.missingSessionVersion'))
    return
  }
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  dlg.saving = true
  try {
    const res = await api.put<RoleUpdateResult>(
      `/admin/users/${encodeURIComponent(dlg.user.userId)}/roles`,
      { roleIds: dlg.roleIds, version: dlg.user.sessionVersion },
      true,
      { 'X-Reauth-Token': reauthToken },
    )
    const codes =
      res?.roleCodes ||
      roles.value.filter((r) => roleIdOf(r) && dlg.roleIds.includes(roleIdOf(r))).map((r) => r.code)
    const target = users.value.find((x) => x.userId === dlg.user.userId)
    if (target) {
      target.roleCodes = codes
      if (res?.sessionVersion !== undefined) target.sessionVersion = res.sessionVersion
    }
    toast(t('admin.rolesUpdated', { name: dlg.user.name }))
    roleDialog.value = null
  } catch {
    /* 拦截器已提示 */
  } finally {
    dlg.saving = false
    resetReauth()
  }
}

onMounted(() => {
  // 支持 ?tab=requests|manual|directory|roles 直达页签（无权限的页签会被忽略）
  const wanted = String(route.query.tab || '') as Tab
  if (wanted && tabs.value.some((x) => x.key === wanted)) activeTab.value = wanted
  else activeTab.value = canWrite.value && !viewerIsDeptManagerOnly.value ? 'requests' : 'directory'
  void loadMeta()
  if (canRead.value || canWrite.value) {
    void loadUsers()
    void loadRequests()
  }
})
</script>

<template>
  <div class="adm-page">
    <div class="card adm-card">
      <div class="adm-head">
        <div>
          <div class="adm-title">{{ isTenantScope ? t('console.teamUsers') : t('console.users') }}</div>
          <div class="adm-sub" v-html="isTenantScope ? t('admin.tenantScopeNote') : t('admin.introHtml')"></div>
        </div>
      </div>
    </div>

    <div class="card adm-card">
      <div class="adm-tabs">
        <button
          v-for="tb in tabs"
          :key="tb.key"
          type="button"
          class="adm-tab"
          :class="{ active: viewTab === tb.key }"
          @click="switchTab(tb.key)"
        >
          {{ tb.label }}
        </button>
      </div>

      <!-- 二次验证条：高危操作自动携带 X-Reauth-Token -->
      <AdminReauthBar v-if="showReauth" />
      <div v-if="!canWrite && viewTab !== 'roles'" class="adm-banner" style="margin-bottom: 12px">
        {{ t('admin.noWritePermission') }}
      </div>

      <!-- 待开通申请：扫码认领 + 一键批准 -->
      <div v-if="viewTab === 'requests'">
        <div class="adm-toolbar">
          <div class="adm-toolbar-spacer"></div>
          <button type="button" class="btn btn-ghost btn-sm" @click="loadRequests">{{ t('admin.refreshRequests') }}</button>
        </div>
        <div v-if="requests.length" class="adm-table-wrap">
          <table style="width: 100%; border-collapse: collapse">
            <thead>
              <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
                <th>{{ t('admin.thName') }}</th>
                <th>{{ t('admin.thOpenId') }}</th>
                <th>{{ t('admin.thEmail') }}</th>
                <th>{{ t('admin.thScanCount') }}</th>
                <th>{{ t('admin.thLastRequest') }}</th>
                <th>{{ t('admin.thActions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="r in requests" :key="r.requestId" style="border-bottom: 1px solid var(--line-muted)">
                <td>{{ r.name || t('admin.nameMissing') }}</td>
                <td class="cell-mono">{{ r.openIdMasked }}</td>
                <td>{{ r.emailMasked || '—' }}</td>
                <td>{{ r.requestCount }}</td>
                <td class="cell-nowrap">{{ r.requestedAt }}</td>
                <td class="cell-nowrap">
                  <button
                    v-if="canWrite"
                    type="button"
                    class="btn btn-primary btn-sm"
                    :disabled="!!approving"
                    @click="approve(r)"
                  >
                    {{ approving === r.requestId ? t('admin.approving') : t('admin.approveBtn') }}
                  </button>
                  <span v-else class="adm-hint">—</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-else class="adm-empty" style="line-height: 1.7">{{ t('admin.emptyRequests') }}</div>
      </div>

      <!-- 手工开通（兜底） -->
      <div v-else-if="viewTab === 'manual' && canWrite">
        <div class="form-row">
          <div class="form-item">
            <label>{{ t('admin.thName') }} *</label>
            <input v-model="form.name" :placeholder="t('admin.namePh')" />
          </div>
          <div class="form-item">
            <label>{{ t('admin.openIdLabel') }} *</label>
            <input v-model="form.openId" :placeholder="t('admin.openIdPh')" />
          </div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>{{ t('admin.unionIdLabel') }}</label>
            <input v-model="form.unionId" :placeholder="t('admin.unionIdPh')" />
          </div>
          <div class="form-item">
            <label>{{ t('admin.emailLabel') }}</label>
            <input v-model="form.email" :placeholder="t('admin.emailPh')" />
          </div>
          <div class="form-item">
            <label>{{ t('admin.deptLabel') }}</label>
            <select v-model="form.deptId">
              <option value="">{{ t('admin.noDept') }}</option>
              <option v-for="d in departments" :key="d.deptId" :value="d.deptId">{{ d.name }}</option>
            </select>
          </div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>{{ t('admin.roleLabel') }}</label>
            <div class="adm-check-grid">
              <label
                v-for="r in assignableRoles"
                :key="r.code"
                class="adm-check"
                :title="roleOptionLocked(r) && r.code === 'PLATFORM_ADMIN' ? t('admin.rolePlatformLocked') : ''"
              >
                <input
                  type="checkbox"
                  :checked="!!roleIdOf(r) && form.roleIds.includes(roleIdOf(r))"
                  :disabled="roleOptionLocked(r)"
                  @change="toggleRole(roleIdOf(r))"
                />
                {{ r.name || r.code }}
              </label>
              <span v-if="!roles.length" class="adm-hint">{{ t('admin.rolesNotLoaded') }}</span>
            </div>
          </div>
        </div>
        <div class="adm-actions">
          <button type="button" class="btn btn-primary" :disabled="submitting" @click="submit">
            {{ submitting ? t('admin.submitting') : t('admin.submitBtn') }}
          </button>
          <span v-if="lastResult" class="tag tag-green">
            {{ t('admin.provisionedTag', { userId: lastResult.userId, roles: (lastResult.roleCodes || []).join(', ') }) }}
          </span>
        </div>
      </div>

      <!-- 本租户成员目录 -->
      <div v-else-if="viewTab === 'directory'">
        <div class="adm-toolbar">
          <div class="adm-toolbar-spacer"></div>
          <button type="button" class="btn btn-ghost btn-sm" @click="loadUsers">{{ t('admin.refresh') }}</button>
        </div>
        <div v-if="users.length" class="adm-table-wrap">
          <table style="width: 100%; border-collapse: collapse">
            <thead>
              <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
                <th>{{ t('admin.thName') }}</th>
                <th>userId</th>
                <th>{{ t('admin.thEmailCol') }}</th>
                <th>{{ t('admin.thDept') }}</th>
                <th>{{ t('admin.thRoles') }}</th>
                <th>{{ t('admin.thStatus') }}</th>
                <th>{{ t('admin.thActions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="u in users" :key="u.userId" style="border-bottom: 1px solid var(--line-muted)">
                <td class="cell-nowrap">{{ u.name }}</td>
                <td class="cell-mono">{{ u.userId }}</td>
                <td>{{ u.email || '—' }}</td>
                <td class="cell-nowrap">{{ u.deptName || '—' }}</td>
                <td>
                  <span v-for="c in u.roleCodes" :key="c" class="tag tag-blue" style="margin: 1px 4px 1px 0" :title="c">
                    {{ roleLabel(c) }}
                  </span>
                </td>
                <td class="cell-nowrap">
                  <span class="tag" :class="u.status === 'ACTIVE' ? 'tag-green' : 'tag-gray'">{{ u.status }}</span>
                </td>
                <td class="cell-nowrap">
                  <button
                    type="button"
                    class="btn btn-ghost btn-sm"
                    :disabled="!canAdjustUser(u)"
                    :title="adjustLockedReason(u)"
                    @click="openRoleDialog(u)"
                  >{{ t('admin.adjustRole') }}</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-else class="adm-empty">{{ t('admin.emptyUsers') }}</div>
      </div>

      <!-- 部门管理（最小维护：新建 / 改名；不提供删除与层级树） -->
      <div v-else-if="viewTab === 'departments'">
        <div class="adm-toolbar">
          <button type="button" class="btn btn-primary btn-sm" @click="openCreateDept">{{ t('admin.deptNewBtn') }}</button>
          <div class="adm-toolbar-spacer"></div>
          <button type="button" class="btn btn-ghost btn-sm" @click="loadDepartments">{{ t('admin.refresh') }}</button>
        </div>
        <div v-if="departments.length" class="adm-table-wrap">
          <table style="width: 100%; border-collapse: collapse">
            <thead>
              <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
                <th>{{ t('admin.thDeptName') }}</th>
                <th>{{ t('admin.thMemberCount') }}</th>
                <th>{{ t('admin.thActions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="d in departments" :key="d.deptId" style="border-bottom: 1px solid var(--line-muted)">
                <td>{{ d.name }}</td>
                <td>{{ d.memberCount ?? '—' }}</td>
                <td class="cell-nowrap">
                  <button type="button" class="btn btn-ghost btn-sm" @click="openRenameDept(d)">
                    {{ t('admin.deptRenameBtn') }}
                  </button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-else class="adm-empty">{{ t('admin.emptyDepartments') }}</div>
      </div>

      <!-- 角色管理（仅平台管理后台 + admin:role:manage） -->
      <AdminRolesPanel v-else-if="viewTab === 'roles'" />
    </div>

    <!-- 调整角色弹窗：PUT /api/admin/users/{userId}/roles（⚠二次验证 + 幂等 + sessionVersion 乐观锁） -->
    <div v-if="roleDialog" class="modal-mask" @click.self="roleDialog = null">
      <div class="modal-card" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('admin.adjustRole') }} · {{ roleDialog.user.name }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="roleDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="adm-hint" style="line-height: 1.7" v-html="t('admin.roleDialogHintHtml', { userId: roleDialog.user.userId, version: roleDialog.user.sessionVersion ?? '—' })"></div>
          <div class="adm-check-grid">
            <label
              v-for="r in assignableRoles"
              :key="r.code"
              class="adm-check"
              :title="roleOptionLocked(r) && r.code === 'PLATFORM_ADMIN' ? t('admin.rolePlatformLocked') : ''"
            >
              <input
                type="checkbox"
                :checked="!!roleIdOf(r) && roleDialog.roleIds.includes(roleIdOf(r))"
                :disabled="roleOptionLocked(r)"
                @change="toggleDialogRole(r)"
              />
              {{ r.name || r.code }} <span class="adm-hint">{{ t('admin.roleCodeWrap', { code: r.code }) }}</span>
            </label>
            <span v-if="!roles.length" class="adm-hint">{{ t('admin.rolesNotLoaded') }}</span>
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="roleDialog.saving" @click="roleDialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="roleDialog.saving" @click="submitRoles">
            {{ roleDialog.saving ? t('common.saving') : t('admin.saveRoles') }}
          </button>
        </div>
      </div>
    </div>
    <!-- 新建/重命名部门弹窗：POST /api/admin/departments、PUT /api/admin/departments/{deptId} -->
    <div v-if="deptDialog" class="modal-mask" @click.self="deptDialog = null">
      <div class="modal-card" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">
            {{ deptDialog.mode === 'create' ? t('admin.deptNewTitle') : t('admin.deptRenameTitle') }}
          </div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="deptDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="form-item">
            <label>{{ t('admin.thDeptName') }} *</label>
            <input
              v-model="deptDialog.name"
              maxlength="64"
              :placeholder="t('admin.deptNamePh')"
              @keyup.enter="submitDept"
            />
          </div>
          <div v-if="deptDialog.mode === 'create'" class="form-item" style="margin-top: 12px">
            <label>{{ t('admin.deptParentLabel') }}</label>
            <select v-model="deptDialog.parentId">
              <option value="">{{ t('admin.deptParentNone') }}</option>
              <option v-for="d in departments" :key="d.deptId" :value="d.deptId">{{ d.name }}</option>
            </select>
          </div>
          <div class="adm-hint" style="margin-top: 8px">{{ t('admin.deptDialogHint') }}</div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="deptDialog.saving" @click="deptDialog = null">
            {{ t('common.cancel') }}
          </button>
          <button type="button" class="btn btn-primary" :disabled="deptDialog.saving" @click="submitDept">
            {{ deptDialog.saving ? t('common.saving') : t('admin.deptSave') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
