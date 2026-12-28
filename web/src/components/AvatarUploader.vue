<script setup lang="ts">
import { ref } from 'vue'
import { toast } from '../composables/useToast'
import { useI18n } from '../composables/useI18n'

const props = withDefaults(
  defineProps<{
    /** 是否已有头像（决定按钮显示「更换头像」或「上传头像」） */
    hasAvatar?: boolean
    uploading?: boolean
    canClear?: boolean
  }>(),
  { hasAvatar: false, uploading: false, canClear: false },
)

const emit = defineEmits<{
  (e: 'cropped', blob: Blob, previewUrl: string): void
  (e: 'clear'): void
}>()

const { t } = useI18n()

const fileInputRef = ref<HTMLInputElement | null>(null)
const fileInputKey = ref(0)
const ALLOWED = ['image/png', 'image/jpeg', 'image/webp']
const MAX_BYTES = 2 * 1024 * 1024

function pickFile() {
  if (props.uploading) return
  fileInputRef.value?.click()
}

async function onFile(ev: Event) {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  // 允许重复选择同一文件触发 change
  fileInputKey.value += 1
  if (!file) return
  if (!ALLOWED.includes(file.type)) {
    toast(t('profile.avatarTypeErr'))
    return
  }
  if (file.size > MAX_BYTES) {
    toast(t('profile.avatarSizeErr'))
    return
  }
  try {
    const objUrl = URL.createObjectURL(file)
    try {
      const img = await loadImage(objUrl)
      const blob = await centerCropToSquare(img, 512)
      if (!blob) {
        toast(t('profile.avatarProcessErr'))
        return
      }
      const previewUrl = URL.createObjectURL(blob)
      emit('cropped', blob, previewUrl)
    } finally {
      URL.revokeObjectURL(objUrl)
    }
  } catch {
    toast(t('profile.avatarReadErr'))
  }
}

function loadImage(src: string): Promise<HTMLImageElement> {
  return new Promise((resolve, reject) => {
    const img = new Image()
    img.onload = () => resolve(img)
    img.onerror = () => reject(new Error('image load failed'))
    img.src = src
  })
}

/** 居中裁剪为 size × size 正方形；输出 JPEG（白底，控制在 2MB 内） */
function centerCropToSquare(img: HTMLImageElement, size: number): Promise<Blob | null> {
  const w = img.naturalWidth || img.width
  const h = img.naturalHeight || img.height
  if (!w || !h) return Promise.resolve(null)
  const side = Math.min(w, h)
  const sx = (w - side) / 2
  const sy = (h - side) / 2
  const canvas = document.createElement('canvas')
  canvas.width = size
  canvas.height = size
  const ctx = canvas.getContext('2d')
  if (!ctx) return Promise.resolve(null)
  ctx.fillStyle = '#ffffff'
  ctx.fillRect(0, 0, size, size)
  ctx.imageSmoothingEnabled = true
  ctx.imageSmoothingQuality = 'high'
  ctx.drawImage(img, sx, sy, side, side, 0, 0, size, size)
  return new Promise((resolve) => {
    canvas.toBlob((blob) => resolve(blob), 'image/jpeg', 0.9)
  })
}
</script>

<template>
  <!-- 头像本身已在页面顶部展示，此处只保留操作与说明，不再重复显示头像 -->
  <div class="avatar-uploader">
    <div class="au-actions">
      <button type="button" class="btn btn-primary btn-sm" :disabled="uploading" @click="pickFile">
        <span class="au-btn-ico" aria-hidden="true">⬆</span>
        {{ uploading ? t('profile.uploading') : hasAvatar ? t('profile.changeAvatar') : t('profile.uploadAvatar') }}
      </button>
      <button v-if="canClear" type="button" class="btn btn-ghost btn-sm au-clear" :disabled="uploading" @click="emit('clear')">
        {{ t('profile.clearAvatar') }}
      </button>
      <input
        :key="fileInputKey"
        ref="fileInputRef"
        type="file"
        accept="image/png,image/jpeg,image/webp"
        style="display: none"
        @change="onFile"
      />
    </div>
    <div class="au-hint">{{ t('profile.avatarHint') }}</div>
  </div>
</template>
