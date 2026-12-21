# AI 协作约定

开始任何任务前，先读 `.agent/skills/` 下所有 SKILL.md，再动手。

## 项目信息

- 后端：Spring Boot 4.2.0（JDK 25）+ Spring Cloud 2026.0.0 + MyBatis-Plus + MySQL + Redis + Flyway + Sa-Token（目录：`server/`，多模块：`blog-common`、`blog-gateway`、`blog-content-service`、`blog-push-service`、`blog-migration`）
- 前端前台：Astro 5 + React 19 + Less + Pagefind（目录：`front/blog-web/`）
- 前端后台：React 19 + Vite 6 + Ant Design 6（目录：`front/blog-admin/`）
- Monorepo：Rush + pnpm（目录：`front/`，公共包在 `front/packages/`）
