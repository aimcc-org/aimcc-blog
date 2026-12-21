---
name: api-doc
description: >-
  修改后端接口（新增、修改或删除 Controller、DTO、VO）后使用，规范如何重新导出并检查合并后的 server/openapi.json 接口文档。
---

# 接口文档 Skill

## 何时使用

修改后端接口（新增/修改/删除 Controller、DTO、VO）后，必须同步更新 `server/openapi.json`。

## 规则

- 合并产物固定在 `server/openapi.json`（**不是仓库根目录**），用于导入 Apifox。
- 它由 content、push 两个服务的 SpringDoc 文档合并生成，不要手改合并文件；改完接口重新导出。
- `docs/ci/` 下的 Markdown 只维护路径总览、鉴权边界、部署与排障说明，不复制易过期的字段表；字段以 openapi 为准。

## 重新导出

前提：content、push 都用**最新代码**启动。

- content 文档：`http://localhost:8081/api/v3/api-docs`
- push 文档：`http://localhost:8082/api/admin/v3/api-docs`
  （push 设了 `server.servlet.context-path=/api`，并把 springdoc 路径改成 `/admin/v3/api-docs`）

两个端口都在宿主上时，直接跑合并脚本（默认连本机 8081/8082，输出 `server/openapi.json`）：

```bash
server/scripts/export-openapi.sh
```

服务跑在 Docker、端口没映射到宿主时，先从容器内导出成文件（容器名用 `docker ps` 确认，
compose 项目下通常是 `deploy-content-1`、`deploy-push-1`）：

```bash
docker exec deploy-content-1 wget -qO- \
  http://127.0.0.1:8081/api/v3/api-docs > /tmp/content.json
docker exec deploy-push-1 wget -qO- \
  http://127.0.0.1:8082/api/admin/v3/api-docs > /tmp/push.json

server/scripts/export-openapi.sh /tmp/content.json /tmp/push.json
```

脚本参数也可以混用（一个本地文件、一个 URL）。第三个可选参数是对外 serverUrl，
默认 `http://localhost:8080/api`（网关地址）。脚本依赖 `jq`，合并 `paths` 与
`components.schemas`，结束后打印路径和 schema 数量。

## 导出后检查

- `git diff server/openapi.json` 应只包含本次接口改动。
- 若 content 部分出现大量无关 diff，多半是本地 content 镜像/代码落后；先用最新代码重启对应服务再导出，不要把噪声混进提交。
- 核对新增路径、分页参数、返回结构以及删除的旧路径是否符合预期。

## 无法启动服务时（应急）

可以临时手改 `server/openapi.json`，但能启动服务后要立刻用脚本重新导出覆盖，
避免手写内容与 SpringDoc 实际扫描结果不一致。

## 检查清单

- 新增/删除/修改 Controller 接口、HTTP 方法或路径
- 新增/修改 DTO 请求参数、VO 返回字段
- 调整分页结构、鉴权放行规则或网关路由前缀

## 禁止

- 改了接口却不更新 `server/openapi.json` 就提交。
- 长期手工维护另一份字段文档；字段定义以导出的 openapi 产物为准。
