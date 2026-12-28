<script setup lang="ts">
import { ref } from 'vue'
import UserAvatar from './UserAvatar.vue'
import { toast } from '../composables/useToast'

const props = withDefaults(
  defineProps<{
    name?: string
    url?: string
    uploading?: boolean
    canClear?: boolean
  }>(),
  { name: '', url: '', uploading: false, canClear: false },
)

const emit = defineEmits<{
  (e: 'cropped', blob: Blob, previewUrl: string): void
  (e: 'clear'): void
}>()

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
    toast('头像仅支持 PNG / JPG / WebP 图片')
    return
  }
  if (file.size > MAX_BYTES) {
    toast('头像不能超过 2MB')
    return
  }
  try {
    const objUrl = URL.createObjectURL(file)
    try {
      const img = await loadImage(objUrl)
      const blob = await centerCropToSquare(img, 512)
      if (!blob) {
        toast('图片处理失败，请更换图片重试')
        return
      }
      const previewUrl = URL.createObjectURL(blob)
      emit('cropped', blob, previewUrl)
    } finally {
      URL.revokeObjectURL(objUrl)
    }
  } catch {
    toast('图片读取失败，请更换图片重试')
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
  <div class="avatar-uploader">
    <UserAvatar :name="name" :url="url" :size="96" />
    <div class="au-main">
      <div class="au-actions">
        <button type="button" class="btn btn-ghost btn-sm" :disabled="uploading" @click="pickFile">
          {{ uploading ? '上传中…' : url ? '更换头像' : '上传头像' }}
        </button>
        <button v-if="canClear" type="button" class="btn btn-ghost btn-sm" :disabled="uploading" @click="emit('clear')">
          清除头像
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
      <div class="au-hint">支持 PNG / JPG / WebP，不超过 2MB；将自动裁剪为 512×512 正方形</div>
    </div>
  </div>
</template>
