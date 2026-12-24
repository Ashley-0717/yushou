import { reactive } from 'vue'

export const toastState = reactive({
  message: '',
  visible: false,
})

let timer: number | undefined

/** 全局轻提示，样式与高保真原型一致（底部居中深色条） */
export function toast(message: string, duration = 2200) {
  toastState.message = message
  toastState.visible = true
  window.clearTimeout(timer)
  timer = window.setTimeout(() => {
    toastState.visible = false
  }, duration)
}
