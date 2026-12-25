<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api/http'
import { toast } from '../composables/useToast'

interface Dept { deptId: string; name: string }
interface Role { roleId?: string; code: string; name: string }
interface AdminUser {
  userId: string
  name: string
  email: string
  deptName?: string
  roleCodes: string[]
  status: string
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

type Tab = 'requests' | 'manual' | 'directory'
const activeTab = ref<Tab>('requests')

const form = ref({
  name: '',
  openId: '',
  unionId: '',
  email: '',
  deptId: '',
  roleIds: [] as string[],
  reauthToken: '',
})
const approveForm = ref({ reauthToken: '' })
const departments = ref<Dept[]>([])
const roles = ref<Role[]>([])
const users = ref<AdminUser[]>([])
const requests = ref<ProvisionRequest[]>([])
const submitting = ref(false)
const approving = ref('')
const lastResult = ref<AdminUser | null>(null)

async function loadMeta() {
  try {
    const [depts, roleList] = await Promise.all([
      api.get('/admin/departments'),
      api.get('/admin/roles'),
    ])
    departments.value = depts || []
    roles.value = roleList || []
    if (!form.value.roleIds.length) {
      form.value.roleIds = roles.value.some((r) => r.code === 'EMPLOYEE') ? ['EMPLOYEE'] : []
    }
  } catch {
    /* 拦截器已提示权限不足 */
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

function toggleRole(code: string) {
  const list = form.value.roleIds
  const idx = list.indexOf(code)
  if (idx >= 0) list.splice(idx, 1)
  else list.push(code)
}

async function approve(req: ProvisionRequest) {
  if (!approveForm.value.reauthToken.trim()) {
    toast('请先填写二次验证令牌 X-Reauth-Token')
    return
  }
  approving.value = req.requestId
  try {
    const created = await api.post(
      `/admin/provision_requests/${encodeURIComponent(req.requestId)}/approve`,
      {},
      true,
      { 'X-Reauth-Token': approveForm.value.reauthToken.trim() },
    )
    toast(`已批准开通：${created?.name || req.name}`)
    await Promise.all([loadRequests(), loadUsers()])
  } catch {
    /* 拦截器已提示 */
  } finally {
    approving.value = ''
  }
}

async function submit() {
  if (!form.value.name.trim() || !form.value.openId.trim()) {
    toast('请填写姓名与真实飞书 openId')
    return
  }
  if (!form.value.reauthToken.trim()) {
    toast('请填写二次验证令牌 X-Reauth-Token')
    return
  }
  submitting.value = true
  lastResult.value = null
  try {
    const body = {
      name: form.value.name.trim(),
      openId: form.value.openId.trim(),
      unionId: form.value.unionId.trim() || undefined,
      email: form.value.email.trim() || undefined,
      deptId: form.value.deptId || undefined,
      roleIds: form.value.roleIds.length ? form.value.roleIds : undefined,
    }
    const created = await api.post('/admin/users', body, true, {
      'X-Reauth-Token': form.value.reauthToken.trim(),
    })
    lastResult.value = created
    toast(`成员已开通：${created?.name || form.value.name}`)
    form.value.name = ''
    form.value.openId = ''
    form.value.unionId = ''
    form.value.email = ''
    form.value.reauthToken = ''
    await loadUsers()
  } catch {
    /* 拦截器已提示 */
  } finally {
    submitting.value = false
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
      <div class="card-title">成员开通与身份绑定（接口设计文档 V1.2 · 15.2）</div>
      <div class="empty-hint" style="margin-bottom: 14px; line-height: 1.7">
        生产不开自动建档。<strong>首选「待开通申请」</strong>：让员工在登录页点击「飞书账号登录」授权一次，
        平台自动暂存真实 <code>openId</code>，管理员核对后一键批准即可，<strong>无需翻日志抄 <code>openId</code></strong>。
        手工开通仅用于员工无法完成扫码授权的兜底场景。缺省仅赋 <code>EMPLOYEE</code>（仅本人数据）。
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
        <div class="form-row" style="align-items: flex-end; margin-bottom: 12px">
          <div class="form-item" style="flex: 2">
            <label>二次验证令牌 X-Reauth-Token *</label>
            <input v-model="approveForm.reauthToken" placeholder="管理员会话短时令牌（≥8 位）" />
          </div>
          <div class="form-item" style="flex: 0 0 auto">
            <button class="btn btn-ghost" @click="loadRequests">刷新申请</button>
          </div>
        </div>
        <table v-if="requests.length" style="width: 100%; border-collapse: collapse; font-size: 13px">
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
                <button class="btn btn-primary btn-sm" :disabled="!!approving" @click="approve(r)">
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
            <div style="display: flex; flex-wrap: wrap; gap: 10px; padding-top: 6px">
              <label v-for="r in roles" :key="r.code" style="display: inline-flex; align-items: center; gap: 4px; margin: 0; font-size: 13px">
                <input type="checkbox" :checked="form.roleIds.includes(r.code)" style="width: auto; height: auto" @change="toggleRole(r.code)" />
                {{ r.name || r.code }}
              </label>
              <span v-if="!roles.length" class="empty-hint">未加载到角色目录，提交将默认使用 EMPLOYEE</span>
            </div>
          </div>
          <div class="form-item">
            <label>二次验证令牌 X-Reauth-Token *</label>
            <input v-model="form.reauthToken" placeholder="管理员会话短时令牌（≥8 位）" />
          </div>
        </div>
        <div style="display: flex; align-items: center; gap: 12px">
          <button class="btn btn-primary" :disabled="submitting" @click="submit">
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
        <table v-if="users.length" style="width: 100%; border-collapse: collapse; font-size: 13px">
          <thead>
            <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
              <th style="padding: 8px 6px">姓名</th>
              <th style="padding: 8px 6px">userId</th>
              <th style="padding: 8px 6px">部门</th>
              <th style="padding: 8px 6px">角色</th>
              <th style="padding: 8px 6px">状态</th>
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
            </tr>
          </tbody>
        </table>
        <div v-else class="empty-hint">暂无成员数据或无读取权限</div>
      </div>
    </div>
  </div>
</template>
