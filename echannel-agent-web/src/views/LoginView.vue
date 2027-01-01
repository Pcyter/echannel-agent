<script setup lang="ts">
import { ref } from 'vue'
import { login } from '../auth/api'
import { setSession, type AuthUser } from '../auth/session'

const emit = defineEmits<{ 'logged-in': [user: AuthUser] }>()

const username = ref('admin')
const password = ref('')
const loading = ref(false)
const error = ref('')

async function submit(): Promise<void> {
  if (loading.value) return
  if (!username.value.trim() || !password.value) {
    error.value = '请输入登录名和密码'
    return
  }
  loading.value = true
  error.value = ''
  try {
    const response = await login(username.value.trim(), password.value)
    setSession(response.token, response.user)
    password.value = ''
    emit('logged-in', response.user)
  } catch (err) {
    error.value = err instanceof Error ? err.message : '登录失败，请稍后重试'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="auth-page">
    <div class="auth-card card">
      <div class="auth-card__brand">
        <span class="auth-card__mark">EA</span>
        <div>
          <h1>echannel-agent</h1>
          <p class="muted">RDMP 需求平台登录</p>
        </div>
      </div>

      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />

      <form class="auth-form" @submit.prevent="submit">
        <label class="auth-field">
          <span>登录名</span>
          <el-input v-model="username" size="large" autocomplete="username" placeholder="admin" />
        </label>
        <label class="auth-field">
          <span>密码</span>
          <el-input
            v-model="password"
            type="password"
            size="large"
            show-password
            autocomplete="current-password"
            placeholder="请输入密码"
            @keyup.enter="submit"
          />
        </label>
        <el-button type="primary" size="large" native-type="submit" :loading="loading" class="auth-submit">
          登录
        </el-button>
      </form>

      <p class="auth-hint muted">
        内置账号：admin、user01～user05；初始密码均为 <code>123456</code>，首次登录须修改密码。
      </p>
    </div>
  </div>
</template>

<style scoped>
.auth-page {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
  background: linear-gradient(160deg, #eef2f7 0%, #f8fafc 100%);
}

.auth-card {
  width: 100%;
  max-width: 420px;
  padding: 32px;
  box-shadow: 0 12px 32px rgba(15, 23, 42, 0.08);
}

.auth-card__brand {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 24px;
}

.auth-card__mark {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: var(--primary);
  color: #fff;
  display: grid;
  place-items: center;
  font-weight: 700;
}

.auth-card h1 {
  margin: 0;
  font-size: 18px;
  line-height: 1.3;
}

.auth-card__brand p {
  margin: 2px 0 0;
  font-size: 12px;
}

.auth-form {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.auth-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
  color: var(--text);
}

.auth-submit {
  width: 100%;
  margin-top: 4px;
}

.auth-hint {
  margin: 20px 0 0;
  font-size: 12px;
  line-height: 1.7;
}

.auth-hint code {
  padding: 1px 4px;
  border-radius: 4px;
  background: var(--primary-soft);
  color: var(--primary);
}
</style>
