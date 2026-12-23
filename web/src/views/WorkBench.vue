<script setup lang="ts">
import { onMounted, ref } from 'vue'
import http from '../api/http'
import { Connection, Document, ChatDotRound } from '@element-plus/icons-vue'

interface Health {
  service: string
  status: string
}
interface Deps {
  postgres: string
  redis: string
}

const apiStatus = ref('检测中...')
const deps = ref<Deps | null>(null)

onMounted(async () => {
  try {
    const res = (await http.get('/health')) as { data: Health }
    apiStatus.value = `${res.data.service} · ${res.data.status}`
  } catch {
    apiStatus.value = '后端未连接'
  }
  try {
    const res = (await http.get('/health/deps')) as { data: Deps }
    deps.value = res.data
  } catch {
    deps.value = null
  }
})
</script>

<template>
  <div>
    <el-row :gutter="16">
      <el-col :span="8">
        <el-card>
          <template #header>
            <div class="card-head">
              <el-icon><Connection /></el-icon> 后端服务
            </div>
          </template>
          <div class="status">{{ apiStatus }}</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card>
          <template #header>
            <div class="card-head">
              <el-icon><Document /></el-icon> PostgreSQL / pgvector
            </div>
          </template>
          <div class="status">{{ deps?.postgres ?? '未知' }}</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card>
          <template #header>
            <div class="card-head">
              <el-icon><ChatDotRound /></el-icon> Redis
            </div>
          </template>
          <div class="status">{{ deps?.redis ?? '未知' }}</div>
        </el-card>
      </el-col>
    </el-row>

    <el-card style="margin-top: 16px">
      <template #header>M1 脚手架已就绪</template>
      <p>技术栈：Spring Boot 3.x · Vue 3 + Element Plus · PostgreSQL 16 + pgvector · Redis</p>
      <p>下一步：飞书 OIDC 登录 → 模型网关 → 会话/任务接口（对应 M1 里程碑第 2~3 周）</p>
    </el-card>
  </div>
</template>

<style scoped>
.card-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-weight: 600;
}
.status {
  font-size: 18px;
  color: #303133;
}
</style>
