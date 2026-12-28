<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { toast } from '../composables/useToast'
import { useUser } from '../composables/useUser'
import { api } from '../api/http'
import { t } from '../i18n'

const route = useRoute()
const { hasPermission } = useUser()
/** 会议管理（创建/转写校正/生成纪要/保存/分发）需 meeting:manage，无权限按钮不渲染 */
const canManage = computed(() => hasPermission('meeting:manage'))
const step = ref(1)
const wizSteps = [
  { n: 1, labelKey: 'mt.step1' },
  { n: 2, labelKey: 'mt.step2' },
  { n: 3, labelKey: 'mt.step3' },
  { n: 4, labelKey: 'mt.step4' },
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
  if (!target) return toast(t('mt.selectMeetingFirst'))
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
    toast(t('mt.detailLoaded', { title: d.title || target }))
    await loadTranscript()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 创建会议，填写录音文件 ID 时同时发起转写 */
async function startFlow() {
  if (loading.value) return
  if (!form.value.title.trim()) return toast(t('mt.titleRequired'))
  if (!form.value.time) return toast(t('mt.timeRequired'))
  loading.value = true
  try {
    const d = await api.post(
      '/meetings',
      { title: form.value.title.trim(), startTime: toLdt(form.value.time), agenda: form.value.remark || '' },
      true,
    )
    meetingId.value = String(d?.meetingId || '')
    selectedMeetingId.value = meetingId.value
    toast(t('mt.created', { suffix: meetingId.value ? t('common.withId', { id: meetingId.value }) : '' }))
    await loadMeetings()
  } catch {
    loading.value = false
    return
  }

  try {
    if (audioFileId.value.trim()) {
      const tr = await api.post(
        `/meetings/${meetingId.value}/transcriptions`,
        { source: 'UPLOAD', fileId: audioFileId.value.trim(), language: 'auto' },
        true,
      )
      const trId = tr?.taskId || tr?.transcriptionId
      toast(t('mt.transcriptionAccepted', { suffix: trId ? t('common.withId', { id: trId }) : '' }))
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
        speaker: s.speakerName || t('mt.speakerN', { n: i + 1 }),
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
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  await loadTranscript()
  const seg = transcript.value?.segments?.[0]
  if (!seg) return toast(t('mt.noTranscriptSegments'))
  try {
    await api.put(
      `/meetings/${meetingId.value}/transcript/speakers`,
      { segments: [{ segmentId: seg.segmentId, speakerName: seg.speakerName || t('mt.speakerN', { n: 1 }) }] },
      true,
    )
    toast(t('mt.speakersUpdated'))
    await loadTranscript()
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 生成纪要 */
async function generateMinutes() {
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  if (!canGenerateMinutes.value) return toast(t('mt.transcriptNotComplete'))
  try {
    const task = await api.post(`/meetings/${meetingId.value}/minutes`, { instruction: '生成结构化纪要' }, true)
    toast(t('mt.minutesAccepted', { suffix: task?.taskId ? t('common.withId', { id: task.taskId }) : '' }))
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
        item: it.title || t('mt.unnamedTodo'),
        owner: it.ownerName || t('mt.unassigned'),
        due: it.dueTime || t('cal.tbd'),
      }))
      : []
    minutesLoaded.value = Boolean(summaryText.value || keyPoints.value.length || todos.value.length)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 保存纪要修改 */
async function saveMinutes() {
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  await loadMinutes()
  if (!minutes.value?.version) return toast(t('mt.noMinutesToSave'))
  try {
    const d = await api.put(
      `/meetings/${meetingId.value}/minutes`,
      { version: minutes.value.version, summary: summaryText.value },
      true,
    )
    minutes.value = d
    toast(t('mt.minutesSaved', { version: d?.version ?? minutes.value.version }))
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  }
}

/** 查询纪要版本记录并进入分发步骤 */
async function loadVersions() {
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  await loadMinutes()
  // BUG-R12-001：无纪要版本时不得进入分发步骤
  if (!minutes.value?.version) return toast(t('mt.noMinutesToSend'))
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
  if (!meetingId.value) return toast(t('mt.createOrSelect'))
  if (!currentUserId.value) await loadCurrentUser()
  await loadMinutes()
  if (!minutes.value?.version) return toast(t('mt.noMinutesToSend'))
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
    toast(t('mt.distributeCreated', { suffix: d?.confirmationId ? t('common.withId', { id: d.confirmationId }) : '' }))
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
  form.value.title = t('mt.sampleTitle')
  form.value.time = tomorrowAt14()
  form.value.remark = t('mt.sampleRemark')
  audioFileId.value = ''
  step.value = 1
  showGuide.value = false
  toast(t('mt.sampleFilled'))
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
        {{ t('mt.title') }}
        <span class="title-actions">
          <span class="guide-entry" @click="showGuide = true">{{ t('mt.guideEntry') }}</span>
          <span class="more" @click="loadMeetings">{{ t('mt.refreshList') }}</span>
        </span>
      </div>

      <div class="form-row" style="margin-bottom: 12px">
        <div class="form-item">
          <label>{{ t('mt.existingMeetings') }}</label>
          <select v-model="selectedMeetingId" @change="loadDetail(selectedMeetingId)">
            <option value="">{{ t('mt.selectExisting') }}</option>
            <option v-for="m in meetingList" :key="m.meetingId" :value="m.meetingId">
              {{ m.title || m.meetingId }}{{ t('mt.statusWrap', { status: m.status || '—' }) }}
            </option>
          </select>
        </div>
        <div class="form-item">
          <div class="label-line">
            <label>{{ t('mt.audioFileId') }}</label>
            <button type="button" class="link-inline" @click="showGuide = true">{{ t('mt.howToGet') }}</button>
          </div>
          <input v-model="audioFileId" :placeholder="t('mt.audioPh')" />
          <div class="field-hint">{{ t('mt.audioHint') }}</div>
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
          <div class="lbl">{{ t(s.labelKey) }}</div>
        </div>
      </div>

      <!-- Step 1 -->
      <div v-if="step === 1">
        <div class="form-row">
          <div class="form-item">
            <label>{{ t('mt.meetingTitle') }}</label>
            <input v-model="form.title" :placeholder="t('mt.titlePh')" />
          </div>
          <div class="form-item">
            <label>{{ t('mt.meetingTime') }}</label>
            <input v-model="form.time" type="datetime-local" />
          </div>
        </div>
        <div class="form-item" style="margin-bottom: 16px">
          <label>{{ t('mt.agendaOptional') }}</label>
          <input v-model="form.remark" :placeholder="t('mt.agendaPh')" />
        </div>
        <div v-if="canManage" style="display: flex; justify-content: flex-end; margin-top: 18px">
          <button class="btn btn-primary" :disabled="loading" @click="startFlow">
            {{ loading ? t('common.creating') : audioFileId.trim() ? t('mt.createAndTranscribe') : t('mt.createMeetingGo') }}
          </button>
        </div>
      </div>

      <!-- Step 2 -->
      <div v-else-if="step === 2">
        <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 14px; flex-wrap: wrap">
          <span v-if="transcripts.length" class="tag tag-green">{{ t('mt.transcriptResult') }}</span>
          <span v-if="transcripts.length" style="font-size:calc(12.5px * var(--fs, 1)); color: var(--text-2)">
            {{ t('mt.segmentCount', { count: transcripts.length }) }}
          </span>
          <div style="flex: 1"></div>
          <button class="btn btn-ghost btn-sm" @click="loadTranscript">{{ t('mt.refreshTranscript') }}</button>
          <button v-if="canManage" class="btn btn-ghost btn-sm" @click="correctSpeakers">{{ t('mt.correctSpeakers') }}</button>
        </div>
        <div v-if="!transcripts.length" class="empty-hint" style="padding: 28px 0; text-align: center">
          {{ t('mt.noTranscript') }}
          <div style="margin-top: 8px">
            <button type="button" class="link-inline" @click="showGuide = true">{{ t('mt.viewGuide') }}</button>
          </div>
        </div>
        <div v-else class="card" style="padding: 6px 16px; max-height: 280px; overflow-y: auto">
          <div v-for="seg in transcripts" :key="`${seg.time}-${seg.speaker}-${seg.text.slice(0, 8)}`" class="seg">
            <div class="seg-time">{{ seg.time }}</div>
            <div class="seg-speaker" :style="{ color: seg.color }">{{ seg.speaker }}</div>
            <div class="seg-text">{{ seg.text }}</div>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 16px; gap: 8px">
          <button class="btn btn-ghost" @click="go(1)">{{ t('mt.prevStep') }}</button>
          <span v-if="!canGenerateMinutes" style="font-size:calc(12px * var(--fs, 1)); color: var(--text-3); align-self: center">{{ t('mt.transcriptIncompleteHint') }}</span>
          <button v-if="canManage" class="btn btn-primary" :disabled="!canGenerateMinutes" @click="generateMinutes">{{ t('mt.generateGo') }}</button>
        </div>
      </div>

      <!-- Step 3 -->
      <div v-else-if="step === 3">
        <div v-if="!minutesLoaded" class="empty-hint" style="padding: 28px 0; text-align: center">
          {{ t('mt.noMinutes') }}
        </div>
        <template v-else>
          <div class="minutes-section">
            <h4>{{ t('mt.summaryTitle') }}</h4>
            <div class="minutes-text">{{ summaryText || t('mt.noSummary') }}</div>
          </div>
          <div class="minutes-section">
            <h4>{{ t('mt.keyPointsTitle') }}</h4>
            <div v-if="!keyPoints.length" class="empty-hint">{{ t('mt.noKeyPoints') }}</div>
            <div class="minutes-text">
              <div v-for="(k, i) in keyPoints" :key="i">{{ k }}</div>
            </div>
          </div>
          <div class="minutes-section">
            <h4>{{ t('mt.actionItemsTitle') }}</h4>
            <table class="todo-table">
              <tr>
                <th>{{ t('mt.thItem') }}</th>
                <th>{{ t('mt.thOwner') }}</th>
                <th>{{ t('mt.thDue') }}</th>
                <th>{{ t('mt.thStatus') }}</th>
              </tr>
              <tr v-if="!todos.length">
                <td colspan="4" style="text-align: center; color: var(--text-3)">{{ t('mt.noActionItems') }}</td>
              </tr>
              <tr v-for="todo in todos" :key="`${todo.item}-${todo.owner}`">
                <td>{{ todo.item }}</td>
                <td>{{ todo.owner }}</td>
                <td>{{ todo.due }}</td>
                <td><span class="tag tag-orange">{{ t('mt.pendingStatus') }}</span></td>
              </tr>
            </table>
          </div>
        </template>
        <div style="display: flex; justify-content: flex-end; margin-top: 16px; gap: 8px">
          <button class="btn btn-ghost btn-sm" @click="loadMinutes">{{ t('mt.refreshMinutes') }}</button>
          <button v-if="canManage" class="btn btn-ghost btn-sm" @click="saveMinutes">{{ t('mt.saveMinutes') }}</button>
          <button class="btn btn-ghost" @click="go(2)">{{ t('mt.prevStep') }}</button>
          <button v-if="canManage" class="btn btn-primary" :disabled="!minutes?.version" @click="loadVersions">{{ t('mt.confirmDistributeGo') }}</button>
        </div>
      </div>

      <!-- Step 4 -->
      <div v-else>
        <div v-if="minutes?.version" class="result-banner">
          <div class="rb-title">{{ t('mt.readyTitle') }}</div>
          <div class="rb-desc">
            {{ t('mt.readyDesc', { count: todos.length }) }}<template v-if="versions.length">{{ t('mt.historyVersions', { count: versions.length }) }}</template>{{ t('mt.descEnd') }}
          </div>
        </div>
        <div v-else class="result-banner">
          <div class="rb-title">{{ t('mt.notReadyTitle') }}</div>
          <div class="rb-desc">{{ t('mt.notReadyDesc') }}</div>
        </div>
        <div style="margin: 16px 0">
          <label style="font-size:calc(12.5px * var(--fs, 1)); color: var(--text-2)">{{ t('mt.recipients') }}</label>
          <div style="display: flex; gap: 8px; margin-top: 8px; flex-wrap: wrap; align-items: center">
            <span v-for="p in recipientNames" :key="p" class="tag tag-blue">{{ p }}</span>
            <span v-if="!recipientNames.length" style="font-size:calc(12.5px * var(--fs, 1)); color: var(--text-3)">{{ t('mt.noRecipients') }}</span>
          </div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>{{ t('mt.postscriptOptional') }}</label>
            <input v-model="form.remark" :placeholder="t('mt.postscriptPh')" />
          </div>
          <div class="form-item">
            <label>{{ t('mt.channel') }}</label>
            <div style="font-size:calc(13px * var(--fs, 1)); color: var(--text-2); padding-top: 6px">{{ t('mt.feishuCard') }}</div>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 8px; gap: 8px">
          <button class="btn btn-ghost" @click="go(3)">{{ t('mt.prevStep') }}</button>
          <button v-if="canManage" class="btn btn-primary" :disabled="!minutes?.version" @click="confirmSend">{{ t('mt.confirmSend') }}</button>
        </div>
      </div>
    </div>

    <!-- 使用指南弹窗 -->
    <div v-if="showGuide" class="modal-mask" @click.self="showGuide = false">
      <div class="card guide-card">
        <div class="guide-head">
          <div class="guide-title">{{ t('mt.guideTitle') }}</div>
          <button type="button" class="guide-close" :aria-label="t('common.close')" @click="showGuide = false">✕</button>
        </div>
        <div class="guide-body">
          <section class="guide-sec">
            <h4>{{ t('mt.guideSec1') }}</h4>
            <ol class="guide-steps">
              <li><b>{{ t('mt.gs1Title') }}</b>{{ t('mt.gs1Text') }}</li>
              <li><b>{{ t('mt.gs2Title') }}</b>{{ t('mt.gs2Text') }}</li>
              <li><b>{{ t('mt.gs3Title') }}</b>{{ t('mt.gs3Text') }}</li>
              <li><b>{{ t('mt.gs4Title') }}</b>{{ t('mt.gs4Text') }}</li>
              <li><b>{{ t('mt.gs5Title') }}</b>{{ t('mt.gs5Text') }}</li>
            </ol>
          </section>

          <section class="guide-sec">
            <h4>{{ t('mt.guideSec2') }}</h4>
            <div class="guide-demo">
              <div class="demo-row"><span>{{ t('mt.demoTitle') }}</span>{{ t('mt.sampleTitle') }}</div>
              <div class="demo-row"><span>{{ t('mt.demoTime') }}</span>{{ t('mt.demoTimeVal') }}</div>
              <div class="demo-row"><span>{{ t('mt.demoAgenda') }}</span>{{ t('mt.sampleRemark') }}</div>
            </div>
            <div class="demo-expect">
              <div><b>{{ t('mt.demoSummary') }}</b>{{ t('mt.demoSummaryText') }}</div>
              <div><b>{{ t('mt.demoKey') }}</b>{{ t('mt.demoKeyText') }}</div>
              <div><b>{{ t('mt.demoTodo') }}</b>{{ t('mt.demoTodoText') }}</div>
            </div>
            <div class="demo-tip">{{ t('mt.demoTip') }}</div>
          </section>

          <section class="guide-sec">
            <h4>{{ t('mt.guideSec3') }}</h4>
            <p v-html="t('mt.guideFileIdHtml')"></p>
            <pre class="guide-code">POST /api/files
Authorization: Bearer &lt;{{ t('mt.guideCodeToken') }}&gt;
Idempotency-Key: &lt;随机UUID&gt;
Content-Type: multipart/form-data

file=@{{ t('mt.guideCodeFile') }}
bizType=MEETING_AUDIO</pre>
            <p v-html="t('mt.guideValidateHtml')"></p>
            <div class="guide-warn">
              <div class="warn-title">{{ t('mt.warnTitle') }}</div>
              <ul>
                <li v-html="t('mt.warn1Html')"></li>
                <li v-html="t('mt.warn2Html')"></li>
                <li v-html="t('mt.warn3Html')"></li>
              </ul>
            </div>
          </section>
        </div>
        <div class="guide-actions">
          <button type="button" class="btn btn-ghost" @click="showGuide = false">{{ t('common.close') }}</button>
          <button type="button" class="btn btn-primary" @click="fillExample">{{ t('mt.guideFillExample') }}</button>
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
.demo-row span{display:inline-block;min-width:72px;margin-right:10px;color:var(--text-3)}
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
