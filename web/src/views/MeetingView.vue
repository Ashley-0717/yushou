<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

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

// ---- 第十章接口接线状态 ----
const loading = ref(false)
const live = ref(false)
const meetingId = ref('')
const meetingList = ref<any[]>([])
const selectedMeetingId = ref('')
const audioFileId = ref('')
const transcript = ref<any>(null)
const minutes = ref<any>(null)
const versions = ref<any[]>([])
const currentUserId = ref('')

// 原型数据兜底：后端返回空/失败时继续展示，避免页面空白
const transcripts = ref([
  { time: '00:02', speaker: '陈建国', color: '#2563eb', text: '各位，今天主要过一下 Q4 版本的范围和排期，先从版本内容开始。' },
  { time: '00:15', speaker: '林晓彤', color: '#16a34a', text: '好的，我先同步进展：导出模板这块已经完成初版，支持纪要和报告两种格式。' },
  { time: '02:40', speaker: '苏晴', color: '#d97706', text: '设计资源这块有风险，目前只有我一个人，两个需求并行会比较紧张。' },
  { time: '05:12', speaker: '王浩', color: '#7c3aed', text: '建议智能拆解功能延期到 V1.1，Q4 先保核心流程。' },
  { time: '08:30', speaker: '陈建国', color: '#2563eb', text: '同意。那 Q4 范围定为：导出模板＋权限审计页，拆解延期。苏晴协调一名前端支持。' },
  { time: '12:05', speaker: '林晓彤', color: '#16a34a', text: '收到，我来整理待办：我负责需求文档周五前交，苏晴负责协调前端，王浩更新排期。' },
])

const todos = ref([
  { item: '提交 Q4 需求文档', owner: '林晓彤', due: '12-26（周五）' },
  { item: '协调前端设计支持', owner: '苏晴', due: '12-25（周四）' },
  { item: '更新项目排期', owner: '王浩', due: '12-24（周三）' },
  { item: '确认导出模板样式', owner: '赵敏', due: '12-27（周六）' },
])

const summaryText = ref(
  '本次产品评审会确认 Q4 版本范围：新增导出模板（纪要/报告）与权限审计页；智能拆解功能因设计资源不足延期至 V1.1。苏晴负责协调一名前端支持，林晓彤周五前提交需求文档，王浩更新项目排期。',
)
const keyPoints = ref([
  '1. Q4 范围冻结为「导出模板＋权限审计页」',
  '2. 智能拆解延期至 V1.1，理由：设计资源不足',
  '3. 排期以两周为一个迭代推进',
])

/** datetime-local（2026-12-23T14:00）→ 后端 LocalDateTime（2026-12-23T14:00:00） */
function toLdt(v: string) {
  if (!v) return ''
  return v.length === 16 ? `${v}:00` : v
}
function fmtMs(ms: number) {
  const total = Math.floor((ms || 0) / 1000)
  return `${String(Math.floor(total / 60)).padStart(2, '0')}:${String(total % 60).padStart(2, '0')}`
}

function stepClass(n: number) {
  if (n < step.value) return 'done'
  if (n === step.value) return 'current'
  return ''
}

function go(n: number) {
  step.value = Math.min(4, Math.max(1, n))
}

/** 10.2 会议列表 */
async function loadMeetings() {
  try {
    const d = await api.get('/meetings', { pageSize: 50 })
    meetingList.value = d?.list || []
    live.value = true
    if (!meetingList.value.length) toast('10.2 会议列表返回 0 条，可先点「开始转写」创建会议')
  } catch {
    live.value = false
  }
}

/** 10.3 会议详情 */
async function loadDetail(id?: string) {
  const target = id || selectedMeetingId.value || meetingId.value
  if (!target) return toast('请先在上方选择或创建一个会议')
  try {
    const d = await api.get(`/meetings/${target}`)
    meetingId.value = String(d.meetingId || target)
    if (d.title) form.value.title = d.title
    if (d.startTime) form.value.time = String(d.startTime).replace(' ', 'T').slice(0, 16)
    if (Array.isArray(d.participants) && d.participants.length) {
      form.value.participants = d.participants.map((p: any) => p.name).join('、')
    }
    toast(`10.3 已加载会议详情：${d.title || target}`)
  } catch {
    /* 错误提示由 http 拦截器统一给出 */
  }
}

/** 10.1 创建会议 + 10.4 发起转写 */
async function startFlow() {
  if (loading.value) return
  loading.value = true
  try {
    const d = await api.post(
      '/meetings',
      { title: form.value.title, startTime: toLdt(form.value.time), agenda: form.value.remark || '' },
      true,
    )
    meetingId.value = String(d?.meetingId || '')
    selectedMeetingId.value = meetingId.value
    toast(`10.1 会议已创建：${meetingId.value}`)
    await loadMeetings()
    // 10.4 需要 source=UPLOAD 且带 fileId；填了录音文件 ID 才发起（否则只做创建）
    if (audioFileId.value.trim()) {
      const t = await api.post(
        `/meetings/${meetingId.value}/transcriptions`,
        { source: 'UPLOAD', fileId: audioFileId.value.trim(), language: 'auto' },
        true,
      )
      toast(`10.4 转写任务已受理：${t?.taskId || t?.transcriptionId || ''}`)
    } else {
      toast('未填录音文件 ID，跳过 10.4；可在下方「校对转写文本」测 10.5/10.6')
    }
    await loadTranscript()
    go(2)
  } catch {
    /* 保留原型数据，继续走向导 */
    go(2)
  } finally {
    loading.value = false
  }
}

/** 10.5 查询转写结果 */
async function loadTranscript() {
  if (!meetingId.value) return
  try {
    const d = await api.get(`/meetings/${meetingId.value}/transcript`)
    transcript.value = d
    const segs = d?.segments || []
    if (segs.length) {
      const palette = ['#2563eb', '#16a34a', '#d97706', '#7c3aed']
      transcripts.value = segs.map((s: any, i: number) => ({
        time: fmtMs(s.startMs),
        speaker: s.speakerName || `发言人${i + 1}`,
        color: palette[i % palette.length],
        text: s.text || '',
      }))
    }
  } catch {
    /* 未转写完成时继续展示原型 */
  }
}

/** 10.6 校正发言人 */
async function correctSpeakers() {
  if (!meetingId.value) return toast('请先创建或选择会议')
  await loadTranscript()
  const seg = transcript.value?.segments?.[0]
  if (!seg) return toast('10.5 暂无转写分段，无法校正发言人')
  try {
    await api.put(
      `/meetings/${meetingId.value}/transcript/speakers`,
      { segments: [{ segmentId: seg.segmentId, speakerName: seg.speakerName || '发言人1' }] },
      true,
    )
    toast('10.6 发言人校正完成')
    await loadTranscript()
  } catch {
    /* 由拦截器提示 */
  }
}

/** 10.7 生成纪要 + 10.8 查询当前纪要 */
async function generateMinutes() {
  if (!meetingId.value) return toast('请先创建或选择会议')
  try {
    const t = await api.post(`/meetings/${meetingId.value}/minutes`, { instruction: '生成结构化纪要' }, true)
    toast(`10.7 纪要生成任务已受理：${t?.taskId || ''}`)
  } catch {
    /* 未转写完成时后端会返回状态冲突，属预期 */
  }
  await loadMinutes()
  go(3)
}

/** 10.8 查询当前纪要 */
async function loadMinutes() {
  if (!meetingId.value) return
  try {
    const d = await api.get(`/meetings/${meetingId.value}/minutes`)
    minutes.value = d
    if (d?.status === 'NONE') {
      toast('10.8 当前纪要尚未生成，继续展示原型数据')
      return
    }
    if (d?.summary) summaryText.value = d.summary
    if (Array.isArray(d?.keyPoints) && d.keyPoints.length) {
      keyPoints.value = d.keyPoints.map((k: string, i: number) => `${i + 1}. ${k}`)
    }
    const items = d?.actionItems || []
    if (items.length) {
      todos.value = items.map((it: any) => ({
        item: it.title || '未命名待办',
        owner: it.ownerName || '待指派',
        due: it.dueTime || '待定',
      }))
    }
  } catch {
    /* 继续展示原型 */
  }
}

/** 10.9 编辑纪要 */
async function saveMinutes() {
  if (!meetingId.value) return toast('请先创建或选择会议')
  await loadMinutes()
  if (!minutes.value?.version) return toast('10.8 当前纪要未生成，暂无可保存版本')
  try {
    const d = await api.put(
      `/meetings/${meetingId.value}/minutes`,
      { version: minutes.value.version, summary: summaryText.value },
      true,
    )
    minutes.value = d
    toast(`10.9 纪要已保存，版本 v${d?.version ?? minutes.value.version}`)
  } catch {
    /* 由拦截器提示 */
  }
}

/** 10.10 纪要版本记录 */
async function loadVersions() {
  if (!meetingId.value) return
  try {
    const d = await api.get(`/meetings/${meetingId.value}/minutes/versions`, { pageSize: 20 })
    versions.value = d?.list || []
    toast(`10.10 纪要版本记录 ${versions.value.length} 条`)
  } catch {
    /* 由拦截器提示 */
  }
  go(4)
}

/** 10.11 分发纪要（进入人工确认） */
async function confirmSend() {
  if (!meetingId.value) return toast('请先创建或选择会议')
  if (!currentUserId.value) await loadCurrentUser()
  await loadMinutes()
  try {
    const d = await api.post(
      `/meetings/${meetingId.value}/distributions`,
      {
        minutesVersion: minutes.value?.version || 1,
        channels: ['FEISHU_IM'],
        recipientUserIds: currentUserId.value ? [currentUserId.value] : [],
        message: form.value.remark || '',
        createWorkItems: true,
        syncFeishuTasks: false,
      },
      true,
    )
    toast(`10.11 分发确认单已创建：${d?.confirmationId || ''}（到待办提醒确认）`)
  } catch {
    /* 由拦截器提示（未生成纪要时后端会返回状态冲突） */
  }
  step.value = 1
}

async function loadCurrentUser() {
  try {
    const d = await api.get('/auth/me')
    currentUserId.value = String(d?.user?.userId || '')
  } catch {
    /* 由拦截器提示 */
  }
}

onMounted(() => {
  loadMeetings()
  loadCurrentUser()
})
</script>

<template>
  <section class="page active">
    <div class="card card-pad" style="max-width: 860px; margin: 0 auto">
      <div class="card-title">
        会议纪要
        <span class="more" @click="loadMeetings">↻ 刷新会议列表（10.2）</span>
      </div>

      <!-- 第十章联调工具条：选择已有会议 / 录音文件 ID -->
      <div class="form-row" style="margin-bottom: 12px">
        <div class="form-item">
          <label>已有会议（10.2 → 10.3）</label>
          <select v-model="selectedMeetingId" @change="loadDetail(selectedMeetingId)">
            <option value="">— 选择已有会议 —</option>
            <option v-for="m in meetingList" :key="m.meetingId" :value="m.meetingId">
              {{ m.title || m.meetingId }}（{{ m.status || '—' }}）
            </option>
          </select>
        </div>
        <div class="form-item">
          <label>录音文件 ID（10.4 可选）</label>
          <input v-model="audioFileId" placeholder="上传录音后填入 fileId，留空则只创建会议" />
        </div>
      </div>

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
          <button class="btn btn-primary" :disabled="loading" @click="startFlow">开始转写 →</button>
        </div>
      </div>

      <!-- Step 2 -->
      <div v-else-if="step === 2">
        <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 14px; flex-wrap: wrap">
          <span class="tag tag-green">转写完成</span>
          <span style="font-size: 12.5px; color: var(--text-2)">时长 58 分钟 · 识别发言人 5 人 · 准确率 96.2%</span>
          <div style="flex: 1"></div>
          <button class="btn btn-ghost btn-sm" @click="loadTranscript">↻ 查询转写（10.5）</button>
          <button class="btn btn-ghost btn-sm" @click="correctSpeakers">校对转写文本（10.6）</button>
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
          <button class="btn btn-primary" @click="generateMinutes">生成纪要 →</button>
        </div>
      </div>

      <!-- Step 3 -->
      <div v-else-if="step === 3">
        <div class="minutes-section">
          <h4>会议摘要</h4>
          <div class="minutes-text">{{ summaryText }}</div>
        </div>
        <div class="minutes-section">
          <h4>关键结论</h4>
          <div class="minutes-text">
            <div v-for="(k, i) in keyPoints" :key="i">
              {{ k }}<span v-if="i < 2" class="cite">{{ i + 1 }}</span>
            </div>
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
          <button class="btn btn-ghost btn-sm" @click="saveMinutes">保存纪要修改（10.9）</button>
          <button class="btn btn-ghost" @click="go(2)">上一步</button>
          <button class="btn btn-primary" @click="loadVersions">确认并分发 →</button>
        </div>
      </div>

      <!-- Step 4 -->
      <div v-else>
        <div class="result-banner">
          <div class="rb-title">✅ 纪要已生成，待你确认分发</div>
          <div class="rb-desc">
            将向以下对象发送纪要（IM 卡片形式），并同步 {{ todos.length }} 项待办至任务中心：
          </div>
        </div>
        <div style="margin: 16px 0">
          <label style="font-size: 12.5px; color: var(--text-2)">发送对象</label>
          <div style="display: flex; gap: 8px; margin-top: 8px; flex-wrap: wrap; align-items: center">
            <span v-for="p in ['林晓彤', '陈建国', '苏晴', '王浩', '赵敏']" :key="p" class="tag tag-blue">
              {{ p }} ✓
            </span>
            <button class="btn btn-ghost btn-sm" @click="loadDetail()">＋ 添加</button>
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
