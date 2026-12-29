<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { api } from '../../api/http'
import { toast } from '../../composables/useToast'
import { useI18n } from '../../composables/useI18n'
import { formatGmtLocal } from '../../utils/date'

interface EvalSetVO {
  evalSetId: string
  name: string
  scene: string
  description?: string
  itemCount?: number
  createdAt?: string
  updatedAt?: string
}

interface EvalRunVO {
  runId: string
  evalSetId?: string
  evalSetName?: string
  status: string
  total?: number
  passed?: number
  passRate?: string
  passedFlag?: boolean
  metrics?: Record<string, unknown>
  startedAt?: string
  finishedAt?: string
  failureSamples?: Array<Record<string, unknown>>
  createdBy?: string
}

interface EvalItemForm {
  input: string
  expectedOutput: string
  criteria: string
  kbIds: string
}

interface SetDialog {
  name: string
  scene: string
  description: string
  items: EvalItemForm[]
  saving: boolean
}

interface RunDialog {
  evalSetId: string
  promptId: string
  promptVersion: string
  modelScene: string
  modelId: string
  note: string
  saving: boolean
}

interface RunTracker {
  runId: string
  run: EvalRunVO | null
}

const MAX_ITEMS = 200

const { t } = useI18n()

const tab = ref<'sets' | 'runs'>('sets')
const sets = ref<EvalSetVO[]>([])
const loading = ref(false)
const filters = reactive({ scene: '', keyword: '' })
const page = reactive({ pageNum: 1, pageSize: 20, total: 0, pages: 0 })

const setDialog = ref<SetDialog | null>(null)
const runDialog = ref<RunDialog | null>(null)
const trackers = ref<RunTracker[]>([])
const resultDetail = ref<EvalRunVO | null>(null)

let timer: number | undefined

const sceneOptions = computed(() => Array.from(new Set(sets.value.map((s) => s.scene).filter(Boolean))))

function emptyItem(): EvalItemForm {
  return { input: '', expectedOutput: '', criteria: '', kbIds: '' }
}

async function loadSets() {
  loading.value = true
  try {
    const params: Record<string, any> = { pageNum: page.pageNum, pageSize: page.pageSize }
    if (filters.scene.trim()) params.scene = filters.scene.trim()
    if (filters.keyword.trim()) params.keyword = filters.keyword.trim()
    const res = await api.get('/admin/eval_sets', params)
    sets.value = res?.list || []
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
  void loadSets()
}

function goPage(next: number) {
  if (next < 1 || (page.pages && next > page.pages)) return
  page.pageNum = next
  void loadSets()
}

function openSetDialog() {
  setDialog.value = { name: '', scene: '', description: '', items: [emptyItem()], saving: false }
}

function addItem() {
  const d = setDialog.value
  if (!d) return
  if (d.items.length >= MAX_ITEMS) {
    toast(t('evl.maxItems'))
    return
  }
  d.items.push(emptyItem())
}

function removeItem(index: number) {
  const d = setDialog.value
  if (!d) return
  if (d.items.length <= 1) return
  d.items.splice(index, 1)
}

async function submitSet() {
  const d = setDialog.value
  if (!d || d.saving) return
  if (!d.name.trim()) {
    toast(t('evl.nameRequired'))
    return
  }
  if (!d.scene.trim()) {
    toast(t('evl.sceneRequired'))
    return
  }
  if (!d.items.length) {
    toast(t('evl.itemsRequired'))
    return
  }
  if (d.items.length > MAX_ITEMS) {
    toast(t('evl.maxItems'))
    return
  }
  const items: Array<Record<string, unknown>> = []
  for (let i = 0; i < d.items.length; i += 1) {
    const it = d.items[i]
    if (!it.input.trim()) {
      toast(t('evl.itemInputRequired', { index: i + 1 }))
      return
    }
    if (!it.criteria.trim()) {
      toast(t('evl.itemCriteriaRequired', { index: i + 1 }))
      return
    }
    const item: Record<string, unknown> = { input: it.input.trim(), criteria: it.criteria.trim() }
    if (it.expectedOutput.trim()) item.expectedOutput = it.expectedOutput.trim()
    const kb = it.kbIds.split(/[\s,，]+/).map((s) => s.trim()).filter(Boolean)
    if (kb.length) item.knowledgeBaseIds = kb
    items.push(item)
  }
  d.saving = true
  try {
    const body: Record<string, any> = {
      name: d.name.trim(),
      scene: d.scene.trim(),
      items,
    }
    if (d.description.trim()) body.description = d.description.trim()
    const created = await api.post<EvalSetVO>('/admin/eval_sets', body)
    toast(t('evl.setCreated', { name: created?.name || d.name.trim() }))
    setDialog.value = null
    await loadSets()
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (setDialog.value) setDialog.value.saving = false
  }
}

function openRunDialog(set?: EvalSetVO) {
  runDialog.value = {
    evalSetId: set?.evalSetId || sets.value[0]?.evalSetId || '',
    promptId: '',
    promptVersion: '',
    modelScene: set?.scene || '',
    modelId: '',
    note: '',
    saving: false,
  }
}

async function submitRun() {
  const d = runDialog.value
  if (!d || d.saving) return
  if (!d.evalSetId) {
    toast(t('evl.evalSetRequired'))
    return
  }
  const target: Record<string, unknown> = {}
  if (d.promptId.trim()) target.promptId = d.promptId.trim()
  if (d.promptVersion.trim()) {
    const pv = Number(d.promptVersion.trim())
    if (Number.isFinite(pv)) target.promptVersion = Math.trunc(pv)
  }
  if (d.modelScene.trim()) target.modelRouteScene = d.modelScene.trim()
  if (d.modelId.trim()) target.modelId = d.modelId.trim()
  d.saving = true
  try {
    const body: Record<string, any> = { evalSetId: d.evalSetId, target }
    if (d.note.trim()) body.note = d.note.trim()
    const created = await api.post<{ runId: string; status?: string }>('/admin/eval_runs', body)
    const runId = created?.runId || ''
    toast(t('evl.runCreated', { runId }))
    if (runId) {
      trackers.value.unshift({ runId, run: created?.status ? { runId, status: created.status } : null })
      tab.value = 'runs'
      ensurePolling()
      void refreshAllActive()
    }
    runDialog.value = null
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (runDialog.value) runDialog.value.saving = false
  }
}

async function refreshTracker(tr: RunTracker) {
  try {
    const res = await api.get<EvalRunVO>(`/admin/eval_runs/${encodeURIComponent(tr.runId)}`, undefined, { silent: true })
    if (res) tr.run = res
    if (res && resultDetail.value && resultDetail.value.runId === res.runId) resultDetail.value = res
  } catch {
    /* 轮询静默失败，下一轮重试 */
  }
}

function isActiveRun(tr: RunTracker): boolean {
  return !tr.run || tr.run.status === 'PENDING' || tr.run.status === 'RUNNING'
}

async function refreshAllActive() {
  const active = trackers.value.filter(isActiveRun)
  await Promise.all(active.map((tr) => refreshTracker(tr)))
}

function stopPolling() {
  if (timer !== undefined) {
    window.clearInterval(timer)
    timer = undefined
  }
}

function ensurePolling() {
  if (timer !== undefined) return
  timer = window.setInterval(() => {
    if (!trackers.value.some(isActiveRun)) {
      stopPolling()
      return
    }
    void refreshAllActive()
  }, 2000)
}

function statusLabel(s?: string): string {
  const map: Record<string, string> = {
    PENDING: 'evl.statusPENDING',
    RUNNING: 'evl.statusRUNNING',
    SUCCEEDED: 'evl.statusSUCCEEDED',
    FAILED: 'evl.statusFAILED',
  }
  const key = map[String(s || '').toUpperCase()]
  return key ? t(key) : String(s || '—')
}

function statusClass(s?: string): string {
  if (s === 'SUCCEEDED') return 'tag-green'
  if (s === 'FAILED') return 'tag-red'
  if (s === 'RUNNING') return 'tag-blue'
  return 'tag-gray'
}

async function copyText(text?: string) {
  if (!text) return
  try {
    await navigator.clipboard.writeText(text)
    toast(t('common.copied'))
  } catch {
    /* 忽略剪贴板不可用 */
  }
}

function metricsText(m?: Record<string, unknown>): string {
  if (!m || !Object.keys(m).length) return '—'
  return JSON.stringify(m, null, 2)
}

onMounted(() => {
  void loadSets()
})

onUnmounted(() => {
  stopPolling()
})
</script>

<template>
  <div class="adm-page">
    <div class="adm-head">
      <div class="adm-title">{{ t('console.evals') }}</div>
      <div class="adm-actions">
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="loadSets">{{ t('common.refresh') }}</button>
        <button type="button" class="btn btn-primary btn-sm" @click="openSetDialog">{{ t('evl.newSetBtn') }}</button>
        <button type="button" class="btn btn-primary btn-sm" @click="openRunDialog()">{{ t('evl.runBtn') }}</button>
      </div>
    </div>

    <div class="card adm-card">
      <div class="adm-tabs">
        <button type="button" class="adm-tab" :class="{ active: tab === 'sets' }" @click="tab = 'sets'">{{ t('evl.tabSets') }}</button>
        <button type="button" class="adm-tab" :class="{ active: tab === 'runs' }" @click="tab = 'runs'">{{ t('evl.tabRuns') }}</button>
      </div>

      <!-- 评测集 -->
      <template v-if="tab === 'sets'">
        <div class="adm-toolbar">
          <div class="adm-field w-md">
            <label>{{ t('evl.scene') }}</label>
            <select v-model="filters.scene" @change="search">
              <option value="">{{ t('common.all') }}</option>
              <option v-for="s in sceneOptions" :key="s" :value="s">{{ s }}</option>
            </select>
          </div>
          <div class="adm-field w-lg">
            <label>{{ t('common.search') }}</label>
            <input v-model="filters.keyword" @keyup.enter="search" />
          </div>
          <button type="button" class="btn btn-primary btn-sm" :disabled="loading" @click="search">{{ t('common.query') }}</button>
        </div>

        <div v-if="loading" class="adm-loading">{{ t('common.loading') }}</div>
        <div v-else-if="!sets.length" class="adm-empty">{{ t('evl.emptySets') }}</div>
        <div v-else class="adm-table-wrap">
          <table style="width: 100%; border-collapse: collapse">
            <thead>
              <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
                <th>{{ t('evl.name') }}</th>
                <th>{{ t('evl.scene') }}</th>
                <th>{{ t('evl.thItems') }}</th>
                <th>{{ t('common.description') }}</th>
                <th>{{ t('common.updatedAt') }}</th>
                <th>{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="s in sets" :key="s.evalSetId" style="border-bottom: 1px solid var(--line-muted)">
                <td class="cell-nowrap">{{ s.name }}</td>
                <td class="cell-nowrap"><span class="tag tag-blue">{{ s.scene }}</span></td>
                <td>{{ s.itemCount ?? '—' }}</td>
                <td class="cell-wrap">{{ s.description || '—' }}</td>
                <td class="cell-nowrap">{{ s.updatedAt ? formatGmtLocal(s.updatedAt) : '—' }}</td>
                <td class="cell-nowrap">
                  <button type="button" class="btn btn-primary btn-sm" @click="openRunDialog(s)">{{ t('evl.runBtn') }}</button>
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
      </template>

      <!-- 评测运行（本次会话创建 + 自动轮询） -->
      <template v-else>
        <div class="adm-banner" style="margin-bottom: 12px">{{ t('evl.runsHint') }}</div>
        <div v-if="!trackers.length" class="adm-empty">{{ t('evl.trackedEmpty') }}</div>
        <div v-else class="adm-table-wrap">
          <table style="width: 100%; border-collapse: collapse">
            <thead>
              <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
                <th>{{ t('evl.runId') }}</th>
                <th>{{ t('evl.evalSet') }}</th>
                <th>{{ t('evl.status') }}</th>
                <th>{{ t('evl.progress') }}</th>
                <th>{{ t('evl.passRate') }}</th>
                <th>{{ t('evl.passedFlag') }}</th>
                <th>{{ t('evl.finishedAt') }}</th>
                <th>{{ t('common.actions') }}</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="tr in trackers" :key="tr.runId" style="border-bottom: 1px solid var(--line-muted)">
                <td class="cell-nowrap">
                  <span class="mono">{{ tr.runId }}</span>
                  <button type="button" class="audit-trace-btn" :title="t('common.copy')" @click="copyText(tr.runId)">⧉</button>
                </td>
                <td class="cell-nowrap">{{ tr.run?.evalSetName || tr.run?.evalSetId || '—' }}</td>
                <td class="cell-nowrap">
                  <span class="tag" :class="statusClass(tr.run?.status)">{{ statusLabel(tr.run?.status || 'PENDING') }}</span>
                </td>
                <td class="cell-nowrap">{{ tr.run ? `${tr.run.passed ?? 0} / ${tr.run.total ?? 0}` : '—' }}</td>
                <td class="cell-nowrap">{{ tr.run?.passRate ?? '—' }}</td>
                <td class="cell-nowrap">
                  <template v-if="tr.run && tr.run.passedFlag !== undefined && tr.run.passedFlag !== null">
                    <span class="tag" :class="tr.run.passedFlag ? 'tag-green' : 'tag-red'">
                      {{ tr.run.passedFlag ? t('evl.passedYes') : t('evl.passedNo') }}
                    </span>
                  </template>
                  <span v-else>—</span>
                </td>
                <td class="cell-nowrap">{{ tr.run?.finishedAt ? formatGmtLocal(tr.run.finishedAt) : '—' }}</td>
                <td class="cell-nowrap">
                  <button type="button" class="btn btn-ghost btn-sm" :disabled="!tr.run" @click="resultDetail = tr.run">{{ t('evl.viewResult') }}</button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </div>

    <!-- 新建评测集 -->
    <div v-if="setDialog" class="modal-mask" @click.self="setDialog = null">
      <div class="modal-card wide" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('evl.newSetTitle') }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="setDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="form-row" style="margin-bottom: 0">
            <div class="adm-field" style="flex: 1">
              <label>{{ t('evl.name') }} *</label>
              <input v-model="setDialog.name" />
            </div>
            <div class="adm-field" style="flex: 1">
              <label>{{ t('evl.scene') }} *</label>
              <input v-model="setDialog.scene" class="mono" :placeholder="t('evl.scenePh')" />
            </div>
          </div>
          <div class="adm-field">
            <label>{{ t('evl.desc') }}</label>
            <input v-model="setDialog.description" />
          </div>
          <div>
            <div class="adm-actions" style="margin-bottom: 8px">
              <div class="adm-section-title">{{ t('evl.itemsTitle', { count: setDialog.items.length }) }}</div>
              <span class="adm-toolbar-spacer"></span>
              <button type="button" class="btn btn-ghost btn-sm" @click="addItem">{{ t('evl.addItem') }}</button>
            </div>
            <div v-for="(it, idx) in setDialog.items" :key="idx" class="adm-subcard" style="margin-bottom: 8px">
              <div class="adm-actions" style="margin-bottom: 6px">
                <strong>#{{ idx + 1 }}</strong>
                <span class="adm-toolbar-spacer"></span>
                <button type="button" class="btn btn-ghost btn-sm" :disabled="setDialog.items.length <= 1" @click="removeItem(idx)">{{ t('evl.removeItem') }}</button>
              </div>
              <div class="adm-field" style="margin-bottom: 6px">
                <label>{{ t('evl.itemInput') }} *</label>
                <textarea v-model="it.input" style="min-height: 54px"></textarea>
              </div>
              <div class="form-row" style="margin-bottom: 0">
                <div class="adm-field" style="flex: 1">
                  <label>{{ t('evl.itemExpected') }}</label>
                  <textarea v-model="it.expectedOutput" style="min-height: 54px"></textarea>
                </div>
                <div class="adm-field" style="flex: 1">
                  <label>{{ t('evl.itemCriteria') }} *</label>
                  <textarea v-model="it.criteria" style="min-height: 54px"></textarea>
                </div>
              </div>
              <div class="adm-field" style="margin-top: 6px">
                <label>{{ t('evl.itemKbs') }}</label>
                <input v-model="it.kbIds" class="mono" />
              </div>
            </div>
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="setDialog.saving" @click="setDialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="setDialog.saving" @click="submitSet">
            {{ setDialog.saving ? t('common.creating') : t('common.create') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 发起评测运行 -->
    <div v-if="runDialog" class="modal-mask" @click.self="runDialog = null">
      <div class="modal-card" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('evl.runTitle') }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="runDialog = null">×</button>
        </div>
        <div class="modal-body">
          <div class="adm-field">
            <label>{{ t('evl.evalSet') }} *</label>
            <select v-model="runDialog.evalSetId">
              <option value="">—</option>
              <option v-for="s in sets" :key="s.evalSetId" :value="s.evalSetId">{{ s.name }}（{{ s.scene }}）</option>
            </select>
          </div>
          <div class="adm-hint">{{ t('evl.targetTitle') }}</div>
          <div class="form-row" style="margin-bottom: 0">
            <div class="adm-field" style="flex: 1">
              <label>{{ t('evl.promptId') }}</label>
              <input v-model="runDialog.promptId" class="mono" />
            </div>
            <div class="adm-field" style="flex: 1">
              <label>{{ t('evl.promptVersion') }}</label>
              <input v-model="runDialog.promptVersion" class="mono" inputmode="numeric" />
            </div>
          </div>
          <div class="form-row" style="margin-bottom: 0">
            <div class="adm-field" style="flex: 1">
              <label>{{ t('evl.modelScene') }}</label>
              <input v-model="runDialog.modelScene" class="mono" />
            </div>
            <div class="adm-field" style="flex: 1">
              <label>{{ t('evl.modelId') }}</label>
              <input v-model="runDialog.modelId" class="mono" />
            </div>
          </div>
          <div class="adm-field">
            <label>{{ t('evl.note') }}</label>
            <input v-model="runDialog.note" />
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" :disabled="runDialog.saving" @click="runDialog = null">{{ t('common.cancel') }}</button>
          <button type="button" class="btn btn-primary" :disabled="runDialog.saving" @click="submitRun">
            {{ runDialog.saving ? t('common.submitting') : t('evl.runBtn') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 评测结果详情 -->
    <div v-if="resultDetail" class="modal-mask" @click.self="resultDetail = null">
      <div class="modal-card wide" role="dialog" aria-modal="true">
        <div class="modal-head">
          <div class="modal-title">{{ t('evl.viewResult') }} · {{ resultDetail.runId }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="resultDetail = null">×</button>
        </div>
        <div class="modal-body">
          <dl class="adm-kv">
            <dt>{{ t('evl.runId') }}</dt>
            <dd class="mono">{{ resultDetail.runId }}</dd>
            <dt>{{ t('evl.evalSet') }}</dt>
            <dd>{{ resultDetail.evalSetName || resultDetail.evalSetId || '—' }}</dd>
            <dt>{{ t('evl.status') }}</dt>
            <dd>{{ statusLabel(resultDetail.status) }}</dd>
            <dt>{{ t('evl.progress') }}</dt>
            <dd>{{ resultDetail.passed ?? 0 }} / {{ resultDetail.total ?? 0 }}</dd>
            <dt>{{ t('evl.passRate') }}</dt>
            <dd>{{ resultDetail.passRate ?? '—' }}</dd>
            <dt>{{ t('evl.passedFlag') }}</dt>
            <dd>
              <span class="tag" :class="resultDetail.passedFlag ? 'tag-green' : 'tag-red'">
                {{ resultDetail.passedFlag ? t('evl.passedYes') : t('evl.passedNo') }}
              </span>
            </dd>
            <dt>{{ t('evl.startedAt') }}</dt>
            <dd>{{ resultDetail.startedAt ? formatGmtLocal(resultDetail.startedAt) : '—' }}</dd>
            <dt>{{ t('evl.finishedAt') }}</dt>
            <dd>{{ resultDetail.finishedAt ? formatGmtLocal(resultDetail.finishedAt) : '—' }}</dd>
            <dt>{{ t('evl.createdBy') }}</dt>
            <dd class="mono">{{ resultDetail.createdBy || '—' }}</dd>
          </dl>
          <div>
            <div class="adm-section-title">{{ t('evl.metrics') }}</div>
            <pre class="adm-code" style="margin: 0">{{ metricsText(resultDetail.metrics) }}</pre>
          </div>
          <div>
            <div class="adm-section-title">{{ t('evl.failureSamples') }}</div>
            <div v-if="resultDetail.failureSamples && resultDetail.failureSamples.length">
              <pre v-for="(sample, i) in resultDetail.failureSamples" :key="i" class="adm-code" style="margin: 6px 0 0">{{ JSON.stringify(sample, null, 2) }}</pre>
            </div>
            <div v-else class="adm-hint">—</div>
          </div>
        </div>
        <div class="modal-foot">
          <button type="button" class="btn btn-ghost" @click="resultDetail = null">{{ t('common.close') }}</button>
        </div>
      </div>
    </div>
  </div>
</template>
