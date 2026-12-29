<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { t } from '../i18n'

interface MultiSelectOption {
  value: string
  label: string
}

const props = withDefaults(
  defineProps<{
    modelValue: string[]
    options: MultiSelectOption[]
    placeholder?: string
    searchPlaceholder?: string
    emptyText?: string
    disabled?: boolean
    maxOptions?: number
  }>(),
  {
    placeholder: '',
    searchPlaceholder: '',
    emptyText: '',
    disabled: false,
    maxOptions: 200,
  },
)

const emit = defineEmits<{
  (e: 'update:modelValue', value: string[]): void
}>()

const rootEl = ref<HTMLElement | null>(null)
const triggerEl = ref<HTMLElement | null>(null)
const panelEl = ref<HTMLElement | null>(null)
const searchEl = ref<HTMLInputElement | null>(null)
const open = ref(false)
const keyword = ref('')
const panelStyle = ref<Record<string, string>>({})

const optionMap = computed(() => {
  const map = new Map<string, MultiSelectOption>()
  for (const o of props.options) map.set(o.value, o)
  return map
})

const selectedItems = computed<MultiSelectOption[]>(() =>
  props.modelValue.map((v) => optionMap.value.get(v) || { value: v, label: v }),
)

const filtered = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  if (!kw) return props.options
  return props.options.filter(
    (o) => o.label.toLowerCase().includes(kw) || o.value.toLowerCase().includes(kw),
  )
})

const visibleOptions = computed(() => filtered.value.slice(0, props.maxOptions))
const hiddenCount = computed(() => Math.max(0, filtered.value.length - visibleOptions.value.length))

function positionPanel() {
  const el = triggerEl.value
  if (!el) return
  const rect = el.getBoundingClientRect()
  const spaceBelow = window.innerHeight - rect.bottom
  const openUp = spaceBelow < 240 && rect.top > spaceBelow
  if (openUp) {
    panelStyle.value = {
      position: 'fixed',
      left: `${rect.left}px`,
      bottom: `${window.innerHeight - rect.top + 6}px`,
      width: `${rect.width}px`,
      zIndex: '3000',
    }
  } else {
    panelStyle.value = {
      position: 'fixed',
      left: `${rect.left}px`,
      top: `${rect.bottom + 6}px`,
      width: `${rect.width}px`,
      zIndex: '3000',
    }
  }
}

function onViewportChange(e: Event) {
  const panel = panelEl.value
  if (panel && e.target instanceof Node && panel.contains(e.target)) return
  closePanel()
}

function openPanel() {
  if (props.disabled || open.value) return
  open.value = true
  keyword.value = ''
  positionPanel()
  void nextTick(() => searchEl.value?.focus())
  window.addEventListener('scroll', onViewportChange, true)
  window.addEventListener('resize', positionPanel)
}

function closePanel() {
  if (!open.value) return
  open.value = false
  window.removeEventListener('scroll', onViewportChange, true)
  window.removeEventListener('resize', positionPanel)
}

function togglePanel() {
  if (open.value) closePanel()
  else openPanel()
}

function toggleOption(value: string) {
  const next = new Set(props.modelValue)
  if (next.has(value)) next.delete(value)
  else next.add(value)
  emit('update:modelValue', Array.from(next))
}

function removeValue(value: string) {
  emit(
    'update:modelValue',
    props.modelValue.filter((v) => v !== value),
  )
}

function onDocMousedown(e: MouseEvent) {
  if (!open.value) return
  const target = e.target as Node | null
  if (!target) return
  if (rootEl.value?.contains(target) || panelEl.value?.contains(target)) return
  closePanel()
}

onMounted(() => document.addEventListener('mousedown', onDocMousedown))
onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocMousedown)
  window.removeEventListener('scroll', onViewportChange, true)
  window.removeEventListener('resize', positionPanel)
})
</script>

<template>
  <div ref="rootEl" class="ms-root" :class="{ 'is-open': open, 'is-disabled': disabled }">
    <div
      ref="triggerEl"
      class="ms-trigger"
      role="combobox"
      tabindex="0"
      :aria-expanded="open"
      :aria-disabled="disabled || undefined"
      @click="togglePanel"
      @keydown.enter.prevent="togglePanel"
      @keydown.space.prevent="togglePanel"
      @keydown.esc="closePanel"
    >
      <span v-if="!selectedItems.length" class="ms-placeholder">{{ placeholder }}</span>
      <span v-for="item in selectedItems" :key="item.value" class="ms-tag" :title="item.label">
        <span class="ms-tag-text">{{ item.label }}</span>
        <button
          type="button"
          class="ms-tag-remove"
          :aria-label="t('common.removeItem')"
          :disabled="disabled"
          @click.stop="removeValue(item.value)"
        >
          ×
        </button>
      </span>
      <span class="ms-arrow" aria-hidden="true">▾</span>
    </div>
    <Teleport to="body">
      <div
        v-if="open"
        ref="panelEl"
        class="ms-panel"
        :style="panelStyle"
        role="listbox"
        aria-multiselectable="true"
      >
        <div class="ms-search-wrap">
          <input
            ref="searchEl"
            v-model="keyword"
            class="ms-search"
            type="text"
            :placeholder="searchPlaceholder"
            @click.stop
          />
        </div>
        <div class="ms-options">
          <div v-if="!filtered.length" class="ms-empty">{{ emptyText }}</div>
          <button
            v-for="opt in visibleOptions"
            :key="opt.value"
            type="button"
            class="ms-option"
            :class="{ 'is-selected': modelValue.includes(opt.value) }"
            role="option"
            :aria-selected="modelValue.includes(opt.value)"
            @click="toggleOption(opt.value)"
          >
            <span class="ms-checkbox" aria-hidden="true">{{ modelValue.includes(opt.value) ? '✓' : '' }}</span>
            <span class="ms-option-label">{{ opt.label }}</span>
          </button>
          <div v-if="hiddenCount" class="ms-more">{{ t('common.moreOptionsHint', { n: hiddenCount }) }}</div>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.ms-root {
  position: relative;
  width: 100%;
}
.ms-trigger {
  position: relative;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  width: 100%;
  min-height: 40px;
  padding: 5px 34px 5px 10px;
  border: 1px solid var(--line);
  border-radius: 10px;
  background: var(--card);
  color: var(--text);
  font-size: calc(13.5px * var(--fs, 1));
  text-align: left;
  cursor: pointer;
  transition: border-color 0.15s, box-shadow 0.15s;
}
.ms-trigger:hover {
  border-color: var(--line-strong);
}
.ms-root.is-open .ms-trigger {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px rgba(var(--primary-rgb), 0.12);
}
.ms-root.is-disabled .ms-trigger {
  background: var(--surface-sunken);
  cursor: not-allowed;
  opacity: 0.7;
}
.ms-placeholder {
  color: var(--muted-weak);
  line-height: 28px;
}
.ms-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  padding: 2px 4px 2px 9px;
  border-radius: 6px;
  background: var(--primary-light);
  color: var(--primary-dark);
  font-size: calc(12.5px * var(--fs, 1));
  line-height: 20px;
}
.ms-tag-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 180px;
}
.ms-tag-remove {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  padding: 0;
  border: none;
  border-radius: 4px;
  background: transparent;
  color: inherit;
  font-size: 14px;
  line-height: 1;
  opacity: 0.7;
  cursor: pointer;
}
.ms-tag-remove:hover {
  background: rgba(var(--primary-rgb), 0.14);
  opacity: 1;
}
.ms-arrow {
  position: absolute;
  right: 12px;
  top: 50%;
  transform: translateY(-50%);
  color: var(--muted-light);
  font-size: 12px;
  pointer-events: none;
  transition: transform 0.15s;
}
.ms-root.is-open .ms-arrow {
  transform: translateY(-50%) rotate(180deg);
}
.ms-panel {
  background: var(--card);
  border: 1px solid var(--line-input);
  border-radius: 10px;
  box-shadow: 0 12px 32px rgba(15, 23, 42, 0.16), 0 2px 6px rgba(15, 23, 42, 0.06);
  overflow: hidden;
  font-size: calc(13px * var(--fs, 1));
}
.ms-search-wrap {
  padding: 8px;
  border-bottom: 1px solid var(--line-faint);
}
.ms-search {
  width: 100%;
  height: 34px;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 0 10px;
  background: var(--card);
  color: var(--text);
  font-size: calc(12.5px * var(--fs, 1));
  outline: none;
}
.ms-search:focus {
  border-color: var(--primary);
  box-shadow: 0 0 0 3px rgba(var(--primary-rgb), 0.12);
}
.ms-options {
  max-height: 220px;
  overflow-y: auto;
  padding: 6px;
}
.ms-empty {
  padding: 18px 10px;
  text-align: center;
  color: var(--text-3);
  font-size: calc(12px * var(--fs, 1));
}
.ms-option {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 7px 8px;
  border: none;
  border-radius: 7px;
  background: transparent;
  color: var(--text);
  font-size: calc(13px * var(--fs, 1));
  text-align: left;
  cursor: pointer;
}
.ms-option:hover {
  background: var(--surface-hover);
}
.ms-option.is-selected {
  background: var(--primary-light);
  color: var(--primary-dark);
  font-weight: 500;
}
.ms-checkbox {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  flex-shrink: 0;
  border: 1.5px solid var(--line-medium);
  border-radius: 4px;
  background: var(--card);
  color: var(--text-inverse);
  font-size: 11px;
}
.ms-option.is-selected .ms-checkbox {
  border-color: var(--primary);
  background: var(--primary);
}
.ms-option-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ms-more {
  padding: 8px 10px 4px;
  text-align: center;
  color: var(--text-3);
  font-size: calc(11.5px * var(--fs, 1));
}
</style>
