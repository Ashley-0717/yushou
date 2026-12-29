import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import './style.css'
import { initAppearance } from './composables/useAppearance'

// 首屏即应用已保存的外观设置（主题色 / 字体 / 字号 / 行距）
initAppearance()

createApp(App)
  .use(createPinia())
  .use(router)
  .mount('#app')
