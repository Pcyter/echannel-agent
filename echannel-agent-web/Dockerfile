# syntax=docker/dockerfile:1

# ---------- 构建阶段：Vue 3 + Vite 静态产物（构建上下文必须为仓库根） ----------
FROM node:22-alpine AS build
WORKDIR /build/echannel-agent-web

# 先复制依赖清单，利用 npm 缓存
COPY echannel-agent-web/package.json echannel-agent-web/package-lock.json ./
RUN --mount=type=cache,target=/root/.npm \
    npm ci

# 构建期变量（Vite 仅在 build 时读取 VITE_ 前缀变量）
ARG VITE_API_BASE=/api/agent/api/v1
ARG VITE_GATEWAY_URL=
ARG VITE_WORKFLOW_WRITE_PATH=on
ENV VITE_API_BASE=${VITE_API_BASE} \
    VITE_GATEWAY_URL=${VITE_GATEWAY_URL} \
    VITE_WORKFLOW_WRITE_PATH=${VITE_WORKFLOW_WRITE_PATH}

COPY echannel-agent-web/ ./
RUN npm run build

# ---------- 运行阶段：Nginx 托管静态资源并反代 /api 到网关 ----------
FROM nginx:1.27-alpine
ENV TZ=Asia/Shanghai

COPY deploy/nginx/default.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/echannel-agent-web/dist /usr/share/nginx/html

EXPOSE 80

HEALTHCHECK --interval=10s --timeout=3s --start-period=20s --retries=6 \
    CMD wget -q -O /dev/null http://127.0.0.1/ || exit 1
