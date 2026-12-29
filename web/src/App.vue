<script setup lang="ts">
import { MotionConfig } from 'motion-v'
import { toastState } from './composables/useToast'
</script>

<template>
  <!-- 全局跟随系统「减少动态效果」偏好：开启后 motion-v 动画直接落到终态 -->
  <MotionConfig reduced-motion="user">
    <router-view />
    <div class="toast" :class="{ show: toastState.visible }">{{ toastState.message }}</div>
  </MotionConfig>
</template>
