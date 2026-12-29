<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { api } from '../../api/http'
import { toast } from '../../composables/useToast'
import { useReauth } from '../../composables/useReauth'
import { useI18n } from '../../composables/useI18n'
import { formatGmtLocal } from '../../utils/date'
import AdminReauthBar from '../../components/AdminReauthBar.vue'

interface ConnectorVO {
  connectorId: string
  code: string
  name: string
  enabled?: boolean
  config?: Record<string, string>
  credentialMasked?: Record<string, string>
  status?: string
  lastHealthCheckAt?: string
  version?: number
}

interface ToolVO {
  toolName: string
  displayName?: string
  description?: string
  connectorCode?: string
  riskLevel?: string
  requiresConfirmation?: boolean
  enabled?: boolean
  updatedAt?: string
}

interface ConnectorDialog {
  connector: ConnectorVO
  enabled: boolean
  configText: string
  appSecret: string
  encryptKey: string
  verificationToken: string
  saving: boolean
}

interface ConnectorTestResult {
  success?: boolean
  latencyMs?: number
  message?: string
  checkedAt?: string
}

interface TestDialog {
  connector: ConnectorVO
  testing: boolean
  result: ConnectorTestResult | null
}

const CREDENTIAL_KEYS = ['appSecret', 'encryptKey', 'verificationToken'] as const

const { t } = useI18n()
const { verify, reset: resetReauth } = useReauth()

const tab = ref<'connectors' | 'tools'>('connectors')
const connectors = ref<ConnectorVO[]>([])
const tools = ref<ToolVO[]>([])
const loading = ref(false)
const dialog = ref<ConnectorDialog | null>(null)
const testDialog = ref<TestDialog | null>(null)
const toolFilter = reactive({ connectorCode: '', keyword: '' })

const configSummary = (c: ConnectorVO): string => {
  const cfg = c.config || {}
  const keys = Object.keys(cfg)
  return keys.length ? keys.join(', ') : '—'
}

const credentialSummary = (c: ConnectorVO): string => {
  const masked = c.credentialMasked || {}
  const keys = Object.keys(masked)
  return keys.length ? keys.join(', ') : '—'
}

function statusLabel(s?: string): string {
  const key = `cnn.status${String(s || 'DISABLED').toUpperCase()}`
  const label = t(key)
  return label === key ? String(s || '—') : label
}

function statusClass(s?: string): string {
  if (s === 'HEALTHY') return 'tag-green'
  if (s === 'DEGRADED') return 'tag-orange'
  return 'tag-gray'
}

function riskLabel(s?: string): string {
  const key = `cnn.risk${String(s || '').toUpperCase()}`
  const label = t(key)
  return label === key ? String(s || '—') : label
}

async function loadConnectors() {
  loading.value = true
  try {
    connectors.value = (await api.get('/admin/connectors')) || []
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

async function loadTools() {
  loading.value = true
  try {
    const params: Record<string, any> = {}
    if (toolFilter.connectorCode) params.connectorCode = toolFilter.connectorCode
    if (toolFilter.keyword.trim()) params.keyword = toolFilter.keyword.trim()
    tools.value = (await api.get('/admin/tools', params)) || []
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

function switchTab(next: 'connectors' | 'tools') {
  tab.value = next
  if (next === 'connectors') void loadConnectors()
  else void loadTools()
}

async function ensureToken(): Promise<string | null> {
  try {
    return await verify()
  } catch (e: any) {
    toast(e?.message || t('reauth.incomplete'))
    return null
  }
}

function openEdit(c: ConnectorVO) {
  dialog.value = {
    connector: c,
    enabled: c.enabled !== false,
    configText: JSON.stringify(c.config || {}, null, 2),
    appSecret: '',
    encryptKey: '',
    verificationToken: '',
    saving: false,
  }
}

async function save() {
  const d = dialog.value
  if (!d || d.saving) return
  let config: Record<string, string> | undefined
  const text = d.configText.trim()
  if (text) {
    try {
      const parsed = JSON.parse(text)
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) throw new Error('not object')
      config = {}
      Object.entries(parsed as Record<string, unknown>).forEach(([k, v]) => {
        config![k] = v === null || v === undefined ? '' : String(v)
      })
    } catch {
      toast(t('cnn.configInvalid'))
      return
    }
  }
  const credential: Record<string, string> = {}
  if (d.appSecret.trim()) credential.appSecret = d.appSecret.trim()
  if (d.encryptKey.trim()) credential.encryptKey = d.encryptKey.trim()
  if (d.verificationToken.trim()) credential.verificationToken = d.verificationToken.trim()

  const reauthToken = await ensureToken()
  if (!reauthToken) return
  d.saving = true
  try {
    const body: Record<string, any> = {
      enabled: d.enabled,
      version: d.connector.version ?? 0,
    }
    if (config) body.config = config
    if (Object.keys(credential).length) body.credential = credential
    const updated = await api.put<ConnectorVO>(
      `/admin/connectors/${encodeURIComponent(d.connector.connectorId)}`,
      body,
      true,
      { 'X-Reauth-Token': reauthToken },
    )
    toast(t('cnn.updated', { name: updated?.name || d.connector.name }))
    dialog.value = null
    await loadConnectors()
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (dialog.value) dialog.value.saving = false
    resetReauth()
  }
}

function openTest(c: ConnectorVO) {
  testDialog.value = { connector: c, testing: false, result: null }
}

async function runTest() {
  const d = testDialog.value
  if (!d || d.testing) return
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  d.testing = true
  d.result = null
  try {
    const res = await api.post<ConnectorTestResult>(
      `/admin/connectors/${encodeURIComponent(d.connector.connectorId)}/tests`,
      {},
      false,
      { 'X-Reauth-Token': reauthToken },
    )
    d.result = res || null
    if (res?.success) toast(t('cnn.testOk', { ms: res.latencyMs ?? 0 }))
    else toast(t('cnn.testFail', { msg: res?.message || '—' }))
    await loadConnectors()
  } catch {
    /* 拦截器已提示 */
  } finally {
    d.testing = false
    resetReauth()
  }
}

const connectorOptions = computed(() => connectors.value.map((c) => ({ value: c.code, label: `${c.name}（${c.code}）` })))

onMounted(() => {
  void loadConnectors()
})
</script>

<template>
  <div class="adm-page">
    <div class="adm-head">
      <div class="adm-title">{{ t('console.connectors') }}</div>
      <div class="adm-actions">
        <button v-if="tab === 'connectors'" type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="loadConnectors">{{ t('common.refresh') }}</button>
        <button v-else type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="loadTools">{{ t('common.refresh') }}</button>
      </div>
    </div>

    <AdminReauthBar />

    <div class="card adm-card">
      <div class="adm-tabs">
        <button type="button" class="adm-tab" :class="{ active: tab === 'connectors' }" @click="switchTab('connectors')">{{ t('cnn.tabConnectors') }}</button>
        <button type="button" class="adm-tab" :class="{ active: tab === 'tools' }" @click="switchTab('tools')">{{ t('cnn.tabTools') }}</button>
      </div>

      <!-- 连接器 -->
      <template v-if="tab === 'connectors'">
        <div v-if="loading" class="adm-loading">{{ t('common.loading') }}</div>
        <div v-else-if="!connectors.length" class="adm-empty">{{ t('cnn.emptyConnectors') }}</div>
        <div v-else class="adm-table-wrap">
          <table style="width: 100%; border-collapse: collapse">
            <thead>
              <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
                <th>{{ t('common.name') }}</th>
                <th>{{ t('common.code') }}</th>
                <th>{{ t('cnn.thStatus') }}</th>
                <th>{{ t('cnn.thConfig') }}</th>
                <th>{{ t('cnn.thCredential') }}</th>
                <th>{{ t('cnn.thLastCheck') }}</th>
                <th>{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="c in connectors" :key="c.connectorId" style="border-bottom: 1px solid var(--line-muted)">
                <td class="cell-nowrap">{{ c.name }}</td>
                <td class="cell-mono">{{ c.code }}</td>
                <td class="cell-nowrap">
                  <span class="tag" :class="statusClass(c.status)">{{ statusLabel(c.status) }}</span>
                </td>
                <td class="cell-wrap mono">{{ configSummary(c) }}</td>
                <td class="cell-wrap mono">{{ credentialSummary(c) }}</td>
                <td class="cell-nowrap">{{ c.lastHealthCheckAt ? formatGmtLocal(c.lastHealthCheckAt) : '—' }}</td>
                <td class="cell-nowrap">
                  <div class="adm-actions">
                    <button type="button" class="btn btn-ghost btn-sm" @click="openEdit(c)">{{ t('common.edit') }}</button>
                    <button type="button" class="btn btn-ghost btn-sm" @click="openTest(c)">{{ t('cnn.testBtn') }}</button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>

      <!-- 工具注册表（只读） -->
      <template v-else>
        <div class="adm-toolbar">
          <div class="adm-field w-lg">
            <label>{{ t('cnn.thConnector') }}</label>
            <select v-model="toolFilter.connectorCode" @change="loadTools">
              <option value="">{{ t('cnn.toolFilterAll') }}</option>
              <option v-for="o in connectorOptions" :key="o.value" :value="o.value">{{ o.label }}</option>
            </select>
          </div>
          <div class="adm-field w-lg">
            <label>{{ t('common.search') }}</label>
            <input v-model="toolFilter.keyword" :placeholder="t('cnn.toolKeywordPh')" @keyup.enter="loadTools" />
          </div>
          <button type="button" class="btn btn-primary btn-sm" :disabled="loading" @click="loadTools">{{ t('common.query') }}</button>
        </div>

        <div v-if="loading" class="adm-loading">{{ t('common.loading') }}</div>
        <div v-else-if="!tools.length" class="adm-empty">{{ t('cnn.emptyTools') }}</div>
        <div v-else class="adm-table-wrap">
          <table style="width: 100%; border-collapse: collapse">
            <thead>
              <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
                <th>{{ t('cnn.thToolName') }}</th>
                <th>{{ t('cnn.thDisplayName') }}</th>
                <th>{{ t('cnn.thConnector') }}</th>
                <th>{{ t('cnn.thRisk') }}</th>
                <th>{{ t('cnn.thConfirm') }}</th>
                <th>{{ t('common.status') }}</th>
                <th>{{ t('common.description') }}</th>
                <th>{{ t('common.updatedAt') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="tool in tools" :key="tool.toolName" style="border-bottom: 1px solid var(--line-muted)">
                <td class="cell-mono cell-nowrap">{{ tool.toolName }}</td>
                <td class="cell-nowrap">{{ tool.displayName || '—' }}</td>
                <td class="cell-mono">{{ tool.connectorCode || '—' }}</td>
                <td class="cell-nowrap">
                  <span class="tag" :class="tool.riskLevel === 'WRITE_SENSITIVE' ? 'tag-orange' : 'tag-blue'">{{ riskLabel(tool.riskLevel) }}</span>
                </td>
                <td class="cell-nowrap">{{ tool.requiresConfirmation ? t('cnn.confirmRequired') : t('cnn.confirmNot') }}</td>
                <td class="cell-nowrap">
                  <span class="tag" :class="tool.enabled !== false ? 'tag-green' : 'tag-gray'">
                    {{ tool.enabled !== false ? t('common.enabled') : t('common.disabled') }}
                  </span>
                </td>
                <td class="cell-wrap">{{ tool.description || '—' }}</td>
                <td class="cell-nowrap">{{ tool.updatedAt ? formatGmtLocal(tool.updatedAt) : '—' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </div>

    <!-- 编辑连接器 -->
    <div v-if="dialog" class="modal-mask" @click.self="dialog = null">
      <div class="modal-card wide" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('cnn.editTitle', { name: dialog.connector.name }) }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="dialog = null">×</button>
        </div>
        <div class="modal-body">
          <label class="adm-check">
            <input v-model="dialog.enabled" type="checkbox" />
            {{ t('cnn.enabled') }}
          </label>
          <div class="adm-field">
            <label>{{ t('cnn.configLabel') }}</label>
            <textarea v-model="dialog.configText" class="mono" style="min-height: 140px" spellcheck="false"></textarea>
            <span class="adm-hint">{{ t('cnn.configHint') }}</span>
          </div>
          <div class="adm-field">
            <label>{{ t('cnn.credentialLabel') }}</label>
            <div class="form-row" style="margin-bottom: 0; flex-wrap: wrap">
              <div class="adm-field" v-for="k in CREDENTIAL_KEYS" :key="k" style="flex: 1; min-width: 180px">
                <label class="mono">{{ k }}</label>
                <input v-model="dialog[k]" type="password" autocomplete="new-password" :placeholder="t('cnn.credentialKeep')" />
              </div>
            </div>
            <span class="adm-hint">当前凭据：{{ credentialSummary(dialog.connector) }}</span>
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="dialog.saving" @click="dialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="dialog.saving" @click="save">
            {{ dialog.saving ? t('common.saving') : t('common.save') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 健康检查 -->
    <div v-if="testDialog" class="modal-mask" @click.self="testDialog = null">
      <div class="modal-card" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('cnn.testTitle') }} · {{ testDialog.connector.name }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="testDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div v-if="testDialog.result" class="adm-subcard">
            <div class="adm-actions" style="margin-bottom: 6px">
              <span class="tag" :class="testDialog.result.success ? 'tag-green' : 'tag-red'">
                {{ testDialog.result.success ? t('cnn.testOk', { ms: testDialog.result.latencyMs ?? 0 }) : t('cnn.testFail', { msg: testDialog.result.message || '—' }) }}
              </span>
              <span v-if="testDialog.result.checkedAt" class="adm-hint">{{ formatGmtLocal(testDialog.result.checkedAt) }}</span>
            </div>
            <div class="adm-hint mono">{{ testDialog.result.message || '—' }}</div>
          </div>
          <div v-else class="adm-hint">{{ t('cnn.testBtn') }}</div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="testDialog.testing" @click="testDialog = null">{{ t('common.close') }}</button>
          <button type="button" class="btn btn-primary" :disabled="testDialog.testing" @click="runTest">
            {{ testDialog.testing ? t('cnn.testing') : t('cnn.testBtn') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
