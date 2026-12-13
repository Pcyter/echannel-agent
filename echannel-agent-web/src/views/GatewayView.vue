<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { listGatewayRoutes, type GatewayRouteView } from '../api/gateway'
import { probe, startProbing, stopProbing, useHealth, type HealthState } from '../gateway/health'

/**
 * 网关状态页（V1.4，只读）。
 * 路由表与探活均由后端网关 echannel-agent-gateway(:8080) 负责，
 * 前端不再提供路由增删改与直连探活。
 */
const routes = ref<GatewayRouteView[]>([])
const loadError = ref('')
const loading = ref(false)
const health = useHealth()

async function loadRoutes(): Promise<void> {
  loading.value = true
  try {
    routes.value = await listGatewayRoutes()
    loadError.value = ''
  } catch (err) {
    routes.value = []
    loadError.value = err instanceof Error ? err.message : '网关路由表读取失败'
  } finally {
    loading.value = false
  }
}

onMounted(async () => {
  await loadRoutes()
  startProbing()
})

onUnmounted(() => {
  stopProbing()
})

function healthStateOf(id: string): HealthState {
  return health[id]?.state ?? 'unknown'
}

function checkedAtOf(id: string): string {
  const ts = health[id]?.checkedAt
  return ts ? new Date(ts).toLocaleString() : '-'
}

const healthText: Record<HealthState, string> = {
  unknown: '未知',
  up: '在线 (UP)',
  down: '离线 (DOWN)'
}

const healthTagType: Record<HealthState, 'info' | 'success' | 'danger'> = {
  unknown: 'info',
  up: 'success',
  down: 'danger'
}
</script>

<template>
  <div class="gateway-view">
    <div class="gateway-view__head">
      <div>
        <h2>网关状态（技术设施，只读）</h2>
        <p class="muted">
          路由与探活由后端网关 echannel-agent-gateway(:8080) 统一管理，服务端 yml 为唯一来源；
          前端不再维护路由表，仅展示网关实时状态（每 30s 刷新一次）。
        </p>
      </div>
      <el-button :loading="loading" @click="loadRoutes(); probe()">刷新</el-button>
    </div>

    <el-alert
      v-if="loadError"
      type="error"
      show-icon
      :closable="false"
      title="网关不可达"
      :description="`${loadError}（请确认 echannel-agent-gateway :8080 已启动）`"
      style="margin-bottom: 12px"
    />

    <el-table :data="routes" border stripe v-loading="loading">
      <el-table-column prop="name" label="服务" min-width="140" />
      <el-table-column prop="prefix" label="路由前缀" min-width="140" />
      <el-table-column prop="target" label="上游地址" min-width="200" />
      <el-table-column label="探活状态" min-width="120">
        <template #default="{ row }">
          <el-tag :type="healthTagType[healthStateOf(row.id)]" effect="dark">
            {{ healthText[healthStateOf(row.id)] }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="最近探测时间" min-width="170">
        <template #default="{ row }">{{ checkedAtOf(row.id) }}</template>
      </el-table-column>
    </el-table>
  </div>
</template>

<style scoped>
.gateway-view {
  padding: 18px 24px 24px;
  max-width: 1080px;
  margin: 0 auto;
  width: 100%;
}

.gateway-view__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 14px;
}

.gateway-view__head h2 {
  margin: 0 0 4px;
  font-size: 16px;
}

.gateway-view__head p {
  margin: 0;
  font-size: 12px;
}
</style>
