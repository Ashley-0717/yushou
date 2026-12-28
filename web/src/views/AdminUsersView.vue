<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api/http'
import { toast } from '../composables/useToast'
import { useReauth } from '../composables/useReauth'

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
    toast(e?.message || '二次验证未完成')
    return null
  }
}

async function onVerify() {
  try {
    await verify()
    toast('二次验证成功，令牌一次性使用（5 分钟内有效）')
  } catch (e: any) {
    toast(e?.message || '二次验证未完成')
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
    toast(`已批准开通：${created?.name || req.name}`)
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
    toast('请填写姓名与真实飞书 openId')
    return
  }
  if (!form.value.roleIds.length) {
    toast('请至少选择一个角色（缺省为 EMPLOYEE）')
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
    toast(`成员已开通：${created?.name || form.value.name}`)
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
    toast('至少保留一个角色')
    return
  }
  if (dlg.user.sessionVersion === undefined) {
    toast('成员数据缺少会话版本，请刷新列表后重试')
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
    toast(`已更新 ${dlg.user.name} 的角色；该成员旧登录会话已失效，需重新登录`)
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
      <div class="card-title">成员开通与身份绑定</div>
      <div class="empty-hint" style="margin-bottom: 14px; line-height: 1.7">
        生产不开自动建档。<strong>首选「待开通申请」</strong>：让员工在登录页点击「飞书账号登录」授权一次，
        平台自动暂存真实 <code>openId</code>，管理员核对后一键批准即可，<strong>无需翻日志抄 <code>openId</code></strong>。
        手工开通仅用于员工无法完成扫码授权的兜底场景。缺省仅赋 <code>EMPLOYEE</code>（仅本人数据）。
      </div>

      <!-- 二次验证：弹窗飞书授权一次性换取，高危操作自动携带 X-Reauth-Token -->
      <div class="reauth-bar">
        <span v-if="verified" class="tag tag-green">二次验证有效 · 剩余 {{ remainingText }}</span>
        <span v-else class="tag tag-gray">未完成二次验证</span>
        <button
          type="button"
          class="btn btn-sm"
          :class="verified ? 'btn-ghost' : 'btn-primary'"
          :disabled="verifying"
          @click="onVerify"
        >
          {{ verifying ? '等待飞书授权…' : verified ? '重新验证' : '二次验证（飞书授权）' }}
        </button>
        <span class="empty-hint" style="flex: 1; min-width: 220px; line-height: 1.6">
          高危操作（批准开通 / 手工开通 / 调整角色）需先完成一次飞书授权；令牌一次性使用、5 分钟内有效，每次操作后自动失效。
        </span>
      </div>

      <div style="display: flex; gap: 8px; border-bottom: 1px solid var(--border); margin-bottom: 16px">
        <button
          type="button"
          class="btn btn-sm"
          :class="activeTab === 'requests' ? 'btn-primary' : 'btn-ghost'"
          @click="activeTab = 'requests'; loadRequests()"
        >
          待开通申请（{{ requests.length }}）
        </button>
        <button
          type="button"
          class="btn btn-sm"
          :class="activeTab === 'manual' ? 'btn-primary' : 'btn-ghost'"
          @click="activeTab = 'manual'"
        >
          手工开通
        </button>
        <button
          type="button"
          class="btn btn-sm"
          :class="activeTab === 'directory' ? 'btn-primary' : 'btn-ghost'"
          @click="activeTab = 'directory'; loadUsers()"
        >
          本租户成员目录
        </button>
      </div>

      <!-- 待开通申请：扫码认领 + 一键批准 -->
      <div v-if="activeTab === 'requests'">
        <div class="flex-row" style="justify-content: flex-end; margin-bottom: 12px">
          <button class="btn btn-ghost btn-sm" @click="loadRequests">刷新申请</button>
        </div>
        <table v-if="requests.length" style="width: 100%; border-collapse: collapse; font-size:calc(13px * var(--fs, 1))">
          <thead>
            <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
              <th style="padding: 8px 6px">姓名</th>
              <th style="padding: 8px 6px">飞书 openId（摘要）</th>
              <th style="padding: 8px 6px">邮箱</th>
              <th style="padding: 8px 6px">扫码次数</th>
              <th style="padding: 8px 6px">最近申请</th>
              <th style="padding: 8px 6px">操作</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="r in requests" :key="r.requestId" style="border-bottom: 1px solid #f3f4f6">
              <td style="padding: 9px 6px">{{ r.name || '（飞书未返回姓名）' }}</td>
              <td style="padding: 9px 6px; font-family: monospace">{{ r.openIdMasked }}</td>
              <td style="padding: 9px 6px">{{ r.emailMasked || '—' }}</td>
              <td style="padding: 9px 6px">{{ r.requestCount }}</td>
              <td style="padding: 9px 6px">{{ r.requestedAt }}</td>
              <td style="padding: 9px 6px">
                <button class="btn btn-primary btn-sm" :disabled="!!approving || verifying" @click="approve(r)">
                  {{ approving === r.requestId ? '批准中…' : '批准开通' }}
                </button>
              </td>
            </tr>
          </tbody>
        </table>
        <div v-else class="empty-hint" style="line-height: 1.7">
          暂无待开通申请。请让员工先在登录页点击「飞书账号登录」完成一次授权，申请会在 24 小时内自动出现在这里。
        </div>
      </div>

      <!-- 手工开通（兜底） -->
      <div v-else-if="activeTab === 'manual'">
        <div class="form-row">
          <div class="form-item">
            <label>姓名 *</label>
            <input v-model="form.name" placeholder="与飞书显示名一致，如：李艳雪" />
          </div>
          <div class="form-item">
            <label>飞书 openId *</label>
            <input v-model="form.openId" placeholder="ou_ 开头的真实 open_id" />
          </div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>unionId（选填）</label>
            <input v-model="form.unionId" placeholder="留空则不参与唯一约束" />
          </div>
          <div class="form-item">
            <label>邮箱（选填）</label>
            <input v-model="form.email" placeholder="用于后续邮箱回绑" />
          </div>
          <div class="form-item">
            <label>部门（选填）</label>
            <select v-model="form.deptId">
              <option value="">不指定部门</option>
              <option v-for="d in departments" :key="d.deptId" :value="d.deptId">{{ d.name }}</option>
            </select>
          </div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>角色（缺省仅 EMPLOYEE）</label>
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
              <span v-if="!roles.length" class="empty-hint">未加载到角色目录，请刷新后重试</span>
            </div>
          </div>
        </div>
        <div style="display: flex; align-items: center; gap: 12px">
          <button class="btn btn-primary" :disabled="submitting || verifying" @click="submit">
            {{ submitting ? '开通中…' : '开通并绑定飞书身份' }}
          </button>
          <span v-if="lastResult" class="tag tag-green">
            已开通：{{ lastResult.userId }} · {{ (lastResult.roleCodes || []).join(', ') }}
          </span>
        </div>
      </div>

      <!-- 本租户成员目录 -->
      <div v-else>
        <div class="flex-row" style="justify-content: space-between; align-items: center; margin-bottom: 12px">
          <div class="card-title" style="margin: 0">本租户成员目录</div>
          <button class="btn btn-ghost btn-sm" @click="loadUsers">刷新</button>
        </div>
        <table v-if="users.length" style="width: 100%; border-collapse: collapse; font-size:calc(13px * var(--fs, 1))">
          <thead>
            <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
              <th style="padding: 8px 6px">姓名</th>
              <th style="padding: 8px 6px">userId</th>
              <th style="padding: 8px 6px">部门</th>
              <th style="padding: 8px 6px">角色</th>
              <th style="padding: 8px 6px">状态</th>
              <th style="padding: 8px 6px">操作</th>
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
                <button class="btn btn-ghost btn-sm" :disabled="verifying" @click="openRoleDialog(u)">调整角色</button>
              </td>
            </tr>
          </tbody>
        </table>
        <div v-else class="empty-hint">暂无成员数据或无读取权限</div>
      </div>
    </div>

    <!-- 调整角色弹窗：PUT /api/admin/users/{userId}/roles（⚠二次验证 + 幂等 + sessionVersion 乐观锁） -->
    <div v-if="roleDialog" class="modal-mask" @click.self="roleDialog = null">
      <div class="card card-pad modal-card">
        <div class="card-title" style="margin-bottom: 6px">调整角色 · {{ roleDialog.user.name }}</div>
        <div class="empty-hint" style="margin-bottom: 14px; line-height: 1.7">
          userId：<code>{{ roleDialog.user.userId }}</code>　当前会话版本：<code>{{ roleDialog.user.sessionVersion ?? '—' }}</code><br />
          保存后将<strong>全量覆盖</strong>该成员角色并递增会话版本，<strong>其现有登录会话立即失效，需要重新登录</strong>。
        </div>
        <div class="role-grid" style="margin-bottom: 18px">
          <label v-for="r in roles" :key="r.code" class="role-option">
            <input
              type="checkbox"
              :checked="!!roleIdOf(r) && roleDialog.roleIds.includes(roleIdOf(r))"
              :disabled="!roleIdOf(r)"
              style="width: auto; height: auto"
              @change="toggleDialogRole(roleIdOf(r))"
            />
            {{ r.name || r.code }} <span class="empty-hint">（{{ r.code }}）</span>
          </label>
          <span v-if="!roles.length" class="empty-hint">未加载到角色目录，请刷新后重试</span>
        </div>
        <div style="display: flex; gap: 10px; justify-content: flex-end">
          <button class="btn btn-ghost" :disabled="roleDialog.saving" @click="roleDialog = null">取消</button>
          <button class="btn btn-primary" :disabled="roleDialog.saving || verifying" @click="submitRoles">
            {{ roleDialog.saving ? '保存中…' : '保存并生效' }}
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
