<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '../composables/useToast'

const route = useRoute()
const router = useRouter()

const mainMenus = [
  { path: '/', ico: '🏠', label: '工作台' },
  { path: '/chat', ico: '💬', label: '对话任务' },
  { path: '/tasks', ico: '📋', label: '任务中心' },
]

const sceneMenus = [
  { path: '/meeting', ico: '📝', label: '会议纪要' },
  { path: '/kb', ico: '🔍', label: '知识问答' },
  { path: '/calendar', ico: '📅', label: '日程管理' },
  { path: '/docs', ico: '📄', label: '文档处理' },
  { path: '/todo', ico: '✅', label: '待办提醒' },
]

const pageTitle = computed(() => (route.meta.title as string) || '工作台')
const userName = computed(() => localStorage.getItem('yushou_user') || '林晓彤')
const avatarChar = computed(() => userName.value.slice(0, 1))

const notifOpen = ref(false)
const notifications = [
  { tag: '待确认', tagClass: 'tag-orange', title: '「客户回访会议」纪要待确认发送', meta: '会议纪要Agent · 10分钟前' },
  { tag: '进度', tagClass: 'tag-blue', title: '「Q4 产品方案」文档解析完成', meta: '文档处理Agent · 1小时前' },
  { tag: '异常', tagClass: 'tag-red', title: '「供应商对账」任务执行失败', meta: '任务规划Agent · 昨天' },
  { tag: '完成', tagClass: 'tag-green', title: '「周报撰写」已生成初稿', meta: '文档处理Agent · 昨天' },
]

function isActive(path: string) {
  return route.path === path
}

function go(path: string) {
  notifOpen.value = false
  router.push(path)
}

function toggleNotif() {
  notifOpen.value = !notifOpen.value
}

function closeNotif() {
  notifOpen.value = false
}

onMounted(() => document.addEventListener('click', closeNotif))
onBeforeUnmount(() => document.removeEventListener('click', closeNotif))
</script>

<template>
  <div class="app">
    <!-- Sidebar -->
    <aside class="sidebar">
      <div class="logo">
        <div class="logo-icon">御</div>
        <div>
          <div class="logo-name">御助手</div>
          <div class="logo-sub">智能办公协同平台</div>
        </div>
      </div>
      <nav class="nav">
        <div
          v-for="m in mainMenus"
          :key="m.path"
          class="nav-item"
          :class="{ active: isActive(m.path) }"
          @click="go(m.path)"
        >
          <span class="ico">{{ m.ico }}</span>{{ m.label }}
        </div>
        <div class="nav-group">办公场景</div>
        <div
          v-for="m in sceneMenus"
          :key="m.path"
          class="nav-item"
          :class="{ active: isActive(m.path) }"
          @click="go(m.path)"
        >
          <span class="ico">{{ m.ico }}</span>{{ m.label }}
        </div>
      </nav>
      <div class="user-card">
        <div class="avatar">{{ avatarChar }}</div>
        <div>
          <div class="user-name">{{ userName }}</div>
          <div class="user-role">产品部 · 专员</div>
        </div>
      </div>
    </aside>

    <!-- Main -->
    <div class="main">
      <header class="topbar">
        <h1>{{ pageTitle }}</h1>
        <div class="spacer"></div>
        <div class="search-box" @click="toast('搜索功能（原型演示）')">🔍 搜索任务、文档、知识…</div>
        <button class="icon-btn" title="消息通知" @click.stop="toggleNotif">
          🔔<span class="badge-dot"></span>
        </button>
        <button class="icon-btn" title="设置" @click="toast('设置（原型演示）')">⚙️</button>
        <div class="avatar avatar-sm">{{ avatarChar }}</div>

        <div v-if="notifOpen" class="notif-panel" @click.stop>
          <div class="notif-head">消息通知</div>
          <div class="notif-list">
            <div v-for="(n, i) in notifications" :key="i" class="todo-item" style="padding: 10px 16px">
              <span class="tag" :class="n.tagClass">{{ n.tag }}</span>
              <div>
                <div class="todo-title">{{ n.title }}</div>
                <div class="todo-meta">{{ n.meta }}</div>
              </div>
            </div>
          </div>
        </div>
      </header>

      <div class="content">
        <router-view />
      </div>
    </div>
  </div>
</template>
