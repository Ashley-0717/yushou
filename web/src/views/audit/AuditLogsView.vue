<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { api } from '../../api/http'
import { toast } from '../../composables/useToast'
import { useI18n } from '../../composables/useI18n'
import { useUser } from '../../composables/useUser'
import { markAuditQuery } from '../../composables/useAuditStatus'
import { roleLabels } from '../../utils/labels'
import { formatGmtLocal, localInputToGmt } from '../../utils/date'

interface AuditLog {
  auditId: string
  traceId?: string
  taskId?: string
  tenantId?: string
  userId?: string
  userName?: string
  roleCodes?: string[]
  actorType?: string
  action?: string
  resourceType?: string
  resourceId?: string
  result?: string
  errorCode?: string
  agentCode?: string
  toolName?: string
  paramsDigest?: string
  resultDigest?: string
  confirmUserId?: string
  confirmAt?: string
  clientIp?: string
  userAgent?: string
  occurredAt?: string
  errorMessage?: string
}

interface ExportTaskResp {
  exportId: string
  status: string
  downloadUrl?: string
  error?: Record<string, string>
}

class ExportError extends Error {}

function toLocalInput(d: Date): string {
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`
}

const { t } = useI18n()
const { hasPermission } = useUser()
const canExport = computed(() => hasPermission('audit:export'))

const defaultRange = () => {
  const now = new Date()
  return {
    start: toLocalInput(new Date(now.getTime() - 7 * 86400000)),
    end: toLocalInput(now),
  }
}

const filters = reactive({
  traceId: '',
  taskId: '',
  userId: '',
  action: '',
  resourceType: '',
  result: '',
  ...defaultRange(),
})

const list = ref<AuditLog[]>([])
const loading = ref(false)
const queried = ref(false)
const page = reactive({ pageNum: 1, pageSize: 20, total: 0, pages: 0 })

const detail = ref<AuditLog | null>(null)
const detailLoading = ref(false)
const exporting = ref(false)

function rangeParams(): { startTime: string; endTime: string } | null {
  const startMs = new Date(filters.start).getTime()
  const endMs = new Date(filters.end).getTime()
  if (Number.isNaN(startMs) || Number.isNaN(endMs) || endMs < startMs) {
    toast(t('audit.rangeInvalid'))
    return null
  }
  if (endMs - startMs > 90 * 86400000) {
    toast(t('audit.rangeTooLong'))
    return null
  }
  return { startTime: localInputToGmt(filters.start), endTime: localInputToGmt(filters.end) }
}

/** 仅点「查询」发请求：每次查询本身会被服务端记入审计，不自动轮询 */
async function query(resetPage = true) {
  if (loading.value) return
  const range = rangeParams()
  if (!range) return
  if (resetPage) page.pageNum = 1
  const params: Record<string, any> = {
    pageNum: page.pageNum,
    pageSize: page.pageSize,
    sortBy: 'occurredAt',
    sortOrder: 'DESC',
  }
  const text: Array<[string, string]> = [
    ['traceId', filters.traceId],
    ['taskId', filters.taskId],
    ['userId', filters.userId],
    ['action', filters.action],
    ['resourceType', filters.resourceType],
    ['result', filters.result],
  ]
  text.forEach(([k, v]) => {
    const s = v.trim()
    if (s) params[k] = s
  })
  params.startTime = range.startTime
  params.endTime = range.endTime

  loading.value = true
  try {
    const res = await api.get('/admin/audit_logs', params)
    list.value = res?.list || []
    page.total = res?.total || 0
    page.pages = res?.pages || 0
    queried.value = true
    markAuditQuery()
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

function activeFilterOptions(): Record<string, string> {
  const options: Record<string, string> = {}
  const text: Array<[string, string]> = [
    ['traceId', filters.traceId],
    ['taskId', filters.taskId],
    ['userId', filters.userId],
    ['action', filters.action],
    ['resourceType', filters.resourceType],
    ['result', filters.result],
  ]
  text.forEach(([k, v]) => {
    const s = v.trim()
    if (s) options[k] = s
  })
  return options
}

function triggerDownload(url: string) {
  const a = document.createElement('a')
  a.href = url
  a.target = '_blank'
  a.rel = 'noopener'
  document.body.appendChild(a)
  a.click()
  a.remove()
}

async function waitExportDone(exportId: string): Promise<ExportTaskResp> {
  for (let i = 0; i < 40; i++) {
    const task = await api.get<ExportTaskResp>(`/exports/${encodeURIComponent(exportId)}`)
    const status = String(task?.status || '').toUpperCase()
    if (status === 'SUCCEEDED') return task
    if (status === 'FAILED') {
      throw new ExportError(task?.error?.errorMessage || t('audit.exportFailed'))
    }
    await new Promise((resolve) => setTimeout(resolve, 800))
  }
  throw new ExportError(t('audit.exportTimeout'))
}

/** 按当前筛选条件创建审计 CSV 导出任务，轮询完成后触发下载；不修改审计数据 */
async function exportAuditCsv() {
  if (exporting.value || loading.value) return
  const range = rangeParams()
  if (!range) return
  exporting.value = true
  try {
    const options = {
      ...activeFilterOptions(),
      startTime: range.startTime,
      endTime: range.endTime,
      sortBy: 'occurredAt',
      sortOrder: 'DESC',
    }
    const created = await api.post<{ exportId: string; status: string }>(
      '/exports',
      { sourceType: 'AUDIT_LOG', format: 'CSV', options },
      true,
    )
    if (!created?.exportId) throw new ExportError(t('audit.exportFailed'))
    const done = await waitExportDone(created.exportId)
    if (!done.downloadUrl) throw new ExportError(t('audit.exportFailed'))
    triggerDownload(done.downloadUrl)
    toast(t('audit.exportSuccess'))
  } catch (e) {
    if (e instanceof ExportError) toast(e.message)
  } finally {
    exporting.value = false
  }
}

function resetFilters() {
  filters.traceId = ''
  filters.taskId = ''
  filters.userId = ''
  filters.action = ''
  filters.resourceType = ''
  filters.result = ''
  const r = defaultRange()
  filters.start = r.start
  filters.end = r.end
  void query(true)
}

function goPage(next: number) {
  if (next < 1 || (page.pages && next > page.pages)) return
  page.pageNum = next
  void query(false)
}

function filterByTrace(trace?: string) {
  if (!trace) return
  filters.traceId = trace
  void query(true)
}

async function openDetail(auditId: string) {
  detailLoading.value = true
  try {
    const res = await api.get<AuditLog>(`/admin/audit_logs/${encodeURIComponent(auditId)}`, undefined, { silent: true })
    detail.value = res || null
    markAuditQuery()
  } catch {
    detail.value = null
    toast(t('audit.detailMissing'))
  } finally {
    detailLoading.value = false
  }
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

function dash(v?: string | null): string {
  return v && String(v).trim() ? String(v) : '—'
}

function roleText(roles?: string[]): string {
  if (!roles?.length) return '—'
  return roleLabels(roles).join(' / ')
}

function actorTypeText(v?: string): string {
  const map: Record<string, string> = {
    USER: 'audit.actorUser',
    AGENT_ON_BEHALF: 'audit.actorAgent',
    SERVICE: 'audit.actorService',
  }
  const key = map[String(v || '').toUpperCase()]
  return key ? t(key) : dash(v)
}

function resultText(v?: string): string {
  return String(v || '').toUpperCase() === 'FAILED' ? t('audit.fResultFailed') : String(v || '').toUpperCase() === 'SUCCESS' ? t('audit.fResultSuccess') : dash(v)
}

const resultOptions = computed(() => [
  { value: '', label: t('audit.fResultAll') },
  { value: 'SUCCESS', label: t('audit.fResultSuccess') },
  { value: 'FAILED', label: t('audit.fResultFailed') },
])

onMounted(() => {
  void query(true)
})
</script>

<template>
  <div class="adm-page">
    <div class="audit-banner">
      <span aria-hidden="true">🔒</span>
      <span>{{ t('audit.banner') }}</span>
    </div>

    <div class="card adm-card">
      <div class="audit-filters">
        <div class="adm-field wide">
          <label>{{ t('audit.fTraceId') }}</label>
          <input v-model="filters.traceId" class="mono" :placeholder="t('common.exactId')" @keyup.enter="query(true)" />
        </div>
        <div class="adm-field">
          <label>{{ t('audit.fTaskId') }}</label>
          <input v-model="filters.taskId" class="mono" @keyup.enter="query(true)" />
        </div>
        <div class="adm-field">
          <label>{{ t('audit.fUserId') }}</label>
          <input v-model="filters.userId" class="mono" @keyup.enter="query(true)" />
        </div>
        <div class="adm-field">
          <label>{{ t('audit.fAction') }}</label>
          <input v-model="filters.action" class="mono" @keyup.enter="query(true)" />
        </div>
        <div class="adm-field">
          <label>{{ t('audit.fResourceType') }}</label>
          <input v-model="filters.resourceType" @keyup.enter="query(true)" />
        </div>
        <div class="adm-field">
          <label>{{ t('audit.fResult') }}</label>
          <select v-model="filters.result">
            <option v-for="o in resultOptions" :key="o.value" :value="o.value">{{ o.label }}</option>
          </select>
        </div>
        <div class="adm-field wide">
          <label>{{ t('audit.fStart') }}</label>
          <input v-model="filters.start" type="datetime-local" />
        </div>
        <div class="adm-field wide">
          <label>{{ t('audit.fEnd') }}</label>
          <input v-model="filters.end" type="datetime-local" />
        </div>
        <div class="adm-actions">
          <button type="button" class="btn btn-primary btn-sm" :disabled="loading" @click="query(true)">
            {{ loading ? t('audit.querying') : t('common.query') }}
          </button>
          <button type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="resetFilters">
            {{ t('common.reset') }}
          </button>
          <button
            v-if="canExport"
            type="button"
            class="btn btn-ghost btn-sm"
            :disabled="exporting || loading"
            @click="exportAuditCsv"
          >
            {{ exporting ? t('audit.exporting') : t('audit.exportCsv') }}
          </button>
        </div>
      </div>

      <div v-if="loading" class="adm-loading">{{ t('common.loading') }}</div>
      <div v-else-if="!list.length" class="adm-empty">{{ t('audit.empty') }}</div>
      <div v-else class="adm-table-wrap audit-table">
        <table style="width: 100%; border-collapse: collapse">
          <thead>
            <tr style="text-align: left; color: var(--text-3); border-bottom: 1px solid var(--border)">
              <th>{{ t('audit.thTime') }}</th>
              <th>{{ t('audit.thActor') }}</th>
              <th>{{ t('audit.thActorType') }}</th>
              <th>{{ t('audit.thAction') }}</th>
              <th>{{ t('audit.thResource') }}</th>
              <th>{{ t('audit.thResult') }}</th>
              <th>{{ t('audit.thErrorCode') }}</th>
              <th>{{ t('audit.thIp') }}</th>
              <th>{{ t('audit.thTrace') }}</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="row in list"
              :key="row.auditId"
              class="audit-row"
              style="border-bottom: 1px solid #f3f4f6"
              @click="openDetail(row.auditId)"
            >
              <td class="cell-nowrap" :title="dash(row.occurredAt)">
                {{ row.occurredAt ? formatGmtLocal(row.occurredAt) : '—' }}
              </td>
              <td>
                <div>{{ dash(row.userName || row.userId) }}</div>
                <div class="adm-hint">{{ roleText(row.roleCodes) }}</div>
              </td>
              <td class="cell-nowrap">{{ actorTypeText(row.actorType) }}</td>
              <td class="cell-nowrap"><span class="mono">{{ dash(row.action) }}</span></td>
              <td class="cell-nowrap">
                <div>{{ dash(row.resourceType) }}</div>
                <div v-if="row.resourceId" class="adm-hint mono">{{ row.resourceId }}</div>
              </td>
              <td class="cell-nowrap">
                <span class="audit-result-tag" :class="row.result === 'FAILED' ? 'fail' : 'ok'">{{ resultText(row.result) }}</span>
              </td>
              <td class="cell-nowrap mono">{{ dash(row.errorCode) }}</td>
              <td class="cell-nowrap mono">{{ dash(row.clientIp) }}</td>
              <td class="cell-nowrap">
                <span
                  v-if="row.traceId"
                  class="audit-trace"
                  :title="t('audit.filterTrace')"
                  @click.stop="filterByTrace(row.traceId)"
                >{{ row.traceId }}</span>
                <span v-else>—</span>
                <button
                  v-if="row.traceId"
                  type="button"
                  class="audit-trace-btn"
                  :title="t('common.copy')"
                  @click.stop="copyText(row.traceId)"
                >⧉</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div v-if="queried && page.total > 0" class="adm-pager">
        <span class="adm-pager-info">{{ t('common.pageInfo', { page: page.pageNum, pages: page.pages || 1, total: page.total }) }}</span>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading || page.pageNum <= 1" @click="goPage(page.pageNum - 1)">
          {{ t('common.prevPage') }}
        </button>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading || page.pageNum >= (page.pages || 1)" @click="goPage(page.pageNum + 1)">
          {{ t('common.nextPage') }}
        </button>
      </div>
    </div>

    <div v-if="detailLoading" class="adm-loading">{{ t('common.loading') }}</div>

    <!-- 只读详情抽屉：无任何编辑入口 -->
    <div v-if="detail" class="audit-drawer-mask" @click.self="detail = null">
      <aside class="audit-drawer" role="dialog" aria-modal="true">
        <div class="audit-drawer-head">
          <div class="modal-title">{{ t('audit.detailTitle') }}</div>
          <button type="button" class="modal-close" :aria-label="t('common.close')" @click="detail = null">×</button>
        </div>
        <div class="audit-drawer-body">
          <section>
            <div class="audit-drawer-section-title">{{ t('audit.secSubject') }}</div>
            <dl class="adm-kv">
              <dt>{{ t('audit.kUser') }}</dt>
              <dd>{{ dash(detail.userName) }}</dd>
              <dt>{{ t('audit.kUserId') }}</dt>
              <dd class="mono">{{ dash(detail.userId) }}</dd>
              <dt>{{ t('audit.kRoles') }}</dt>
              <dd>{{ roleText(detail.roleCodes) }}</dd>
              <dt>{{ t('audit.kActorType') }}</dt>
              <dd>{{ actorTypeText(detail.actorType) }}</dd>
              <dt>{{ t('audit.kConfirmUser') }}</dt>
              <dd class="mono">{{ dash(detail.confirmUserId) }}</dd>
              <dt>{{ t('audit.kConfirmAt') }}</dt>
              <dd>{{ detail.confirmAt ? formatGmtLocal(detail.confirmAt) : '—' }}</dd>
            </dl>
          </section>

          <section>
            <div class="audit-drawer-section-title">{{ t('audit.secObject') }}</div>
            <dl class="adm-kv">
              <dt>{{ t('audit.kResourceType') }}</dt>
              <dd>{{ dash(detail.resourceType) }}</dd>
              <dt>{{ t('audit.kResourceId') }}</dt>
              <dd class="mono">{{ dash(detail.resourceId) }}</dd>
              <dt>{{ t('audit.kResult') }}</dt>
              <dd>
                <span class="audit-result-tag" :class="detail.result === 'FAILED' ? 'fail' : 'ok'">{{ resultText(detail.result) }}</span>
              </dd>
              <dt>{{ t('audit.kErrorCode') }}</dt>
              <dd class="mono">{{ dash(detail.errorCode) }}</dd>
              <dt>{{ t('audit.kErrorMsg') }}</dt>
              <dd>{{ dash(detail.errorMessage) }}</dd>
              <dt>{{ t('audit.kAgentCode') }}</dt>
              <dd class="mono">{{ dash(detail.agentCode) }}</dd>
              <dt>{{ t('audit.kToolName') }}</dt>
              <dd class="mono">{{ dash(detail.toolName) }}</dd>
            </dl>
          </section>

          <section>
            <div class="audit-drawer-section-title">{{ t('audit.secForensics') }}</div>
            <dl class="adm-kv">
              <dt>{{ t('audit.kAuditId') }}</dt>
              <dd class="mono">{{ dash(detail.auditId) }}</dd>
              <dt>{{ t('audit.kTraceId') }}</dt>
              <dd class="mono">{{ dash(detail.traceId) }}</dd>
              <dt>{{ t('audit.kTaskId') }}</dt>
              <dd class="mono">{{ dash(detail.taskId) }}</dd>
              <dt>{{ t('audit.kTenantId') }}</dt>
              <dd class="mono">{{ dash(detail.tenantId) }}</dd>
              <dt>{{ t('audit.kParamsDigest') }}</dt>
              <dd class="mono">{{ dash(detail.paramsDigest) }}</dd>
              <dt>{{ t('audit.kResultDigest') }}</dt>
              <dd class="mono">{{ dash(detail.resultDigest) }}</dd>
              <dt>{{ t('audit.kClientIp') }}</dt>
              <dd class="mono">{{ dash(detail.clientIp) }}</dd>
              <dt>{{ t('audit.kUserAgent') }}</dt>
              <dd class="mono">{{ dash(detail.userAgent) }}</dd>
              <dt>{{ t('audit.kOccurredAt') }}</dt>
              <dd class="mono">{{ dash(detail.occurredAt) }}</dd>
            </dl>
          </section>
        </div>
      </aside>
    </div>
  </div>
</template>
