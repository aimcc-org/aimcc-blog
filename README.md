# AIMCC Blog

这是一个按应用边界拆分的博客仓库，包含前端多包工作区、后端轻量微服务模块以及完整的 Docker 容器化部署配置。

```text
repo/
├── front/                 # 前端 Rush + pnpm Monorepo
│   ├── blog-web/          # 博客前台（Astro 5 + React 19 + Less + Pagefind）
│   ├── blog-admin/        # 管理后台 SPA（React 19 + Vite 6 + Ant Design 6）
│   └── packages/          # 前端公共组件包（@aimcc/react-component 等）
├── server/                # 后端 Maven 多模块微服务（Spring Boot 4.2.0 / JDK 25）
│   ├── blog-common/       # 公共返回结构与全局异常处理
│   ├── blog-gateway/      # 统一网关（:8080，Spring Cloud Gateway）
│   ├── blog-content-service/  # 内容域服务（:8081，文章/分类/标签/登录）
│   ├── blog-push-service/ # 推送域服务（:8082，角色图抓取/上传/收藏墙）
│   ├── blog-migration/    # Flyway 数据库迁移执行器（一次性任务）
│   ├── scripts/           # 运维与接口文档合并脚本
│   └── openapi.json       # 合并后的 OpenAPI 接口文档（导入 Apifox）
├── deploy/                # Docker Compose 编排（生产 compose-main / 本地 compose-local）
├── docker/                # 后端与 Nginx 的 Dockerfile 及 Nginx 配置
├── docs/                  # 架构、部署与运维文档（见 docs/ci/）
├── .github/workflows/     # CI/CD 自动构建部署与角色图抓取工作流
├── .agent/                # AI 协作规则与 Skills
├── .husky/                # Git hooks（commitlint + lint-staged）
├── commitlint.config.cjs  # 提交信息规范
└── package.json           # 仓库级 Git 治理工具
```

## 边界规则

- **所有前端应用代码、前端构建配置、前端依赖、内容、主题、布局和模板都放在 `front/` 下。**
- 仓库根目录不放前端 `src/`、`content/`、`public/`、Astro/Vite 配置或前端构建脚本。
- 根目录 `package.json` 仅用于仓库级 Git 治理（`husky`、`commitlint`、`lint-staged`），不是前端业务包。
- 服务端代码与接口文档产物固定在 `server/` 下。

## 整体请求链路

```text
浏览器 ──▶ Nginx (:80)
             ├── /        ──▶ blog-web 静态站
             ├── /admin/  ──▶ blog-admin 管理后台 SPA
             └── /api/    ──▶ blog-gateway (:8080)
                                ├── /api/push/**        ──▶ blog-push-service (:8082)
                                ├── /api/admin/push/**  ──▶ blog-push-service (:8082)
                                └── /api/**             ──▶ blog-content-service (:8081)
```

## 安装与本地开发

### 1. 仓库 Git 工具

```bash
pnpm install
```

### 2. 前端开发（`front/`）

详见 [front/README.md](front/README.md)。

```bash
cd front
nvm install
nvm use
pnpm install:all
```

常用命令：

```bash
# 博客前台
pnpm --dir front/blog-web dev:main
pnpm --dir front/blog-web build:main
pnpm --dir front/blog-web check

# 管理后台
pnpm --dir front/blog-admin dev
pnpm --dir front/blog-admin build
pnpm --dir front/blog-admin check
```

### 3. 后端开发（`server/`）

技术栈：**Spring Boot 4.2.0（JDK 25）+ Spring Cloud 2026.0.0 + MyBatis-Plus 3.5.17 + MySQL 8 + Flyway + Sa-Token 1.46.0 + Redis 8**。详见 [server/README.md](server/README.md)。

> AI 协作注意：本项目基于 **Spring Boot 4.2.0**（不是 3.x/2.x），配置项和异常类需按此版本编写。例如找不到路径时抛的是 `NoResourceFoundException`（不是 `NoHandlerFoundException`），404 配置使用 `spring.web.resources.add-mappings=false`。

**方式一：Docker Compose 一键启动全栈（推荐联调）**

在仓库根目录执行（需先完成后端打包与前端构建）：

```bash
docker compose -f deploy/compose-local.yml up -d --build
```

启动后访问 `http://localhost`（Nginx :80），MySQL 映射到本机 `3307` 便于 DBeaver 连接，Redis 映射到 `6379`。

**方式二：IDEA 单服务调试**

1. 确保本地 MySQL 和 Redis 已启动（可先用 `compose-local.yml` 只起 `mysql` 和 `redis`）。
2. 数据库表结构由 `blog-migration`（`MigrationApplication`）通过 Flyway 自动迁移，无需手动建表。
3. 在 IDEA 运行配置中为对应服务设置环境变量 `DB_PASSWORD`、`REDIS_PASSWORD`，按需启动：
   - `ContentApplication`（:8081）
   - `PushApplication`（:8082）
   - `GatewayApplication`（:8080）
4. 验证：访问 <http://localhost:8080/api/about>，返回 JSON 即成功。

## 部署与延伸文档

- 后端模块说明与排障：[server/README.md](server/README.md)
- 前端工作区说明：[front/README.md](front/README.md)
- 容器编排说明：[deploy/README.md](deploy/README.md)
- 单机部署与运维笔记：[docs/ci/单机部署.md](docs/ci/单机部署.md)
- 微服务拆分说明：[docs/ci/微服务拆分.md](docs/ci/微服务拆分.md)
- 贡献与协作规范：[AGENTS.md](AGENTS.md) 及 `.agent/skills/`
