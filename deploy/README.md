# deploy —— 服务器上跑的编排

这个目录里的文件**都不在本地运行**，它们是发到服务器后落地的源模板。

## 文件对应关系

| 仓库里的文件 | 用途 | 落地后的路径和文件名 |
|---|---|---|
| `deploy/compose-main.yml` | **生产**：一台机器跑入口 + 数据库 + 全部服务 | `/opt/blog/docker-compose.yml` |
| `deploy/compose-local.yml` | 本地 Mac，开发用（`build:` 现场构建镜像） | 不用动，在仓库根执行 |

> 2026-12-18 起 A/B 双机合并成一台，原来的 `compose-worker.yml` 已删除，
> `compose-main.yml` 的内容替换成了单机全栈版本（历史上它是「A 机编排」）。
> 需要翻双机时代的编排可以查 git 历史：`git log -- deploy/compose-worker.yml`。

单机的拓扑、端口、迁移步骤、内存观察方法都在 **`docs/ci/单机部署.md`**，改这份编排前先读它。

## 为什么仓库里要改名，落地时必须叫 `docker-compose.yml`

`docker compose` 只会自动查找当前目录里的默认文件名（`compose.yaml` / `compose.yml` / `docker-compose.yaml` / `docker-compose.yml`）。

服务器上如果没有这个名字，每次都得写 `docker compose -f xxx.yml up`，忘一次就执行不到想的文件。

所以约定是：**仓库里用有意义的名字**，**落地时统一改回 `docker-compose.yml`**，靠目录区分环境。

## 同步方式

由 CI 自动同步（`.github/workflows/deploy.yml` 的 `Sync compose file`）：

- 把 `deploy/compose-main.yml` 传到 `/opt/blog/docker-compose.yml`
- 流程是「先传临时文件 → 备份旧的 → 替换 → 校验语法」，任何一步失败都不会破坏正在运行的那份

手工同步（CI 不可用时）：

```bash
scp deploy/compose-main.yml root@<服务器 IP>:/opt/blog/docker-compose.yml
```

## 改动这份文件时的注意

- **改完先本地校验语法**：
  ```bash
  docker compose -f deploy/compose-main.yml config -q
  ```
- 编排里**没有需要注入的 IP 变量**：所有服务按 compose 服务名互访
  （`mysql:3306`、`redis:6379`、`content:8081`、`push:8082`）。
  换机器只改 GitHub Secrets 里的 `SERVER_IP` 和 `SSH_PRIVATE_KEY_B64`（私钥的 base64 单行版），这个文件不用动
- 对外只开 80。mysql / redis / content / push / gateway 都不映射端口，
  需要直连排查时用 `docker compose exec` 或临时 `docker compose port`
- `/data/images` 是宿主机目录，挂给 `push`。**不要在编排里删掉这个挂载**，否则图片会写进容器层，部署一次全丢
- 数据卷名写死为 `blog-mysql-data`，改目录名不会挂到空卷
- CI 现在是全量 `pull` + `up -d`，不再点名服务；加了新服务不用改 workflow