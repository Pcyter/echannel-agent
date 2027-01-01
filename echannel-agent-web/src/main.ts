import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import 'element-plus/dist/index.css'
import App from './App.vue'
import './styles/tokens.css'
import './style.css'

const app = createApp(App)
// FE-01/Q1：Element Plus 全量引入（不改 vite.config.ts，故不使用 unplugin 按需方案）
app.use(ElementPlus)
app.mount('#app')
