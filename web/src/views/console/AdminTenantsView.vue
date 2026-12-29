<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { api } from '../../api/http'
import { toast } from '../../composables/useToast'
import { useReauth } from '../../composables/useReauth'
import { useI18n } from '../../composables/useI18n'
import { useUser } from '../../composables/useUser'
import { PERM } from '../../composables/useShell'
import { formatGmtLocal } from '../../utils/date'
import AdminReauthBar from '../../components/AdminReauthBar.vue'

interface TenantVO {
  tenantId: string
  name: string
  status: string
  feishuTenantKey?: string
  userCount?: number
  version?: number
  createdAt?: string
}

interface TenantDialog {
  mode: 'create' | 'edit'
  tenantId: string
  name: string
  feishuTenantKey: string
  contactName: string
  contactEmail: string
  status: string
  version: number
  saving: boolean
}

interface ConfirmState {
  tenant: TenantVO
  nextStatus: string
  saving: boolean
}

const { t } = useI18n()
const { hasPermission } = useUser()
const { verify, reset: resetReauth } = useReauth()

const canWrite = computed(() => hasPermission(PERM.tenantWrite))

const filters = reactive({ status: '', keyword: '' })
const list = ref<TenantVO[]>([])
const loading = ref(false)
const page = reactive({ pageNum: 1, pageSize: 20, total: 0, pages: 0 })
const dialog = ref<TenantDialog | null>(null)
const confirmState = ref<ConfirmState | null>(null)

const statusOptions = computed(() => [
  { value: '', label: t('common.allStatus') },
  { value: 'ACTIVE', label: t('ten.statusACTIVE') },
  { value: 'SUSPENDED', label: t('ten.statusSUSPENDED') },
  { value: 'CLOSED', label: t('ten.statusCLOSED') },
])

function statusLabel(s?: string): string {
  const key = `ten.status${String(s || '').toUpperCase()}`
  const label = t(key)
  return label === key ? String(s || '—') : label
}

function statusClass(s?: string): string {
  if (s === 'ACTIVE') return 'tag-green'
  if (s === 'SUSPENDED') return 'tag-orange'
  return 'tag-gray'
}

async function load() {
  loading.value = true
  try {
    const params: Record<string, any> = { pageNum: page.pageNum, pageSize: page.pageSize }
    if (filters.status) params.status = filters.status
    if (filters.keyword.trim()) params.keyword = filters.keyword.trim()
    const res = await api.get('/admin/tenants', params)
    list.value = res?.list || []
    page.total = res?.total || 0
    page.pages = res?.pages || 0
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

function search() {
  page.pageNum = 1
  void load()
}

function reset() {
  filters.status = ''
  filters.keyword = ''
  search()
}

function goPage(next: number) {
  if (next < 1 || (page.pages && next > page.pages)) return
  page.pageNum = next
  void load()
}

async function ensureToken(): Promise<string | null> {
  try {
    return await verify()
  } catch (e: any) {
    toast(e?.message || t('reauth.incomplete'))
    return null
  }
}

function openCreate() {
  dialog.value = {
    mode: 'create',
    tenantId: '',
    name: '',
    feishuTenantKey: '',
    contactName: '',
    contactEmail: '',
    status: 'ACTIVE',
    version: 0,
    saving: false,
  }
}

function openEdit(row: TenantVO) {
  dialog.value = {
    mode: 'edit',
    tenantId: row.tenantId,
    name: row.name || '',
    feishuTenantKey: row.feishuTenantKey || '',
    contactName: '',
    contactEmail: '',
    status: row.status || 'ACTIVE',
    version: row.version ?? 0,
    saving: false,
  }
}

async function save() {
  const d = dialog.value
  if (!d || d.saving) return
  const name = d.name.trim()
  if (!name) {
    toast(t('ten.nameRequired'))
    return
  }
  if (d.mode === 'create' && !d.feishuTenantKey.trim()) {
    toast(t('ten.keyRequired'))
    return
  }
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  d.saving = true
  try {
    if (d.mode === 'create') {
      const body: Record<string, any> = { name, feishuTenantKey: d.feishuTenantKey.trim() }
      if (d.contactName.trim()) body.contactName = d.contactName.trim()
      if (d.contactEmail.trim()) body.contactEmail = d.contactEmail.trim()
      const created = await api.post<TenantVO>('/admin/tenants', body, true, { 'X-Reauth-Token': reauthToken })
      toast(t('ten.created', { name: created?.name || name }))
    } else {
      const updated = await api.put<TenantVO>(
        `/admin/tenants/${encodeURIComponent(d.tenantId)}`,
        { name, status: d.status, version: d.version },
        true,
        { 'X-Reauth-Token': reauthToken },
      )
      toast(t('ten.updated', { name: updated?.name || name }))
    }
    dialog.value = null
    await load()
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (dialog.value) dialog.value.saving = false
    resetReauth()
  }
}

function confirmMessage(row: TenantVO, nextStatus: string): string {
  if (nextStatus === 'SUSPENDED') return t('ten.confirmSuspend', { name: row.name })
  if (nextStatus === 'CLOSED') return t('ten.confirmClose', { name: row.name })
  return t('ten.confirmEnable', { name: row.name })
}

function askStatus(row: TenantVO, nextStatus: string) {
  confirmState.value = { tenant: row, nextStatus, saving: false }
}

async function applyStatus() {
  const c = confirmState.value
  if (!c || c.saving) return
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  c.saving = true
  try {
    const updated = await api.put<TenantVO>(
      `/admin/tenants/${encodeURIComponent(c.tenant.tenantId)}`,
      { status: c.nextStatus, version: c.tenant.version ?? 0 },
      true,
      { 'X-Reauth-Token': reauthToken },
    )
    toast(t('ten.updated', { name: updated?.name || c.tenant.name }))
    confirmState.value = null
    await load()
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (confirmState.value) confirmState.value.saving = false
    resetReauth()
  }
}

onMounted(() => {
  void load()
})
</script>

<template>
  <div class="adm-page">
    <div class="adm-head">
      <div>
        <div class="adm-title">{{ t('console.tenants') }}</div>
      </div>
      <div class="adm-actions">
        <span class="tag tag-purple">{{ t('ten.scopeNote') }}</span>
      </div>
    </div>

    <div class="adm-banner">
      <span aria-hidden="true">ℹ️</span>
      <span>{{ t('ten.intro') }}</span>
    </div>

    <AdminReauthBar v-if="canWrite" />

    <div class="card adm-card">
      <div class="adm-toolbar">
        <div class="adm-field w-md">
          <label>{{ t('common.status') }}</label>
          <select v-model="filters.status">
            <option v-for="o in statusOptions" :key="o.value" :value="o.value">{{ o.label }}</option>
          </select>
        </div>
        <div class="adm-field w-lg">
          <label>{{ t('common.search') }}</label>
          <input v-model="filters.keyword" @keyup.enter="search" />
        </div>
        <button type="button" class="btn btn-primary btn-sm" :disabled="loading" @click="search">{{ t('common.query') }}</button>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="reset">{{ t('common.reset') }}</button>
        <div class="adm-toolbar-spacer"></div>
        <button v-if="canWrite" type="button" class="btn btn-primary btn-sm" @click="openCreate">{{ t('ten.newBtn') }}</button>
      </div>

      <div v-if="loading" class="adm-loading">{{ t('common.loading') }}</div>
      <div v-else-if="!list.length" class="adm-empty">{{ t('ten.empty') }}</div>
      <div v-else class="adm-table-wrap">
        <table style="width: 100%; border-collapse: collapse">
          <thead>
            <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
              <th>{{ t('common.name') }}</th>
              <th>{{ t('ten.thKey') }}</th>
              <th>{{ t('ten.thUsers') }}</th>
              <th>{{ t('common.status') }}</th>
              <th>{{ t('common.createdAt') }}</th>
              <th>{{ t('common.actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in list" :key="row.tenantId" style="border-bottom: 1px solid var(--line-muted)">
              <td class="cell-nowrap">{{ row.name }}</td>
              <td class="cell-mono">{{ row.feishuTenantKey || '—' }}</td>
              <td>{{ row.userCount ?? '—' }}</td>
              <td class="cell-nowrap">
                <span class="tag" :class="statusClass(row.status)">{{ statusLabel(row.status) }}</span>
              </td>
              <td class="cell-nowrap">{{ row.createdAt ? formatGmtLocal(row.createdAt) : '—' }}</td>
              <td class="cell-nowrap">
                <div class="adm-actions">
                  <button v-if="canWrite" type="button" class="btn btn-ghost btn-sm" @click="openEdit(row)">{{ t('common.edit') }}</button>
                  <template v-if="canWrite">
                    <button
                      v-if="row.status === 'ACTIVE'"
                      type="button"
                      class="btn btn-danger-ghost btn-sm"
                      @click="askStatus(row, 'SUSPENDED')"
                    >{{ t('ten.actSuspend') }}</button>
                    <button
                      v-if="row.status === 'SUSPENDED'"
                      type="button"
                      class="btn btn-ghost btn-sm"
                      @click="askStatus(row, 'ACTIVE')"
                    >{{ t('ten.actEnable') }}</button>
                    <button
                      v-if="row.status !== 'CLOSED'"
                      type="button"
                      class="btn btn-danger-ghost btn-sm"
                      @click="askStatus(row, 'CLOSED')"
                    >{{ t('ten.actClose') }}</button>
                  </template>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div v-if="page.total > 0" class="adm-pager">
        <span class="adm-pager-info">{{ t('common.pageInfo', { page: page.pageNum, pages: page.pages || 1, total: page.total }) }}</span>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading || page.pageNum <= 1" @click="goPage(page.pageNum - 1)">
          {{ t('common.prevPage') }}
        </button>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading || page.pageNum >= (page.pages || 1)" @click="goPage(page.pageNum + 1)">
          {{ t('common.nextPage') }}
        </button>
      </div>
    </div>

    <!-- 新建 / 编辑租户 -->
    <div v-if="dialog" class="modal-mask" @click.self="dialog = null">
      <div class="modal-card" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ dialog.mode === 'create' ? t('ten.newTitle') : t('ten.editTitle') }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="dialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="adm-field">
            <label>{{ t('common.name') }} *</label>
            <input v-model="dialog.name" />
          </div>
          <template v-if="dialog.mode === 'create'">
            <div class="adm-field">
              <label>{{ t('ten.feishuKey') }} *</label>
              <input v-model="dialog.feishuTenantKey" class="mono" :placeholder="t('ten.feishuKeyPh')" />
              <span class="adm-hint">{{ t('ten.feishuKeyHint') }}</span>
            </div>
            <div class="form-row" style="margin-bottom: 0">
              <div class="adm-field" style="flex: 1">
                <label>{{ t('ten.contactName') }}</label>
                <input v-model="dialog.contactName" />
              </div>
              <div class="adm-field" style="flex: 1">
                <label>{{ t('ten.contactEmail') }}</label>
                <input v-model="dialog.contactEmail" type="email" />
              </div>
            </div>
          </template>
          <template v-else>
            <div class="adm-field">
              <label>{{ t('ten.status') }}</label>
              <select v-model="dialog.status">
                <option v-for="o in statusOptions.filter((x) => x.value)" :key="o.value" :value="o.value">{{ o.label }}</option>
              </select>
              <span class="adm-hint">{{ t('ten.statusHint') }}</span>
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

    <!-- 停用 / 启用 / 关闭二次确认 -->
    <div v-if="confirmState" class="modal-mask" @click.self="confirmState = null">
      <div class="modal-card" role="alertdialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('ten.confirmTitle') }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="confirmState = null">×</button>
        </div>
        <div class="modal-body">
          <div>{{ confirmMessage(confirmState.tenant, confirmState.nextStatus) }}</div>
          <div class="adm-banner warn">{{ t('ten.statusHint') }}</div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="confirmState.saving" @click="confirmState = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="confirmState.saving" @click="applyStatus">
            {{ confirmState.saving ? t('common.saving') : t('common.confirm') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
