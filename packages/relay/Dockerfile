# relay 单独成镜像：它只依赖 ws，不进 Web 镜像。
# 构建上下文是仓库根目录：docker build -f packages/relay/Dockerfile .

FROM node:22-alpine AS build

WORKDIR /repo
RUN npm install -g pnpm@10.34.9

# 先只拷工作区清单，让依赖层可以缓存。
COPY pnpm-workspace.yaml pnpm-lock.yaml package.json tsconfig.base.json ./
COPY packages/shared/package.json packages/shared/
COPY packages/backend/package.json packages/backend/
COPY packages/frontend/package.json packages/frontend/
COPY packages/relay/package.json packages/relay/

RUN pnpm install --frozen-lockfile --filter @zerochat/relay...

COPY packages/relay packages/relay

# 编译到 dist，再用 deploy 生成一个自包含目录（只剩 dist 与生产依赖）。
# pnpm 10 要求注入式工作区，relay 没有内部依赖，用 --legacy 直接部署。
RUN pnpm --filter @zerochat/relay build \
 && pnpm --filter @zerochat/relay --prod deploy --legacy /out


FROM node:22-alpine AS runtime

WORKDIR /app
ENV NODE_ENV=production \
    PORT=8080

COPY --from=build /out ./

USER node
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=3s --start-period=5s --retries=3 \
    CMD wget -qO- http://127.0.0.1:8080/v1/health >/dev/null || exit 1

CMD ["node", "dist/index.js"]
