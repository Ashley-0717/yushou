<script setup lang="ts">
import { onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Connection } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'

const route = useRoute()
const router = useRouter()

onMounted(() => {
  const err = route.query.login_error as string | undefined
  const expired = route.query.reason === 'expired'
  if (err) {
    // 兼容尚未升级后端的环境：英文研发 reason 不直出登录页
    const tip = err.includes('user not provisioned in platform')
      ? '账号未开通或已停用，已提交开通申请，请联系管理员'
      : err
    ElMessage.error(tip)
  } else if (expired) {
    ElMessage.warning('登录已过期，请重新通过飞书登录')
  }
  if (err || expired) {
    // 展示后仅清错误参数，保留 redirect 供重新登录后回到原页面
    const query = { ...route.query }
    delete query.login_error
    delete query.reason
    void router.replace({ query })
  }
})

function login() {
  // 后端 302 到飞书授权页；callback 成功后带 ?token= 跳回首页
  window.location.href = '/api/auth/feishu/login'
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
      <div class="login-tip">请使用已开通御助手的飞书账号登录</div>
    </div>
  </div>
</template>
