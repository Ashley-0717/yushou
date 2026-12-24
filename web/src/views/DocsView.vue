<script setup lang="ts">
import { ref } from 'vue'
import { toast } from '../composables/useToast'

const docs = [
  { ico: '📊', name: 'Q4 产品方案 V2.pdf', meta: 'PDF · 42页 · 已解析' },
  { ico: '📋', name: '费用报销管理办法.docx', meta: 'Word · 12页 · 已索引' },
  { ico: '🖼️', name: '合同扫描件_01.pdf', meta: '扫描件 · OCR已完成' },
  { ico: '📈', name: '2026 Q3 经营分析.pptx', meta: 'PPT · 28页 · 已解析' },
]

const activeDoc = ref(0)
const rewrite = ref('')

const points = [
  { loc: 'P3', text: 'Q4 版本冻结范围：导出模板＋权限审计页' },
  { loc: 'P7', text: '智能拆解因设计资源不足延期至 V1.1' },
  { loc: 'P12', text: '整体排期延后 2 周，V1.0 试点目标调整为 3 月' },
  { loc: 'P18', text: '风险：前端人力缺口 1 人，需协调支持' },
]

function selectDoc(i: number) {
  activeDoc.value = i
  toast('已切换文档')
}

function generate() {
  toast('已生成改写初稿')
}
</script>

<template>
  <section class="page active">
    <div class="docs-layout">
      <div class="card" style="overflow: hidden">
        <div class="card-pad" style="border-bottom: 1px solid var(--border)">
          <div class="upload-zone" style="padding: 16px" @click="toast('选择文件')">
            <span style="font-size: 18px">📤</span> 上传文档开始处理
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
            Q4 产品方案 V2.pdf
            <span class="tag tag-green">解析完成</span>
          </div>

          <div class="minutes-section">
            <h4>AI 摘要</h4>
            <div class="minutes-text">
              该文档为 Q4 产品版本方案，涵盖版本范围、里程碑、资源评估与风险分析四部分。核心变化：新增导出模板与权限审计页，智能拆解延期至
              V1.1，整体排期延后两周。
            </div>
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
              <button class="btn btn-ghost btn-sm" @click="toast('已导出 Word')">⬇ 导出 Word</button>
              <button class="btn btn-ghost btn-sm" @click="toast('已导出 PDF')">⬇ 导出 PDF</button>
              <button class="btn btn-ghost btn-sm" @click="toast('已存入知识库')">📚 存入知识库</button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>
