<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api } from '../../api/http'
import { toast } from '../../composables/useToast'
import { useReauth } from '../../composables/useReauth'
import { useI18n } from '../../composables/useI18n'
import { formatGmtLocal } from '../../utils/date'
import AdminReauthBar from '../../components/AdminReauthBar.vue'

interface ModelVO {
  modelId: string
  name: string
  provider: string
  modelName: string
  baseUrl?: string
  apiKeyMasked?: string
  capabilities?: string[]
  contextWindow?: number
  maxOutputTokens?: number
  enabled?: boolean
  version?: number
  updatedAt?: string
}

interface ModelRouteVO {
  scene: string
  primaryModelId?: string
  primaryModelName?: string
  fallbackModelId?: string
  fallbackModelName?: string
  temperature?: string
  maxTokens?: number
  timeoutMs?: number
  dailyTokenLimit?: number
  monthlyBudgetCent?: number
  currency?: string
  enabled?: boolean
  updatedAt?: string
}

interface TestResult {
  success?: boolean
  latencyMs?: number
  replySnippet?: string
  checkedAt?: string
  errorCode?: string
  errorMessage?: string
}

interface ModelDialog {
  mode: 'create' | 'edit'
  modelId: string
  name: string
  provider: string
  modelName: string
  baseUrl: string
  apiKey: string
  capabilities: string[]
  contextWindow: string
  maxOutputTokens: string
  enabled: boolean
  version: number
  saving: boolean
}

interface TestDialog {
  model: ModelVO
  prompt: string
  testing: boolean
  result: TestResult | null
}

interface RouteDialog {
  scene: string
  primaryModelId: string
  fallbackModelId: string
  temperature: string
  maxTokens: string
  timeoutMs: string
  dailyTokenLimit: string
  monthlyBudgetCent: string
  enabled: boolean
  saving: boolean
}

const { t } = useI18n()
const { verify, reset: resetReauth } = useReauth()

const PROVIDERS = ['DEEPSEEK', 'QWEN', 'ZHIPU', 'PRIVATE_OPENAI_COMPAT']
const CAPABILITIES = ['CHAT', 'EMBEDDING', 'ASR', 'OCR', 'RERANK']

const tab = ref<'models' | 'routes'>('models')
const models = ref<ModelVO[]>([])
const routes = ref<ModelRouteVO[]>([])
const loading = ref(false)
const modelDialog = ref<ModelDialog | null>(null)
const testDialog = ref<TestDialog | null>(null)
const routeDialog = ref<RouteDialog | null>(null)

const chatModels = computed(() =>
  models.value.filter((m) => !m.capabilities?.length || m.capabilities.includes('CHAT')),
)

async function loadModels() {
  loading.value = true
  try {
    models.value = (await api.get('/admin/models')) || []
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

async function loadRoutes() {
  loading.value = true
  try {
    routes.value = (await api.get('/admin/model_routes')) || []
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

function switchTab(next: 'models' | 'routes') {
  tab.value = next
  if (next === 'models') void loadModels()
  else void loadRoutes()
}

async function ensureToken(): Promise<string | null> {
  try {
    return await verify()
  } catch (e: any) {
    toast(e?.message || t('reauth.incomplete'))
    return null
  }
}

function openCreateModel() {
  modelDialog.value = {
    mode: 'create',
    modelId: '',
    name: '',
    provider: 'DEEPSEEK',
    modelName: '',
    baseUrl: '',
    apiKey: '',
    capabilities: ['CHAT'],
    contextWindow: '32768',
    maxOutputTokens: '2048',
    enabled: true,
    version: 0,
    saving: false,
  }
}

function openEditModel(m: ModelVO) {
  modelDialog.value = {
    mode: 'edit',
    modelId: m.modelId,
    name: m.name || '',
    provider: m.provider || 'DEEPSEEK',
    modelName: m.modelName || '',
    baseUrl: m.baseUrl || '',
    apiKey: '',
    capabilities: [...(m.capabilities || [])],
    contextWindow: m.contextWindow !== undefined && m.contextWindow !== null ? String(m.contextWindow) : '',
    maxOutputTokens: m.maxOutputTokens !== undefined && m.maxOutputTokens !== null ? String(m.maxOutputTokens) : '',
    enabled: m.enabled !== false,
    version: m.version ?? 0,
    saving: false,
  }
}

function toggleCap(cap: string) {
  const d = modelDialog.value
  if (!d) return
  const idx = d.capabilities.indexOf(cap)
  if (idx >= 0) d.capabilities.splice(idx, 1)
  else d.capabilities.push(cap)
}

function parseOptionalInt(v: string): number | null | 'invalid' {
  const s = v.trim()
  if (!s) return null
  if (!/^\d+$/.test(s)) return 'invalid'
  return Number(s)
}

async function saveModel() {
  const d = modelDialog.value
  if (!d || d.saving) return
  if (!d.name.trim()) {
    toast(t('mod.nameRequired'))
    return
  }
  if (!d.modelName.trim()) {
    toast(t('mod.modelNameRequired'))
    return
  }
  if (!d.baseUrl.trim()) {
    toast(t('mod.baseUrlRequired'))
    return
  }
  if (!d.capabilities.length) {
    toast(t('mod.capRequired'))
    return
  }
  const ctx = parseOptionalInt(d.contextWindow)
  const maxOut = parseOptionalInt(d.maxOutputTokens)
  if (ctx === 'invalid' || maxOut === 'invalid') {
    toast(t('mod.numInvalid'))
    return
  }
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  d.saving = true
  try {
    const body: Record<string, any> = {
      name: d.name.trim(),
      provider: d.provider,
      modelName: d.modelName.trim(),
      baseUrl: d.baseUrl.trim(),
      capabilities: d.capabilities,
      contextWindow: ctx === null ? undefined : ctx,
      maxOutputTokens: maxOut === null ? undefined : maxOut,
      enabled: d.enabled,
    }
    if (d.apiKey.trim()) body.apiKey = d.apiKey.trim()
    if (d.mode === 'create') {
      const created = await api.post<ModelVO>('/admin/models', body, true, { 'X-Reauth-Token': reauthToken })
      toast(t('mod.created', { name: created?.name || d.name.trim() }))
    } else {
      const updated = await api.put<ModelVO>(
        `/admin/models/${encodeURIComponent(d.modelId)}`,
        { ...body, version: d.version },
        true,
        { 'X-Reauth-Token': reauthToken },
      )
      toast(t('mod.updated', { name: updated?.name || d.name.trim() }))
    }
    modelDialog.value = null
    await loadModels()
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (modelDialog.value) modelDialog.value.saving = false
    resetReauth()
  }
}

function openTest(m: ModelVO) {
  testDialog.value = { model: m, prompt: '', testing: false, result: null }
}

async function runTest() {
  const d = testDialog.value
  if (!d || d.testing) return
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  d.testing = true
  d.result = null
  try {
    const res = await api.post<TestResult>(
      `/admin/models/${encodeURIComponent(d.model.modelId)}/tests`,
      { prompt: d.prompt.trim() || undefined },
      false,
      { 'X-Reauth-Token': reauthToken },
    )
    d.result = res || null
    if (res?.success) toast(t('mod.testOk', { ms: res.latencyMs ?? 0 }))
    else toast(t('mod.testFail', { msg: res?.errorMessage || res?.errorCode || '—' }))
  } catch {
    /* 拦截器已提示 */
  } finally {
    d.testing = false
    resetReauth()
  }
}

function openRoute(r: ModelRouteVO) {
  routeDialog.value = {
    scene: r.scene,
    primaryModelId: r.primaryModelId || '',
    fallbackModelId: r.fallbackModelId || '',
    temperature: r.temperature !== undefined && r.temperature !== null ? String(r.temperature) : '0.20',
    maxTokens: r.maxTokens !== undefined && r.maxTokens !== null ? String(r.maxTokens) : '2048',
    timeoutMs: r.timeoutMs !== undefined && r.timeoutMs !== null ? String(r.timeoutMs) : '60000',
    dailyTokenLimit: r.dailyTokenLimit !== undefined && r.dailyTokenLimit !== null ? String(r.dailyTokenLimit) : '0',
    monthlyBudgetCent: r.monthlyBudgetCent !== undefined && r.monthlyBudgetCent !== null ? String(r.monthlyBudgetCent) : '0',
    enabled: r.enabled !== false,
    saving: false,
  }
}

async function saveRoute() {
  const d = routeDialog.value
  if (!d || d.saving) return
  if (!d.primaryModelId) {
    toast(t('mod.primaryRequired'))
    return
  }
  const maxTokens = parseOptionalInt(d.maxTokens)
  const timeoutMs = parseOptionalInt(d.timeoutMs)
  const daily = parseOptionalInt(d.dailyTokenLimit)
  const budget = parseOptionalInt(d.monthlyBudgetCent)
  const tempNum = d.temperature.trim() === '' ? null : Number(d.temperature)
  if (
    maxTokens === 'invalid' ||
    timeoutMs === 'invalid' ||
    daily === 'invalid' ||
    budget === 'invalid' ||
    (tempNum !== null && (!Number.isFinite(tempNum) || tempNum < 0 || tempNum > 2))
  ) {
    toast(t('mod.numInvalid'))
    return
  }
  const reauthToken = await ensureToken()
  if (!reauthToken) return
  d.saving = true
  try {
    const body: Record<string, any> = {
      primaryModelId: d.primaryModelId,
      fallbackModelId: d.fallbackModelId || undefined,
      temperature: tempNum === null ? undefined : String(tempNum),
      maxTokens: maxTokens === null ? undefined : maxTokens,
      timeoutMs: timeoutMs === null ? undefined : timeoutMs,
      dailyTokenLimit: daily === null ? undefined : daily,
      monthlyBudgetCent: budget === null ? undefined : budget,
      enabled: d.enabled,
    }
    const updated = await api.put<ModelRouteVO>(
      `/admin/model_routes/${encodeURIComponent(d.scene)}`,
      body,
      true,
      { 'X-Reauth-Token': reauthToken },
    )
    toast(t('mod.routeUpdated', { scene: updated?.scene || d.scene }))
    routeDialog.value = null
    await loadRoutes()
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (routeDialog.value) routeDialog.value.saving = false
    resetReauth()
  }
}

function budgetText(cent?: number): string {
  if (cent === undefined || cent === null) return '—'
  return `¥${(Number(cent) / 100).toFixed(2)}`
}

onMounted(() => {
  void loadModels()
})
</script>

<template>
  <div class="adm-page">
    <div class="adm-head">
      <div class="adm-title">{{ t('console.models') }}</div>
      <div class="adm-actions">
        <button v-if="tab === 'models'" type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="loadModels">{{ t('common.refresh') }}</button>
        <button v-else type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="loadRoutes">{{ t('common.refresh') }}</button>
        <button v-if="tab === 'models'" type="button" class="btn btn-primary btn-sm" @click="openCreateModel">{{ t('mod.newBtn') }}</button>
      </div>
    </div>

    <AdminReauthBar />

    <div class="card adm-card">
      <div class="adm-tabs">
        <button type="button" class="adm-tab" :class="{ active: tab === 'models' }" @click="switchTab('models')">{{ t('mod.tabModels') }}</button>
        <button type="button" class="adm-tab" :class="{ active: tab === 'routes' }" @click="switchTab('routes')">{{ t('mod.tabRoutes') }}</button>
      </div>

      <!-- 模型列表 -->
      <template v-if="tab === 'models'">
        <div v-if="loading" class="adm-loading">{{ t('common.loading') }}</div>
        <div v-else-if="!models.length" class="adm-empty">{{ t('mod.empty') }}</div>
        <div v-else class="adm-table-wrap">
          <table style="width: 100%; border-collapse: collapse">
            <thead>
              <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
                <th>{{ t('common.name') }}</th>
                <th>{{ t('mod.thProvider') }}</th>
                <th>{{ t('mod.thModelName') }}</th>
                <th>{{ t('mod.thCaps') }}</th>
                <th>{{ t('mod.thContext') }}</th>
                <th>{{ t('mod.thApiKey') }}</th>
                <th>{{ t('common.status') }}</th>
                <th>{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="m in models" :key="m.modelId" style="border-bottom: 1px solid var(--line-muted)">
                <td class="cell-nowrap">{{ m.name }}</td>
                <td class="cell-nowrap"><span class="tag tag-gray">{{ m.provider }}</span></td>
                <td class="cell-mono">{{ m.modelName }}</td>
                <td>
                  <span v-for="c in m.capabilities || []" :key="c" class="tag tag-blue" style="margin: 1px 4px 1px 0">{{ c }}</span>
                </td>
                <td class="cell-nowrap">{{ m.contextWindow ?? '—' }}</td>
                <td class="cell-mono">{{ m.apiKeyMasked || '—' }}</td>
                <td class="cell-nowrap">
                  <span class="tag" :class="m.enabled !== false ? 'tag-green' : 'tag-gray'">
                    {{ m.enabled !== false ? t('common.enabled') : t('common.disabled') }}
                  </span>
                </td>
                <td class="cell-nowrap">
                  <div class="adm-actions">
                    <button type="button" class="btn btn-ghost btn-sm" @click="openEditModel(m)">{{ t('common.edit') }}</button>
                    <button type="button" class="btn btn-ghost btn-sm" @click="openTest(m)">{{ t('mod.testBtn') }}</button>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>

      <!-- 场景路由 -->
      <template v-else>
        <div v-if="loading" class="adm-loading">{{ t('common.loading') }}</div>
        <div v-else-if="!routes.length" class="adm-empty">{{ t('mod.routeEmpty') }}</div>
        <div v-else class="adm-table-wrap">
          <table style="width: 100%; border-collapse: collapse">
            <thead>
              <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
                <th>{{ t('mod.scene') }}</th>
                <th>{{ t('mod.primary') }}</th>
                <th>{{ t('mod.fallback') }}</th>
                <th>temperature</th>
                <th>maxTokens</th>
                <th>timeoutMs</th>
                <th>{{ t('mod.dailyTokenLimit') }}</th>
                <th>{{ t('mod.monthlyBudget') }}</th>
                <th>{{ t('common.status') }}</th>
                <th>{{ t('common.updatedAt') }}</th>
                <th>{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="r in routes" :key="r.scene" style="border-bottom: 1px solid var(--line-muted)">
                <td class="cell-nowrap"><span class="mono">{{ r.scene }}</span></td>
                <td class="cell-nowrap">{{ r.primaryModelName || r.primaryModelId || '—' }}</td>
                <td class="cell-nowrap">{{ r.fallbackModelName || r.fallbackModelId || '—' }}</td>
                <td>{{ r.temperature ?? '—' }}</td>
                <td>{{ r.maxTokens ?? '—' }}</td>
                <td>{{ r.timeoutMs ?? '—' }}</td>
                <td>{{ r.dailyTokenLimit ?? '—' }}</td>
                <td class="cell-nowrap">{{ budgetText(r.monthlyBudgetCent) }}</td>
                <td class="cell-nowrap">
                  <span class="tag" :class="r.enabled !== false ? 'tag-green' : 'tag-gray'">
                    {{ r.enabled !== false ? t('common.enabled') : t('common.disabled') }}
                  </span>
                </td>
                <td class="cell-nowrap">{{ r.updatedAt ? formatGmtLocal(r.updatedAt) : '—' }}</td>
                <td class="cell-nowrap">
                  <button type="button" class="btn btn-ghost btn-sm" @click="openRoute(r)">{{ t('common.edit') }}</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </div>

    <!-- 新增 / 编辑模型 -->
    <div v-if="modelDialog" class="modal-mask" @click.self="modelDialog = null">
      <div class="modal-card wide" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ modelDialog.mode === 'create' ? t('mod.newTitle') : t('mod.editTitle') }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="modelDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="form-row" style="margin-bottom: 0">
            <div class="adm-field" style="flex: 1">
              <label>{{ t('mod.name') }} *</label>
              <input v-model="modelDialog.name" />
            </div>
            <div class="adm-field" style="flex: 1">
              <label>{{ t('mod.provider') }} *</label>
              <select v-model="modelDialog.provider">
                <option v-for="p in PROVIDERS" :key="p" :value="p">{{ p }}</option>
              </select>
            </div>
          </div>
          <div class="form-row" style="margin-bottom: 0">
            <div class="adm-field" style="flex: 1">
              <label>{{ t('mod.modelName') }} *</label>
              <input v-model="modelDialog.modelName" class="mono" />
            </div>
            <div class="adm-field" style="flex: 1">
              <label>{{ t('mod.baseUrl') }} *</label>
              <input v-model="modelDialog.baseUrl" class="mono" placeholder="https://..." />
            </div>
          </div>
          <div class="adm-field">
            <label>{{ t('mod.apiKey') }}<template v-if="modelDialog.mode === 'edit'">（{{ t('mod.apiKeyKeep') }}）</template></label>
            <input v-model="modelDialog.apiKey" type="password" autocomplete="new-password" :placeholder="t('mod.apiKeyPh')" />
          </div>
          <div class="adm-field">
            <label>{{ t('mod.capabilities') }} *</label>
            <div class="adm-check-grid">
              <label v-for="c in CAPABILITIES" :key="c" class="adm-check">
                <input type="checkbox" :checked="modelDialog.capabilities.includes(c)" @change="toggleCap(c)" />
                {{ c }}
              </label>
            </div>
          </div>
          <div class="form-row" style="margin-bottom: 0">
            <div class="adm-field" style="flex: 1">
              <label>{{ t('mod.contextWindow') }}</label>
              <input v-model="modelDialog.contextWindow" inputmode="numeric" />
            </div>
            <div class="adm-field" style="flex: 1">
              <label>{{ t('mod.maxOutputTokens') }}</label>
              <input v-model="modelDialog.maxOutputTokens" inputmode="numeric" />
            </div>
          </div>
          <label class="adm-check">
            <input v-model="modelDialog.enabled" type="checkbox" />
            {{ t('mod.enabled') }}
          </label>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="modelDialog.saving" @click="modelDialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="modelDialog.saving" @click="saveModel">
            {{ modelDialog.saving ? t('common.saving') : t('common.save') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 连通性测试 -->
    <div v-if="testDialog" class="modal-mask" @click.self="testDialog = null">
      <div class="modal-card" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('mod.testTitle') }} · {{ testDialog.model.name }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="testDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="adm-field">
            <label>{{ t('mod.testPrompt') }}</label>
            <input v-model="testDialog.prompt" maxlength="100" :placeholder="t('mod.testPromptPh')" @keyup.enter="runTest" />
          </div>
          <div v-if="testDialog.result" class="adm-subcard">
            <div class="adm-actions" style="margin-bottom: 8px">
              <span class="tag" :class="testDialog.result.success ? 'tag-green' : 'tag-red'">
                {{ testDialog.result.success ? t('mod.testOk', { ms: testDialog.result.latencyMs ?? 0 }) : t('mod.testFail', { msg: testDialog.result.errorMessage || testDialog.result.errorCode || '—' }) }}
              </span>
              <span v-if="testDialog.result.checkedAt" class="adm-hint">{{ formatGmtLocal(testDialog.result.checkedAt) }}</span>
            </div>
            <div v-if="testDialog.result.replySnippet" class="adm-field">
              <label>{{ t('mod.testReply') }}</label>
              <div class="adm-code">{{ testDialog.result.replySnippet }}</div>
            </div>
            <div v-if="testDialog.result.errorCode" class="adm-hint mono">{{ t('mod.testError') }}: {{ testDialog.result.errorCode }}</div>
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="testDialog.testing" @click="testDialog = null">{{ t('common.close') }}</button>
          <button type="button" class="btn btn-primary" :disabled="testDialog.testing" @click="runTest">
            {{ testDialog.testing ? t('mod.testing') : t('mod.testRun') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 编辑场景路由 -->
    <div v-if="routeDialog" class="modal-mask" @click.self="routeDialog = null">
      <div class="modal-card" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('mod.routeTitle', { scene: routeDialog.scene }) }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="routeDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="adm-field">
            <label>{{ t('mod.primary') }} *</label>
            <select v-model="routeDialog.primaryModelId">
              <option value="">{{ t('mod.noneModel') }}</option>
              <option v-for="m in chatModels" :key="m.modelId" :value="m.modelId">{{ m.name }}（{{ m.modelName }}）</option>
            </select>
          </div>
          <div class="adm-field">
            <label>{{ t('mod.fallback') }}</label>
            <select v-model="routeDialog.fallbackModelId">
              <option value="">{{ t('mod.noneModel') }}</option>
              <option v-for="m in chatModels" :key="m.modelId" :value="m.modelId">{{ m.name }}（{{ m.modelName }}）</option>
            </select>
          </div>
          <div class="form-row" style="margin-bottom: 0; flex-wrap: wrap">
            <div class="adm-field" style="min-width: 150px">
              <label>{{ t('mod.temperature') }}</label>
              <input v-model="routeDialog.temperature" inputmode="decimal" />
            </div>
            <div class="adm-field" style="min-width: 150px">
              <label>{{ t('mod.maxTokens') }}</label>
              <input v-model="routeDialog.maxTokens" inputmode="numeric" />
            </div>
            <div class="adm-field" style="min-width: 150px">
              <label>{{ t('mod.timeoutMs') }}</label>
              <input v-model="routeDialog.timeoutMs" inputmode="numeric" />
            </div>
          </div>
          <div class="form-row" style="margin-bottom: 0; flex-wrap: wrap">
            <div class="adm-field" style="min-width: 150px">
              <label>{{ t('mod.dailyTokenLimit') }}</label>
              <input v-model="routeDialog.dailyTokenLimit" inputmode="numeric" />
            </div>
            <div class="adm-field" style="min-width: 180px">
              <label>{{ t('mod.monthlyBudget') }}</label>
              <input v-model="routeDialog.monthlyBudgetCent" inputmode="numeric" />
            </div>
          </div>
          <div class="adm-hint">{{ t('mod.monthlyBudgetHint') }}</div>
          <label class="adm-check">
            <input v-model="routeDialog.enabled" type="checkbox" />
            {{ t('mod.routeEnabled') }}
          </label>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="routeDialog.saving" @click="routeDialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="routeDialog.saving" @click="saveRoute">
            {{ routeDialog.saving ? t('common.saving') : t('common.save') }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
