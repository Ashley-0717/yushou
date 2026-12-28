<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { api } from '../../api/http'
import { useI18n } from '../../composables/useI18n'
import { formatGmtLocal } from '../../utils/date'

interface SceneUsageItem {
  scene?: string
  name?: string
  count?: number
}

interface MetricsOverview {
  periodStart?: string
  periodEnd?: string
  activeUsers?: number
  totalUsers?: number
  taskTotal?: number
  taskCompletionRate?: string | number
  avgTaskElapsedMs?: number
  humanTakeoverRate?: string | number
  pendingConfirmationCount?: number
  sceneUsage?: SceneUsageItem[]
  modelCostCent?: number
  tokenTotal?: number
  apiSuccessRate?: string | number
  knowledge?: Record<string, any>
}

const route = useRoute()
const { t } = useI18n()

const isConsole = computed(() => route.path.startsWith('/admin'))
const pageTitle = computed(() => (isConsole.value ? t('console.overview') : t('console.teamOverview')))
const scopeText = computed(() => (isConsole.value ? t('console.currentTenant') : t('console.teamScope')))

const period = ref<'7d' | '30d'>('7d')
const data = ref<MetricsOverview | null>(null)
const loading = ref(false)
const failed = ref(false)

async function load() {
  loading.value = true
  failed.value = false
  try {
    data.value = (await api.get<MetricsOverview>('/admin/metrics/overview', { period: period.value })) || null
  } catch {
    failed.value = true
  } finally {
    loading.value = false
  }
}

function dash(v: unknown): string {
  return v === null || v === undefined || v === '' ? '—' : String(v)
}

function pct(v: unknown): string {
  if (v === null || v === undefined || v === '') return '—'
  const n = Number(v)
  if (!Number.isFinite(n)) return String(v)
  const p = Math.abs(n) <= 1 ? n * 100 : n
  return `${p.toFixed(1)}%`
}

function elapsed(v: unknown): string {
  if (v === null || v === undefined || v === '') return '—'
  const ms = Number(v)
  if (!Number.isFinite(ms)) return String(v)
  if (ms < 60000) return `${(ms / 1000).toFixed(1)} s`
  return `${(ms / 60000).toFixed(1)} min`
}

function money(cent: unknown): string {
  if (cent === null || cent === undefined || cent === '') return '—'
  const n = Number(cent)
  if (!Number.isFinite(n)) return String(cent)
  return `¥${(n / 100).toFixed(2)}`
}

function numText(v: unknown): string {
  if (v === null || v === undefined || v === '') return '—'
  const n = Number(v)
  return Number.isFinite(n) ? n.toLocaleString() : String(v)
}

const knowledge = computed(() => data.value?.knowledge || {})

const sceneRows = computed(() => {
  const list = data.value?.sceneUsage || []
  const rows = list.map((it) => ({
    name: String(it.scene ?? it.name ?? '—'),
    count: Number(it.count ?? 0) || 0,
  }))
  const max = rows.reduce((m, r) => Math.max(m, r.count), 0)
  return rows.map((r) => ({ ...r, width: max > 0 ? Math.max(2, Math.round((r.count / max) * 100)) : 0 }))
})

watch(period, () => {
  void load()
})

onMounted(() => {
  void load()
})
</script>

<template>
  <div class="adm-page">
    <div class="adm-head">
      <div>
        <div class="adm-title">{{ pageTitle }}</div>
      </div>
      <div class="adm-actions">
        <button type="button" class="btn btn-sm" :class="period === '7d' ? 'btn-primary' : 'btn-ghost'" @click="period = '7d'">
          {{ t('ov.period7d') }}
        </button>
        <button type="button" class="btn btn-sm" :class="period === '30d' ? 'btn-primary' : 'btn-ghost'" @click="period = '30d'">
          {{ t('ov.period30d') }}
        </button>
        <button type="button" class="btn btn-ghost btn-sm" :disabled="loading" @click="load">{{ t('common.refresh') }}</button>
      </div>
    </div>

    <div class="adm-banner">
      <span aria-hidden="true">ℹ️</span>
      <span>{{ t('ov.note', { scope: scopeText }) }}</span>
    </div>

    <div v-if="data?.periodStart || data?.periodEnd" class="adm-hint">
      {{ t('ov.range', { start: formatGmtLocal(data?.periodStart), end: formatGmtLocal(data?.periodEnd) }) }}
    </div>

    <div v-if="loading && !data" class="adm-loading">{{ t('ov.loading') }}</div>
    <div v-else-if="failed && !data" class="adm-empty">
      <button type="button" class="btn btn-ghost btn-sm" @click="load">{{ t('common.retry') }}</button>
    </div>

    <template v-else-if="data">
      <div class="ov-grid">
        <div class="card ov-card">
          <div class="ov-label">{{ t('ov.activeUsers') }}</div>
          <div class="ov-num">{{ numText(data.activeUsers) }}</div>
          <div class="ov-sub">{{ t('ov.activeSub', { active: numText(data.activeUsers), total: numText(data.totalUsers) }) }}</div>
        </div>
        <div class="card ov-card">
          <div class="ov-label">{{ t('ov.taskTotal') }}</div>
          <div class="ov-num">{{ numText(data.taskTotal) }}</div>
          <div class="ov-sub">&nbsp;</div>
        </div>
        <div class="card ov-card">
          <div class="ov-label">{{ t('ov.completionRate') }}</div>
          <div class="ov-num">{{ pct(data.taskCompletionRate) }}</div>
          <div class="ov-sub">&nbsp;</div>
        </div>
        <div class="card ov-card">
          <div class="ov-label">{{ t('ov.avgElapsed') }}</div>
          <div class="ov-num">{{ elapsed(data.avgTaskElapsedMs) }}</div>
          <div class="ov-sub">&nbsp;</div>
        </div>
        <div class="card ov-card">
          <div class="ov-label">{{ t('ov.humanTakeover') }}</div>
          <div class="ov-num">{{ pct(data.humanTakeoverRate) }}</div>
          <div class="ov-sub">&nbsp;</div>
        </div>
        <div class="card ov-card">
          <div class="ov-label">{{ t('ov.pendingConfirm') }}</div>
          <div class="ov-num">{{ numText(data.pendingConfirmationCount) }}</div>
          <div class="ov-sub">&nbsp;</div>
        </div>
        <div class="card ov-card">
          <div class="ov-label">{{ t('ov.modelCost') }}</div>
          <div class="ov-num">{{ money(data.modelCostCent) }}</div>
          <div class="ov-sub">{{ t('ov.tokensSub', { total: numText(data.tokenTotal) }) }}</div>
        </div>
        <div class="card ov-card">
          <div class="ov-label">{{ t('ov.apiSuccess') }}</div>
          <div class="ov-num">{{ pct(data.apiSuccessRate) }}</div>
          <div class="ov-sub">&nbsp;</div>
        </div>
      </div>

      <div class="card adm-card">
        <div class="adm-section-title" style="margin-bottom: 10px">{{ t('ov.knowledgeTitle') }}</div>
        <div class="ov-grid">
          <div class="adm-subcard">
            <div class="ov-label">{{ t('ov.kbCount') }}</div>
            <div class="ov-num">{{ dash(knowledge.kbCount) }}</div>
          </div>
          <div class="adm-subcard">
            <div class="ov-label">{{ t('ov.docCount') }}</div>
            <div class="ov-num">{{ dash(knowledge.documentCount) }}</div>
          </div>
          <div class="adm-subcard">
            <div class="ov-label">{{ t('ov.chunkCount') }}</div>
            <div class="ov-num">{{ dash(knowledge.chunkCount) }}</div>
          </div>
          <div class="adm-subcard">
            <div class="ov-label">{{ t('ov.dislikeRate') }}</div>
            <div class="ov-num">{{ pct(knowledge.dislikeRate) }}</div>
          </div>
        </div>
      </div>

      <div class="card adm-card">
        <div class="adm-section-title" style="margin-bottom: 10px">{{ t('ov.sceneUsage') }}</div>
        <div v-if="sceneRows.length" class="ov-bars">
          <div v-for="row in sceneRows" :key="row.name" class="ov-bar-row">
            <div class="ov-bar-name" :title="row.name">{{ row.name }}</div>
            <div class="bar-track"><div class="bar-fill" :style="{ width: row.width + '%' }"></div></div>
            <div class="ov-bar-val">{{ row.count }}</div>
          </div>
        </div>
        <div v-else class="adm-empty">{{ t('ov.emptyScenes') }}</div>
      </div>
    </template>
  </div>
</template>
