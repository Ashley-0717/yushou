<script setup lang="ts">
import { onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Connection } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'

const route = useRoute()
const router = useRouter()

onMounted(() => {
  const err = route.query.login_error as string | undefined
  if (err) ElMessage.error(err)
})

function login() {
  // 后端 302 到飞书授权页；callback 成功后带 ?token= 跳回首页
  window.location.href = '/api/auth/feishu/login'
}

function enter() {
  router.push('/')
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-logo">御</div>
      <div class="login-name">御助手</div>
      <div class="login-slogan">智能办公协同平台</div>
      <el-button type="primary" size="large" class="login-btn" @click="login">
        <el-icon style="margin-right: 6px"><Connection /></el-icon>
        飞书账号登录
      </el-button>
      <button type="button" class="login-dev" @click="enter">开发模式直接进入（跳过登录）</button>
      <div class="login-tip">首次登录需企业管理员在飞书开放平台配置应用回调地址</div>
    </div>
  </div>
</template>
