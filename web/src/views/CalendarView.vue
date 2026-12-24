<script setup lang="ts">
import { ref } from 'vue'
import { toast } from '../composables/useToast'

const draftText = ref('下周三下午两点和产品部评审 Q4 方案，预计一小时')
const draft = ref({
  title: 'Q4 方案评审',
  date: '2026-12-24',
  start: '14:00',
  end: '15:00',
  people: '林晓彤、陈建国、苏晴、王浩',
})

// 与高保真原型保持一致的本周视图（周一 ~ 周五）
const weekDays = [
  { name: '周一', date: '12-22' },
  { name: '周二', date: '12-23' },
  { name: '周三', date: '12-24' },
  { name: '周四', date: '12-25' },
  { name: '周五', date: '12-26' },
]

const events = [
  [{ text: '产品需求对齐 10:00', cls: '' }],
  [
    { text: '产品评审会 14:00', cls: 'orange' },
    { text: '客户回访 16:30', cls: '' },
    { text: '部门周会 18:00', cls: 'green' },
  ],
  [{ text: 'Q4方案评审 14:00（草稿）', cls: 'dashed' }],
  [{ text: '供应商协调会 09:30', cls: 'orange' }],
  [{ text: '迭代计划评审 15:00', cls: '' }],
]

function parseDraft() {
  toast('已解析意图，生成日程草稿')
}

function adoptSuggested() {
  draft.value.start = '15:00'
  draft.value.end = '16:00'
  toast('已按建议时间创建')
}

function forceCreate() {
  toast('已创建日程并发送邀请')
}
</script>

<template>
  <section class="page active">
    <div class="cal-wrap">
      <div>
        <div class="card card-pad">
          <div class="card-title">智能创建日程</div>
          <textarea
            v-model="draftText"
            class="chat-input"
            style="width: 100%; min-height: 60px"
            placeholder="用自然语言描述，例如：下周三下午两点和产品部评审 Q4 方案"
          ></textarea>
          <button class="btn btn-primary" style="margin-top: 10px; width: 100%" @click="parseDraft">
            解析并生成草稿
          </button>
        </div>

        <div class="card card-pad" style="margin-top: 16px">
          <div class="card-title">日程草稿 · 待确认</div>
          <div class="form-row">
            <div class="form-item">
              <label>标题</label>
              <input v-model="draft.title" />
            </div>
            <div class="form-item">
              <label>日期</label>
              <input v-model="draft.date" />
            </div>
          </div>
          <div class="form-row">
            <div class="form-item">
              <label>开始</label>
              <input v-model="draft.start" type="time" />
            </div>
            <div class="form-item">
              <label>结束</label>
              <input v-model="draft.end" type="time" />
            </div>
          </div>
          <div class="form-item" style="margin-bottom: 10px">
            <label>参与人（已按「产品部」解析）</label>
            <input v-model="draft.people" />
          </div>
          <div class="conflict-box">
            ⚠️ 检测到冲突：你 14:30 有「客户回访」日程。建议改至 <b>15:00–16:00</b> 或 <b>明天 10:00</b>。
          </div>
          <div style="display: flex; gap: 8px; margin-top: 12px">
            <button class="btn btn-primary btn-sm" @click="adoptSuggested">采用建议时间</button>
            <button class="btn btn-ghost btn-sm" @click="forceCreate">仍按原时间创建</button>
          </div>
        </div>
      </div>

      <div class="card card-pad">
        <div class="card-title">
          本周日程
          <span class="more" @click="toast('切换视图')">周视图 ▾</span>
        </div>
        <div class="cal-grid">
          <div v-for="d in weekDays" :key="d.date" class="cal-head">
            {{ d.name }}
            <span class="d">{{ d.date }}</span>
          </div>
          <div v-for="(dayEvents, i) in events" :key="i" class="cal-cell">
            <div
              v-for="ev in dayEvents"
              :key="ev.text"
              class="ev"
              :class="ev.cls"
              @click="toast(ev.text)"
            >
              {{ ev.text }}
            </div>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>
