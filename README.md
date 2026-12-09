# foolsama个人博客

## 本地运行
需要 Java 17+、Maven 3.9+、Node 22、Docker Compose。复制 `.env.example` 为 `.env` 并替换所有密码和 JWT 密钥（例如 openssl rand -hex 32）。

```sh
cp .env.example .env
# 编辑 .env 后执行（Bash）
docker compose up -d
set -a; source .env; set +a
cd backend
mvn spring-boot:run
```
另开终端：
```sh
cd frontend
npm install
npm run dev
```
访问 http://localhost:5173/#/admin，用户名 admin，密码为 ADMIN_PASSWORD。创建并发布第一篇文章。数据库表自动初始化。前台搜索、分类、标签为客户端过滤，评论需要审核。管理员密码由环境变量配置，JWT 有效期一小时。

## Live2D
从 https://www.live2d.com/en/learn/sample/ 获取有权使用的 Cubism 3/4 模型，从官方 Web SDK 获取 live2dcubismcore.min.js。将 Core 放在 frontend/public/live2d/，模型目录完整放在该目录下。修改 config.json，例如 {"model":"Hiyori/Hiyori.model3.json"}。未配置时显示可互动星星助手，不是真实 Live2D。请遵守 SDK 和模型授权，不要擅自公开分发。

## 部署
npm run build 生成 frontend/dist；使用 HTTPS 反向代理提供静态文件并将 /api/ 转发至 Spring Boot（保留路径）。不要暴露数据库端口。生产环境需补充登录和评论限流、备份、监控、依赖安全检查。JWT 存于 sessionStorage，Markdown 禁止原始 HTML。分类标签使用文章字段，管理员为单账户，未实现多用户权限、上传和独立统计系统。后端采用 JDBC 及单控制器，便于起步，后续可拆分服务层。

## 验证状态
源码未完成依赖安装、编译或端到端运行验证；需在本地执行 npm run build、mvn package 并测试登录、文章 CRUD、评论审核及真实模型加载。
