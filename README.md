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

本机已配置独立 MySQL 和运行依赖后，双击根目录的 `start.cmd` 即可启动并打开首页。使用 `.\start.cmd -NoBrowser` 可跳过打开浏览器。脚本复用健康服务，后台日志见 `.runtime/start-*.out` 和 `.runtime/start-*.err`。默认沿用 Worker 的模型开关，未设置时为模拟分析。

如需分别启动，从本目录打开三个 PowerShell 终端，各运行一条：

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

默认使用 **MySQL 8.0**，数据库名 `new_fin_tech_system`；启动时 Flyway 自动建表，业务读写由 MyBatis 执行。业务记录、分析报告、聊天和抓取历史保存在 MySQL，行情中心的股票信息和历史日线也保存在 MySQL。分析工作台可直接读取 MySQL 日线。可选的本地 CSV 以及新闻、财报、行业资料仍保存在 Python 数据目录。

本机若已配置独立实例，`scripts/start.ps1 -Service backend` 会检查 `.runtime/mysql-app.ini` 和私有连接配置，必要时在 127.0.0.1:19307 启动本机 MySQL。该实例的数据保存在 `.runtime/mysql-app/`，请保留此目录及私有配置。未配置独立实例时使用下方常规 3306 配置。

先创建专用数据库，使用区分大小写的排序规则，避免不同幂等键被视为同一个键：

```sql
CREATE DATABASE new_fin_tech_system CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_bin;
```

为该数据库创建仅限本机使用的专用账号 `fintech_app`，仅授予新库的建表、索引和业务读写权限。将 `backend/database.properties.example` 复制到 `.runtime/database.properties`，填写实际账号、密码；这个私有文件已经被 Git 忽略，启动脚本会通过 MySQL 配置加载它。也可以在 **Java 终端**使用环境变量：

```powershell
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/new_fin_tech_system?useUnicode=true&characterEncoding=utf8&connectionTimeZone=UTC'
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


## 沪深北 A 股行情中心

行情中心从新浪财经获取 A 股名单和不复权日 K 线，成交量单位为股。巨潮资讯提供拼音简称，全拼由 pypinyin 生成。首次每只股票最多加载近 250 个交易日，之后保留历史并增量写入。停牌或未成交时显示最近可用日期。公开数据源可能延迟或限流，本功能不提供盘中实时报价。

按上文安装 python-worker/.venv 依赖，从 backend 目录启动 mysql 配置的后端。同步程序仅允许本机 new_fin_tech_system 库。可通过 market.worker-dir 和 market.python 指定路径。启动一分钟后检查缺失数据，每隔 24 小时检查一次，周一到周五北京时间 17:10、20:10、22:10 也会检查。market.sync.enabled=false 可关闭同步。后端停机时不会触发任务。

通过上证指数日线确认已结束的交易日。名单异常时保留原名单，个股失败时保留已有数据并在后续任务重试。查看 market_sync 的任务状态及 market_stock.sync_error 定位异常。MySQL 命名锁避免并发同步，按代码和日期唯一写入，并复查上次末条日线。

- `GET /api/v1/market/stocks?keyword=zxtx&page=1&size=10` 支持代码、中文名称、拼音全拼和首字母。
- `GET /api/v1/market/stocks/000063/bars?page=1&size=250` 分页读取个股日线。

## 分析工作台使用本机 Qwen 和 MySQL

使用上文的本机 GGUF、Node.js 22 和 Python 真实模型依赖。先启动独立 MySQL 和 Java 后端。Worker 读取项目根目录下的 `.runtime/database.properties`，仅支持 `jdbc:mysql://127.0.0.1:19307/new_fin_tech_system`。本地配置和模型不提交到 Git。

在第一个 PowerShell 终端启动模型，等待 READY。使用 CPU 时省略 QWEN_GPU 和 Vulkan 包安装命令。

```powershell
Set-Location .runtime/llmtest
npm install --no-save @node-llama-cpp/win-x64-vulkan@3.14.5
$env:QWEN_GPU='vulkan'
$env:QWEN_PORT='18910'
node ../../scripts/qwen_server.mjs
```

在第二个终端从仓库根目录启动 Worker，确保 8010 未被其他 Worker 占用。模型和 Worker 的 QWEN_PORT 必须相同，省略时均为 18909。

```powershell
$env:QWEN_PORT='18910'
.\scripts\start.ps1 worker -Qwen
```

打开 /analysis，选择 MySQL 日线，搜索股票并选择交易日。也可向 POST /api/v1/analyses 传入 `dataSource=mysql`。本地模型配置文件为 `.runtime/qwen-settings.json`，已保存的系统设置会覆盖默认值。未开启 -Qwen 时保留原有启动方式。

- 校验股票代码和当日行情后，按任务取截至当日的最多 39 根日线。图表展示最近 30 根，市场和动量分析使用最近 5 根。缺少行情时拒绝任务，不回退到样例 CSV。
- 新闻、行业及基本面使用截止日已可见的本地资料，缺资料时权重归零。价格、成交量、动量和可核对的财务数字由程序计算或提取。本地 Qwen 在量价与动量两类依据中选择主要依据，程序引用对应数值。风控和角色复盘由模型在量价波动、数据覆盖、仓位风险中选择核查项，说明文字由系统按实际数据生成。无法校验的计划按观望处理并注明原因。模型输出的建议和置信度只用于研究演示。
- 主报告完成后才查询下一有行情日的收盘价，按未复权收盘价变化复盘。没有下一条日线时不生成复盘。复盘记忆按日期及任务隔离，避免重复历史分析读取未来结果。

## 公司研究

从左侧「公司研究」或行情详情页进入。访问 `/company/000001` 可直接查看个股。支持股票代码、简称、拼音或首字母搜索，同一细分行业的公司可以互相跳转。行情为新浪财经不复权日线，主营业务、公司概况、股东与管理层基本字段、行业分类来自东方财富数据中心 `RPT_F10_ORG_BASICINFO`。东方财富三级行业和数据源提供的证监会分类分别展示。页面展示最新档案，不代表历史交易日当时可见的信息。

- MySQL 模式下由 Flyway V3 创建 `company_profile` 和 `company_sync`。档案以证券代码关联 `market_stock`，主营业务、行业各级、地区和日期分列存储，其余扩展字段存入 details JSON 文本。注册资本按源数据以万为单位并保留币种。没有独立来源的字段不做推断。
- 后端运行且 `market.sync.enabled` 未关闭时，启动 90 秒后检查并每 24 小时复查。默认每天北京时间 17:40、20:40、22:40 检查，使用 `company.sync.cron` 调整。依赖同一 Python 虚拟环境和独立本机数据库配置。若首次启动尚无股票名单，则等待行情同步后下一次检查。
- 上游没有可靠的逐公司变更时间，按沪深北在市名单分批查询，每批 60 只，逐条比较内容摘要，仅新增和变更档案写库。当天已成功且名单未变、无缺档时跳过。MySQL 命名锁防止并发重复执行。失败记录保留原档案，下一次检查重新核对。停用证券不在详情及同行中展示。公开数据可能延迟、缺项或限流。
- `GET /api/v1/companies/{code}` 返回 profile、同一细分行业按代码排序的最多六家 peers、最近同步状态 sync。不存在的档案返回 404。查找证券复用 `GET /api/v1/market/stocks?keyword=payh`。
- `GET /api/v1/companies/sync` 提供最近一轮处理数、新增或变更数、失败数和起止时间。未同步过时没有任务记录。排查缺失可查看 company_sync.failed_codes。档案变更时间是本地写库时间，与上游披露日期不同。

## 财务中心（第三阶段）

启动项目并同步股票清单后，打开 [财务中心](http://127.0.0.1:5176/finance/000001)。支持按代码、名称或拼音切换公司，也可从公司研究页进入。同行分组依赖公司资料中的细分行业。

- 数据来自东方财富 F10，范围为本地活跃沪深北 A 股，自 2021 年一季度起。分别处理通用、银行、保险和证券模板。Flyway V4 在独立 MySQL 库中创建 `financial_report` 和 `finance_sync`，按股票和报告期保存三表非空字段、指标、披露及修订日期。只保留最近获取的版本，不能还原历史时点的可见信息。
- 默认随 `market.sync.enabled` 启用。后端启动约 120 秒后检查，此后每隔 24 小时检查，北京时间每天 19:15 和 22:15 另行触发。可通过 `finance.sync.delay-ms` 和 `finance.sync.cron` 调整。无新增公司时，同一小时成功过即跳过。请保持后端运行，允许 Python 访问数据源。
- 首次及每隔 30 天全量核对。平时从上次成功任务的开始日期往前再覆盖两天，按源端更新日期筛选公司，补入新股，重算受影响公司的历史指标。按内容摘要去重，每批最多 20 家。若源端缺失已有报表则保留旧数据并记录失败，下一轮继续从上次成功点检查。首次获取时允许个别报告期缺表，缺项不填零。
- 读接口为 `GET /api/v1/financials/{code}`（历期指标）、`GET /api/v1/financials/{code}/{yyyy-MM-dd}`（三表与同行）和 `GET /api/v1/financials/sync`（最近任务）。任务失败时检查 `finance_sync.failed_codes` 及后端日志。

利润和现金流为年初至报告期末累计值，资产负债表取期末值。趋势只对照历年同期，同行限定相同细分行业、报告期、报表类型和币种。同比以去年同期绝对值为分母。ROE 用归母净利润除以年初和期末归母权益的均值，ROA 用净利润除以年初和期末总资产的均值，两者均不年化。ROE 与披露的加权平均口径可能不同。毛利率、流动比率、净现比仅用于通用模板。缺少必要字段或分母为零时不计算。

## 公告中心（第四阶段）

启动后打开 [公告中心](http://127.0.0.1:5176/announcements)。公司研究页可跳到单家公司，财务中心可直接查该公司的定期报告。按标题、代码、名称、拼音、公告日期和分类检索，每页 20 条。定期报告参考巨潮分类和标题，包含摘要、修订版和外文版。重大事项通过标题关键词筛选并购、风险、股权、经营、业绩及分红融资公告，可能漏标或误标，不代表交易所认定。

- 依赖第一阶段的活跃股票清单，使用巨潮资讯沪深北公开公告。首次同步近 7 天全部公告，并按披露窗口导入年报（1–6 月）、一季报（3–5 月）、半年报（7–9 月）、三季报（9–11 月）。初始窗口不覆盖全部历史，未匹配到公告的股票再查近 90 天。
- 沿用 market.sync.enabled 开关。启动约 180 秒后及之后每隔 24 小时检查，另在北京时间每天 08:35、12:35、18:35、22:35 运行，可配置 announcement.sync.delay-ms 与 announcement.sync.cron。按上次成功日期回看两天，停机后分段补采。按日期拆分大查询，单日超出分页上限再按公司分组，核对页长与唯一记录数。失败不推进成功日期。
- Flyway V5 创建 announcement（按股票和公告编号去重）、announcement_sync（进度及成功日期）、announcement_pdf（原文缓存）。点击标题通过后端读取 PDF，首次联网获取并检查文件头、结束标记与大小后将二进制写入 MySQL。单份上限 32 MiB，超限或缓存失败可点击“巨潮原文”直达来源。直达链接不经过缓存，需联网。已缓存文件按来源路径复用，请关注磁盘容量。
- 查询接口为 `GET /api/v1/announcements?q=000001&category=定期报告&page=1`，支持 major、start、end。原文接口为 `GET /api/v1/announcements/{id}/pdf`。采集或访问权限受源站可用性及使用条款约束。

## 新闻与政策（第五阶段）

打开 [新闻与政策](http://127.0.0.1:5176/news)，按关键词、股票代码、类别、行业和日期查找。点击标题查看来源原文，点击公司标签进入档案。公司研究和对话中也提供新闻入口。公司页入口同时展示该公司及其一级行业的相关条目，按代码搜索可缩小到直接关联。

- 使用新浪财经滚动新闻、新浪科技、中国政府网最新政策及国家发改委通知与规范性文件。保存公开标题、可用摘要、发布时间、来源和原文地址，政策日期精确到天。数据范围受来源列表限制，不能保证完整历史。请遵守各来源的使用条款。
- 首次尝试获取新浪财经 60 页、科技 12 页，每页最多 50 条，中国政府网当前列表及国家发改委两个栏目各 3 页。后续新浪按上次成功发布时间回看两小时，每 40 页按时间重新分页。单轮上限 400 页，超过上限会记录失败。政策按列表核对。每个来源独立提交，失败保留上次成功时间，页面展示各来源状态。
- 与行情任务共用 market.sync.enabled。后端启动约 90 秒后执行，此后每隔 15 分钟检查，可调整 news.sync.delay-ms 与 news.sync.interval-ms。依赖活跃股票清单和公司行业资料，配置及数据库与公告模块相同。V6 创建 news_item、news_link 和 news_sync。
- 按原文地址和同日规范化标题去重，保留首次入库的版本。不同标题报道同一事件时可能同时显示。入库时匹配股票简称、六位代码、公司所属行业及行业词表，可能漏标或误标。行业标签仅表示相关背景。
- 查询接口为 GET /api/v1/news，支持 q、code、sector、kind、start、end、page，每页 20 条。时间为北京时间。
- 对话可问“宁德时代最近有哪些新闻和政策”“医药行业政策”。模型使用标题、日期和来源，未读取链接正文。多分析师按分析日结束时点筛选，新闻回看 14 天、政策回看 180 天，区分直接关联与同行业背景。使用的是当前行业分类，历史资料覆盖范围受本地入库进度限制。

## 第六阶段 · 产业链研究

启动项目后打开 [中来股份供销图谱](http://127.0.0.1:5176/chain/300393) 或 [宁德时代的上游](http://127.0.0.1:5176/chain/300750)。可按名称、代码、拼音、行业或交易对手搜索，切换年报年度和供销方向。点击节点查看披露方、排名、比例、年报表格及巨潮 PDF。已匹配的上市公司可以切换为图谱中心。资讯默认跟随中心公司，选中节点后按对应股票或未上市企业名称检索。关联资讯只提供背景，不能证明交易关系。

- 数据来自本库巨潮资讯年度报告目录与新浪财经年报表格，按股票代码、年度和公告日匹配。仅收录能识别的前五大客户和供应商，按企业全名或简称唯一匹配股票。未匹配到代码的具名对手保留原名。匿名、非标准表格、冲突排名或来源缺失均可能造成空白。图谱仅展示已披露的直接关系，历史交易不保证持续。
- V7 迁移在独立 MySQL 库 new_fin_tech_system 中建立 chain_report、chain_edge 和 chain_sync。启用 market.sync.enabled 后，启动约 210 秒执行首批，任务结束一小时后再执行，可用 chain.sync.delay-ms 和 chain.sync.interval-ms 调整。每批最多 40 份，按公告编号跳过已处理版本，优先补录新报告。首次失败至少间隔一天再排队，修订版抓取失败时保留旧数据。运行记录可查 chain_sync，REVIEW 表示排名冲突待核实。首次入库需多批次，覆盖范围取决于已同步的公告与可解析原文。
- 智能对话可问“宁德时代的上游供应商有哪些”或“中来股份2025年的主要客户有哪些”。行业分析师按分析截止日引用已公开的年报，每个方向最多五条。反向查询保留原披露方的分母，例如供应商销售给某客户的比例无法推算该客户的采购比例。
