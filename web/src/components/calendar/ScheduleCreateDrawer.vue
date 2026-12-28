<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref } from 'vue'
import { toast } from '../../composables/useToast'
import { api } from '../../api/http'
import { formatGmtLocal, gmtToLocalInfo, localDateStr, localToGmt } from '../../utils/date'
import { normalizePriority } from '../../utils/labels'

const emit = defineEmits<{
  (e: 'close'): void
  (e: 'created', payload: { confirmationId: string }): void
}>()

interface DraftAttendee {
  userId: string
  name: string
  email: string
  matchedFlag: boolean
  ambiguous?: boolean
}

interface DirectoryUser {
  userId: string
  name: string
  email: string
}

type CreateMode = 'smart' | 'manual'

/** 创建方式：smart=自然语言智能解析，manual=直接填写表单 */
const mode = ref<CreateMode>('smart')
const draftText = ref('')
const draft = reactive({
  title: '',
  date: '',
  start: '',
  end: '',
  priority: 'MEDIUM',
  description: '',
  location: '',
})
/** 结构化参与人：已匹配（matchedFlag=true）提交 attendeeUserIds；未匹配/歧义仅展示与提示 */
const draftAttendees = ref<DraftAttendee[]>([])
const peopleKeyword = ref('')
const peopleCandidates = ref<DirectoryUser[]>([])
const searchingPeople = ref(false)
const unmatchedNames = computed(() =>
  draftAttendees.value.filter((a) => !a.matchedFlag && !a.ambiguous).map((a) => a.name || a.userId),
)
const ambiguousNames = computed(() => draftAttendees.value.filter((a) => a.ambiguous).map((a) => a.name || a.userId))

const loading = ref(false)
const draftId = ref('')
const draftVersion = ref(0)
const draftStatus = ref('')
const conflicts = ref<any[]>([])
const alternatives = ref<any[]>([])
const missingFields = ref<string[]>([])
/** 手动模式未生成草稿时也展示填写表单；智能模式解析出草稿后才展示 */
const showForm = computed(() => mode.value === 'manual' || Boolean(draftId.value))

function browserTimeZone(): string {
  try {
    return Intl.DateTimeFormat().resolvedOptions().timeZone || 'Asia/Shanghai'
  } catch {
    return 'Asia/Shanghai'
  }
}

function switchMode(next: CreateMode) {
  if (loading.value || mode.value === next) return
  mode.value = next
  if (next === 'manual' && !draftId.value) {
    if (!draft.date) draft.date = localDateStr()
    if (!draft.start) draft.start = '09:00'
    if (!draft.end) draft.end = '10:00'
  }
}

function applyDraft(d: any) {
  draftId.value = String(d?.draftId || '')
  draftVersion.value = Number(d?.version || 0)
  draftStatus.value = String(d?.status || '')
  conflicts.value = d?.conflicts || []
  alternatives.value = d?.alternatives || []
  missingFields.value = d?.missingFields || []
  const s = gmtToLocalInfo(d?.startTime || '')
  const e = gmtToLocalInfo(d?.endTime || '')
  draft.title = d?.title || ''
  draft.date = s?.date || ''
  draft.start = s?.time || ''
  draft.end = e?.time || ''
  draft.location = d?.location || ''
  // 后端尚未支持 priority/description 时保留当前表单值（字段上线后自动回显服务端值）
  if (d && Object.prototype.hasOwnProperty.call(d, 'priority')) draft.priority = normalizePriority(d.priority)
  if (d && Object.prototype.hasOwnProperty.call(d, 'description')) draft.description = d.description || ''
  const list: any[] = Array.isArray(d?.attendees) ? d.attendees : []
  draftAttendees.value = list.map((a: any) => ({
    userId: String(a?.userId || ''),
    name: String(a?.name || a?.userId || ''),
    email: String(a?.email || ''),
    matchedFlag: Boolean(a?.matchedFlag),
    ambiguous: Boolean(a?.ambiguous),
  }))
  peopleKeyword.value = ''
  peopleCandidates.value = []
}

function matchedAttendeeIds(): string[] {
  return Array.from(
    new Set(draftAttendees.value.filter((a) => a.matchedFlag && a.userId).map((a) => a.userId)),
  ).slice(0, 50)
}

/** 创建日程草稿（自然语言解析 + 冲突检测） */
async function parseDraft() {
  if (loading.value) return
  if (!draftText.value.trim()) return toast('请先描述日程内容')
  loading.value = true
  try {
    const d = await api.post(
      '/schedule_drafts',
      { text: draftText.value.trim(), timeZone: browserTimeZone() },
      true,
    )
    applyDraft(d)
    const conflictTip = conflicts.value.length ? `，冲突 ${conflicts.value.length} 项` : ''
    const unmatchedCount = draftAttendees.value.filter((a) => !a.matchedFlag).length
    const attendeeTip = unmatchedCount ? `，${unmatchedCount} 位参与人未匹配` : ''
    toast(`草稿已生成${conflictTip}${attendeeTip}`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    loading.value = false
  }
}

/** 直接填写模式：用结构化字段创建草稿（不传 text，后端 source=STRUCTURED）并检测冲突 */
async function createManualDraft() {
  if (loading.value) return
  if (!draft.title.trim()) return toast('请输入日程标题')
  if (!draft.date || !draft.start || !draft.end) return toast('请填写完整的日期与起止时间')
  const startTime = localToGmt(draft.date, draft.start)
  const endTime = localToGmt(draft.date, draft.end)
  if (!startTime || !endTime || endTime <= startTime) {
    return toast('结束时间需晚于开始时间')
  }
  loading.value = true
  try {
    const d = await api.post(
      '/schedule_drafts',
      {
        title: draft.title.trim(),
        startTime,
        endTime,
        priority: draft.priority,
        description: draft.description,
        location: draft.location.trim(),
        attendeeUserIds: matchedAttendeeIds(),
        timeZone: browserTimeZone(),
      },
      true,
    )
    applyDraft(d)
    const conflictTip = conflicts.value.length ? `，冲突 ${conflicts.value.length} 项` : ''
    toast(`草稿已生成并检测${conflictTip}`)
  } catch {
    /* 错误提示由请求拦截器统一给出 */
  } finally {
    loading.value = false
  }
}

/** 由草稿编辑表单构造 PUT 请求体：标题 / 时间（GMT）/ 已匹配参与人 / 优先级 / 描述 / 地点 */
function buildDraftPayload(): Record<string, any> | null {
  if (!draft.date || !draft.start || !draft.end) return null
  const startTime = localToGmt(draft.date, draft.start)
  const endTime = localToGmt(draft.date, draft.end)
  if (!startTime || !endTime || endTime <= startTime) return null
  return {
    version: draftVersion.value,
    title: draft.title,
    startTime,
    endTime,
    attendeeUserIds: matchedAttendeeIds(),
    priority: draft.priority,
    description: draft.description,
    location: draft.location,
  }
}

/** 保存草稿编辑（标题/起止时间/参与人/优先级/描述/地点）并重新检测；409/A0430 由拦截器提示 */
async function saveDraft(silent = false): Promise<boolean> {
  if (!draftId.value) {
    toast('请先生成日程草稿')
    return false
  }
  const payload = buildDraftPayload()
  if (!payload) {
    toast('请填写完整的日期与起止时间（结束时间需晚于开始时间）')
    return false
  }
  try {
    const d = await api.put(`/schedule_drafts/${draftId.value}`, payload, true)
    applyDraft(d)
    if (!silent) toast(`草稿已保存并重新检测：${draftStatus.value}`)
    return true
  } catch {
    /* 错误提示由请求拦截器统一给出（版本冲突 A0430 时请重新生成草稿） */
    return false
  }
}

/** 按建议时间修改草稿并重新检测（连同当前表单编辑与参与人一起提交） */
async function adoptSuggested() {
  if (!draftId.value) return toast('请先生成日程草稿')
  const alt = alternatives.value[0]
  if (!alt) return toast('当前没有可用的建议时间，可直接编辑表单后重新检测')
  const s = gmtToLocalInfo(alt.startTime || '')
  const e = gmtToLocalInfo(alt.endTime || '')
  if (!s || !e) return toast('建议时间格式异常')
  draft.date = s.date
  draft.start = s.time
  draft.end = e.time
  const saved = await saveDraft(true)
  if (saved) toast(`已按建议时间（${s.date} ${s.time}～${e.time}）重新检测：${draftStatus.value}`)
}

/** 提交创建日程（返回确认单，到日程管理「待我确认」确认）：先保存当前编辑，再对未匹配参与人确认后提交 */
async function forceCreate() {
  if (!draftId.value) return toast('请先生成日程草稿')
  const saved = await saveDraft(true)
  if (!saved) return
  const unmatched = draftAttendees.value.filter((a) => !a.matchedFlag).map((a) => a.name || a.userId)
  if (unmatched.length) {
    const ok = window.confirm(
      `以下参与人未匹配到平台成员，创建日程时将不会邀请：${unmatched.join('、')}。是否继续？`,
    )
    if (!ok) return
  }
  try {
    const d = await api.post('/schedules', { draftId: draftId.value }, true)
    toast(`创建日程确认单已生成${d?.confirmationId ? `：${d.confirmationId}` : ''}，请在日程管理「待我确认」中确认`)
    emit('created', { confirmationId: String(d?.confirmationId || '') })
    emit('close')
  } catch {
    /* 冲突或草稿状态不符合要求时后端会返回业务错误，拦截器已提示 */
  }
}

let peopleTimer: ReturnType<typeof setTimeout> | null = null

/** 参与人选择器：输入防抖后检索当前租户在职成员（姓名/邮箱） */
function onPeopleInput() {
  if (peopleTimer) clearTimeout(peopleTimer)
  peopleTimer = setTimeout(() => {
    void searchPeople()
  }, 300)
}

async function searchPeople() {
  const kw = peopleKeyword.value.trim()
  if (!kw) {
    peopleCandidates.value = []
    return
  }
  searchingPeople.value = true
  try {
    const list = await api.get('/directory/users', { keyword: kw, size: 10 })
    peopleCandidates.value = Array.isArray(list) ? list : []
  } catch {
    peopleCandidates.value = []
  } finally {
    searchingPeople.value = false
  }
}

/** 选中候选成员加入参与人（已匹配，提交时进入 attendeeUserIds） */
function addAttendee(u: DirectoryUser) {
  if (draftAttendees.value.length >= 50) return toast('参与人最多 50 人')
  if (draftAttendees.value.some((a) => a.matchedFlag && a.userId === u.userId)) {
    return toast('该成员已在参与人中')
  }
  draftAttendees.value.push({
    userId: String(u.userId || ''),
    name: String(u.name || u.email || ''),
    email: String(u.email || ''),
    matchedFlag: true,
    ambiguous: false,
  })
  peopleKeyword.value = ''
  peopleCandidates.value = []
}

function removeAttendee(index: number) {
  draftAttendees.value.splice(index, 1)
}

onBeforeUnmount(() => {
  if (peopleTimer) clearTimeout(peopleTimer)
})
</script>

<template>
  <div class="drawer-mask" @click.self="emit('close')">
    <aside class="drawer-panel drawer-panel-create">
      <div class="drawer-head">
        <div class="drawer-title">创建日程</div>
        <button type="button" class="pop-close" aria-label="关闭" @click="emit('close')">✕</button>
      </div>

      <div class="drawer-body">
        <div class="mode-tabs">
          <button
            type="button"
            class="mode-tab"
            :class="{ active: mode === 'smart' }"
            @click="switchMode('smart')"
          >
            智能解析
          </button>
          <button
            type="button"
            class="mode-tab"
            :class="{ active: mode === 'manual' }"
            @click="switchMode('manual')"
          >
            直接填写
          </button>
        </div>

        <template v-if="mode === 'smart'">
          <div class="form-item" style="margin-bottom: 8px">
            <label>用自然语言描述日程</label>
            <textarea
              v-model="draftText"
              class="chat-input"
              style="width: 100%; min-height: 64px"
              maxlength="500"
              placeholder="例如：下周三下午两点和产品部评审 Q4 方案，地点 会议室A，提前 15 分钟提醒，参与人 Linda"
            ></textarea>
          </div>
          <button class="btn btn-primary" style="width: 100%" :disabled="loading" @click="parseDraft">
            {{ loading ? '解析中…' : '解析并生成草稿' }}
          </button>
        </template>
        <div v-else-if="!draftId" class="drawer-section-title" style="margin-top: 4px">填写日程信息</div>

        <template v-if="showForm">
          <div v-if="draftId" class="drawer-section-title">
            日程草稿 · 待确认
            <span class="draft-ver">{{ draftStatus }} · v{{ draftVersion }}</span>
          </div>

          <div class="form-row" style="margin-bottom: 10px">
            <div class="form-item">
              <label>标题</label>
              <input
                v-model="draft.title"
                maxlength="100"
                :placeholder="draftId ? '解析后自动填入' : '请输入日程标题'"
              />
            </div>
            <div class="form-item">
              <label>日期</label>
              <input v-model="draft.date" type="date" />
            </div>
          </div>
          <div class="form-row" style="margin-bottom: 10px">
            <div class="form-item">
              <label>开始</label>
              <input v-model="draft.start" type="time" />
            </div>
            <div class="form-item">
              <label>结束</label>
              <input v-model="draft.end" type="time" />
            </div>
            <div class="form-item">
              <label>优先级</label>
              <select v-model="draft.priority">
                <option value="LOW">低</option>
                <option value="MEDIUM">中</option>
                <option value="HIGH">高</option>
                <option value="URGENT">紧急</option>
              </select>
            </div>
          </div>
          <div class="form-item" style="margin-bottom: 10px">
            <label>地点（可选）</label>
            <input v-model="draft.location" maxlength="200" placeholder="如：会议室 A / 线上会议" />
          </div>
          <div class="form-item" style="margin-bottom: 10px">
            <label>描述 / 备注（可选）</label>
            <textarea
              v-model="draft.description"
              class="chat-input"
              style="width: 100%; min-height: 48px; padding: 8px 10px"
              maxlength="1000"
              placeholder="补充日程说明"
            ></textarea>
          </div>

          <div class="form-item" style="margin-bottom: 10px">
            <label>参与人</label>
            <div v-if="draftAttendees.length" class="attendee-list">
              <span
                v-for="(a, i) in draftAttendees"
                :key="`${a.userId || a.name}-${i}`"
                class="tag"
                :class="a.matchedFlag ? 'tag-blue' : a.ambiguous ? 'tag-orange' : 'tag-red'"
                :title="a.matchedFlag ? a.email || a.name : '未匹配参与人不参与冲突检测，提交创建时不邀请'"
              >
                {{ a.matchedFlag ? a.name || a.userId : `${a.name}${a.ambiguous ? '（同名待确认）' : '（未匹配）'}` }}
                <span class="chip-x" @click="removeAttendee(i)">✕</span>
              </span>
            </div>
            <div style="display: flex; gap: 6px">
              <input
                v-model="peopleKeyword"
                placeholder="搜索姓名或邮箱添加参与人"
                style="flex: 1"
                @input="onPeopleInput"
                @keyup.enter="searchPeople"
              />
              <button class="btn btn-ghost btn-sm" :disabled="searchingPeople" @click="searchPeople">
                {{ searchingPeople ? '搜索中…' : '搜索' }}
              </button>
            </div>
            <div v-if="peopleCandidates.length" class="people-candidates card">
              <div v-for="u in peopleCandidates" :key="u.userId" class="people-candidate" @click="addAttendee(u)">
                <span>{{ u.name || u.email }} <span style="color: var(--text-3)">{{ u.email }}</span></span>
                <span style="color: var(--primary)">＋</span>
              </div>
            </div>
            <div v-if="unmatchedNames.length" class="hint-error">
              以下参与人未找到对应成员：{{ unmatchedNames.join('、') }}，请选择或移除
            </div>
            <div v-if="ambiguousNames.length" class="hint-warn">
              存在同名成员（{{ ambiguousNames.join('、') }}），请搜索选择具体成员或移除
            </div>
          </div>

          <template v-if="draftId">
            <div class="conflict-box">
              <template v-if="conflicts.length">
                <div>
                  <div v-for="(c, i) in conflicts" :key="i">
                    ⚠️ {{ c.description || '检测到冲突' }}<template v-if="c.attendeeName">（{{ c.attendeeName }}）</template>
                  </div>
                  <div v-if="alternatives.length" style="margin-top: 6px">
                    建议改至 <b>{{ formatGmtLocal(alternatives[0].startTime) }} – {{ formatGmtLocal(alternatives[0].endTime) }}</b>（本地时间）
                  </div>
                </div>
              </template>
              <template v-else-if="missingFields.length">⚠️ 缺失必填字段：{{ missingFields.join('、') }}</template>
              <template v-else>未检测到时间冲突</template>
            </div>

            <div class="drawer-actions" style="margin-top: 12px">
              <button class="btn btn-ghost btn-sm" @click="saveDraft()">保存并重新检测</button>
              <button class="btn btn-primary btn-sm" @click="adoptSuggested">采用建议时间</button>
              <button class="btn btn-ghost btn-sm" @click="forceCreate">仍按原时间创建</button>
            </div>
          </template>
          <template v-else>
            <button
              class="btn btn-primary"
              style="width: 100%; margin-top: 12px"
              :disabled="loading"
              @click="createManualDraft"
            >
              {{ loading ? '检测中…' : '生成草稿并检测冲突' }}
            </button>
          </template>
        </template>

        <div v-else class="empty-hint" style="padding: 22px 0 8px">
          输入日程描述并点击「解析并生成草稿」，或切换到「直接填写」手动录入标题与时间，随后可在此编辑并查看冲突提示
        </div>
      </div>
    </aside>
  </div>
</template>

<style scoped>
.mode-tabs {
  display: flex;
  gap: 4px;
  padding: 4px;
  margin-bottom: 14px;
  background: var(--bg);
  border-radius: 10px;
}
.mode-tab {
  flex: 1;
  height: 32px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--text-2);
  font-size: 13px;
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}
.mode-tab.active {
  background: var(--card);
  color: var(--primary);
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(16, 24, 40, 0.08);
}
</style>
