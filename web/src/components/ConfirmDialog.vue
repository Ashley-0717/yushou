<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { t } from '../i18n'

/**
 * 通用确认弹窗（替代浏览器原生 confirm）：
 * 危险操作默认聚焦「取消」，支持 Esc 与点击遮罩取消。
 */
const props = withDefaults(defineProps<{
  open: boolean
  title: string
  message: string
  confirmText?: string
  cancelText?: string
  danger?: boolean
}>(), { danger: true })

const emit = defineEmits<{
  (e: 'confirm'): void
  (e: 'cancel'): void
}>()

const cancelBtn = ref<HTMLButtonElement | null>(null)

function onKeydown(e: KeyboardEvent) {
  if (!props.open) return
  if (e.key === 'Escape') {
    e.stopPropagation()
    emit('cancel')
  }
}

watch(
  () => props.open,
  async open => {
    if (open) {
      window.addEventListener('keydown', onKeydown)
      await nextTick()
      cancelBtn.value?.focus()
    } else {
      window.removeEventListener('keydown', onKeydown)
    }
  },
)

onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <Teleport to="body">
    <Transition name="confirm-dialog">
      <div
        v-if="open"
        class="confirm-mask"
        role="dialog"
        aria-modal="true"
        :aria-label="title"
        @click.self="emit('cancel')"
      >
        <div class="confirm-card" :class="{ 'is-danger': danger }">
          <div class="confirm-head">
            <span class="confirm-icon" aria-hidden="true">
              <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor"
                   stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <path d="M12 9v4" />
                <path d="M12 17h.01" />
                <path d="M10.3 3.6 2.6 17a2 2 0 0 0 1.7 3h15.4a2 2 0 0 0 1.7-3L13.7 3.6a2 2 0 0 0-3.4 0Z" />
              </svg>
            </span>
            <div class="confirm-title">{{ title }}</div>
          </div>
          <div class="confirm-message">{{ message }}</div>
          <div class="confirm-actions">
            <button ref="cancelBtn" type="button" class="confirm-btn confirm-cancel" @click="emit('cancel')">
              {{ cancelText || t('common.cancel') }}
            </button>
            <button
              type="button"
              class="confirm-btn"
              :class="danger ? 'confirm-danger' : 'confirm-primary'"
              @click="emit('confirm')"
            >
              {{ confirmText || t('common.confirm') }}
            </button>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.confirm-mask {
  position: fixed;
  inset: 0;
  z-index: 2100;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 20px;
  background: rgba(15, 23, 42, 0.42);
  backdrop-filter: blur(4px);
}
.confirm-card {
  width: 400px;
  max-width: 100%;
  padding: 22px 24px 18px;
  border-radius: 16px;
  background: var(--card, #fff);
  border: 1px solid var(--border, #e5e7eb);
  box-shadow: 0 24px 60px rgba(15, 23, 42, 0.22), 0 4px 14px rgba(15, 23, 42, 0.08);
}
.confirm-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.confirm-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 38px;
  height: 38px;
  border-radius: 50%;
  color: #d97706;
  background: rgba(245, 158, 11, 0.14);
}
.confirm-card.is-danger .confirm-icon {
  color: var(--danger, #e5484d);
  background: rgba(229, 72, 77, 0.12);
}
.confirm-title {
  font-size: calc(15.5px * var(--fs, 1));
  font-weight: 600;
  color: var(--text, #111827);
  line-height: 1.4;
}
.confirm-message {
  margin: 12px 0 20px;
  padding-left: 50px;
  font-size: calc(13px * var(--fs, 1));
  line-height: 1.7;
  color: var(--text-2, #4b5563);
  word-break: break-word;
}
.confirm-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
.confirm-btn {
  min-width: 76px;
  height: 36px;
  padding: 0 18px;
  border-radius: 9px;
  border: 1px solid transparent;
  font-size: calc(13px * var(--fs, 1));
  font-weight: 500;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}
.confirm-cancel {
  color: var(--text-2, #4b5563);
  background: var(--card, #fff);
  border-color: var(--border, #d1d5db);
}
.confirm-cancel:hover {
  background: var(--hover, #f3f4f6);
}
.confirm-cancel:focus-visible,
.confirm-btn:focus-visible {
  outline: 2px solid var(--primary, #2f6fed);
  outline-offset: 2px;
}
.confirm-danger {
  color: #fff;
  background: var(--danger, #e5484d);
  box-shadow: 0 6px 16px rgba(229, 72, 77, 0.28);
}
.confirm-danger:hover {
  filter: brightness(0.94);
}
.confirm-primary {
  color: #fff;
  background: var(--primary, #2f6fed);
  box-shadow: 0 6px 16px rgba(47, 111, 237, 0.26);
}
.confirm-primary:hover {
  filter: brightness(0.94);
}
.confirm-dialog-enter-active,
.confirm-dialog-leave-active {
  transition: opacity 0.16s ease;
}
.confirm-dialog-enter-active .confirm-card,
.confirm-dialog-leave-active .confirm-card {
  transition: transform 0.18s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.16s ease;
}
.confirm-dialog-enter-from,
.confirm-dialog-leave-to {
  opacity: 0;
}
.confirm-dialog-enter-from .confirm-card,
.confirm-dialog-leave-to .confirm-card {
  opacity: 0;
  transform: translateY(8px) scale(0.97);
}
</style>
