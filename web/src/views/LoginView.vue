<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Connection } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { api } from '../api/http'

const route = useRoute()
const router = useRouter()
const devToken = ref('')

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

/** 开发模式进入前先用 5.4 /api/auth/me 校验 token 是否有效 */
async function enter() {
  if (!localStorage.getItem('yushou_token')) {
    ElMessage.warning('请先点击「飞书账号登录」，拿到 token 后才能请求业务接口')
    return
  }
  try {
    const me = await api.get('/auth/me')
    if (me?.user?.name) localStorage.setItem('yushou_user', me.user.name)
    ElMessage.success(`已连接后端：${me?.user?.name || ''}`)
    router.push('/')
  } catch {
    localStorage.removeItem('yushou_token')
    localStorage.removeItem('yushou_refresh_token')
    localStorage.removeItem('yushou_user')
    ElMessage.error('登录态无效或已过期，请重新用飞书登录')
  }
}

/**
 * 本地联调专用：localhost:5173 与线上域名不同源，飞书回调会把 token 落在
 * yushou.yanlei.fun 域下。这里允许把线上复制的 accessToken 注入本地 localStorage。
 */
async function injectToken() {
  const t = devToken.value.trim()
  if (!t) {
    ElMessage.warning('请先粘贴 accessToken')
    return
  }
  localStorage.setItem('yushou_token', t)
  await enter()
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
      <button type="button" class="login-dev" @click="enter">开发模式直接进入（校验当前 token）</button>
      <div style="margin-top: 12px; display: flex; gap: 6px">
        <input
          v-model="devToken"
          class="chat-input"
          style="flex: 1; font-size: 12px"
          placeholder="本地联调：粘贴线上 accessToken"
          @keydown.enter.prevent="injectToken"
        />
        <button type="button" class="btn btn-ghost btn-sm" @click="injectToken">写入并进入</button>
      </div>
      <div class="login-tip">本地 5173 与线上域名不同源，需手动注入 token 后才能请求后端接口</div>
    </div>
  </div>
</template>
