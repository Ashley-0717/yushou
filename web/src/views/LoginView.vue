<script setup lang="ts">
import { useRouter } from 'vue-router'
import { Connection } from '@element-plus/icons-vue'

const router = useRouter()

function login() {
  // TODO(M1): 接入飞书 OIDC 授权码流程（Q-04 决策：OIDC/SAML 基线 + 钉钉/企微/飞书连接器）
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
      <div class="tip">M1 脚手架阶段：OIDC 对接待接入，当前为占位流程</div>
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
.tip {
  margin-top: 16px;
  font-size: 12px;
  color: #c0c4cc;
}
</style>
