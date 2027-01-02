<script lang="ts">
/** 技能卡片数据模型：草稿与安装回执共用。 */
export interface SkillDraft {
  name: string
  description: string
  content?: string
  resourcePaths: string[]
  source: 'PERSONAL' | 'GLOBAL' | 'EFFECTIVE'
  enabled?: boolean
}

export default { name: 'SkillDraftCard' }
</script>

<script setup lang="ts">
/**
 * 技能卡片（任务 5.3，design.md D2/D7）：
 * - 草稿模式（draft）：展示技能名/描述/正文预览/资源清单，提供「确认保存 / 修改 / 取消」；
 *   确认保存由父组件把 user_skill_manage 加入本轮 allowedTools 并经 /chat/stream 提交，
 *   未确认的草稿只存在于前端状态，不产生任何写请求。
 * - 安装卡片模式（card）：上传/fork/对话安装成功后的回执，个人技能提供启停/删除/编辑，
 *   全局技能只暴露「Fork 为个人技能」（无编辑/删除全局按钮）。
 * 正文是指引不是授权：卡片不提供任何「运行脚本」入口（design.md 风险表）。
 */
import { computed, ref } from 'vue'

const props = withDefaults(defineProps<{
  skill: SkillDraft
  mode?: 'draft' | 'card'
  busy?: boolean
}>(), { mode: 'card', busy: false })

const emit = defineEmits<{
  (e: 'save', skill: SkillDraft): void
  (e: 'cancel'): void
  (e: 'toggle', skill: SkillDraft): void
  (e: 'remove', skill: SkillDraft): void
  (e: 'fork', skill: SkillDraft): void
}>()

const editing = ref(false)
const editName = ref('')
const editDescription = ref('')
const editContent = ref('')

const isGlobal = computed(() => props.skill.source === 'GLOBAL')
const sourceLabel = computed(() =>
  props.skill.source === 'GLOBAL' ? '全局' : props.skill.source === 'EFFECTIVE' ? '生效' : '个人')
const stateLabel = computed(() => (props.skill.enabled === false ? '已停用' : '已启用'))

function startEdit(): void {
  editName.value = props.skill.name
  editDescription.value = props.skill.description
  editContent.value = props.skill.content ?? ''
  editing.value = true
}

function confirmEdit(): void {
  if (!editName.value.trim() || !editDescription.value.trim()) {
    return
  }
  editing.value = false
  emit('save', {
    ...props.skill,
    name: editName.value.trim(),
    description: editDescription.value.trim(),
    content: editContent.value
  })
}
</script>

<template>
  <section class="skill-card" :class="{ 'skill-card--draft': mode === 'draft' }">
    <header class="skill-card__head">
      <span class="skill-card__badge" :class="isGlobal ? 'skill-card__badge--global' : 'skill-card__badge--personal'">
        {{ sourceLabel }}
      </span>
      <strong class="skill-card__name">{{ skill.name }}</strong>
      <span v-if="mode === 'card' && skill.enabled != null" class="skill-card__state"
            :class="{ 'skill-card__state--off': skill.enabled === false }">{{ stateLabel }}</span>
      <span v-if="mode === 'draft'" class="skill-card__pending">待确认</span>
    </header>

    <template v-if="!editing">
      <p class="skill-card__desc">{{ skill.description }}</p>
      <pre v-if="skill.content" class="skill-card__content">{{ skill.content }}</pre>
      <ul v-if="skill.resourcePaths.length" class="skill-card__resources">
        <li v-for="path in skill.resourcePaths" :key="path">{{ path }}</li>
      </ul>
      <div class="skill-card__actions">
        <template v-if="mode === 'draft'">
          <button type="button" :disabled="busy" @click="confirmEdit">确认保存</button>
          <button type="button" class="ghost" :disabled="busy" @click="startEdit">修改</button>
          <button type="button" class="ghost" :disabled="busy" @click="emit('cancel')">取消</button>
        </template>
        <template v-else-if="isGlobal">
          <!-- 全局技能只读：仅 fork，无编辑/删除/启停（design.md D7） -->
          <button type="button" :disabled="busy" title="复制为个人技能，保存后个人副本生效，全局原版保留"
                  @click="emit('fork', skill)">Fork 为个人技能</button>
        </template>
        <template v-else>
          <button type="button" :disabled="busy" @click="emit('toggle', skill)">
            {{ skill.enabled === false ? '启用' : '停用' }}
          </button>
          <button type="button" class="ghost" :disabled="busy" @click="startEdit">编辑</button>
          <button type="button" class="ghost skill-card__danger" :disabled="busy" @click="emit('remove', skill)">删除</button>
        </template>
      </div>
    </template>

    <template v-else>
      <div class="skill-card__form">
        <label>名称<input v-model="editName" placeholder="小写字母、数字、下划线、中划线或点（1-64 字符）" /></label>
        <label>描述<input v-model="editDescription" placeholder="一句话说明该技能的用途" /></label>
        <label>正文<textarea v-model="editContent" rows="10"></textarea></label>
      </div>
      <div class="skill-card__actions">
        <button type="button" :disabled="busy || !editName.trim() || !editDescription.trim()"
                @click="confirmEdit">保存</button>
        <button type="button" class="ghost" :disabled="busy" @click="editing = false">返回</button>
      </div>
    </template>
  </section>
</template>

<style scoped>
.skill-card {
  border: 1px solid var(--line, #d8e0dc);
  border-radius: 10px;
  padding: 12px 14px;
  margin: 8px 0;
  background: var(--c-paper, #f7faf9);
  max-width: 560px;
}

.skill-card--draft {
  border-style: dashed;
}

.skill-card__head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.skill-card__badge {
  font-size: 11px;
  line-height: 18px;
  padding: 0 8px;
  border-radius: 999px;
  flex: none;
}

.skill-card__badge--global {
  background: #e8f1ee;
  color: #1f6f54;
  border: 1px solid #bcd8cd;
}

.skill-card__badge--personal {
  background: #eef2fb;
  color: #2d54a6;
  border: 1px solid #c6d4f0;
}

.skill-card__name {
  font-size: 14px;
  word-break: break-all;
}

.skill-card__state,
.skill-card__pending {
  margin-left: auto;
  font-size: 11px;
  color: #5d7a6f;
  flex: none;
}

.skill-card__state--off {
  color: #a06a2c;
}

.skill-card__pending {
  color: #a06a2c;
}

.skill-card__desc {
  margin: 8px 0 4px;
  font-size: 13px;
  color: #3d544b;
}

.skill-card__content {
  margin: 6px 0;
  padding: 10px;
  max-height: 220px;
  overflow: auto;
  background: #fff;
  border: 1px solid var(--line, #d8e0dc);
  border-radius: 8px;
  font-size: 12px;
  white-space: pre-wrap;
  word-break: break-word;
}

.skill-card__resources {
  margin: 6px 0;
  padding-left: 18px;
  font-size: 12px;
  color: #5d7a6f;
}

.skill-card__actions {
  display: flex;
  gap: 8px;
  margin-top: 8px;
}

.skill-card__danger {
  color: #b3423a;
}

.skill-card__form {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 8px;
}

.skill-card__form label {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12px;
  color: #5d7a6f;
}

.skill-card__form input,
.skill-card__form textarea {
  padding: 6px 8px;
  border: 1px solid var(--line, #d8e0dc);
  border-radius: 6px;
  font-size: 13px;
  font-family: inherit;
}

.skill-card__form textarea {
  font-family: ui-monospace, monospace;
  resize: vertical;
}
</style>
