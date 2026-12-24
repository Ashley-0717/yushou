<script setup lang="ts">
import { ref } from 'vue'
import { toast } from '../composables/useToast'

const step = ref(1)
const wizSteps = [
  { n: 1, label: '创建会议' },
  { n: 2, label: '转写与分离' },
  { n: 3, label: '纪要生成' },
  { n: 4, label: '确认分发' },
]

const form = ref({
  title: '产品评审会',
  time: '2026-12-23T14:00',
  participants: '林晓彤、陈建国、苏晴、王浩、赵敏',
  schedule: '产品评审会（今天 14:00）',
  remark: '',
  channel: '仅 IM 卡片',
})

const transcripts = [
  { time: '00:02', speaker: '陈建国', color: '#2563eb', text: '各位，今天主要过一下 Q4 版本的范围和排期，先从版本内容开始。' },
  { time: '00:15', speaker: '林晓彤', color: '#16a34a', text: '好的，我先同步进展：导出模板这块已经完成初版，支持纪要和报告两种格式。' },
  { time: '02:40', speaker: '苏晴', color: '#d97706', text: '设计资源这块有风险，目前只有我一个人，两个需求并行会比较紧张。' },
  { time: '05:12', speaker: '王浩', color: '#7c3aed', text: '建议智能拆解功能延期到 V1.1，Q4 先保核心流程。' },
  { time: '08:30', speaker: '陈建国', color: '#2563eb', text: '同意。那 Q4 范围定为：导出模板＋权限审计页，拆解延期。苏晴协调一名前端支持。' },
  { time: '12:05', speaker: '林晓彤', color: '#16a34a', text: '收到，我来整理待办：我负责需求文档周五前交，苏晴负责协调前端，王浩更新排期。' },
]

const todos = [
  { item: '提交 Q4 需求文档', owner: '林晓彤', due: '12-26（周五）' },
  { item: '协调前端设计支持', owner: '苏晴', due: '12-25（周四）' },
  { item: '更新项目排期', owner: '王浩', due: '12-24（周三）' },
  { item: '确认导出模板样式', owner: '赵敏', due: '12-27（周六）' },
]

function stepClass(n: number) {
  if (n < step.value) return 'done'
  if (n === step.value) return 'current'
  return ''
}

function go(n: number) {
  step.value = Math.min(4, Math.max(1, n))
}

function confirmSend() {
  toast('纪要已发送，待办已同步')
  step.value = 1
}
</script>

<template>
  <section class="page active">
    <div class="card card-pad" style="max-width: 860px; margin: 0 auto">
      <div class="card-title">会议纪要</div>

      <div class="wizard">
        <div
          v-for="s in wizSteps"
          :key="s.n"
          class="wiz-step"
          :class="stepClass(s.n)"
          @click="go(s.n)"
        >
          <div class="lbl">{{ s.label }}</div>
        </div>
      </div>

      <!-- Step 1 -->
      <div v-if="step === 1">
        <div class="form-row">
          <div class="form-item">
            <label>会议主题</label>
            <input v-model="form.title" />
          </div>
          <div class="form-item">
            <label>会议时间</label>
            <input v-model="form.time" type="datetime-local" />
          </div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>参会人</label>
            <input v-model="form.participants" />
          </div>
          <div class="form-item">
            <label>关联日程</label>
            <select v-model="form.schedule">
              <option>产品评审会（今天 14:00）</option>
              <option>不关联</option>
            </select>
          </div>
        </div>
        <div class="form-item" style="margin-bottom: 16px">
          <label>会议材料（可选）</label>
          <div class="upload-zone" @click="toast('选择文件')">
            <div class="big">📤</div>
            点击上传议程、PPT 或历史纪要，帮助生成更准确的纪要
          </div>
        </div>
        <div class="form-item">
          <label>录音来源</label>
          <div class="upload-zone" style="padding: 20px" @click="toast('选择录音文件')">
            <span style="font-size: 15px">🎙️</span> 上传录音文件，或
            <a href="#" @click.prevent="toast('从会议系统导入')">从会议系统导入</a>
            　<span style="font-size: 12px">支持 mp3/wav/m4a，≤500MB</span>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 18px">
          <button class="btn btn-primary" @click="go(2)">开始转写 →</button>
        </div>
      </div>

      <!-- Step 2 -->
      <div v-else-if="step === 2">
        <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 14px; flex-wrap: wrap">
          <span class="tag tag-green">转写完成</span>
          <span style="font-size: 12.5px; color: var(--text-2)">时长 58 分钟 · 识别发言人 5 人 · 准确率 96.2%</span>
          <div style="flex: 1"></div>
          <button class="btn btn-ghost btn-sm" @click="toast('进入转写校对')">校对转写文本</button>
        </div>
        <div class="card" style="padding: 6px 16px; max-height: 280px; overflow-y: auto">
          <div v-for="t in transcripts" :key="t.time" class="seg">
            <div class="seg-time">{{ t.time }}</div>
            <div class="seg-speaker" :style="{ color: t.color }">{{ t.speaker }}</div>
            <div class="seg-text">{{ t.text }}</div>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 16px; gap: 8px">
          <button class="btn btn-ghost" @click="go(1)">上一步</button>
          <button class="btn btn-primary" @click="go(3)">生成纪要 →</button>
        </div>
      </div>

      <!-- Step 3 -->
      <div v-else-if="step === 3">
        <div class="minutes-section">
          <h4>会议摘要</h4>
          <div class="minutes-text">
            本次产品评审会确认 Q4 版本范围：新增导出模板（纪要/报告）与权限审计页；智能拆解功能因设计资源不足延期至
            V1.1。苏晴负责协调一名前端支持，林晓彤周五前提交需求文档，王浩更新项目排期。
          </div>
        </div>
        <div class="minutes-section">
          <h4>关键结论</h4>
          <div class="minutes-text">
            1. Q4 范围冻结为「导出模板＋权限审计页」<span class="cite">1</span><br />
            2. 智能拆解延期至 V1.1，理由：设计资源不足<span class="cite">2</span><br />
            3. 排期以两周为一个迭代推进
          </div>
        </div>
        <div class="minutes-section">
          <h4>待办事项</h4>
          <table class="todo-table">
            <tr>
              <th>事项</th>
              <th>责任人</th>
              <th>截止时间</th>
              <th>状态</th>
            </tr>
            <tr v-for="t in todos" :key="t.item">
              <td>{{ t.item }}</td>
              <td>{{ t.owner }}</td>
              <td>{{ t.due }}</td>
              <td><span class="tag tag-orange">待开始</span></td>
            </tr>
          </table>
        </div>
        <div class="minutes-section">
          <h4>引用来源</h4>
          <div class="source-card">
            <div class="src-name">转写记录 · 08:30</div>
            <div class="src-meta">陈建国发言 · 「Q4 范围定为…」</div>
          </div>
          <div class="source-card">
            <div class="src-name">转写记录 · 05:12</div>
            <div class="src-meta">王浩发言 · 「智能拆解延期到 V1.1」</div>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 16px; gap: 8px">
          <button class="btn btn-ghost" @click="go(2)">上一步</button>
          <button class="btn btn-primary" @click="go(4)">确认并分发 →</button>
        </div>
      </div>

      <!-- Step 4 -->
      <div v-else>
        <div class="result-banner">
          <div class="rb-title">✅ 纪要已生成，待你确认分发</div>
          <div class="rb-desc">
            将向以下对象发送纪要（IM 卡片形式），并同步 4 项待办至任务中心：
          </div>
        </div>
        <div style="margin: 16px 0">
          <label style="font-size: 12.5px; color: var(--text-2)">发送对象</label>
          <div style="display: flex; gap: 8px; margin-top: 8px; flex-wrap: wrap; align-items: center">
            <span v-for="p in ['林晓彤', '陈建国', '苏晴', '王浩', '赵敏']" :key="p" class="tag tag-blue">
              {{ p }} ✓
            </span>
            <button class="btn btn-ghost btn-sm" @click="toast('添加成员')">＋ 添加</button>
          </div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>附言（可选）</label>
            <input v-model="form.remark" placeholder="发给参会人的补充说明" />
          </div>
          <div class="form-item">
            <label>同时发送至</label>
            <select v-model="form.channel">
              <option>仅 IM 卡片</option>
              <option>IM 卡片 + 邮件</option>
              <option>归档至文档中心</option>
            </select>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 8px; gap: 8px">
          <button class="btn btn-ghost" @click="go(3)">上一步</button>
          <button class="btn btn-primary" @click="confirmSend">确认发送</button>
        </div>
      </div>
    </div>
  </section>
</template>
