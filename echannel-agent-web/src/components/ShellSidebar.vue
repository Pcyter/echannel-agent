<script setup lang="ts">
import { computed } from 'vue'
import { NAV_ITEMS, type ViewName } from '../home/modules'

const props = defineProps<{
  active: ViewName
  isAdmin: boolean
  mobileOpen: boolean
  userLabel: string
  showAi?: boolean
}>()

const emit = defineEmits<{
  select: [view: ViewName]
  close: []
}>()

const items = computed(() =>
  NAV_ITEMS.filter((item) => (!item.adminOnly || props.isAdmin) && (props.showAi || item.id !== 'ai')),
)

const ICONS: Record<string, string> = {
  home: 'M4 10.5 12 4l8 6.5V20H4v-9.5Z',
  requirements: 'M6 3h9l4 4v14H6V3Zm9 0v5h4M9 12h6M9 16h6',
  dicts: 'M5 4h14v16H5V4Zm3 5h8M8 13h8M8 17h5',
  graph: 'M4 6h5v4H4zM15 6h5v4h-5zM9.5 15h5v4h-5zM9 8h6M12 10v5',
  status: 'M3 12h4l2.5-6 4 12 2.5-6H21',
  models: 'M4 6h6v6H4V6Zm10 0h6v6h-6V6ZM4 16h6v4H4v-4Zm10 0h6v4h-6v-4Z',
  users: 'M16 20v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2m7-10a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7Zm11 10v-2a4 4 0 0 0-3-3.87M16 3.5a3.5 3.5 0 0 1 0 6.8',
  skills: 'M6 4h12v4H6V4Zm-1 8h6v8H5v-8Zm8 0h6v8h-6v-8ZM9 8v4m6-4v4',
  ai: 'M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8L12 3ZM18 16l.8 2.2L21 19l-2.2.8L18 22l-.8-2.2L15 19l2.2-.8L18 16Z',
}

function choose(view: ViewName): void {
  emit('select', view)
  emit('close')
}
</script>

<template>
  <aside class="shell-sidebar" :class="{ 'shell-sidebar--open': mobileOpen }" aria-label="主导航">
    <div class="shell-sidebar__brand">
      <span class="shell-sidebar__mark">EA</span>
      <div class="shell-sidebar__brand-text">
        <strong>echannel-agent</strong>
        <span>电子渠道 Agent 能力底座</span>
      </div>
      <button type="button" class="shell-sidebar__close" aria-label="关闭导航" @click="emit('close')">
        ×
      </button>
    </div>

    <nav class="shell-sidebar__nav">
      <button
        v-for="item in items"
        :key="item.id"
        type="button"
        class="shell-sidebar__item"
        :class="{ 'shell-sidebar__item--active': active === item.id }"
        :aria-current="active === item.id ? 'page' : undefined"
        @click="choose(item.id)"
      >
        <svg class="shell-sidebar__icon" viewBox="0 0 24 24" fill="none" aria-hidden="true">
          <path :d="ICONS[item.icon]" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
        <span>{{ item.label }}</span>
        <span v-if="active === item.id" class="shell-sidebar__dot" aria-hidden="true" />
      </button>
    </nav>

    <div class="shell-sidebar__foot">
      <span class="shell-sidebar__avatar" aria-hidden="true">{{ userLabel.slice(0, 1) || 'U' }}</span>
      <span class="shell-sidebar__user" :title="userLabel">{{ userLabel }}</span>
    </div>
  </aside>
  <div v-if="mobileOpen" class="shell-sidebar__scrim" @click="emit('close')" />
</template>

<style scoped>
.shell-sidebar {
  width: 232px;
  flex: none;
  background: var(--c-side);
  color: var(--c-side-text);
  display: flex;
  flex-direction: column;
  min-height: 0;
  z-index: 30;
}

.shell-sidebar__brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 18px 16px;
  border-bottom: 1px solid rgba(168, 184, 178, 0.12);
}

.shell-sidebar__mark {
  width: 34px;
  height: 34px;
  border-radius: 9px;
  background: var(--c-accent);
  color: var(--c-surface);
  display: grid;
  place-items: center;
  font-weight: 700;
  font-size: 13px;
  letter-spacing: 0.4px;
  flex: none;
}

.shell-sidebar__brand-text {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.shell-sidebar__brand-text strong {
  color: var(--c-surface);
  font-size: 14px;
  line-height: 20px;
}

.shell-sidebar__brand-text span {
  font-size: 10px;
  color: var(--c-side-mute);
  line-height: 14px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.shell-sidebar__close {
  display: none;
  margin-left: auto;
  background: none;
  border: none;
  color: var(--c-side-text);
  font-size: 22px;
  line-height: 1;
}

.shell-sidebar__nav {
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 14px 10px;
  flex: 1;
  overflow-y: auto;
}

.shell-sidebar__item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  height: 40px;
  padding: 0 12px;
  border: none;
  border-radius: var(--r-md);
  background: transparent;
  color: var(--c-side-text);
  font-size: 13px;
  text-align: left;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}

.shell-sidebar__item:hover {
  background: var(--c-side-active);
  color: var(--c-surface);
}

.shell-sidebar__item--active {
  background: var(--c-side-active);
  color: var(--c-surface);
  font-weight: 600;
}

.shell-sidebar__icon {
  width: 17px;
  height: 17px;
  flex: none;
  color: var(--c-side-mute);
}

.shell-sidebar__item--active .shell-sidebar__icon {
  color: var(--c-mint);
}

.shell-sidebar__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--c-mint);
  margin-left: auto;
}

.shell-sidebar__foot {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 14px 16px;
  border-top: 1px solid rgba(168, 184, 178, 0.12);
}

.shell-sidebar__avatar {
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--c-side-active);
  color: var(--c-mint);
  display: grid;
  place-items: center;
  font-size: 12px;
  flex: none;
}

.shell-sidebar__user {
  font-size: 12px;
  color: var(--c-side-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.shell-sidebar__scrim {
  display: none;
}

@media (max-width: 1023px) {
  .shell-sidebar {
    position: fixed;
    inset: 0 auto 0 0;
    transform: translateX(-100%);
    transition: transform var(--dur-base) var(--ease);
    box-shadow: var(--shadow-float);
  }

  .shell-sidebar--open {
    transform: translateX(0);
  }

  .shell-sidebar__close {
    display: inline-flex;
  }

  .shell-sidebar__scrim {
    display: block;
    position: fixed;
    inset: 0;
    background: rgba(14, 27, 23, 0.45);
    z-index: 25;
  }
}
</style>
