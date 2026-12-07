# ==============================================================================
# 법인카드 정산 시스템 프론트엔드 (React 19 + Vite 8 + TypeScript)
# - node:24-alpine에서 VITE_USE_MOCK=false로 프로덕션 정적 번들 빌드
# - nginx:1.27-alpine으로 SPA 라우팅(try_files) 정적 서빙 (내부 네트워크 전용)
# ==============================================================================
FROM node:24-alpine AS builder
WORKDIR /workspace

COPY package.json package-lock.json ./
RUN npm ci

COPY . .

ARG VITE_USE_MOCK=false
ENV VITE_USE_MOCK=${VITE_USE_MOCK}

RUN npm run build \
    && rm -f /workspace/dist/mockServiceWorker.js

FROM nginx:1.27-alpine

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /workspace/dist /usr/share/nginx/html

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]
