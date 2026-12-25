<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

interface DocRow { documentId?: string; ico: string; name: string; meta: string }

const docs = ref<DocRow[]>([
  { ico: '📊', name: 'Q4 产品方案 V2.pdf', meta: 'PDF · 42页 · 已解析' },
  { ico: '📋', name: '费用报销管理办法.docx', meta: 'Word · 12页 · 已索引' },
  { ico: '🖼️', name: '合同扫描件_01.pdf', meta: '扫描件 · OCR已完成' },
  { ico: '📈', name: '2026 Q3 经营分析.pptx', meta: 'PPT · 28页 · 已解析' },
])

const activeDoc = ref(0)
const activeTitle = ref('Q4 产品方案 V2.pdf')
const rewrite = ref('')
const summary = ref('该文档为 Q4 产品版本方案，涵盖版本范围、里程碑、资源评估与风险分析四部分。核心变化：新增导出模板与权限审计页，智能拆解延期至 V1.1，整体排期延后两周。')
const points = ref([
  { loc: 'P3', text: 'Q4 版本冻结范围：导出模板＋权限审计页' },
  { loc: 'P7', text: '智能拆解因设计资源不足延期至 V1.1' },
  { loc: 'P12', text: '整体排期延后 2 周，V1.0 试点目标调整为 3 月' },
  { loc: 'P18', text: '风险：前端人力缺口 1 人，需协调支持' },
])
const live = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)

/** 8.2 查询我的文档 */
async function load() {
  try {
    const d = await api.get('/documents', { pageSize: 50 })
    live.value = true
    const list = d?.list || []
    if (!list.length) {
      toast('8.2 返回 0 个文档，继续展示原型数据')
      return
    }
    docs.value = list.map((x: any) => ({
      documentId: String(x.documentId || x.id || ''),
      ico: '📄',
      name: x.name || x.fileName || x.title || '未命名文档',
      meta: `${x.fileType || x.docType || '文档'} · ${x.parseStatus || '—'}`,
    }))
    activeDoc.value = 0
    activeTitle.value = docs.value[0].name
  } catch {
    live.value = false
  }
}

/** 8.3 文档详情 + 8.5 解析结果 */
async function selectDoc(i: number) {
  activeDoc.value = i
  const d = docs.value[i]
  activeTitle.value = d.name
  if (!d.documentId) {
    toast('已切换文档（原型数据）')
    return
  }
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
    toast(`已加载 8.3 详情与 8.5 解析结果（${points.value.length} 个要点）`)
  } catch {
    /* 拦截器已提示 */
  }
}

/** 8.6 生成文档摘要（写操作需 Idempotency-Key） */
async function generate() {
  const d = docs.value[activeDoc.value]
  if (!d?.documentId) {
    toast('当前为原型文档，先上传一份文档才能调用 8.6')
    return
  }
  try {
    const r = await api.post(`/documents/${d.documentId}/summaries`, { focus: rewrite.value || undefined }, true)
    toast(`摘要任务已受理：${r?.taskId || r?.id || 'ok'}`)
  } catch {
    /* 拦截器已提示 */
  }
}

/** 8.1 上传文档（multipart/form-data，写操作需 Idempotency-Key） */
async function onFileChange(e: Event) {
  const target = e.target as HTMLInputElement
  const file = target.files?.[0]
  if (!file) return
  const form = new FormData()
  form.append('file', file)
  form.append('name', file.name)
  try {
    const d = await api.upload('/documents', form, true)
    toast(`上传成功：${d?.documentId || d?.id || file.name}`)
    await load()
  } catch {
    /* 拦截器已提示 */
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
            <span style="font-size: 18px">📤</span> 上传文档开始处理（8.1）
          </div>
          <input ref="fileInput" type="file" style="display: none" @change="onFileChange" />
          <div style="font-size: 11px; color: var(--text-3); margin-top: 6px">
            {{ live ? '● 已连后端（8.2）' : '○ 原型数据' }}
          </div>
        </div>
        <div
          v-for="(d, i) in docs"
          :key="d.name"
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
          <div class="card-title">
            {{ activeTitle }}
            <span class="tag tag-green">解析完成</span>
          </div>

          <div class="minutes-section">
            <h4>AI 摘要</h4>
            <div class="minutes-text">{{ summary }}</div>
          </div>

          <div class="minutes-section">
            <h4>关键要点</h4>
            <div v-for="p in points" :key="p.loc" class="point-item">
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
            <div style="margin-top: 8px; display: flex; gap: 8px; flex-wrap: wrap">
              <button class="btn btn-ghost btn-sm" @click="toast('已导出 Word（原型演示）')">⬇ 导出 Word</button>
              <button class="btn btn-ghost btn-sm" @click="toast('已导出 PDF（原型演示）')">⬇ 导出 PDF</button>
              <button class="btn btn-ghost btn-sm" @click="load">📚 刷新文档列表（8.2）</button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>
