<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { api } from '../../api/http'
import { toast } from '../../composables/useToast'
import { useReauth } from '../../composables/useReauth'
import { useI18n } from '../../composables/useI18n'
import { formatGmtLocal } from '../../utils/date'
import AdminReauthBar from '../../components/AdminReauthBar.vue'

interface PromptVO {
  promptId: string
  code: string
  name: string
  scene: string
  description?: string
  activeVersion?: number | null
  latestVersion?: number | null
  updatedAt?: string
}

interface PromptVersionVO {
  version: number
  content: string
  variables?: unknown[]
  status: string
  changelog?: string
  createdBy?: string
  createdByName?: string
  createdAt?: string
  publishedAt?: string
  publishedBy?: string
  publishedByName?: string
}

interface CreateDialog {
  code: string
  name: string
  scene: string
  description: string
  initialContent: string
  saving: boolean
}

interface VersionDialog {
  content: string
  changelog: string
  basedOnVersion: number | null
  saving: boolean
}

interface PublishDialog {
  version: number
  evalRunId: string
  note: string
  saving: boolean
}

const CODE_RE = /^[a-z][a-z0-9_]{2,63}$/

const { t } = useI18n()
const { verify, reset: resetReauth } = useReauth()

const prompts = ref<PromptVO[]>([])
const loading = ref(false)
const filters = reactive({ scene: '', keyword: '' })
const page = reactive({ pageNum: 1, pageSize: 20, total: 0, pages: 0 })

const createDialog = ref<CreateDialog | null>(null)
const selected = ref<PromptVO | null>(null)
const versions = ref<PromptVersionVO[]>([])
const versionsLoading = ref(false)
const versionDialog = ref<VersionDialog | null>(null)
const publishDialog = ref<PublishDialog | null>(null)

const sortedVersions = computed(() => [...versions.value].sort((a, b) => (b.version || 0) - (a.version || 0)))

async function loadPrompts() {
  loading.value = true
  try {
    const params: Record<string, any> = { pageNum: page.pageNum, pageSize: page.pageSize }
    if (filters.scene.trim()) params.scene = filters.scene.trim()
    if (filters.keyword.trim()) params.keyword = filters.keyword.trim()
    const res = await api.get('/admin/prompts', params)
    prompts.value = res?.list || []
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
  void loadPrompts()
}

function resetFilters() {
  filters.scene = ''
  filters.keyword = ''
  search()
}

function goPage(next: number) {
  if (next < 1 || (page.pages && next > page.pages)) return
  page.pageNum = next
  void loadPrompts()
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
  createDialog.value = { code: '', name: '', scene: '', description: '', initialContent: '', saving: false }
}

async function submitCreate() {
  const d = createDialog.value
  if (!d || d.saving) return
  if (!d.name.trim()) {
    toast(t('prm.nameRequired'))
    return
  }
  if (!d.scene.trim()) {
    toast(t('prm.sceneRequired'))
    return
  }
  if (!CODE_RE.test(d.code.trim())) {
    toast(t('prm.codeInvalid'))
    return
  }
  d.saving = true
  try {
    const body: Record<string, any> = {
      code: d.code.trim(),
      name: d.name.trim(),
      scene: d.scene.trim(),
    }
    if (d.description.trim()) body.description = d.description.trim()
    if (d.initialContent.trim()) body.initialContent = d.initialContent.trim()
    const created = await api.post<PromptVO>('/admin/prompts', body)
    toast(t('prm.created', { name: created?.name || d.name.trim() }))
    createDialog.value = null
    await loadPrompts()
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (createDialog.value) createDialog.value.saving = false
  }
}

async function loadVersions() {
  const p = selected.value
  if (!p) return
  versionsLoading.value = true
  try {
    versions.value = (await api.get(`/admin/prompts/${encodeURIComponent(p.promptId)}/versions`)) || []
  } catch {
    versions.value = []
  } finally {
    versionsLoading.value = false
  }
}

async function openVersions(p: PromptVO) {
  selected.value = p
  versions.value = []
  await loadVersions()
}

function closeVersions() {
  selected.value = null
  versions.value = []
  versionDialog.value = null
  publishDialog.value = null
}

function statusLabel(s?: string): string {
  const map: Record<string, string> = {
    DRAFT: 'prm.draft',
    PUBLISHED: 'prm.published',
    ARCHIVED: 'prm.archived',
  }
  const key = map[String(s || '').toUpperCase()]
  return key ? t(key) : String(s || '—')
}

function statusClass(s?: string): string {
  if (s === 'PUBLISHED') return 'tag-green'
  if (s === 'ARCHIVED') return 'tag-orange'
  return 'tag-gray'
}

function openVersionDialog() {
  const latest = sortedVersions.value[0]
  versionDialog.value = {
    content: latest?.content || '',
    changelog: '',
    basedOnVersion: latest?.version ?? null,
    saving: false,
  }
}

async function submitVersion() {
  const p = selected.value
  const d = versionDialog.value
  if (!p || !d || d.saving) return
  if (!d.content.trim()) {
    toast(t('prm.contentRequired'))
    return
  }
  if (!d.changelog.trim()) {
    toast(t('prm.changelogRequired'))
    return
  }
  d.saving = true
  try {
    const body: Record<string, any> = {
      content: d.content,
      variables: [],
      changelog: d.changelog.trim(),
    }
    if (d.basedOnVersion !== null) body.basedOnVersion = d.basedOnVersion
    const created = await api.post<PromptVersionVO>(
      `/admin/prompts/${encodeURIComponent(p.promptId)}/versions`,
      body,
    )
    toast(t('prm.versionCreated', { version: created?.version ?? '' }))
    versionDialog.value = null
    await Promise.all([loadVersions(), loadPrompts()])
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (versionDialog.value) versionDialog.value.saving = false
  }
}

function openPublish(v: PromptVersionVO) {
  publishDialog.value = { version: v.version, evalRunId: '', note: '', saving: false }
}

async function submitPublish() {
  const p = selected.value
  const d = publishDialog.value
  if (!p || !d || d.saving) return
  if (!d.evalRunId.trim()) {
    toast(t('prm.evalRunIdRequired'))
    return
  }
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  d.saving = true
  try {
    const body: Record<string, any> = { evalRunId: d.evalRunId.trim() }
    if (d.note.trim()) body.note = d.note.trim()
    await api.post(
      `/admin/prompts/${encodeURIComponent(p.promptId)}/versions/${d.version}/publications`,
      body,
      true,
      { 'X-Reauth-Token': reauthToken },
    )
    toast(t('prm.publishedOk', { version: d.version }))
    publishDialog.value = null
    await Promise.all([loadVersions(), loadPrompts()])
  } catch {
    /* 拦截器已提示（含 A0430 门禁拒绝） */
  } finally {
    if (publishDialog.value) publishDialog.value.saving = false
    resetReauth()
  }
}

function activeText(p: PromptVO): string {
  return p.activeVersion !== null && p.activeVersion !== undefined ? `v${p.activeVersion}` : t('prm.noActive')
}

onMounted(() => {
  void loadPrompts()
})
</script>

<template>
  <div class="adm-page">
    <div class="adm-head">
      <div class="adm-title">{{ t('console.prompts') }}</div>
      <div class="adm-actions">
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="loadPrompts">{{ t('common.refresh') }}</button>
        <button type="button" class="btn btn-primary btn-sm" @click="openCreate">{{ t('prm.newBtn') }}</button>
      </div>
    </div>

    <AdminReauthBar />

    <div class="card adm-card">
      <div class="adm-toolbar">
        <div class="adm-field w-lg">
          <label>{{ t('prm.scene') }}</label>
          <input v-model="filters.scene" class="mono" :placeholder="t('prm.scenePh')" @keyup.enter="search" />
        </div>
        <div class="adm-field w-lg">
          <label>{{ t('common.search') }}</label>
          <input v-model="filters.keyword" @keyup.enter="search" />
        </div>
        <button type="button" class="btn btn-primary btn-sm" :disabled="loading" @click="search">{{ t('common.query') }}</button>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="resetFilters">{{ t('common.reset') }}</button>
      </div>

      <div v-if="loading" class="adm-loading">{{ t('common.loading') }}</div>
      <div v-else-if="!prompts.length" class="adm-empty">{{ t('prm.empty') }}</div>
      <div v-else class="adm-table-wrap">
        <table style="width: 100%; border-collapse: collapse">
          <thead>
            <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
              <th>{{ t('common.code') }}</th>
              <th>{{ t('common.name') }}</th>
              <th>{{ t('common.scene') }}</th>
              <th>{{ t('prm.thActive') }}</th>
              <th>{{ t('prm.thLatest') }}</th>
              <th>{{ t('common.updatedAt') }}</th>
              <th>{{ t('common.actions') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="p in prompts" :key="p.promptId" style="border-bottom: 1px solid var(--line-muted)">
              <td class="cell-mono">{{ p.code }}</td>
              <td class="cell-nowrap">{{ p.name }}</td>
              <td class="cell-nowrap"><span class="tag tag-blue">{{ p.scene }}</span></td>
              <td class="cell-nowrap">{{ activeText(p) }}</td>
              <td class="cell-nowrap">{{ p.latestVersion !== null && p.latestVersion !== undefined ? `v${p.latestVersion}` : '—' }}</td>
              <td class="cell-nowrap">{{ p.updatedAt ? formatGmtLocal(p.updatedAt) : '—' }}</td>
              <td class="cell-nowrap">
                <button type="button" class="btn btn-ghost btn-sm" @click="openVersions(p)">{{ t('prm.versionsBtn') }}</button>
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

    <!-- 新建 Prompt -->
    <div v-if="createDialog" class="modal-mask" @click.self="createDialog = null">
      <div class="modal-card wide" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('prm.newTitle') }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="createDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="form-row" style="margin-bottom: 0">
            <div class="adm-field" style="flex: 1">
              <label>{{ t('prm.code') }} *</label>
              <input v-model="createDialog.code" class="mono" />
              <span class="adm-hint">{{ t('prm.codeHint') }}</span>
            </div>
            <div class="adm-field" style="flex: 1">
              <label>{{ t('prm.name') }} *</label>
              <input v-model="createDialog.name" />
            </div>
          </div>
          <div class="adm-field">
            <label>{{ t('prm.scene') }} *</label>
            <input v-model="createDialog.scene" class="mono" :placeholder="t('prm.scenePh')" />
          </div>
          <div class="adm-field">
            <label>{{ t('prm.desc') }}</label>
            <textarea v-model="createDialog.description"></textarea>
          </div>
          <div class="adm-field">
            <label>{{ t('prm.initialContent') }}</label>
            <textarea v-model="createDialog.initialContent" class="mono" style="min-height: 120px" :placeholder="t('prm.contentPh')"></textarea>
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="createDialog.saving" @click="createDialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="createDialog.saving" @click="submitCreate">
            {{ createDialog.saving ? t('common.creating') : t('common.create') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 版本时间线 -->
    <div v-if="selected" class="modal-mask" @click.self="closeVersions">
      <div class="modal-card wide" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('prm.versionsTitle', { name: selected.name }) }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="closeVersions">×</button>
        </div>
        <div class="modal-body">
          <div class="adm-actions">
            <button type="button" class="btn btn-primary btn-sm" @click="openVersionDialog">{{ t('prm.newVersionBtn') }}</button>
            <span class="adm-hint mono">{{ selected.code }} · {{ selected.scene }}</span>
          </div>
          <div v-if="versionsLoading" class="adm-loading">{{ t('common.loading') }}</div>
          <div v-else-if="!sortedVersions.length" class="adm-empty">{{ t('prm.versionsEmpty') }}</div>
          <div v-else class="adm-subcard" v-for="v in sortedVersions" :key="v.version">
            <div class="adm-actions" style="margin-bottom: 6px">
              <strong>v{{ v.version }}</strong>
              <span class="tag" :class="statusClass(v.status)">{{ statusLabel(v.status) }}</span>
              <span class="adm-hint">{{ v.createdByName || v.createdBy || '—' }} · {{ v.createdAt ? formatGmtLocal(v.createdAt) : '—' }}</span>
              <span v-if="v.status === 'PUBLISHED' && v.publishedAt" class="adm-hint">{{ t('prm.published') }} · {{ formatGmtLocal(v.publishedAt) }}</span>
              <span class="adm-toolbar-spacer"></span>
              <button
                v-if="v.status !== 'PUBLISHED'"
                type="button"
                class="btn btn-primary btn-sm"
                @click="openPublish(v)"
              >{{ t('prm.publishBtn') }}</button>
            </div>
            <div v-if="v.changelog" class="adm-hint" style="margin-bottom: 6px">{{ v.changelog }}</div>
            <pre class="adm-code" style="margin: 0">{{ v.content }}</pre>
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" @click="closeVersions">{{ t('common.close') }}</button>
        </div>
      </div>
    </div>

    <!-- 新建草稿版本 -->
    <div v-if="versionDialog" class="modal-mask" style="z-index: 2050" @click.self="versionDialog = null">
      <div class="modal-card wide" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('prm.newVersionTitle', { name: selected?.name || '' }) }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="versionDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="adm-hint">
            {{ t('prm.basedOn') }}：{{ versionDialog.basedOnVersion !== null ? `v${versionDialog.basedOnVersion}` : '—' }}
          </div>
          <div class="adm-field">
            <label>{{ t('prm.changelog') }} *</label>
            <input v-model="versionDialog.changelog" :placeholder="t('prm.changelogPh')" />
          </div>
          <div class="adm-field">
            <label>{{ t('prm.content') }} *</label>
            <textarea v-model="versionDialog.content" class="mono" style="min-height: 220px" :placeholder="t('prm.contentPh')" spellcheck="false"></textarea>
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="versionDialog.saving" @click="versionDialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="versionDialog.saving" @click="submitVersion">
            {{ versionDialog.saving ? t('common.saving') : t('common.create') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 发布（门禁：需通过评测的运行 ID） -->
    <div v-if="publishDialog" class="modal-mask" style="z-index: 2050" @click.self="publishDialog = null">
      <div class="modal-card" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('prm.publishTitle', { version: publishDialog.version, name: selected?.name || '' }) }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="publishDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="adm-banner warn">{{ t('prm.publishGate') }}</div>
          <div class="adm-field">
            <label>{{ t('prm.evalRunId') }} *</label>
            <input v-model="publishDialog.evalRunId" class="mono" :placeholder="t('prm.evalRunIdPh')" />
            <span class="adm-hint">{{ t('prm.evalLink') }}</span>
          </div>
          <div class="adm-field">
            <label>{{ t('prm.publishNote') }}</label>
            <input v-model="publishDialog.note" :placeholder="t('prm.publishNotePh')" />
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="publishDialog.saving" @click="publishDialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="publishDialog.saving" @click="submitPublish">
            {{ publishDialog.saving ? t('common.saving') : t('prm.publishBtn') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
