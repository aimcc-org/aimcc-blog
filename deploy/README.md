# deploy —— 服务器上跑的编排

这个目录里的文件**都不在本地运行**，它们是发到服务器后落地的源模板。

## 文件对应关系

| 仓库里的文件 | 落地到哪台机器 | 落地后的路径和文件名 |
|---|---|---|
| `deploy/compose-main.yml` | A 机：阿里云 ECS（杭州），入口 + 数据库 + 全栈 | `/opt/blog-compose/docker-compose.yml` |
| `deploy/compose-worker.yml` | B 机：阿里云轻量（北京），跑 content + push（图片与抓取任务在 push） | `/opt/blog-worker/docker-compose.yml` |
| `deploy/compose-local.yml` | 本地 Mac，开发用 | 不用动，在仓库根执行 |

## 为什么仓库里要改名，落地时必须叫 `docker-compose.yml`

`docker compose` 只会自动查找当前目录里的默认文件名（`compose.yaml` / `compose.yml` / `docker-compose.yaml` / `docker-compose.yml`）。

服务器上如果没有这个名字，每次都得写 `docker compose -f xxx.yml up`，忘一次就执行不到想的文件。

所以约定是：

- **仓库里用有意义的名字区分角色**（main / worker）
- **落地时统一改回 `docker-compose.yml`**，靠目录区分机器

## 同步方式

两台机器都由 CI 自动同步（`.github/workflows/deploy.yml`）：

- **A 机**：`Sync compose file` 把 `deploy/compose-main.yml` 传上去，覆盖 `/opt/blog-compose/docker-compose.yml`
- **B 机**：`Sync worker compose` 把 `deploy/compose-worker.yml` 传上去，覆盖 `/opt/blog-worker/docker-compose.yml`

两边都是「先传临时文件 → 备份旧的 → 替换 → 校验语法」，失败不会破坏正在跑的那份。

手工同步（CI 不可用时）：

```bash
scp deploy/compose-main.yml   root@<A 机 IP>:/opt/blog-compose/docker-compose.yml
scp deploy/compose-worker.yml root@<B 机 IP>:/opt/blog-worker/docker-compose.yml
```

## 改动这份文件时的注意

- 改完先本地校验语法（两份都要带变量，否则 `${SERVER_IP}` 会被替换成空值，`config -q` 照样返回 0，但配置是坏的）：
  ```bash
  SERVER_IP=127.0.0.1 B_SERVER_IP=127.0.0.1 docker compose -f deploy/compose-main.yml config -q
  SERVER_IP=127.0.0.1 B_SERVER_IP=127.0.0.1 docker compose -f deploy/compose-worker.yml config -q
  ```
- `SERVER_IP`（A 机）、`B_SERVER_IP`（B 机）不是写死在文件里的：部署时由 `.github/workflows/deploy.yml` 从 GitHub Secrets 取出，随 SSH 命令 `export` 给远端 shell。换机器只改 Secrets，这两份文件不用动
- 改了 A 机的端口映射或数据卷，CI 只会重建 `migration eureka gateway content`，**mysql / redis 需要手动 `docker compose up -d mysql redis`** 才生效（手动执行时同样要先 `export SERVER_IP=... B_SERVER_IP=...`）
- 推送域 `push` 只在 B 机编排，A 机网关通过 `PUSH_ADDRESS=${B_SERVER_IP}:8082` 固定转发；B 机编排变更走 `compose-worker.yml`
- 数据卷名已在 `compose-main.yml` 末尾写死为 `blog-mysql-data`，改目录名不会挂到空卷
