<script setup lang="ts">
import { ref } from 'vue'
import { changePassword, me } from '../auth/api'
import { setUser, type AuthUser } from '../auth/session'

withDefaults(defineProps<{ initial?: boolean }>(), { initial: true })

const emit = defineEmits<{ changed: [user: AuthUser] }>()

const oldPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const loading = ref(false)
const error = ref('')

function validPolicy(value: string): boolean {
  return value.length >= 8 && value.length <= 64 && /[A-Za-z]/.test(value) && /\d/.test(value)
}

async function submit(): Promise<void> {
  if (loading.value) return
  if (!validPolicy(newPassword.value)) {
    error.value = '新密码须为 8–64 位且同时包含字母与数字'
    return
  }
  if (newPassword.value !== confirmPassword.value) {
    error.value = '两次输入的新密码不一致'
    return
  }
  loading.value = true
  error.value = ''
  try {
    await changePassword(oldPassword.value, newPassword.value)
    const user = await me()
    setUser(user)
    oldPassword.value = ''
    newPassword.value = ''
    confirmPassword.value = ''
    emit('changed', user)
  } catch (err) {
    error.value = err instanceof Error ? err.message : '修改密码失败'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="auth-page">
    <div class="auth-card card">
      <h1>{{ initial ? '修改初始密码' : '修改密码' }}</h1>
      <p class="muted">
        {{
          initial
            ? '首次登录或管理员重置密码后，须先设置新密码才能访问业务功能。'
            : '修改当前登录账号的密码；成功后其他设备上的会话将失效。'
        }}
      </p>

      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />

      <form class="auth-form" @submit.prevent="submit">
        <label class="auth-field">
          <span>当前密码</span>
          <el-input v-model="oldPassword" type="password" show-password autocomplete="current-password" />
        </label>
        <label class="auth-field">
          <span>新密码</span>
          <el-input v-model="newPassword" type="password" show-password autocomplete="new-password" />
        </label>
        <label class="auth-field">
          <span>确认新密码</span>
          <el-input
            v-model="confirmPassword"
            type="password"
            show-password
            autocomplete="new-password"
            @keyup.enter="submit"
          />
        </label>
        <p class="auth-hint muted">密码策略：8–64 位，同时包含字母与数字，且不能与原密码相同。</p>
        <el-button type="primary" native-type="submit" :loading="loading">确认修改</el-button>
      </form>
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

.auth-card h1 {
  margin: 0 0 6px;
  font-size: 20px;
}

.auth-form {
  display: flex;
  flex-direction: column;
  gap: 14px;
  margin-top: 20px;
}

.auth-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
}

.auth-hint {
  margin: 0;
  font-size: 12px;
}
</style>
