<script setup lang="ts">
import { onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Connection } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'

const route = useRoute()
const router = useRouter()

onMounted(() => {
  const err = route.query.login_error as string | undefined
  if (err) ElMessage.error(decodeURIComponent(err))
})

function login() {
  // 后端 302 到飞书授权页；callback 成功后带 ?token= 跳回本页
  window.location.href = '/api/auth/feishu/login'
}

function enter() {
  router.push('/')
}
</script>

<template>
  <div class="login-page">
    <el-card class="login-card">
      <div class="logo">御助手</div>
      <div class="slogan">企业级 AI 办公协作平台</div>
      <el-button type="primary" size="large" class="login-btn" @click="login">
        <el-icon><Connection /></el-icon>
        飞书账号登录
      </el-button>
      <el-button text class="dev-btn" @click="enter">开发模式直接进入（跳过登录）</el-button>
    </el-card>
  </div>
</template>

<style scoped>
.login-page {
  height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(135deg, #1f2d3d 0%, #324157 100%);
}
.login-card {
  width: 380px;
  text-align: center;
  padding: 24px;
}
.logo {
  font-size: 32px;
  font-weight: 700;
  color: #303133;
}
.slogan {
  margin: 8px 0 32px;
  color: #909399;
}
.login-btn {
  width: 100%;
}
.dev-btn {
  margin-top: 12px;
  color: #909399;
}
</style>
