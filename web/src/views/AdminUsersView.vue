<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api/http'
import { toast } from '../composables/useToast'
import { useReauth } from '../composables/useReauth'
import { t } from '../i18n'

interface Dept { deptId: string; name: string }
interface Role { roleId?: string; code: string; name: string }
interface AdminUser {
  userId: string
  name: string
  email: string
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
interface RoleUpdateResult {
  userId: string
  roleCodes: string[]
  sessionVersion: number
}

type Tab = 'requests' | 'manual' | 'directory'
const activeTab = ref<Tab>('requests')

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

const { verified, remainingText, verifying, verify, reset: resetReauth } = useReauth()

function roleIdOf(role: Role): string {
  return role.roleId || ''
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

/** 取得可用的二次验证令牌；取消/弹窗被拦截等失败给出中文提示并返回 null */
async function ensureToken(): Promise<string | null> {
  try {
    return await verify()
  } catch (e: any) {
    toast(e?.message || t('reauth.incomplete'))
    return null
  }
}

async function onVerify() {
  try {
    await verify()
    toast(t('admin.verifySuccess'))
  } catch (e: any) {
    toast(e?.message || t('reauth.incomplete'))
  }
}

async function approve(req: ProvisionRequest) {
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
  const selected = roles.value
    .filter((r) => roleIdOf(r) && (u.roleCodes || []).includes(r.code))
    .map((r) => roleIdOf(r))
  roleDialog.value = { user: u, roleIds: selected, saving: false }
}

function toggleDialogRole(roleId: string) {
  const dlg = roleDialog.value
  if (!dlg) return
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
  void loadMeta()
  void loadUsers()
  void loadRequests()
})
</script>

<template>
  <div class="grid" style="gap: 18px">
    <div class="card card-pad">
      <div class="card-title">{{ t('admin.title') }}</div>
      <div class="empty-hint" style="margin-bottom: 14px; line-height: 1.7" v-html="t('admin.introHtml')"></div>

      <!-- 二次验证：弹窗飞书授权一次性换取，高危操作自动携带 X-Reauth-Token -->
      <div class="reauth-bar">
        <span v-if="verified" class="tag tag-green">{{ t('admin.reauthValid', { time: remainingText }) }}</span>
        <span v-else class="tag tag-gray">{{ t('admin.reauthNotDone') }}</span>
        <button
          type="button"
          class="btn btn-sm"
          :class="verified ? 'btn-ghost' : 'btn-primary'"
          :disabled="verifying"
          @click="onVerify"
        >
          {{ verifying ? t('reauth.waitingAuth') : verified ? t('admin.reverify') : t('admin.verifyBtn') }}
        </button>
        <span class="empty-hint" style="flex: 1; min-width: 220px; line-height: 1.6">
          {{ t('admin.reauthHint') }}
        </span>
      </div>

      <div style="display: flex; gap: 8px; border-bottom: 1px solid var(--border); margin-bottom: 16px">
        <button
          type="button"
          class="btn btn-sm"
          :class="activeTab === 'requests' ? 'btn-primary' : 'btn-ghost'"
          @click="activeTab = 'requests'; loadRequests()"
        >
          {{ t('admin.tabRequests', { count: requests.length }) }}
        </button>
        <button
          type="button"
          class="btn btn-sm"
          :class="activeTab === 'manual' ? 'btn-primary' : 'btn-ghost'"
          @click="activeTab = 'manual'"
        >
          {{ t('admin.tabManual') }}
        </button>
        <button
          type="button"
          class="btn btn-sm"
          :class="activeTab === 'directory' ? 'btn-primary' : 'btn-ghost'"
          @click="activeTab = 'directory'; loadUsers()"
        >
          {{ t('admin.tabDirectory') }}
        </button>
      </div>

      <!-- 待开通申请：扫码认领 + 一键批准 -->
      <div v-if="activeTab === 'requests'">
        <div class="flex-row" style="justify-content: flex-end; margin-bottom: 12px">
          <button class="btn btn-ghost btn-sm" @click="loadRequests">{{ t('admin.refreshRequests') }}</button>
        </div>
        <table v-if="requests.length" style="width: 100%; border-collapse: collapse; font-size:calc(13px * var(--fs, 1))">
          <thead>
            <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
              <th style="padding: 8px 6px">{{ t('admin.thName') }}</th>
              <th style="padding: 8px 6px">{{ t('admin.thOpenId') }}</th>
              <th style="padding: 8px 6px">{{ t('admin.thEmail') }}</th>
              <th style="padding: 8px 6px">{{ t('admin.thScanCount') }}</th>
              <th style="padding: 8px 6px">{{ t('admin.thLastRequest') }}</th>
              <th style="padding: 8px 6px">{{ t('admin.thActions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in requests" :key="r.requestId" style="border-bottom: 1px solid #f3f4f6">
              <td style="padding: 9px 6px">{{ r.name || t('admin.nameMissing') }}</td>
              <td style="padding: 9px 6px; font-family: monospace">{{ r.openIdMasked }}</td>
              <td style="padding: 9px 6px">{{ r.emailMasked || '—' }}</td>
              <td style="padding: 9px 6px">{{ r.requestCount }}</td>
              <td style="padding: 9px 6px">{{ r.requestedAt }}</td>
              <td style="padding: 9px 6px">
                <button class="btn btn-primary btn-sm" :disabled="!!approving || verifying" @click="approve(r)">
                  {{ approving === r.requestId ? t('admin.approving') : t('admin.approveBtn') }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
        <div v-else class="empty-hint" style="line-height: 1.7">
          {{ t('admin.emptyRequests') }}
        </div>
      </div>

      <!-- 手工开通（兜底） -->
      <div v-else-if="activeTab === 'manual'">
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
            <div class="role-grid">
              <label v-for="r in roles" :key="r.code" class="role-option">
                <input
                  type="checkbox"
                  :checked="!!roleIdOf(r) && form.roleIds.includes(roleIdOf(r))"
                  :disabled="!roleIdOf(r)"
                  style="width: auto; height: auto"
                  @change="toggleRole(roleIdOf(r))"
                />
                {{ r.name || r.code }}
              </label>
              <span v-if="!roles.length" class="empty-hint">{{ t('admin.rolesNotLoaded') }}</span>
            </div>
          </div>
        </div>
        <div style="display: flex; align-items: center; gap: 12px">
          <button class="btn btn-primary" :disabled="submitting || verifying" @click="submit">
            {{ submitting ? t('admin.submitting') : t('admin.submitBtn') }}
          </button>
          <span v-if="lastResult" class="tag tag-green">
            {{ t('admin.provisionedTag', { userId: lastResult.userId, roles: (lastResult.roleCodes || []).join(', ') }) }}
          </span>
        </div>
      </div>

      <!-- 本租户成员目录 -->
      <div v-else>
        <div class="flex-row" style="justify-content: space-between; align-items: center; margin-bottom: 12px">
          <div class="card-title" style="margin: 0">{{ t('admin.tabDirectory') }}</div>
          <button class="btn btn-ghost btn-sm" @click="loadUsers">{{ t('admin.refresh') }}</button>
        </div>
        <table v-if="users.length" style="width: 100%; border-collapse: collapse; font-size:calc(13px * var(--fs, 1))">
          <thead>
            <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
              <th style="padding: 8px 6px">{{ t('admin.thName') }}</th>
              <th style="padding: 8px 6px">userId</th>
              <th style="padding: 8px 6px">{{ t('admin.thDept') }}</th>
              <th style="padding: 8px 6px">{{ t('admin.thRoles') }}</th>
              <th style="padding: 8px 6px">{{ t('admin.thStatus') }}</th>
              <th style="padding: 8px 6px">{{ t('admin.thActions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="u in users" :key="u.userId" style="border-bottom: 1px solid #f3f4f6">
              <td style="padding: 9px 6px">{{ u.name }}</td>
              <td style="padding: 9px 6px; font-family: monospace">{{ u.userId }}</td>
              <td style="padding: 9px 6px">{{ u.deptName || '—' }}</td>
              <td style="padding: 9px 6px">
                <span v-for="c in u.roleCodes" :key="c" class="tag tag-blue" style="margin-right: 4px">{{ c }}</span>
              </td>
              <td style="padding: 9px 6px">
                <span class="tag" :class="u.status === 'ACTIVE' ? 'tag-green' : 'tag-gray'">{{ u.status }}</span>
              </td>
              <td style="padding: 9px 6px">
                <button class="btn btn-ghost btn-sm" :disabled="verifying" @click="openRoleDialog(u)">{{ t('admin.adjustRole') }}</button>
              </td>
            </tr>
          </tbody>
        </table>
        <div v-else class="empty-hint">{{ t('admin.emptyUsers') }}</div>
      </div>
    </div>

    <!-- 调整角色弹窗：PUT /api/admin/users/{userId}/roles（⚠二次验证 + 幂等 + sessionVersion 乐观锁） -->
    <div v-if="roleDialog" class="modal-mask" @click.self="roleDialog = null">
      <div class="card card-pad modal-card">
        <div class="card-title" style="margin-bottom: 6px">{{ t('admin.adjustRole') }} · {{ roleDialog.user.name }}</div>
        <div class="empty-hint" style="margin-bottom: 14px; line-height: 1.7" v-html="t('admin.roleDialogHintHtml', { userId: roleDialog.user.userId, version: roleDialog.user.sessionVersion ?? '—' })"></div>
        <div class="role-grid" style="margin-bottom: 18px">
          <label v-for="r in roles" :key="r.code" class="role-option">
            <input
              type="checkbox"
              :checked="!!roleIdOf(r) && roleDialog.roleIds.includes(roleIdOf(r))"
              :disabled="!roleIdOf(r)"
              style="width: auto; height: auto"
              @change="toggleDialogRole(roleIdOf(r))"
            />
            {{ r.name || r.code }} <span class="empty-hint">{{ t('admin.roleCodeWrap', { code: r.code }) }}</span>
          </label>
          <span v-if="!roles.length" class="empty-hint">{{ t('admin.rolesNotLoaded') }}</span>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end">
          <button class="btn btn-ghost" :disabled="roleDialog.saving" @click="roleDialog = null">{{ t('common.cancel') }}</button>
          <button class="btn btn-primary" :disabled="roleDialog.saving || verifying" @click="submitRoles">
            {{ roleDialog.saving ? t('common.saving') : t('admin.saveRoles') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.reauth-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  padding: 10px 12px;
  margin-bottom: 16px;
  border: 1px dashed var(--border);
  border-radius: 8px;
  background: #fafafa;
}
.role-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  padding-top: 6px;
}
.role-option {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin: 0;
  font-size:calc(13px * var(--fs, 1));
}
.modal-mask {
  position: fixed;
  inset: 0;
  background: rgba(15, 23, 42, 0.45);
  display: flex;
  align-items: center;
  justify-content: center;
  z-index: 2000;
  padding: 20px;
}
.modal-card {
  width: 520px;
  max-width: 100%;
  max-height: 85vh;
  overflow: auto;
}
</style>
