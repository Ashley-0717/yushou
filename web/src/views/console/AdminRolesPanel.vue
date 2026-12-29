<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api } from '../../api/http'
import { toast } from '../../composables/useToast'
import { useReauth } from '../../composables/useReauth'
import { useI18n } from '../../composables/useI18n'

interface RoleVO {
  roleId: string
  code: string
  name: string
  description?: string
  systemFlag?: boolean
  permissionCodes?: string[]
  dataScope?: string
  deptIds?: string[]
  userCount?: number
  version?: number
  createdAt?: string
  updatedAt?: string
}

interface PermItem {
  code: string
  name: string
  description?: string
}

interface PermModule {
  module: string
  moduleName?: string
  permissions: PermItem[]
}

interface Dept {
  deptId: string
  name: string
}

interface RoleDialog {
  mode: 'create' | 'edit'
  roleId: string
  code: string
  name: string
  description: string
  dataScope: string
  deptIds: string[]
  permissionCodes: string[]
  systemFlag: boolean
  version: number
  saving: boolean
}

const { t } = useI18n()
const { verify, reset: resetReauth } = useReauth()

const roles = ref<RoleVO[]>([])
const permModules = ref<PermModule[]>([])
const depts = ref<Dept[]>([])
const loading = ref(false)
const keyword = ref('')
const dialog = ref<RoleDialog | null>(null)
const deleteTarget = ref<RoleVO | null>(null)
const deleting = ref(false)

const CODE_RE = /^[A-Z][A-Z0-9_]{1,31}$/

const scopeOptions = computed(() => [
  { value: 'SELF', label: t('roles.scopeSELF') },
  { value: 'DEPT', label: t('roles.scopeDEPT') },
  { value: 'CUSTOM_DEPT', label: t('roles.scopeCUSTOM_DEPT') },
  { value: 'ALL', label: t('roles.scopeALL') },
])

function scopeLabel(scope?: string): string {
  const key = `roles.scope${String(scope || 'SELF').toUpperCase()}`
  const label = t(key)
  return label === key ? String(scope || '—') : label
}

function roleIdOf(r: RoleVO): string {
  return r.roleId || ''
}

async function loadRoles() {
  loading.value = true
  try {
    const kw = keyword.value.trim()
    roles.value = (await api.get('/admin/roles', kw ? { keyword: kw } : undefined)) || []
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

async function loadMeta() {
  const [permRes, deptRes] = await Promise.allSettled([
    api.get('/admin/permissions'),
    api.get('/admin/departments'),
  ])
  if (permRes.status === 'fulfilled') permModules.value = permRes.value || []
  if (deptRes.status === 'fulfilled') depts.value = deptRes.value || []
}

function openCreate() {
  dialog.value = {
    mode: 'create',
    roleId: '',
    code: '',
    name: '',
    description: '',
    dataScope: 'SELF',
    deptIds: [],
    permissionCodes: [],
    systemFlag: false,
    version: 0,
    saving: false,
  }
}

function openEdit(r: RoleVO) {
  dialog.value = {
    mode: 'edit',
    roleId: r.roleId,
    code: r.code || '',
    name: r.name || '',
    description: r.description || '',
    dataScope: r.dataScope || 'SELF',
    deptIds: [...(r.deptIds || [])],
    permissionCodes: [...(r.permissionCodes || [])],
    systemFlag: !!r.systemFlag,
    version: r.version ?? 0,
    saving: false,
  }
}

function toggleList(list: string[], value: string) {
  const idx = list.indexOf(value)
  if (idx >= 0) list.splice(idx, 1)
  else list.push(value)
}

function togglePerm(code: string) {
  const d = dialog.value
  if (!d || d.systemFlag) return
  toggleList(d.permissionCodes, code)
}

function toggleDept(deptId: string) {
  const d = dialog.value
  if (!d) return
  toggleList(d.deptIds, deptId)
}

async function ensureToken(): Promise<string | null> {
  try {
    return await verify()
  } catch (e: any) {
    toast(e?.message || t('reauth.incomplete'))
    return null
  }
}

async function save() {
  const d = dialog.value
  if (!d || d.saving) return
  const name = d.name.trim()
  if (!name) {
    toast(t('roles.nameRequired'))
    return
  }
  if (d.mode === 'create' && !CODE_RE.test(d.code.trim())) {
    toast(t('roles.codeInvalid'))
    return
  }
  const customDept = d.dataScope === 'CUSTOM_DEPT'
  if (customDept && !d.deptIds.length) {
    toast(t('roles.deptRequired'))
    return
  }
  if (!d.systemFlag && !d.permissionCodes.length) {
    toast(t('roles.permRequired'))
    return
  }
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  d.saving = true
  try {
    const base: Record<string, any> = {
      name,
      description: d.description.trim(),
      dataScope: d.dataScope,
      deptIds: customDept ? d.deptIds : [],
    }
    if (d.mode === 'create') {
      const body = { ...base, code: d.code.trim(), permissionCodes: d.permissionCodes }
      const created = await api.post<RoleVO>('/admin/roles', body, true, { 'X-Reauth-Token': reauthToken })
      toast(t('roles.created', { name: created?.name || name }))
    } else {
      if (!d.systemFlag) base.permissionCodes = d.permissionCodes
      const updated = await api.put<RoleVO>(
        `/admin/roles/${encodeURIComponent(d.roleId)}`,
        { ...base, version: d.version },
        true,
        { 'X-Reauth-Token': reauthToken },
      )
      toast(t('roles.updated', { name: updated?.name || name }))
    }
    dialog.value = null
    await loadRoles()
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (dialog.value) dialog.value.saving = false
    resetReauth()
  }
}

function askDelete(r: RoleVO) {
  if (r.systemFlag || (r.userCount || 0) > 0) {
    toast(t('roles.deleteBlocked'))
    return
  }
  deleteTarget.value = r
}

async function confirmDelete() {
  const target = deleteTarget.value
  if (!target || deleting.value) return
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  deleting.value = true
  try {
    await api.del(`/admin/roles/${encodeURIComponent(target.roleId)}`, true, { 'X-Reauth-Token': reauthToken })
    toast(t('roles.deleted', { name: target.name || target.code }))
    deleteTarget.value = null
    await loadRoles()
  } catch {
    /* 拦截器已提示 */
  } finally {
    deleting.value = false
    resetReauth()
  }
}

onMounted(() => {
  void loadRoles()
  void loadMeta()
})
</script>

<template>
  <div>
    <div class="adm-banner" style="margin-bottom: 12px">{{ t('roles.intro') }}</div>

    <div class="adm-toolbar">
      <div class="adm-field w-lg">
        <label>{{ t('common.name') }} / {{ t('common.code') }}</label>
        <input v-model="keyword" :placeholder="t('common.search')" @keyup.enter="loadRoles" />
      </div>
      <button type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="loadRoles">{{ t('common.query') }}</button>
      <div class="adm-toolbar-spacer"></div>
      <button type="button" class="btn btn-primary btn-sm" @click="openCreate">{{ t('roles.newBtn') }}</button>
    </div>

    <div v-if="loading" class="adm-loading">{{ t('common.loading') }}</div>
    <div v-else-if="!roles.length" class="adm-empty">{{ t('roles.empty') }}</div>
    <div v-else class="adm-table-wrap">
      <table style="width: 100%; border-collapse: collapse">
        <thead>
          <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
            <th>{{ t('common.name') }}</th>
            <th>{{ t('common.code') }}</th>
            <th>{{ t('common.description') }}</th>
            <th>{{ t('roles.thDataScope') }}</th>
            <th>{{ t('roles.thUsers') }}</th>
            <th>{{ t('roles.thPerms') }}</th>
            <th>{{ t('roles.thSystem') }}</th>
            <th>{{ t('common.actions') }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="r in roles" :key="roleIdOf(r)" style="border-bottom: 1px solid var(--line-muted)">
            <td class="cell-nowrap">{{ r.name }}</td>
            <td class="cell-mono">{{ r.code }}</td>
            <td class="cell-wrap">{{ r.description || '—' }}</td>
            <td class="cell-nowrap">{{ scopeLabel(r.dataScope) }}</td>
            <td>{{ r.userCount ?? 0 }}</td>
            <td>{{ (r.permissionCodes || []).length }}</td>
            <td class="cell-nowrap">
              <span class="tag" :class="r.systemFlag ? 'tag-blue' : 'tag-gray'">{{ r.systemFlag ? t('roles.systemTag') : t('roles.customTag') }}</span>
            </td>
            <td class="cell-nowrap">
              <div class="adm-actions">
                <button type="button" class="btn btn-ghost btn-sm" @click="openEdit(r)">{{ t('common.edit') }}</button>
                <button
                  type="button"
                  class="btn btn-danger-ghost btn-sm"
                  :disabled="!!r.systemFlag || (r.userCount || 0) > 0"
                  :title="r.systemFlag || (r.userCount || 0) > 0 ? t('roles.deleteBlocked') : ''"
                  @click="askDelete(r)"
                >{{ t('common.delete') }}</button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <!-- 新建 / 编辑角色 -->
    <div v-if="dialog" class="modal-mask" @click.self="dialog = null">
      <div class="modal-card wide" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ dialog.mode === 'create' ? t('roles.newTitle') : t('roles.editTitle') }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="dialog = null">×</button>
        </div>
        <div class="modal-body">
          <div v-if="dialog.systemFlag" class="adm-banner">{{ t('roles.builtinLock') }}</div>
          <div class="form-row" style="margin-bottom: 0">
            <div class="adm-field" style="flex: 1">
              <label>{{ t('common.code') }} *</label>
              <input v-model="dialog.code" class="mono" :disabled="dialog.mode === 'edit' || dialog.systemFlag" :placeholder="t('roles.codePlaceholder')" />
              <span class="adm-hint">{{ t('roles.codeHint') }}</span>
            </div>
            <div class="adm-field" style="flex: 1">
              <label>{{ t('common.name') }} *</label>
              <input v-model="dialog.name" />
            </div>
          </div>
          <div class="adm-field">
            <label>{{ t('common.description') }}</label>
            <textarea v-model="dialog.description" :placeholder="t('roles.descPlaceholder')"></textarea>
          </div>
          <div class="form-row" style="margin-bottom: 0; flex-wrap: wrap">
            <div class="adm-field" style="min-width: 200px">
              <label>{{ t('roles.dataScope') }}</label>
              <select v-model="dialog.dataScope">
                <option v-for="o in scopeOptions" :key="o.value" :value="o.value">{{ o.label }}</option>
              </select>
            </div>
          </div>
          <div v-if="dialog.dataScope === 'CUSTOM_DEPT'" class="adm-field">
            <label>{{ t('roles.deptIds') }}</label>
            <div v-if="depts.length" class="adm-check-grid">
              <label v-for="d in depts" :key="d.deptId" class="adm-check">
                <input type="checkbox" :checked="dialog.deptIds.includes(d.deptId)" @change="toggleDept(d.deptId)" />
                {{ d.name }}
              </label>
            </div>
            <span v-else class="adm-hint">{{ t('roles.deptEmpty') }}</span>
          </div>

          <template v-if="!dialog.systemFlag">
            <div>
              <div class="adm-section-title">{{ t('roles.permissions') }}（{{ dialog.permissionCodes.length }}）</div>
              <div class="adm-hint" style="margin-bottom: 8px">{{ t('roles.permissionsHint') }}</div>
              <div v-if="!permModules.length" class="adm-hint">{{ t('roles.permsNotLoaded') }}</div>
              <div v-for="m in permModules" :key="m.module" class="adm-subcard" style="margin-bottom: 8px">
                <div class="adm-section-title" style="margin-bottom: 6px">{{ m.moduleName || m.module }}</div>
                <div class="adm-check-grid">
                  <label v-for="p in m.permissions" :key="p.code" class="adm-check" :title="p.description || p.code">
                    <input type="checkbox" :checked="dialog.permissionCodes.includes(p.code)" @change="togglePerm(p.code)" />
                    <span>{{ p.name || p.code }}</span>
                    <span class="adm-hint mono">({{ p.code }})</span>
                  </label>
                </div>
              </div>
            </div>
          </template>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="dialog.saving" @click="dialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="dialog.saving" @click="save">
            {{ dialog.saving ? t('common.saving') : t('common.save') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 删除确认 -->
    <div v-if="deleteTarget" class="modal-mask" @click.self="deleteTarget = null">
      <div class="modal-card" role="alertdialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('common.delete') }} · {{ deleteTarget.name }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="deleteTarget = null">×</button>
        </div>
        <div class="modal-body">
          <div>{{ t('roles.deleteConfirm', { name: deleteTarget.name || deleteTarget.code }) }}</div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="deleting" @click="deleteTarget = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-danger-ghost" :disabled="deleting" @click="confirmDelete">
            {{ deleting ? t('common.deleting') : t('common.delete') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
