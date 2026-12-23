<script setup lang="ts">
import {
  HomeFilled,
  ChatDotRound,
  List,
  Document,
  Collection,
  Calendar,
  User,
} from '@element-plus/icons-vue'

const menus = [
  { path: '/', icon: HomeFilled, label: '工作台' },
  { path: '/chat', icon: ChatDotRound, label: '对话任务', disabled: true },
  { path: '/tasks', icon: List, label: '任务中心', disabled: true },
  { path: '/docs', icon: Document, label: '文档处理', disabled: true },
  { path: '/kb', icon: Collection, label: '知识问答', disabled: true },
  { path: '/calendar', icon: Calendar, label: '日程管理', disabled: true },
]
</script>

<template>
  <el-container class="layout">
    <el-aside width="220px" class="aside">
      <div class="brand">御助手</div>
      <el-menu :default-active="$route.path" router>
        <el-menu-item
          v-for="m in menus"
          :key="m.path"
          :index="m.path"
          :disabled="m.disabled"
        >
          <el-icon><component :is="m.icon" /></el-icon>
          <span>{{ m.label }}</span>
        </el-menu-item>
      </el-menu>
    </el-aside>
    <el-container>
      <el-header class="header">
        <div class="page-title">{{ $route.meta.title || '工作台' }}</div>
        <div class="user">
          <el-icon><User /></el-icon>
          <span>开发者</span>
        </div>
      </el-header>
      <el-main>
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.layout {
  height: 100vh;
}
.aside {
  background: #001529;
  color: #fff;
}
.brand {
  height: 60px;
  line-height: 60px;
  text-align: center;
  font-size: 20px;
  font-weight: 600;
  color: #fff;
}
.aside :deep(.el-menu) {
  background: transparent;
  border-right: none;
}
.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  border-bottom: 1px solid #ebeef5;
}
.page-title {
  font-size: 16px;
  font-weight: 600;
}
.user {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #606266;
}
</style>
