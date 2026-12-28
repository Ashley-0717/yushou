<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

interface DocRow { documentId?: string; ico: string; name: string; meta: string }

const docs = ref<DocRow[]>([])
const activeDoc = ref(0)
const activeTitle = ref('')
const rewrite = ref('')
const summary = ref('')
const points = ref<Array<{ loc: string; text: string }>>([])
const loading = ref(false)
const loadError = ref('')
const fileInput = ref<HTMLInputElement | null>(null)
/** 上传密级（必填，L1 / L2 / L3；默认 L2，对应式样书测试数据） */
const sensitivity = ref('L2')

/** 查询我的文档 */
async function load() {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const d = await api.get('/documents', { pageSize: 50 })
    const list = d?.list || []
    docs.value = list.map((x: any) => ({
      documentId: String(x.documentId || x.id || ''),
      ico: '📄',
      name: x.name || x.fileName || x.title || '未命名文档',
      meta: `${x.fileType || x.docType || '文档'} · ${x.parseStatus || '—'}`,
    }))
    if (docs.value.length) {
      await selectDoc(0)
    } else {
      activeDoc.value = 0
      activeTitle.value = ''
      summary.value = ''
      points.value = []
    }
  } catch {
    docs.value = []
    activeTitle.value = ''
    summary.value = ''
    points.value = []
    loadError.value = '文档列表加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

/** 文档详情 + 解析结果 */
async function selectDoc(i: number) {
  activeDoc.value = i
  const d = docs.value[i]
  if (!d) return
  activeTitle.value = d.name
  summary.value = ''
  points.value = []
  if (!d.documentId) return
  try {
    const [detail, parse] = await Promise.all([
      api.get(`/documents/${d.documentId}`),
      api.get(`/documents/${d.documentId}/parse_result`),
    ])
    if (detail?.name || detail?.fileName) activeTitle.value = detail.name || detail.fileName
    const text = parse?.summary ?? parse?.content ?? detail?.summary
    if (typeof text === 'string' && text.trim()) summary.value = text.slice(0, 600)
    const blocks = parse?.blocks || parse?.keyPoints || parse?.pages || []
    if (Array.isArray(blocks) && blocks.length) {
      points.value = blocks.slice(0, 8).map((b: any, n: number) => ({
        loc: b.pageNo ? `P${b.pageNo}` : `P${n + 1}`,
        text: typeof b === 'string' ? b : (b.text || b.content || JSON.stringify(b)).slice(0, 120),
      }))
    }
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 生成文档摘要 */
async function generate() {
  const d = docs.value[activeDoc.value]
  if (!d?.documentId) {
    toast('请先上传或选择一份文档')
    return
  }
  try {
    const r = await api.post(`/documents/${d.documentId}/summaries`, { focus: rewrite.value || undefined }, true)
    toast(`摘要任务已受理：${r?.taskId || r?.id || '已提交'}`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 上传文档 */
async function onFileChange(e: Event) {
  const target = e.target as HTMLInputElement
  const file = target.files?.[0]
  if (!file) return
  const form = new FormData()
  form.append('file', file)
  form.append('name', file.name)
  form.append('sensitivityLevel', sensitivity.value)
  try {
    const d = await api.upload('/documents', form, true)
    toast(`上传成功：${d?.documentId || d?.id || file.name}`)
    await load()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    target.value = ''
  }
}

onMounted(load)
</script>

<template>
  <section class="page active">
    <div class="docs-layout">
      <div class="card" style="overflow: hidden">
        <div class="card-pad" style="border-bottom: 1px solid var(--border)">
          <div class="upload-zone" style="padding: 16px; cursor: pointer" @click="fileInput?.click()">
            <span style="font-size: 18px">📤</span> 上传文档开始处理
          </div>
          <input ref="fileInput" type="file" style="display: none" @change="onFileChange" />
          <div style="display: flex; justify-content: space-between; align-items: center; margin-top: 8px; gap: 8px; flex-wrap: wrap">
            <span style="font-size: 11.5px; color: var(--text-3)">支持 PDF / Word / PPT / 图片等常见格式</span>
            <div style="display: flex; align-items: center; gap: 8px">
              <label style="font-size: 11.5px; color: var(--text-3)">密级</label>
              <select v-model="sensitivity" aria-label="文档密级" style="font-size: 12px">
                <option value="L1">L1 公开</option>
                <option value="L2">L2 内部</option>
                <option value="L3">L3 敏感</option>
              </select>
              <button class="btn btn-ghost btn-sm" :disabled="loading" @click="load">
                {{ loading ? '加载中…' : '↻ 刷新列表' }}
              </button>
            </div>
          </div>
        </div>
        <div v-if="!docs.length" class="empty-hint" style="padding: 24px 16px">
          {{ loading ? '正在加载文档…' : (loadError || '暂无文档，请先上传一份文档') }}
        </div>
        <div
          v-for="(d, i) in docs"
          :key="d.documentId || d.name"
          class="doc-item"
          :class="{ active: activeDoc === i }"
          @click="selectDoc(i)"
        >
          <div class="doc-ico">{{ d.ico }}</div>
          <div>
            <div class="doc-name">{{ d.name }}</div>
            <div class="doc-meta">{{ d.meta }}</div>
          </div>
        </div>
      </div>

      <div>
        <div class="card card-pad">
          <template v-if="activeTitle">
            <div class="card-title">{{ activeTitle }}</div>

            <div class="minutes-section">
              <h4>AI 摘要</h4>
              <div class="minutes-text">{{ summary || '暂无摘要，可点击下方「生成」发起摘要任务' }}</div>
            </div>

            <div class="minutes-section">
              <h4>关键要点</h4>
              <div v-if="!points.length" class="empty-hint">暂无解析要点</div>
              <div v-for="p in points" :key="`${p.loc}-${p.text}`" class="point-item">
                <span class="point-loc">{{ p.loc }}</span>
                <span>{{ p.text }}</span>
              </div>
            </div>

            <div class="minutes-section">
              <h4>AI 改写 / 生成</h4>
              <div class="rewrite-row">
                <input
                  v-model="rewrite"
                  class="chat-input"
                  placeholder="例如：把第 12 页的排期风险写成一段向上汇报的说明…"
                  @keydown.enter.exact.prevent="generate"
                />
                <button class="btn btn-primary btn-sm" @click="generate">生成</button>
              </div>
            </div>
          </template>
          <div v-else class="empty-hint" style="padding: 48px 0">
            请选择或上传一份文档，查看解析结果与 AI 摘要
          </div>
        </div>
      </div>
    </div>
  </section>
</template>
