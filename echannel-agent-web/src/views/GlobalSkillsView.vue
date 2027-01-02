<script setup lang="ts">
/**
 * 管理员「全局技能」视图（任务 5.5，design.md D7/D9）：
 * 仅 role=ADMIN 可见（导航 adminOnly 过滤 + 后端 Bearer+角色门禁双保险）。
 * 提供上传（.md/.zip，409 同名二次确认）、列表、启停、删除（confirm=true）。
 */
import { onMounted, ref } from 'vue'
import { ApiError } from '../api/http'
import {
  deleteGlobalSkill,
  listGlobalSkills,
  setGlobalSkillEnabled,
  uploadGlobalSkill
} from '../api/adminSkills'
import type { SkillSummary } from '../api/skills'

const skills = ref<SkillSummary[]>([])
const loading = ref(false)
const busyName = ref('')
const message = ref('')
const error = ref('')
const fileInputRef = ref<HTMLInputElement | null>(null)
const dragging = ref(false)

const MAX_SKILL_BYTES = 10 * 1024 * 1024

function skillExtension(name: string): string {
  const dot = name.lastIndexOf('.')
  return dot >= 0 ? name.slice(dot + 1).toLowerCase() : ''
}

async function refresh(): Promise<void> {
  loading.value = true
  error.value = ''
  try {
    skills.value = await listGlobalSkills()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '全局技能列表加载失败'
  } finally {
    loading.value = false
  }
}

async function onPickFiles(event: Event): Promise<void> {
  const target = event.target as HTMLInputElement
  const files = Array.from(target.files ?? [])
  target.value = ''
  if (files.length > 0) {
    await uploadOne(files[0], false)
  }
}

function onDrop(event: DragEvent): void {
  dragging.value = false
  const file = event.dataTransfer?.files?.[0]
  if (file) {
    void uploadOne(file, false)
  }
}

async function uploadOne(file: File, overwrite: boolean): Promise<void> {
  error.value = ''
  message.value = ''
  const ext = skillExtension(file.name)
  if (ext !== 'md' && ext !== 'zip' && ext !== 'markdown') {
    error.value = '仅支持 .md 或 .zip 技能包'
    return
  }
  if (file.size > MAX_SKILL_BYTES) {
    error.value = '技能包超过大小上限（10 MB）'
    return
  }
  try {
    const result = await uploadGlobalSkill(file, overwrite)
    message.value = `已${result.overwritten ? '覆盖' : '上架'}全局技能：${result.name}`
    await refresh()
  } catch (e) {
    if (e instanceof ApiError && e.code === 409) {
      const confirmed = window.confirm(`${e.message}\n\n是否覆盖？`)
      if (confirmed) {
        await uploadOne(file, true)
      }
      return
    }
    error.value = e instanceof Error ? e.message : '全局技能上传失败'
  }
}

async function toggle(skill: SkillSummary): Promise<void> {
  busyName.value = skill.name
  error.value = ''
  try {
    await setGlobalSkillEnabled(skill.name, !skill.enabled)
    skill.enabled = !skill.enabled
    message.value = `已${skill.enabled ? '启用' : '停用'}：${skill.name}（停用后全用户不再匹配，已 fork 的个人副本不受影响）`
  } catch (e) {
    error.value = e instanceof Error ? e.message : '操作失败'
  } finally {
    busyName.value = ''
  }
}

async function remove(skill: SkillSummary): Promise<void> {
  if (!window.confirm(`确认删除全局技能「${skill.name}」？（移入回收站）`)) {
    return
  }
  busyName.value = skill.name
  error.value = ''
  try {
    await deleteGlobalSkill(skill.name)
    message.value = `已删除：${skill.name}`
    await refresh()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '删除失败'
  } finally {
    busyName.value = ''
  }
}

function formatTime(millis: number): string {
  if (!millis) return '-'
  return new Date(millis).toLocaleString('zh-CN', { hour12: false })
}

onMounted(() => {
  void refresh()
})
</script>

<template>
  <section class="gskills">
    <header class="gskills__head">
      <div>
        <h3>全局技能</h3>
        <p class="muted">全体用户生效的只读技能层；同名个人技能优先。停用后全用户不再匹配，已 fork 的个人副本不受影响。</p>
      </div>
      <input
        ref="fileInputRef"
        type="file"
        class="gskills__file"
        accept=".md,.markdown,.zip"
        @change="onPickFiles"
      />
      <button type="button" :disabled="loading" @click="fileInputRef?.click()">上传技能包</button>
      <button type="button" class="ghost" :disabled="loading" @click="refresh">刷新</button>
    </header>

    <div
      class="gskills__drop"
      :class="{ 'gskills__drop--active': dragging }"
      @dragover.prevent="dragging = true"
      @dragleave="dragging = false"
      @drop.prevent="onDrop"
    >
      拖拽 .md 或 .zip 技能包到此处上传
    </div>

    <p v-if="message" class="gskills__msg">{{ message }}</p>
    <p v-if="error" class="gskills__err">{{ error }}</p>

    <div v-if="loading" class="muted">加载中…</div>
    <div v-else-if="skills.length === 0" class="muted">暂无全局技能，上传 SKILL.md 或 zip 技能包开始维护。</div>

    <ul v-else class="gskills__list">
      <li v-for="skill in skills" :key="skill.name" class="gskills__item">
        <div class="gskills__item-head">
          <span class="gskills__badge">全局</span>
          <strong>{{ skill.name }}</strong>
          <span class="gskills__state" :class="{ 'gskills__state--off': !skill.enabled }">
            {{ skill.enabled ? '已启用' : '已停用' }}
          </span>
        </div>
        <p class="gskills__desc">{{ skill.description }}</p>
        <p class="gskills__meta muted">
          {{ skill.version ? `v${skill.version} · ` : '' }}更新于 {{ formatTime(skill.updatedAt) }}
          <template v-if="skill.resourcePaths.length"> · 资源 {{ skill.resourcePaths.length }} 个</template>
        </p>
        <div class="gskills__ops">
          <button type="button" :disabled="busyName === skill.name" @click="toggle(skill)">
            {{ skill.enabled ? '停用' : '启用' }}
          </button>
          <button type="button" class="ghost" :disabled="busyName === skill.name" @click="remove(skill)">删除</button>
        </div>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.gskills {
  padding: 24px;
  max-width: 860px;
}

.gskills__head {
  display: flex;
  align-items: flex-end;
  gap: 12px;
  margin-bottom: 16px;
}

.gskills__head h3 {
  margin: 0 0 4px;
  font-size: 16px;
}

.gskills__head p {
  margin: 0;
  font-size: 12px;
}

.gskills__head button {
  flex: none;
}

.gskills__file {
  display: none;
}

.gskills__drop {
  border: 1px dashed var(--line, #d8e0dc);
  border-radius: 10px;
  padding: 18px;
  text-align: center;
  font-size: 12px;
  color: #5d7a6f;
  margin-bottom: 14px;
}

.gskills__drop--active {
  border-color: var(--c-mint, #2f8f6b);
  background: #f0f7f4;
}

.gskills__msg {
  color: #1f6f54;
  font-size: 13px;
}

.gskills__err {
  color: #b3423a;
  font-size: 13px;
}

.gskills__list {
  list-style: none;
  margin: 12px 0 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.gskills__item {
  border: 1px solid var(--line, #d8e0dc);
  border-radius: 10px;
  padding: 12px 14px;
  background: #fff;
}

.gskills__item-head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.gskills__badge {
  font-size: 11px;
  line-height: 18px;
  padding: 0 8px;
  border-radius: 999px;
  background: #e8f1ee;
  color: #1f6f54;
  border: 1px solid #bcd8cd;
  flex: none;
}

.gskills__state {
  margin-left: auto;
  font-size: 12px;
  color: #1f6f54;
}

.gskills__state--off {
  color: #a06a2c;
}

.gskills__desc {
  margin: 8px 0 4px;
  font-size: 13px;
  color: #3d544b;
}

.gskills__meta {
  margin: 0 0 8px;
  font-size: 12px;
}

.gskills__ops {
  display: flex;
  gap: 8px;
}
</style>
