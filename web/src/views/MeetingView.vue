<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { toast } from '../composables/useToast'
import { api } from '../api/http'

const route = useRoute()
const step = ref(1)
const wizSteps = [
  { n: 1, label: '创建会议' },
  { n: 2, label: '转写与分离' },
  { n: 3, label: '纪要生成' },
  { n: 4, label: '确认分发' },
]

const form = ref({
  title: '',
  time: '',
  remark: '',
})

const loading = ref(false)
const meetingId = ref('')
const meetingList = ref<any[]>([])
const selectedMeetingId = ref('')
const audioFileId = ref('')
const showGuide = ref(false)
const transcript = ref<any>(null)
const minutes = ref<any>(null)
const versions = ref<any[]>([])
const currentUserId = ref('')
const currentUserName = ref('')
const participants = ref<any[]>([])

const transcripts = ref<Array<{ time: string; speaker: string; color: string; text: string }>>([])
const todos = ref<Array<{ item: string; owner: string; due: string }>>([])
const summaryText = ref('')
const keyPoints = ref<string[]>([])
const minutesLoaded = ref(false)

const recipientIds = computed(() => {
  const ids = participants.value
    .filter((p: any) => p && p.userId)
    .map((p: any) => String(p.userId))
  if (ids.length) return ids
  return currentUserId.value ? [currentUserId.value] : []
})

const recipientNames = computed(() => {
  const names = participants.value
    .filter((p: any) => p && p.userId)
    .map((p: any) => p.name || p.userId)
  if (names.length) return names
  return currentUserName.value ? [currentUserName.value] : []
})

/** 转写完成才可生成纪要（BUG-R17-001：无转写时禁用按钮，避免无效 409） */
const canGenerateMinutes = computed(() => transcript.value?.status === 'COMPLETED')

/** datetime-local（2026-12-23T14:00）→ 后端契约 LocalDateTime 字符串（2026-12-23 14:00:00，空格分隔） */
function toLdt(v: string) {
  if (!v) return ''
  const s = v.length === 16 ? `${v}:00` : v
  return s.replace('T', ' ')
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

/** 会议列表 */
async function loadMeetings() {
  try {
    const d = await api.get('/meetings', { pageSize: 50 })
    meetingList.value = d?.list || []
  } catch {
    meetingList.value = []
  }
}

/** 会议详情 */
async function loadDetail(id?: string) {
  const target = id || selectedMeetingId.value || meetingId.value
  if (!target) return toast('请先在上方选择或创建一个会议')
  try {
    const d = await api.get(`/meetings/${target}`)
    meetingId.value = String(d.meetingId || target)
    form.value.title = d.title || ''
    form.value.time = d.startTime ? String(d.startTime).replace(' ', 'T').slice(0, 16) : ''
    form.value.remark = d.agenda || ''
    participants.value = Array.isArray(d.participants) ? d.participants : []
    transcript.value = null
    transcripts.value = []
    minutes.value = null
    minutesLoaded.value = false
    summaryText.value = ''
    keyPoints.value = []
    todos.value = []
    toast(`已加载会议详情：${d.title || target}`)
    await loadTranscript()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 创建会议，填写录音文件 ID 时同时发起转写 */
async function startFlow() {
  if (loading.value) return
  if (!form.value.title.trim()) return toast('请填写会议主题')
  if (!form.value.time) return toast('请选择会议时间')
  loading.value = true
  try {
    const d = await api.post(
      '/meetings',
      { title: form.value.title.trim(), startTime: toLdt(form.value.time), agenda: form.value.remark || '' },
      true,
    )
    meetingId.value = String(d?.meetingId || '')
    selectedMeetingId.value = meetingId.value
    toast(`会议已创建${meetingId.value ? `：${meetingId.value}` : ''}`)
    await loadMeetings()
  } catch {
    loading.value = false
    return
  }

  try {
    if (audioFileId.value.trim()) {
      const t = await api.post(
        `/meetings/${meetingId.value}/transcriptions`,
        { source: 'UPLOAD', fileId: audioFileId.value.trim(), language: 'auto' },
        true,
      )
      toast(`转写任务已受理${t?.taskId || t?.transcriptionId ? `：${t?.taskId || t?.transcriptionId}` : ''}`)
    }
  } catch {
    /* 转写发起失败不阻断进入下一步，错误提示由拦截器给出 */
  }
  await loadTranscript()
  go(2)
  loading.value = false
}

/** 查询转写结果 */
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
    } else {
      transcripts.value = []
    }
  } catch {
    transcript.value = null
    transcripts.value = []
  }
}

/** 校正发言人 */
async function correctSpeakers() {
  if (!meetingId.value) return toast('请先创建或选择会议')
  await loadTranscript()
  const seg = transcript.value?.segments?.[0]
  if (!seg) return toast('暂无转写分段，无法校正发言人')
  try {
    await api.put(
      `/meetings/${meetingId.value}/transcript/speakers`,
      { segments: [{ segmentId: seg.segmentId, speakerName: seg.speakerName || '发言人1' }] },
      true,
    )
    toast('发言人信息已更新')
    await loadTranscript()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 生成纪要 */
async function generateMinutes() {
  if (!meetingId.value) return toast('请先创建或选择会议')
  if (!canGenerateMinutes.value) return toast('会议转写尚未完成，请先完成转写再生成纪要')
  try {
    const t = await api.post(`/meetings/${meetingId.value}/minutes`, { instruction: '生成结构化纪要' }, true)
    toast(`纪要生成任务已受理${t?.taskId ? `：${t.taskId}` : ''}`)
  } catch {
    /* 未完成转写时后端返回 409/A0430（带明确 userTip），拦截器已提示；失败不跳步（BUG-R17-001） */
    return
  }
  await loadMinutes()
  go(3)
}

/** 查询当前纪要 */
async function loadMinutes() {
  if (!meetingId.value) return
  try {
    const d = await api.get(`/meetings/${meetingId.value}/minutes`)
    minutes.value = d
    if (!d || d?.status === 'NONE') {
      summaryText.value = ''
      keyPoints.value = []
      todos.value = []
      minutesLoaded.value = false
      return
    }
    summaryText.value = d.summary || ''
    keyPoints.value = Array.isArray(d.keyPoints) ? d.keyPoints.map((k: string, i: number) => `${i + 1}. ${k}`) : []
    todos.value = Array.isArray(d.actionItems)
      ? d.actionItems.map((it: any) => ({
        item: it.title || '未命名待办',
        owner: it.ownerName || '待指派',
        due: it.dueTime || '待定',
      }))
      : []
    minutesLoaded.value = Boolean(summaryText.value || keyPoints.value.length || todos.value.length)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 保存纪要修改 */
async function saveMinutes() {
  if (!meetingId.value) return toast('请先创建或选择会议')
  await loadMinutes()
  if (!minutes.value?.version) return toast('当前纪要尚未生成，暂无可保存版本')
  try {
    const d = await api.put(
      `/meetings/${meetingId.value}/minutes`,
      { version: minutes.value.version, summary: summaryText.value },
      true,
    )
    minutes.value = d
    toast(`纪要已保存，版本 v${d?.version ?? minutes.value.version}`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 查询纪要版本记录并进入分发步骤 */
async function loadVersions() {
  if (!meetingId.value) return toast('请先创建或选择会议')
  await loadMinutes()
  // BUG-R12-001：无纪要版本时不得进入分发步骤
  if (!minutes.value?.version) return toast('当前纪要尚未生成，暂不能分发')
  try {
    const d = await api.get(`/meetings/${meetingId.value}/minutes/versions`, { pageSize: 20 })
    versions.value = d?.list || []
  } catch {
    versions.value = []
  }
  go(4)
}

/** 分发纪要（生成确认单，到日程管理「待我确认」确认） */
async function confirmSend() {
  if (!meetingId.value) return toast('请先创建或选择会议')
  if (!currentUserId.value) await loadCurrentUser()
  await loadMinutes()
  if (!minutes.value?.version) return toast('当前纪要尚未生成，暂不能分发')
  try {
    const d = await api.post(
      `/meetings/${meetingId.value}/distributions`,
      {
        minutesVersion: minutes.value.version,
        channels: ['FEISHU_IM'],
        recipientUserIds: recipientIds.value,
        message: form.value.remark || '',
        createWorkItems: true,
        syncFeishuTasks: false,
      },
      true,
    )
    toast(`分发确认单已生成${d?.confirmationId ? `：${d.confirmationId}` : ''}，请在日程管理「待我确认」中确认`)
    step.value = 1
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

async function loadCurrentUser() {
  try {
    const d = await api.get('/auth/me')
    currentUserId.value = String(d?.user?.userId || '')
    currentUserName.value = String(d?.user?.name || '')
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

function onGuideKey(e: KeyboardEvent) {
  if (e.key === 'Escape') showGuide.value = false
}

/** 示例会议时间：明天 14:00（datetime-local 值） */
function tomorrowAt14(): string {
  const d = new Date()
  d.setDate(d.getDate() + 1)
  const p = (n: number) => String(n).padStart(2, '0')
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T14:00`
}

/** 一键回填示例案例：产品评审会 / 明天 14:00 / 评审 V1.2 需求范围与上线时间 */
function fillExample() {
  form.value.title = '产品评审会'
  form.value.time = tomorrowAt14()
  form.value.remark = '评审 V1.2 需求范围与上线时间'
  audioFileId.value = ''
  step.value = 1
  showGuide.value = false
  toast('已填入示例，点击「创建会议 →」开始体验')
}

onMounted(async () => {
  window.addEventListener('keydown', onGuideKey)
  await loadMeetings()
  loadCurrentUser()
  // 支持从日程浮窗「查看会议纪要」带 meetingId 跳转直达
  const qid = typeof route.query.meetingId === 'string' ? route.query.meetingId : ''
  if (qid) {
    selectedMeetingId.value = qid
    await loadDetail(qid)
    await loadMinutes()
    if (minutes.value && minutes.value.status && minutes.value.status !== 'NONE') go(3)
  }
})

onBeforeUnmount(() => window.removeEventListener('keydown', onGuideKey))
</script>

<template>
  <section class="page active">
    <div class="card card-pad" style="max-width: 860px; margin: 0 auto">
      <div class="card-title">
        会议纪要
        <span class="title-actions">
          <span class="guide-entry" @click="showGuide = true">📖 使用指南</span>
          <span class="more" @click="loadMeetings">↻ 刷新会议列表</span>
        </span>
      </div>

      <div class="form-row" style="margin-bottom: 12px">
        <div class="form-item">
          <label>已有会议</label>
          <select v-model="selectedMeetingId" @change="loadDetail(selectedMeetingId)">
            <option value="">— 选择已有会议 —</option>
            <option v-for="m in meetingList" :key="m.meetingId" :value="m.meetingId">
              {{ m.title || m.meetingId }}（{{ m.status || '—' }}）
            </option>
          </select>
        </div>
        <div class="form-item">
          <div class="label-line">
            <label>录音文件 ID（可选）</label>
            <button type="button" class="link-inline" @click="showGuide = true">如何获取？</button>
          </div>
          <input v-model="audioFileId" placeholder="留空则仅创建会议；填入平台文件编号可尝试发起转写" />
          <div class="field-hint">平台文件编号（fileId），上传录音后由系统返回，不是本地文件名；当前版本建议留空。</div>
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
            <input v-model="form.title" placeholder="例如：产品评审会" />
          </div>
          <div class="form-item">
            <label>会议时间</label>
            <input v-model="form.time" type="datetime-local" />
          </div>
        </div>
        <div class="form-item" style="margin-bottom: 16px">
          <label>会议议程（可选）</label>
          <input v-model="form.remark" placeholder="填写会议议程或补充说明" />
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 18px">
          <button class="btn btn-primary" :disabled="loading" @click="startFlow">
            {{ loading ? '创建中…' : audioFileId.trim() ? '创建并转写 →' : '创建会议 →' }}
          </button>
        </div>
      </div>

      <!-- Step 2 -->
      <div v-else-if="step === 2">
        <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 14px; flex-wrap: wrap">
          <span v-if="transcripts.length" class="tag tag-green">转写结果</span>
          <span v-if="transcripts.length" style="font-size:calc(12.5px * var(--fs, 1)); color: var(--text-2)">
            共 {{ transcripts.length }} 个片段
          </span>
          <div style="flex: 1"></div>
          <button class="btn btn-ghost btn-sm" @click="loadTranscript">↻ 刷新转写</button>
          <button class="btn btn-ghost btn-sm" @click="correctSpeakers">校对发言人</button>
        </div>
        <div v-if="!transcripts.length" class="empty-hint" style="padding: 28px 0; text-align: center">
          暂无转写内容。当前版本暂未开放录音上传与自动转写：可只创建会议，或选择已有转写结果的会议继续操作。
          <div style="margin-top: 8px">
            <button type="button" class="link-inline" @click="showGuide = true">查看使用指南</button>
          </div>
        </div>
        <div v-else class="card" style="padding: 6px 16px; max-height: 280px; overflow-y: auto">
          <div v-for="t in transcripts" :key="`${t.time}-${t.speaker}-${t.text.slice(0, 8)}`" class="seg">
            <div class="seg-time">{{ t.time }}</div>
            <div class="seg-speaker" :style="{ color: t.color }">{{ t.speaker }}</div>
            <div class="seg-text">{{ t.text }}</div>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 16px; gap: 8px">
          <button class="btn btn-ghost" @click="go(1)">上一步</button>
          <span v-if="!canGenerateMinutes" style="font-size:calc(12px * var(--fs, 1)); color: var(--text-3); align-self: center">转写尚未完成，完成后方可生成纪要</span>
          <button class="btn btn-primary" :disabled="!canGenerateMinutes" @click="generateMinutes">生成纪要 →</button>
        </div>
      </div>

      <!-- Step 3 -->
      <div v-else-if="step === 3">
        <div v-if="!minutesLoaded" class="empty-hint" style="padding: 28px 0; text-align: center">
          暂无会议纪要。需先完成转写后才能生成纪要；如已有生成结果，可点击「刷新纪要」查看。
        </div>
        <template v-else>
          <div class="minutes-section">
            <h4>会议摘要</h4>
            <div class="minutes-text">{{ summaryText || '暂无摘要' }}</div>
          </div>
          <div class="minutes-section">
            <h4>关键结论</h4>
            <div v-if="!keyPoints.length" class="empty-hint">暂无关键结论</div>
            <div class="minutes-text">
              <div v-for="(k, i) in keyPoints" :key="i">{{ k }}</div>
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
              <tr v-if="!todos.length">
                <td colspan="4" style="text-align: center; color: var(--text-3)">暂无待办事项</td>
              </tr>
              <tr v-for="t in todos" :key="`${t.item}-${t.owner}`">
                <td>{{ t.item }}</td>
                <td>{{ t.owner }}</td>
                <td>{{ t.due }}</td>
                <td><span class="tag tag-orange">待处理</span></td>
              </tr>
            </table>
          </div>
        </template>
        <div style="display: flex; justify-content: flex-end; margin-top: 16px; gap: 8px">
          <button class="btn btn-ghost btn-sm" @click="loadMinutes">↻ 刷新纪要</button>
          <button class="btn btn-ghost btn-sm" @click="saveMinutes">保存纪要修改</button>
          <button class="btn btn-ghost" @click="go(2)">上一步</button>
          <button class="btn btn-primary" :disabled="!minutes?.version" @click="loadVersions">确认并分发 →</button>
        </div>
      </div>

      <!-- Step 4 -->
      <div v-else>
        <div v-if="minutes?.version" class="result-banner">
          <div class="rb-title">✅ 纪要已生成，待你确认分发</div>
          <div class="rb-desc">
            将以飞书 IM 卡片发送纪要，并同步 {{ todos.length }} 项待办至任务中心<template v-if="versions.length">（历史版本 {{ versions.length }} 条）</template>。
          </div>
        </div>
        <div v-else class="result-banner">
          <div class="rb-title">⚠️ 当前尚未生成纪要，暂不能分发</div>
          <div class="rb-desc">请返回上一步生成纪要，生成完成后再确认分发。</div>
        </div>
        <div style="margin: 16px 0">
          <label style="font-size:calc(12.5px * var(--fs, 1)); color: var(--text-2)">发送对象</label>
          <div style="display: flex; gap: 8px; margin-top: 8px; flex-wrap: wrap; align-items: center">
            <span v-for="p in recipientNames" :key="p" class="tag tag-blue">{{ p }}</span>
            <span v-if="!recipientNames.length" style="font-size:calc(12.5px * var(--fs, 1)); color: var(--text-3)">暂无发送对象</span>
          </div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>附言（可选）</label>
            <input v-model="form.remark" placeholder="发给参会人的补充说明" />
          </div>
          <div class="form-item">
            <label>发送渠道</label>
            <div style="font-size:calc(13px * var(--fs, 1)); color: var(--text-2); padding-top: 6px">飞书 IM 卡片</div>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 8px; gap: 8px">
          <button class="btn btn-ghost" @click="go(3)">上一步</button>
          <button class="btn btn-primary" :disabled="!minutes?.version" @click="confirmSend">确认发送</button>
        </div>
      </div>
    </div>

    <!-- 使用指南弹窗 -->
    <div v-if="showGuide" class="modal-mask" @click.self="showGuide = false">
      <div class="card guide-card">
        <div class="guide-head">
          <div class="guide-title">会议纪要使用指南</div>
          <button type="button" class="guide-close" aria-label="关闭" @click="showGuide = false">✕</button>
        </div>
        <div class="guide-body">
          <section class="guide-sec">
            <h4>一、操作流程</h4>
            <ol class="guide-steps">
              <li><b>创建会议</b>：填写会议主题与会议时间，点击「创建会议 →」（填写录音文件 ID 时按钮为「创建并转写 →」）。</li>
              <li><b>转写与校对</b>：进入步骤 2，点击「刷新转写」查看转写结果，可「校对发言人」；转写完成后才能生成纪要。</li>
              <li><b>生成与编辑</b>：进入步骤 3，点击「刷新纪要」查看摘要、关键结论与待办；编辑后点击「保存纪要修改」。</li>
              <li><b>确认分发</b>：进入步骤 4，点击「确认发送」生成分发确认单（此时尚未真正发送）。</li>
              <li><b>待我确认</b>：到「日程管理 → 待我确认」批准该确认单后，才会真正发送飞书卡片并创建待办。</li>
            </ol>
          </section>

          <section class="guide-sec">
            <h4>二、示例案例</h4>
            <div class="guide-demo">
              <div class="demo-row"><span>会议主题</span>产品评审会</div>
              <div class="demo-row"><span>会议时间</span>明天 14:00</div>
              <div class="demo-row"><span>会议议程</span>评审 V1.2 需求范围与上线时间</div>
            </div>
            <div class="demo-expect">
              <div><b>预期摘要</b>：本次会议评审 V1.2 需求范围与上线时间，确认本期功能边界与分阶段上线计划。</div>
              <div><b>预期关键结论</b>：① V1.2 需求范围锁定，非本期项延后；② 上线时间按分阶段计划推进；③ 风险项明确责任人与跟进节奏。</div>
              <div><b>预期待办</b>：产品整理需求清单、研发评估排期与风险、测试输出测试计划。</div>
            </div>
            <div class="demo-tip">「填入示例」只回填主题、明天 14:00 的时间与议程并回到步骤 1，不会填写录音文件 ID。</div>
          </section>

          <section class="guide-sec">
            <h4>三、「录音文件 ID」从哪里来</h4>
            <p>该输入框填写的是<b>平台文件编号（fileId）</b>，不是本地文件名。唯一来源是文件上传接口 <code>POST /api/files</code>，返回的 <code>data.fileId</code> 即页面要填的 ID：</p>
            <pre class="guide-code">POST /api/files
Authorization: Bearer &lt;登录token&gt;
Idempotency-Key: &lt;随机UUID&gt;
Content-Type: multipart/form-data

file=@产品评审会录音.m4a
bizType=MEETING_AUDIO</pre>
            <p>后端校验该文件属于当前租户且满足：状态 <code>AVAILABLE</code>、<code>bizType=MEETING_AUDIO</code>、大小 ≤ 200MB、扩展名 <code>.m4a/.mp3/.wav</code>（或 MIME 为 <code>audio/*</code>）；创建会议时再以 <code>fileId</code> 调用 <code>POST /api/meetings/{meetingId}/transcriptions</code>（<code>source=UPLOAD</code>）发起转写。</p>
            <div class="guide-warn">
              <div class="warn-title">当前版本的现实限制（请留意）</div>
              <ul>
                <li>页面暂未提供会议录音上传入口：文档模块上传的是 <code>/api/documents</code> 并生成文档，拿到的不是录音 <code>fileId</code>。</li>
                <li>录音转写（<code>source=UPLOAD</code>）依赖 ASR 服务，当前环境尚未接入，任务会直接失败（错误码 <code>C0301</code>）；当前唯一可产出转写的来源是飞书妙记（<code>source=FEISHU_MINUTES</code> + <code>minutesToken</code>），页面也暂未开放输入。</li>
                <li><b>建议</b>：本输入框先留空，只创建会议；或选择已有转写结果/纪要的会议继续操作（例如从日程浮窗「查看会议纪要」进入）。</li>
              </ul>
            </div>
          </section>
        </div>
        <div class="guide-actions">
          <button type="button" class="btn btn-ghost" @click="showGuide = false">关闭</button>
          <button type="button" class="btn btn-primary" @click="fillExample">填入示例</button>
        </div>
      </div>
    </div>
  </section>
</template>

<style scoped>
.title-actions{margin-left:auto;display:flex;align-items:center;gap:14px}
.title-actions .more{margin-left:0}
.guide-entry{font-size:calc(12px * var(--fs, 1));color:var(--primary);cursor:pointer;font-weight:400}
.guide-entry:hover{text-decoration:underline}
.label-line{display:flex;align-items:center;gap:8px;margin-bottom:6px}
.label-line label{margin-bottom:0}
.link-inline{border:0;background:none;padding:0;color:var(--primary);font-size:calc(12px * var(--fs, 1));cursor:pointer;font-family:inherit}
.link-inline:hover{text-decoration:underline}
.field-hint{font-size:calc(11.5px * var(--fs, 1));color:var(--text-3);line-height:calc(1.5 * var(--lh, 1));margin-top:5px}
.modal-mask{position:fixed;inset:0;background:rgba(15,23,42,.45);display:flex;align-items:center;justify-content:center;z-index:2000;padding:20px}
.guide-card{width:700px;max-width:100%;max-height:86vh;display:flex;flex-direction:column;padding:0;overflow:hidden}
.guide-head{display:flex;align-items:center;padding:16px 20px;border-bottom:1px solid var(--border);flex-shrink:0}
.guide-title{font-size:calc(15px * var(--fs, 1));font-weight:600}
.guide-close{margin-left:auto;border:0;background:none;font-size:calc(15px * var(--fs, 1));color:var(--text-3);cursor:pointer;line-height:1;padding:4px}
.guide-close:hover{color:var(--text)}
.guide-body{padding:16px 20px;overflow-y:auto;flex:1}
.guide-sec{margin-bottom:16px}
.guide-sec:last-child{margin-bottom:0}
.guide-sec h4{font-size:calc(13.5px * var(--fs, 1));font-weight:600;margin:0 0 8px}
.guide-steps{margin:0;padding-left:20px;font-size:calc(13px * var(--fs, 1));color:var(--text-2);line-height:calc(1.85 * var(--lh, 1))}
.guide-steps b{color:var(--text)}
.guide-demo{background:var(--bg);border:1px solid var(--border);border-radius:8px;padding:10px 12px;margin-bottom:8px}
.demo-row{font-size:calc(12.5px * var(--fs, 1));color:var(--text);line-height:calc(1.9 * var(--lh, 1))}
.demo-row span{display:inline-block;width:72px;color:var(--text-3)}
.demo-expect{font-size:calc(12.5px * var(--fs, 1));color:var(--text-2);line-height:calc(1.8 * var(--lh, 1));margin-bottom:6px}
.demo-expect b{color:var(--text)}
.demo-tip{font-size:calc(12px * var(--fs, 1));color:var(--text-3);line-height:calc(1.6 * var(--lh, 1))}
.guide-sec p{font-size:calc(12.5px * var(--fs, 1));color:var(--text-2);line-height:calc(1.8 * var(--lh, 1));margin:0 0 8px}
.guide-sec code{background:var(--bg);border:1px solid var(--border);border-radius:4px;padding:0 4px;font-size:calc(11.5px * var(--fs, 1));color:var(--text)}
.guide-code{background:#0f172a;color:#e2e8f0;border-radius:8px;padding:10px 12px;font-size:calc(11.5px * var(--fs, 1));line-height:calc(1.7 * var(--lh, 1));overflow-x:auto;margin:0 0 8px;white-space:pre-wrap;word-break:break-all}
.guide-warn{background:var(--orange-bg);border:1px solid #fde68a;border-radius:8px;padding:10px 12px}
.warn-title{font-size:calc(12.5px * var(--fs, 1));font-weight:600;color:var(--orange);margin-bottom:4px}
.guide-warn ul{margin:0;padding-left:18px;font-size:calc(12.5px * var(--fs, 1));color:var(--text-2);line-height:calc(1.8 * var(--lh, 1))}
.guide-actions{display:flex;justify-content:flex-end;gap:8px;padding:12px 20px;border-top:1px solid var(--border);flex-shrink:0}
</style>
