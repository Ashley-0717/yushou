<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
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
  title: '',
  time: '',
  remark: '',
})

const loading = ref(false)
const meetingId = ref('')
const meetingList = ref<any[]>([])
const selectedMeetingId = ref('')
const audioFileId = ref('')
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

/** 分发纪要（生成确认单，到待办提醒确认） */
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
    toast(`分发确认单已生成${d?.confirmationId ? `：${d.confirmationId}` : ''}，请到待办提醒确认`)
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
        <span class="more" @click="loadMeetings">↻ 刷新会议列表</span>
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
          <label>录音文件 ID（可选）</label>
          <input v-model="audioFileId" placeholder="创建会议后按此 ID 发起转写，留空则仅创建会议" />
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
            {{ loading ? '创建中…' : '开始转写 →' }}
          </button>
        </div>
      </div>

      <!-- Step 2 -->
      <div v-else-if="step === 2">
        <div style="display: flex; align-items: center; gap: 10px; margin-bottom: 14px; flex-wrap: wrap">
          <span v-if="transcripts.length" class="tag tag-green">转写结果</span>
          <span v-if="transcripts.length" style="font-size: 12.5px; color: var(--text-2)">
            共 {{ transcripts.length }} 个片段
          </span>
          <div style="flex: 1"></div>
          <button class="btn btn-ghost btn-sm" @click="loadTranscript">↻ 刷新转写</button>
          <button class="btn btn-ghost btn-sm" @click="correctSpeakers">校对发言人</button>
        </div>
        <div v-if="!transcripts.length" class="empty-hint" style="padding: 28px 0; text-align: center">
          暂无转写内容，请先创建会议并填写录音文件 ID 发起转写，或选择已有会议刷新查看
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
          <span v-if="!canGenerateMinutes" style="font-size: 12px; color: var(--text-3); align-self: center">转写尚未完成，完成后方可生成纪要</span>
          <button class="btn btn-primary" :disabled="!canGenerateMinutes" @click="generateMinutes">生成纪要 →</button>
        </div>
      </div>

      <!-- Step 3 -->
      <div v-else-if="step === 3">
        <div v-if="!minutesLoaded" class="empty-hint" style="padding: 28px 0; text-align: center">
          暂无会议纪要，可点击「刷新纪要」查看生成结果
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
          <label style="font-size: 12.5px; color: var(--text-2)">发送对象</label>
          <div style="display: flex; gap: 8px; margin-top: 8px; flex-wrap: wrap; align-items: center">
            <span v-for="p in recipientNames" :key="p" class="tag tag-blue">{{ p }}</span>
            <span v-if="!recipientNames.length" style="font-size: 12.5px; color: var(--text-3)">暂无发送对象</span>
          </div>
        </div>
        <div class="form-row">
          <div class="form-item">
            <label>附言（可选）</label>
            <input v-model="form.remark" placeholder="发给参会人的补充说明" />
          </div>
          <div class="form-item">
            <label>发送渠道</label>
            <div style="font-size: 13px; color: var(--text-2); padding-top: 6px">飞书 IM 卡片</div>
          </div>
        </div>
        <div style="display: flex; justify-content: flex-end; margin-top: 8px; gap: 8px">
          <button class="btn btn-ghost" @click="go(3)">上一步</button>
          <button class="btn btn-primary" :disabled="!minutes?.version" @click="confirmSend">确认发送</button>
        </div>
      </div>
    </div>
  </section>
</template>
