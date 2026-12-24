<script setup lang="ts">
import { ref } from 'vue'
import { toast } from '../composables/useToast'

const todos = ref([
  {
    id: 1,
    title: '提交 Q4 需求文档',
    source: '会议纪要提取',
    sourceClass: 'tag-blue',
    meta: '责任人：林晓彤 · 截止 12-26 · 提醒：明天 09:00',
    done: false,
  },
  {
    id: 2,
    title: '协调前端设计支持',
    source: '会议纪要提取',
    sourceClass: 'tag-blue',
    meta: '责任人：苏晴 · 截止 12-25',
    done: false,
  },
  {
    id: 3,
    title: '准备评审材料（PPT 初稿）',
    source: '对话提取',
    sourceClass: 'tag-purple',
    meta: '截止 12-26 · 重复：每周五',
    done: false,
  },
  {
    id: 4,
    title: '回复客户邮件',
    source: '手动创建',
    sourceClass: 'tag-gray',
    meta: '截止明天 · 提醒：18:00',
    done: false,
  },
])

function toggle(t: (typeof todos.value)[number]) {
  t.done = !t.done
  toast(t.done ? `已完成：${t.title}` : `已恢复：${t.title}`)
}
</script>

<template>
  <section class="page active">
    <div class="grid" style="grid-template-columns: 1fr 340px">
      <div>
        <div class="card card-pad" style="margin-bottom: 16px">
          <div class="card-title">
            从对话与会议收集的待办
            <span class="more" @click="toast('手动新建待办')">＋ 手动添加</span>
          </div>

          <div v-for="t in todos" :key="t.id" class="todo-item">
            <div class="todo-check" :class="{ done: t.done }" @click="toggle(t)">
              {{ t.done ? '✓' : '' }}
            </div>
            <div style="flex: 1">
              <div class="todo-title" :style="t.done ? 'text-decoration: line-through; color: var(--text-3)' : ''">
                {{ t.title }}
              </div>
              <div class="todo-meta">
                <span class="tag" :class="t.sourceClass">{{ t.source }}</span>{{ t.meta }}
              </div>
            </div>
            <button class="btn btn-ghost btn-sm" @click="toast('编辑待办（原型演示）')">编辑</button>
          </div>
        </div>
      </div>

      <div class="card card-pad">
        <div class="card-title">提醒规则</div>
        <div style="font-size: 13px; color: var(--text-2); line-height: 2">
          · 截止前 1 天 09:00 推送<br />
          · 临期任务每日汇总到工作台<br />
          · 免打扰时段：22:00–08:00<br />
          · 通知渠道：站内 + IM 卡片
        </div>
        <button class="btn btn-ghost btn-sm" style="margin-top: 12px" @click="toast('提醒设置（原型）')">
          修改设置
        </button>
      </div>
    </div>
  </section>
</template>
