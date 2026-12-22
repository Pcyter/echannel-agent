<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { api } from '../api/client'
import type { ChatResponse } from '../types'

interface Item {
  id: number
  role: 'user' | 'assistant'
  text: string
  meta?: ChatResponse
  error?: boolean
}

let seq = 0
const sessionId = ref(newTrace())
const input = ref('')
const items = ref<Item[]>([])
const loading = ref(false)
const authorizedTools = ref<string[]>([])
const writeTools = [
  { value: 'rdmp_requirement_create', label: '新增需求' },
  { value: 'rdmp_requirement_approve', label: '审批需求' },
  { value: 'rdmp_project_create', label: '创建项目' },
  { value: 'rdmp_project_archive', label: '归档项目' }
]
const listRef = ref<HTMLElement | null>(null)

function newTrace(): string {
  return 'sess-' + Math.random().toString(16).slice(2, 10)
}

async function scrollToBottom() {
  await nextTick()
  if (listRef.value) {
    listRef.value.scrollTop = listRef.value.scrollHeight
  }
}

async function send() {
  const text = input.value.trim()
  if (!text || loading.value) {
    return
  }
  items.value.push({ id: ++seq, role: 'user', text })
  input.value = ''
  loading.value = true
  await scrollToBottom()

  try {
    const data = await api.chat(sessionId.value, text, authorizedTools.value)
    items.value.push({ id: ++seq, role: 'assistant', text: data.text, meta: data })
  } catch (e) {
    items.value.push({
      id: ++seq,
      role: 'assistant',
      text: e instanceof Error ? e.message : '请求失败',
      error: true
    })
  } finally {
    loading.value = false
    await scrollToBottom()
  }
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) {
    event.preventDefault()
    send()
  }
}

function reset() {
  sessionId.value = newTrace()
  items.value = []
}

function confidenceText(meta?: ChatResponse): string {
  if (!meta) return ''
  return { HIGH: '高', MEDIUM: '中', LOW: '低' }[meta.confidence]
}

function confidenceClass(meta?: ChatResponse): string {
  if (!meta) return ''
  if (meta.confidence === 'HIGH') return 'tag--ok'
  if (meta.confidence === 'LOW') return 'tag--danger'
  return 'tag--warn'
}
</script>

<template>
  <section class="card chat">
    <header class="chat__head">
      <div>
        <h2>对话</h2>
        <p class="muted">会话 {{ sessionId }}</p>
      </div>
      <button class="ghost" type="button" @click="reset">新建会话</button>
    </header>

    <div ref="listRef" class="chat__list">
      <p v-if="items.length === 0" class="empty muted">
        输入问题开始。示例：分析最近 10 分钟认证失败的原因。
      </p>

      <div
        v-for="item in items"
        :key="item.id"
        class="msg"
        :class="[`msg--${item.role}`, item.error ? 'msg--error' : '']"
      >
        <div class="msg__body pre">{{ item.text }}</div>

        <div v-if="item.meta" class="msg__meta">
          <span class="tag" :class="confidenceClass(item.meta)">
            置信度 {{ confidenceText(item.meta) }}
          </span>
          <span class="tag" v-if="item.meta.degraded">已降级</span>
          <span class="muted">
            {{ item.meta.usage.model }} · {{ item.meta.usage.completionTokens }} tok
          </span>
        </div>

        <div v-if="item.meta?.degradeReason" class="warnbox">
          降级原因：{{ item.meta.degradeReason }}
        </div>

        <ul v-if="item.meta?.evidence?.length" class="evidence">
          <li v-for="(e, i) in item.meta.evidence" :key="i">
            <span class="evidence__src">{{ e.source }}:{{ e.line }}</span>
            <span class="muted">{{ e.ts }}</span>
            <div class="pre">{{ e.snippet }}</div>
          </li>
        </ul>
      </div>

      <p v-if="loading" class="muted">推理中…</p>
    </div>

    <footer class="chat__input">
      <textarea
        v-model="input"
        rows="3"
        placeholder="描述现象、实例与时间窗，Ctrl + Enter 发送"
        @keydown="onKeydown"
      ></textarea>
      <div class="chat__tools">
        <span>工具授权（默认拒绝；需配置真实模型通道）：</span>
        <label v-for="tool in writeTools" :key="tool.value">
          <input v-model="authorizedTools" type="checkbox" :value="tool.value" /> {{ tool.label }}
        </label>
      </div>
      <div class="chat__actions">
        <span class="muted">Ctrl + Enter</span>
        <button type="button" :disabled="loading" @click="send">发送</button>
      </div>
    </footer>
  </section>
</template>

<style scoped>
.chat {
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}

.chat__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 14px 18px;
  border-bottom: 1px solid var(--line);
}

.chat__head h2 {
  margin: 0;
  font-size: 15px;
}

.chat__head p {
  margin: 0;
  font-size: 12px;
}

.ghost {
  background: transparent;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 5px 12px;
  color: var(--muted);
}

.chat__list {
  flex: 1;
  overflow: auto;
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: 240px;
}

.empty {
  margin: auto;
  font-size: 13px;
}

.msg {
  max-width: 86%;
  border-radius: 10px;
  padding: 10px 12px;
  border: 1px solid var(--line);
}

.msg--user {
  align-self: flex-end;
  background: var(--primary-soft);
  border-color: transparent;
}

.msg--assistant {
  align-self: flex-start;
  background: #fff;
}

.msg--error {
  background: var(--danger-soft);
  border-color: #f5c2bd;
  color: var(--danger);
}

.msg__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
  font-size: 12px;
}

.warnbox {
  margin-top: 8px;
  padding: 6px 8px;
  border-radius: 6px;
  background: var(--warn-soft);
  color: var(--warn);
  font-size: 12px;
}

.evidence {
  margin: 8px 0 0;
  padding-left: 16px;
  font-size: 12px;
}

.evidence li {
  margin-bottom: 6px;
}

.evidence__src {
  font-family: ui-monospace, "Cascadia Code", Consolas, monospace;
  color: var(--primary);
}

.chat__input {
  border-top: 1px solid var(--line);
  padding: 12px 18px 14px;
}

.chat__input textarea {
  width: 100%;
  resize: vertical;
  border: 1px solid var(--line);
  border-radius: 8px;
  padding: 10px 12px;
  font: inherit;
  outline: none;
}

.chat__input textarea:focus {
  border-color: var(--primary);
}

.chat__tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 14px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--muted);
}

.chat__tools label {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  cursor: pointer;
}

.chat__actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 8px;
  font-size: 12px;
}

.chat__actions button {
  background: var(--primary);
  color: #fff;
  border: none;
  border-radius: 8px;
  padding: 7px 20px;
}

.chat__actions button:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
</style>
