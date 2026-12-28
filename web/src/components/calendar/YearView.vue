<script setup lang="ts">
import { computed } from 'vue'
import { pad2 } from '../../utils/date'

const props = defineProps<{
  year: number
  dailyCounts?: Record<string, number>
  monthlyCounts?: Record<string, number>
  today?: string
}>()

const emit = defineEmits<{
  (e: 'select-date', date: string): void
}>()

const weekNames = ['一', '二', '三', '四', '五', '六', '日']

interface YearCell {
  iso: string
  day: number
}
interface MonthBlock {
  month: number
  key: string
  count: number
  cells: Array<YearCell | null>
}

const months = computed<MonthBlock[]>(() => {
  const monthly = props.monthlyCounts || {}
  return Array.from({ length: 12 }, (_, i) => {
    const month = i + 1
    const key = pad2(month)
    const first = new Date(props.year, i, 1)
    const offset = (first.getDay() + 6) % 7
    const days = new Date(props.year, i + 1, 0).getDate()
    const cells: Array<YearCell | null> = []
    for (let p = 0; p < offset; p += 1) cells.push(null)
    for (let d = 1; d <= days; d += 1) {
      cells.push({ iso: `${props.year}-${key}-${pad2(d)}`, day: d })
    }
    while (cells.length % 7 !== 0) cells.push(null)
    return { month, key, count: Number(monthly[key] || 0), cells }
  })
})

function countOf(iso: string): number {
  return Number(props.dailyCounts?.[iso] || 0)
}

function titleOf(iso: string, count: number): string {
  return count ? `${iso}：${count} 项日程` : iso
}
</script>

<template>
  <div class="card card-pad cal-view-card">
    <div class="year-grid">
      <div v-for="m in months" :key="m.key" class="ym-card">
        <div class="ym-head">
          <button type="button" class="ym-title" :title="`查看 ${year} 年 ${m.month} 月`" @click="emit('select-date', `${year}-${m.key}-01`)">
            {{ m.month }} 月
          </button>
          <span v-if="m.count" class="ym-count">{{ m.count }} 项</span>
          <span v-else class="ym-count ym-count-zero">—</span>
        </div>
        <div class="ym-weeks">
          <span v-for="w in weekNames" :key="w">{{ w }}</span>
        </div>
        <div class="ym-days">
          <template v-for="(c, i) in m.cells" :key="i">
            <button
              v-if="c"
              type="button"
              class="ym-day"
              :class="{ today: c.iso === today, 'has-ev': countOf(c.iso) > 0 }"
              :title="titleOf(c.iso, countOf(c.iso))"
              @click="emit('select-date', c.iso)"
            >
              <span>{{ c.day }}</span>
              <span v-if="countOf(c.iso) > 0" class="ym-dot" :class="{ many: countOf(c.iso) > 1 }">
                {{ countOf(c.iso) > 1 ? countOf(c.iso) : '' }}
              </span>
            </button>
            <span v-else class="ym-day ym-day-empty"></span>
          </template>
        </div>
      </div>
    </div>
  </div>
</template>
