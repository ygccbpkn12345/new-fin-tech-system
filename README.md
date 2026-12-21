# Analyst · 智能分析平台重构版

本目录为独立的新实现：Vue 3 前端、Java 17 / Spring Boot 业务 API，以及复制后适配的 Python 分析执行服务。旧 `analyst/` 与 `System/` 不参与运行，也不被修改；本版没有回测、虚拟账户或下单功能。

## 已提供

- 股票资料状态、可分析日期、资料上传与异步抓取。
- 数据管理：历史及新抓取 CSV 的目录、日期筛选和分页预览，以及持久化抓取记录和分项结果。
- 分析任务、服务端历史、主报告与独立反思。
- 任务/消息幂等、Python 任务映射、报告快照和 SSE 事件持久化。
- 聊天会话、消息记录、补参、确认和工具触发；工具先经过 Java 准入检查。
- 聊天工具登记、HTTP 工具映射和脱敏配置。
- 分析工作台、历史、对话、资料、工具和配置六个 Vue 页面。

默认启动的是**演示分析**。页面和报告标记 `mock`；真实模型需另配密钥、运行依赖和资料。演示报告可以用于验证交互，但不代表模型实际研究结论。

## 目录

| 路径 | 职责 |
| --- | --- |
| `frontend/` | Vue 3 + TypeScript + Pinia + Element Plus + ECharts |
| `backend/` | Java API、MyBatis 持久化、Flyway 数据库迁移 |
| `python-worker/` | 独立复制的模型、工具、数据与运行配置；保留原 LICENSE |
| `scripts/` | 安装、启动、测试与接口冒烟验证 |
| `docs/api/` | 32 个公开操作的 Markdown / OpenAPI 契约 |
| `docs/progress.md` | 实施记录、修复和验证范围 |

Java 的 JSON 资源表以 `(id, kind)` 标识记录，主任务、报告、反思可以共享同一个公开分析 ID。当前为单 Java 实例、本机单用户实现；不将内存准入锁描述为跨实例锁。

## Windows 启动

从本目录打开三个 PowerShell 终端，各运行一条：

```powershell
.\scripts\start.ps1 -Service worker
```

```powershell
.\scripts\start.ps1 -Service backend
```

```powershell
.\scripts\start.ps1 -Service frontend
```

| 地址 | 内容 |
| --- | --- |
| <http://127.0.0.1:5176> | 新 Vue 前端 |
| <http://127.0.0.1:8080/api/v1/health> | 新 Java 健康状态 |
| <http://127.0.0.1:8010/docs> | 新 Python 执行服务文档 |

端口固定，前端端口占用会报错。默认监听本机，未提供公网部署鉴权。每个服务在当前终端运行，用 Ctrl+C 停止。

启动脚本优先使用项目内的 Python 3.12 虚拟环境，也可显式指定解释器。默认安装使用 requirements.lock。

## 首次安装 / 换机器

需要 JDK 17、Maven、Node 18.20+（本项目锁定兼容的 Vite 6）、Python 3.12。

```powershell
.\scripts\setup.ps1 -Python 'C:\你的Python312路径\python.exe'
```

已有可用 Python 包且希望使用启动脚本兼容路径时：

```powershell
.\scripts\setup.ps1 -SkipPython
```

前端使用提交的 `package-lock.json`。Java 的依赖和构建插件锁定在 `backend/pom.xml`；当前环境使用缓存进行构建。完整模型训练不属于快速启动步骤。

## 数据库

默认使用 **MySQL 8.0**，数据库名 `analyst_refactor`；启动时 Flyway 自动建表。业务记录、分析报告、聊天和抓取历史保存在 MySQL，行情、新闻及财报 CSV 继续保存在 Python 数据目录。

先创建专用数据库，使用区分大小写的排序规则，避免不同幂等键被视为同一个键：

```sql
CREATE DATABASE analyst_refactor CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
```

为该数据库创建专用账号并授权。将 `backend/database.properties.example` 复制到 `.runtime/database.properties`，填写实际账号、密码；这个私有文件已经被 Git 忽略，启动脚本会通过 MySQL 配置加载它。也可以在 **Java 终端**使用环境变量：

```powershell
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/analyst_refactor?useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC'
$env:DB_USERNAME = '你分配给此数据库的账号'
$env:DB_PASSWORD = '你自己的密码'
.\scripts\start.ps1 -Service backend
```

私有配置文件中的同名属性优先于上述环境变量占位值，使用一种配置方式即可。不会在 MySQL 不可用时自动回退到 H2。

### 从现有 H2 迁移

停止 Java 后端，确保没有分析或抓取正在执行。编译新版本并运行：

```powershell
Push-Location backend
mvn package
Pop-Location
.\scripts\migrate-h2-to-mysql.ps1
.\scripts\start.ps1 -Service backend
```

迁移脚本会先备份 `.runtime/analyst.mv.db`，再以只读方式连接原 H2；目标 MySQL 的三张业务表必须为空。复制包括已归档资源、幂等记录和 SSE 事件，逐表校验行数和内容摘要；任一失败回滚业务记录复制。原 H2 文件和备份保留。MySQL 必须使用上面的排序规则，且迁移期间不能运行其他写入该目标库的服务。

需要显式使用原 H2 时，在 Java 终端设置 `$env:SPRING_PROFILES_ACTIVE = 'h2'` 后启动；H2 不会自动包含切换后写入 MySQL 的记录。自动化测试明确使用独立的内存 H2，不连接本机业务库；实际 MySQL 验证单独进行。

本机已完成 MySQL 8.0.44 迁移及接口、页面和重启持久化验证，记录见 `docs/progress.md`。可选的 `MySqlMigrationTest` 使用临时数据库验证真实 MySQL 兼容性，需要在测试进程设置 `MYSQL_INTEGRATION=true`、`MYSQL_TEST_USERNAME` 和 `MYSQL_TEST_PASSWORD`，账号需有创建和删除临时库的权限；未配置时跳过该测试。

## 真实模型与配置

为 Python 服务设置 `CONFIG_ENCRYPTION_KEY` 后，可在页面“系统配置”保存模型密钥。密钥只在 Python 配置中加密存储，不写入浏览器持久化、分析请求、报告或事件。

启用实际模型执行时，在 Python 终端设置：

```powershell
$env:CONFIG_ENCRYPTION_KEY = '请自行生成并私下保存的随机值'
$env:BACKEND_USE_REAL_MODEL = 'true'
.\scripts\start.ps1 -Service worker
```

五分析师工作流依赖 Chroma 记忆和本地资料。仅可选的独立神经网络价格预测工具需要通过 `python-worker/requirements-model.txt` 安装 PyTorch。没有可靠来源的风险分数、持有期或历史权重返回 null，不作为真实计算指标展示。

修改端口时同时配置 `WORKER_BASE_URL`（Java）、`WORKER_PORT`（Python）、`JAVA_API_BASE_URL`（Python 回调 Java）、`JAVA_API_URL`（Vue 代理）。默认值见 `.env.example`；该文件只是说明，脚本不会自动把它加载为全局环境。

## 检查与联调

```powershell
Push-Location backend
mvn test
Pop-Location
Push-Location frontend
npm test
npm run build
Pop-Location
```

Python 测试使用新环境：

```powershell
.\python-worker\.venv\Scripts\python.exe .\scripts\worker.py test
```

服务启动且为演示模式时，可运行契约冒烟检查（执行环境需装 `jsonschema`）：

```powershell
python .\scripts\smoke.py
```

该脚本检查公开接口的实际响应与 OpenAPI 字段，产生临时演示分析/会话，并清理自己的临时登记和历史展示。它把新闻示例原样上传一次，不调用外部行情提供商，不配置密钥。资料抓取仅检查失败/查询路径，真实提供商可用性需单独验证。

## 生命周期限制

- 主报告完成不等于反思完成；历史主报告在 worker 不可用时仍可读取。
- Java 重启后无法确定的抓取/消息标记 UNKNOWN，不自动再次执行；有外部 ID 的分析继续核查。
- Python 重启会丢失其内存任务和聊天上下文。任务中断、反思中断、会话不可继续会明确标记，不伪称恢复。
- UNKNOWN 记录保守阻止同股票写入/重复执行；它需要人工核查，当前未提供强制解除或取消接口。
- CSV/记忆导入先校验再替换；记忆校验包括 SQLite 完整性、集合结构与名称。不同 Chroma 版本的语义兼容仍需真实模型环境确认。
- 服务端历史从新系统开始积累；没有自动导入旧浏览器 localStorage。

接口字段和迁移映射详见 [接口文档](docs/api/analyst-refactor-api-v1.md) 与 [OpenAPI](docs/api/analyst-refactor-openapi-v1.json)。

数据管理新增接口与操作验收见 [数据管理说明](docs/api/data-management.md)。目录读取当前文件，沿用抓取和上传的替换规则；抓取记录不包含旧文件版本快照。

## 质量检查与版本管理

使用独立分支开发，提交前执行以下检查。推送和拉取请求会触发 GitHub Actions 验证。部署由项目维护者单独执行。

```powershell
cd frontend
npm ci
npm run format:check
npm run java:check
npm run lint
npm test
npm run build
cd ../backend
mvn verify
cd ..
python -m pip install ruff==0.15.1
ruff check python-worker
ruff format --check python-worker/services/data_catalog.py python-worker/tests/test_data_catalog.py scripts/worker.py
.\python-worker\.venv\Scripts\python.exe scripts/worker.py test
```

在 frontend 目录运行 `npm run format` 和 `npm run java:format` 可统一前端及 Java 源文件格式。Python 静态检查覆盖 Worker，格式检查先覆盖行情目录及测试、启动脚本。

修改 Python 依赖时更新 python-worker/pyproject.toml，使用 Python 3.12 和 uv 0.14.0 在仓库根目录重新生成默认环境的锁文件。真实模型依赖单独安装。

```powershell
uv pip compile python-worker/pyproject.toml --python 3.12 --universal --no-header --no-annotate -o python-worker/requirements.lock
```

## 集成验证

- **MySQL** 使用单独测试实例，配置 `MYSQL_INTEGRATION=true`、`MYSQL_TEST_USERNAME`、`MYSQL_TEST_PASSWORD`、`MYSQL_TEST_PORT`（默认 3306）。在 backend 目录运行 `mvn verify`。迁移测试创建随机数据库，完成后删除该库。
- **真实推理** 在 Worker 配置中提供自己的模型地址、模型名称和密钥，运行 `python-worker/.venv/Scripts/python.exe scripts/check_model.py`。脚本通过项目的聊天客户端发送一道算术题并验证输出，会消耗模型配额。不会自动运行多分析师流程。
- **Docker** 在根目录运行 `docker build -t analyst-worker:verify python-worker`，使用 `docker run --rm -p 127.0.0.1:18010:8010 analyst-worker:verify` 启动。GitHub Actions 构建后检查依赖、健康接口和示例股票行情摘要。镜像不随构建发布。
- **并发** 仅在连接全新一次性数据库的本机 Java 服务上使用。先启动 Worker 和 Java 服务并确认样例 000063 存在。运行 `python-worker/.venv/Scripts/python.exe scripts/load_test.py --disposable-port 18841`，端口替换为该测试服务端口。脚本要求会话列表为空，在 8、32、64 并发下每组发送 400 个请求，其中 20% 创建会话，其他查询会话、目录或行情。运行结束会留下 240 条会话用于重启核验。请勿连接业务库。压测不发起模型调用。

### 运行本地 Qwen 多分析师集成测试

此测试仅使用新项目的 Worker、样例数据和本机模型。默认的云端模型仍走工具调用。对于不支持调用工具的服务，显式设置 `ANALYST_LOCAL_EVIDENCE=true` 后，五位分析师直接接收本地数据切片。新闻按自然日截止，财报同时核对报表期和公告日。动量只读目标股票，无对标资产时不能验证联动。无资料的角色标记为不参与判断，路由权重置零，其余权重归一化。

1. 安装项目依赖，准备 Node.js 22 和 Python 3.12。将本机 Qwen2.5-0.5B-Instruct 的 Q4_K_M GGUF 文件放到 `.runtime/llmtest/model.gguf`。模型和依赖不纳入 Git。首次使用 Chroma 可能需要下载默认嵌入模型。
2. 在仓库根目录打开第一个终端，启动仅监听本机的测试适配器。脚本每次请求隔离上下文，单队列执行推理，使用语法约束限定字段格式、权重范围和操作选项。它不提供通用工具调用或流式对话。

```powershell
cd .runtime/llmtest
npm install --no-audit --no-fund node-llama-cpp@3.14.5
node ../../scripts/qwen_server.mjs
```

3. 出现 READY 后，在根目录的第二个终端运行测试。完成后使用 Ctrl+C 停止模型服务。

```powershell
.\python-worker\.venv\Scripts\python.exe scripts/check_qwen_workflow.py
```

脚本在独立目录中创建测试记忆与结果，通过 FastAPI 测试客户端发起 000063 的 2026-11-17 历史分析。验证 5 位分析师、路由、经理、风控、最终决策、下一交易日结果、路由复盘和 3 个角色的复盘。每次是独立单日任务，未达到七日周复盘条件。没有下一交易日数据时不生成复盘。收盘到下一收盘的比较不含交易成本或成交模拟。小模型的文本和权重仅用于流程验证。
