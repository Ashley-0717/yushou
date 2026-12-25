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

const form = ref({
  name: '',
  openId: '',
  unionId: '',
  email: '',
  deptId: '',
  roleIds: [] as string[],
  reauthToken: '',
})
const departments = ref<Dept[]>([])
const roles = ref<Role[]>([])
const users = ref<AdminUser[]>([])
const submitting = ref(false)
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

function toggleRole(code: string) {
  const list = form.value.roleIds
  const idx = list.indexOf(code)
  if (idx >= 0) list.splice(idx, 1)
  else list.push(code)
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
})
</script>

<template>
  <div class="grid" style="gap: 18px">
    <div class="card card-pad">
      <div class="card-title">受控开通成员并绑定飞书身份（接口设计文档 V1.1 · 15.2）</div>
      <div class="empty-hint" style="margin-bottom: 14px; line-height: 1.7">
        生产不开自动建档。新成员先在登录页用飞书授权一次（预期失败），管理员从后端
        <code>feishu login attempt</code> 诊断日志获取本应用下真实 <code>openId</code> 后在此开通；
        禁止猜测或复用旧环境值。缺省仅赋 <code>EMPLOYEE</code>（仅本人数据）。
      </div>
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

    <div class="card card-pad">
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
</template>
