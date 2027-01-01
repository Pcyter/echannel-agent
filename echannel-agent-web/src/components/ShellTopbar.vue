<script setup lang="ts">
defineProps<{
  title: string
  userLabel: string
}>()

const emit = defineEmits<{
  'toggle-menu': []
  'change-password': []
  logout: []
}>()
</script>

<template>
  <header class="shell-topbar">
    <div class="shell-topbar__left">
      <button
        type="button"
        class="shell-topbar__menu"
        aria-label="打开导航菜单"
        @click="emit('toggle-menu')"
      >
        <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path d="M4 7h16M4 12h16M4 17h16" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
        </svg>
      </button>
      <span class="shell-topbar__crumb">控制台 / {{ title }}</span>
    </div>
    <div class="shell-topbar__right">
      <span class="shell-topbar__user" :title="userLabel">{{ userLabel }}</span>
      <button type="button" class="shell-topbar__action" @click="emit('change-password')">修改密码</button>
      <button type="button" class="shell-topbar__action" @click="emit('logout')">退出</button>
    </div>
  </header>
</template>

<style scoped>
.shell-topbar {
  height: 64px;
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 0 var(--sp-7);
  background: var(--c-surface);
  border-bottom: 1px solid var(--c-line);
  min-width: 0;
}

.shell-topbar__left,
.shell-topbar__right {
  display: flex;
  align-items: center;
  gap: var(--sp-4);
  min-width: 0;
}

.shell-topbar__menu {
  display: none;
  width: 34px;
  height: 34px;
  padding: 7px;
  border: 1px solid var(--c-line);
  border-radius: var(--r-sm);
  background: var(--c-surface);
  color: var(--c-ink-2);
}

.shell-topbar__crumb {
  font-size: 13px;
  color: var(--c-ink-2);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.shell-topbar__user {
  font-size: 12px;
  color: var(--c-ink-3);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.shell-topbar__action {
  border: none;
  background: none;
  padding: 4px 2px;
  font-size: 12.5px;
  color: var(--c-accent-dark);
  white-space: nowrap;
}

.shell-topbar__action:hover {
  text-decoration: underline;
}

@media (max-width: 1023px) {
  .shell-topbar {
    padding: 0 var(--sp-4);
  }

  .shell-topbar__menu {
    display: inline-flex;
    align-items: center;
    justify-content: center;
  }

  .shell-topbar__user {
    display: none;
  }
}

@media (max-width: 480px) {
  .shell-topbar__right {
    gap: var(--sp-2);
  }
}
</style>
