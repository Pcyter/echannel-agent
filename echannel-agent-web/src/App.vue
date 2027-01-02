<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import ShellSidebar from './components/ShellSidebar.vue'
import ShellTopbar from './components/ShellTopbar.vue'
import AiView from './views/AiView.vue'
import HomeView from './views/HomeView.vue'
import RequirementsView from './views/RequirementsView.vue'
import DictsView from './views/DictsView.vue'
import GraphWorkflowView from './views/GraphWorkflowView.vue'
import StatusView from './views/StatusView.vue'
import ModelsView from './views/ModelsView.vue'
import UsersView from './views/UsersView.vue'
import GlobalSkillsView from './views/GlobalSkillsView.vue'
import LoginView from './views/LoginView.vue'
import ChangePasswordView from './views/ChangePasswordView.vue'
import { logout, me } from './auth/api'
import { installAuthGuard } from './auth/authGuard'
import { clearSession, getToken, getUser, setUser, type AuthUser } from './auth/session'
import { resolveView, VIEW_TITLES, type ViewName } from './home/modules'

/**
 * 控制台外壳（web-console-redesign P1）：
 * - 登录/改密门禁沿用既有 auth 逻辑，门禁阶段不渲染侧栏外壳、不改写 URL
 * - 外壳为「左侧深色侧栏 + 顶栏 + 主区」，侧栏承载跨模块唯一导航（7 项，含管理员可见的用户管理）
 * - 深链：?view=home|requirements|dicts|graph|status|users|ai，未识别或缺失落 home；
 *   graph 另支持 workflowId；switchTo 保留其它查询参数
 */
const activeView = ref<ViewName>('home')
const token = ref<string | null>(getToken())
const authUser = ref<AuthUser | null>(getUser())
const manualChange = ref(false)
const booting = ref(!!token.value)
const mobileOpen = ref(false)

const needsLogin = computed(() => token.value === null || authUser.value === null)
const changingPassword = computed(() => manualChange.value || authUser.value?.mustChangePassword === true)
const shellVisible = computed(() => !booting.value && !needsLogin.value && !changingPassword.value)
const isAdmin = computed(() => authUser.value?.role === 'ADMIN')
const userLabel = computed(() => authUser.value?.displayName || '')

let uninstallGuard: (() => void) | null = null

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') mobileOpen.value = false
}

function switchTo(view: ViewName): void {
  activeView.value = view
  mobileOpen.value = false
  const url = new URL(window.location.href)
  url.searchParams.set('view', view)
  window.history.replaceState(null, '', url.pathname + url.search + url.hash)
}

function onLoggedIn(user: AuthUser): void {
  token.value = getToken()
  authUser.value = user
  manualChange.value = false
}

function onPasswordChanged(user: AuthUser): void {
  setUser(user)
  authUser.value = user
  manualChange.value = false
}

async function doLogout(): Promise<void> {
  try {
    await logout()
  } catch {
    // 会话失效或网络异常均按本地退出处理
  }
  clearSession()
  token.value = null
  authUser.value = null
  manualChange.value = false
  mobileOpen.value = false
}

onMounted(async () => {
  const params = new URLSearchParams(window.location.search)
  activeView.value = resolveView(params.get('view'))
  if (activeView.value === 'skills' && authUser.value?.role !== 'ADMIN') {
    activeView.value = 'home'
  }
  window.addEventListener('keydown', onKeydown)
  uninstallGuard = installAuthGuard(() => {
    token.value = null
    authUser.value = null
    manualChange.value = false
    mobileOpen.value = false
  })
  if (token.value) {
    try {
      authUser.value = await me()
    } catch {
      // 401/1013 已由 authGuard 清理会话；其他异常保留缓存摘要以便页面可用
    } finally {
      booting.value = false
    }
  }
})

onUnmounted(() => {
  window.removeEventListener('keydown', onKeydown)
  uninstallGuard?.()
})

// 深链/adminOnly 视图守卫：普通用户即使直接访问 ?view=skills 也回退工作台
watch(authUser, (user) => {
  if (activeView.value === 'skills' && user?.role !== 'ADMIN') {
    activeView.value = 'home'
  }
})
</script>

<template>
  <LoginView v-if="!booting && needsLogin" @logged-in="onLoggedIn" />
  <ChangePasswordView
    v-else-if="!booting && changingPassword"
    :initial="authUser?.mustChangePassword === true"
    @changed="onPasswordChanged"
  />
  <div v-else-if="shellVisible" class="shell-layout">
    <ShellSidebar
      :active="activeView"
      :is-admin="isAdmin"
      :mobile-open="mobileOpen"
      :user-label="userLabel"
      :show-ai="true"
      @select="switchTo"
      @close="mobileOpen = false"
    />
    <div class="shell-layout__right">
      <ShellTopbar
        :title="VIEW_TITLES[activeView]"
        :user-label="userLabel"
        @toggle-menu="mobileOpen = !mobileOpen"
        @change-password="manualChange = true"
        @logout="doLogout"
      />
      <main class="shell-layout__main">
        <HomeView v-if="activeView === 'home'" />
        <RequirementsView v-else-if="activeView === 'requirements'" />
        <DictsView v-else-if="activeView === 'dicts'" />
        <GraphWorkflowView v-else-if="activeView === 'graph'" />
        <UsersView v-else-if="activeView === 'users'" />
        <GlobalSkillsView v-else-if="activeView === 'skills'" />
        <StatusView v-else-if="activeView === 'status'" />
        <ModelsView v-else-if="activeView === 'models'" />
        <AiView v-else-if="activeView === 'ai'" />
      </main>
    </div>
  </div>
</template>

<style scoped>
.shell-layout {
  display: flex;
  min-height: 100vh;
  min-width: 0;
}

.shell-layout__right {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
  min-height: 100vh;
}

.shell-layout__main {
  flex: 1;
  min-width: 0;
  min-height: 0;
  background: var(--c-paper);
}
</style>
