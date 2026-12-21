# Server

后端采用 Maven 多模块微服务架构，技术栈：**Spring Boot 4.2.0（JDK 25）+ Spring Cloud 2026.0.0 + MyBatis-Plus 3.5.17 + MySQL 8 + Flyway + Sa-Token 1.46.0 + Redis 8 + SpringDoc 3.2.0**。

## 模块划分

```text
server/
├── pom.xml                  # 父工程（统一版本管理与依赖 BOM）
├── mvnw / mvnw.cmd          # Maven Wrapper
├── openapi.json             # content + push 合并后的接口文档（用于导入 Apifox）
├── scripts/
│   └── export-openapi.sh    # 导出并合并 OpenAPI 文档脚本
├── blog-common/             # 公共模块：ApiResult、ErrorCode、BizException、GlobalExceptionHandler
├── blog-gateway/            # 统一网关（:8080）：Spring Cloud Gateway WebFlux 路由分流
├── blog-content-service/    # 内容域服务（:8081）：文章、分类、标签、关于页、后台登录与文章 CRUD
├── blog-push-service/       # 推送域服务（:8082）：角色管理、图片定时抓取/导入、上传、收藏墙、宽高回填
└── blog-migration/          # 数据库迁移执行器：独立运行 Flyway SQL（V1~V8+），跑完即退
```

### 网关路由规则（`blog-gateway`）

网关不引入注册中心，直接通过环境变量 `CONTENT_ADDRESS` / `PUSH_ADDRESS` 指向后端实例（本地默认 `localhost:8081` / `localhost:8082`，容器内为 `content:8081` / `push:8082`）：

| 路由 ID | 匹配路径 | 目标服务 | 说明 |
| :--- | :--- | :--- | :--- |
| `push-public` | `/api/push/**` | `blog-push-service` (:8082) | 推送域公开只读接口（收藏墙、角色清单），免登录 |
| `push-api` | `/api/admin/push/**` | `blog-push-service` (:8082) | 推送域后台接口与图片上传，响应超时放宽至 60s |
| `content-api` | `/api/**` | `blog-content-service` (:8081) | 内容域公开接口 + 文章后台与登录接口（兜底路由） |

## 构建与打包

在 `server/` 目录下执行（聚合打包全部子模块）：

```bash
./mvnw clean package -DskipTests
```

## 本地启动

### 方式一：Docker Compose 一键全栈启动（推荐联调）

先在 `server/` 打包并确保前端已构建，然后在**仓库根目录**执行：

```bash
docker compose -f deploy/compose-local.yml up -d --build
```

- 入口：`http://localhost`（经 Nginx :80 → Gateway :8080）
- MySQL 映射到宿主机 `3307`（方便 DBeaver 直连），Redis 映射到 `6379`
- `migration` 容器会自动执行 Flyway 迁移，成功退出（`Exited 0`）后 `content` 与 `push` 才启动

### 方式二：IDEA 单独启动各服务（推荐日常开发）

需要环境变量：
- `DB_PASSWORD`：MySQL 密码
- `REDIS_PASSWORD`：Redis 密码

1. 确保 MySQL 和 Redis 可用；如需更新表结构，先运行一次 `blog-migration` 下的 `MigrationApplication`（迁移脚本位于 `blog-migration/src/main/resources/db/migration/`）。
2. 按需启动对应服务的启动类：
   - `blog-content-service`：`ContentApplication`（:8081）
   - `blog-push-service`：`PushApplication`（:8082）
   - `blog-gateway`：`GatewayApplication`（:8080）
3. 验证网关与接口：

```bash
curl http://localhost:8080/api/about
```

## 接口文档导出

修改 Controller、DTO 或 VO 后，需重新导出合并的 `server/openapi.json`（要求 `content` 与 `push` 均以最新代码启动，且本机安装 `jq`）：

```bash
# 在仓库根目录执行（默认抓取本机 8081 与 8082）
server/scripts/export-openapi.sh
```

若服务跑在 Docker 内且未映射端口，可先从容器导出再传入脚本合并，详见 `.agent/skills/api-doc/SKILL.md`。

## 生产部署与排障

生产环境采用**单机 Docker Compose** 部署（编排模板见 `deploy/compose-main.yml`，落地在服务器 `/opt/blog/docker-compose.yml`），由 GitHub Actions（`.github/workflows/deploy.yml`）自动构建镜像推送至阿里云 ACR 并远程更新，无需手工 `scp` jar 包。

- 容器组成：`mysql`、`redis`、`migration`（一次性）、`content`、`push`、`gateway`、`nginx`（唯一对外暴露 80 端口），另含按需执行的 `backfill` profile（历史图片宽高回填）。
- 详细部署拓扑、内存参数调优与迁移流程见 [deploy/README.md](../deploy/README.md) 和 [docs/ci/单机部署.md](../docs/ci/单机部署.md)。

服务器常用排障命令（在 `/opt/blog` 目录下执行）：

```bash
docker compose ps                     # 查看所有容器与健康状态
docker compose logs -f content        # 实时查看内容服务日志（可换 push / gateway / nginx）
docker compose logs --tail=100 push   # 查看最近 100 行日志
docker stats --no-stream              # 查看各容器实时内存与 CPU 占用
```
