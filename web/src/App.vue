<script setup lang="ts">
import { toastState } from './composables/useToast'
</script>

<template>
  <router-view />
  <div class="toast" :class="{ show: toastState.visible }">{{ toastState.message }}</div>
</template>
