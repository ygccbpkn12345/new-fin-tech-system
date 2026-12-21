# Implementation ledger — docs/superpowers/plans/2026-12-04-analyst-refactor.md

## 2026-12-07 数据分页修复

- 数据目录、抓取记录、数据预览的查询和分页器统一使用 10 条每页。
- 修复预览加载时清空响应、总数临时变为 0，导致分页器跳回第一页的问题；只在打开另一份资料时清空旧预览。
- 实际浏览器验证：第一页 10 条、第二页 10 条且内容不同，末页 8 条，移动端无页面溢出且无运行错误。

## 2026-12-07 MySQL 切换

- 默认数据库改为 MySQL 8.0，H2 改为显式 `h2` profile；测试指定内存 H2，避免连接本机业务库。
- 补充并统一 Flyway Core / MySQL 适配依赖为 9.22.3。私有连接属性从 `.runtime/database.properties` 加载，该目录已被 Git 忽略；应用使用专用账号，管理员密码未写入项目配置。
- 本机已建立 `analyst_refactor` 数据库，字符集 utf8mb4，排序规则 utf8mb4_0900_bin，业务表和 Flyway 表均为 InnoDB。
- 离线迁移复制 43 条资源、19 条幂等记录和 58 条分析事件，逐表核对行数和 SHA-256 内容摘要。原 H2 与迁移前备份的文件摘要一致；保留原文件和备份。
- 22 项隔离 Java 测试通过，额外 1 项真实 MySQL 迁移测试通过（包括中文、emoji、归档、大小写不同的幂等键）；临时校验库已清理。
- 实际 MySQL 服务完成 41 次 HTTP 检查，覆盖 32 个公开操作并验证响应契约；数据目录、预览分页和移动端页面验收通过。
- 重启 Java 后端后，新建的持久化校验会话仍可读取；校验会话已归档。迁移前的 5 条公开分析历史和 2 个会话的 ID、数量保持一致，服务健康为 UP。
- 行情、新闻、财报等 CSV 保持原文件存储，本次迁移对象为 Java 业务记录数据库。

## 2026-12-07 数据管理

- `/data` 改为“数据管理”，保留资料准备操作，增加 CSV 目录、内容预览、日期筛选与分页，以及抓取历史、状态筛选和分项详情。
- 新增 3 个 Java 只读接口和 Python 文件查询能力，OpenAPI 共 32 个操作；目录动态读取当前配置目录，抓取和上传完成后刷新。
- Java 19 项、Python 21 项、前端 2 项测试通过；前端类型检查和生产构建通过。41 次本机 HTTP 检查覆盖全部 32 个操作并校验响应契约。
- 浏览器验收通过：6 类现有资料、20 行预览及翻页、抓取记录页签、390px 移动端无页面溢出、无页面运行错误。
- 抓取输出接入目录使用隔离目录和本地行情加载器验证；未执行外部提供商的实际联网抓取。沿用文件替换行为，未新增旧版本快照。

- User approved implementation from API document; all code must be inside the new folder.
- Execution: native, continuing without additional approval prompts.
- Ruling: isolation is the explicitly requested new `analyst-refactor/` directory, not a new worktree; no commits or branch changes are made.
- Ruling: local file H2 is the runnable default, MySQL remains available through a separate profile without guessing user credentials.
- Ruling: choose a Vite version compatible with installed Node 18 rather than modifying global Node.
- Pre-flight: analysis/data/chat all share ResourceStore and WorkerClient; worker task IDs remain internal, public IDs are Java UUIDs.
- Tasks 1–6: implemented and verified in the new directory; documented external-service limits remain.
- Baseline verification: Java 15 tests passed before adding a dedicated transport regression; Python 9 tests passed; frontend 2 tests and production type-check/build passed.
- Whole-project read-only review completed. Important findings were reproduced with 7 failing Java state/concurrency tests and 4 failing Python tests, then fixed. No original application or backtest code was modified.
- Fixes: unified Java admission for built-in chat tools and aliases; effective credential clearing; conversation read/rename/send locking; startup unknown-state reconciliation; reflection loss state; SSE terminal read order; real source text rather than synthesized defaults; staged CSV/ZIP replacement; configured data-provider token/paths; stored reports independent of stock bootstrap.
- Minor findings (resource-type archival and SSE cursor precedence) were fixed alongside their owning state/stream changes, not deferred.
- Ruling: retain a single local Java instance and H2 as runnable default; MySQL and real-model/provider checks are separate. Cost if wrong: deployment needs additional configuration and verification, clearly documented in README.
- Ruling: execution memory may be unrecoverable after Python restart; mark UNKNOWN/INTERRUPTED instead of replaying side effects. Cost if wrong: affected tasks need manual investigation, not automatic retry.
- Live integration exposed Uvicorn rejecting JDK h2c POST upgrades. Dedicated transport test failed before forcing HTTP/1.1; rerunning suite and all-operation smoke next.

## 2026-12-05 completion checkpoint

- Java: 17 tests, 0 failures/errors. Includes real HTTP transport, task/report identity, state-loss recovery, concurrent rename/read, SSE commit race, archival type and JSON stream-error regressions.
- Python: 9 boundary tests, all passed. Covers environment credential disabling, malformed CSV, ZIP traversal/empty memory protection, central tool admission and configured Tushare token.
- Frontend: 2 behavior tests passed; TypeScript and production build passed.
- Packaging: executable `backend/target/analyst-api-1.0.0-SNAPSHOT-exec.jar` built successfully. Classifier avoids renaming a potentially open Windows jar; start script now uses this executable artifact.
- Live contract smoke: 38 HTTP checks, all 29 operations exercised and their response schemas validated. External fetch only used failure/query paths; no provider call or real-model charge.
- Browser: six routes checked with headless Chrome; actual demo analysis completed; no page errors; mobile viewport does not overflow; saved report loads when stock-list API is unavailable.
- Original tracked files: no modifications; all implementation stays in `analyst-refactor/`.
- Remaining limits: MySQL profile, live external providers, real-model workflow and cross-version Chroma semantic compatibility were not verified. UNKNOWN execution states deliberately require manual investigation; no cancel/unlock endpoint was added beyond the approved contract.

- Forced restart: reproduced loss of a just-acknowledged H2 commit, added a failing child-JVM crash test, then set default WRITE_DELAY=0. Full 17-test package succeeded; a live accepted analysis survived immediate forced Java termination, resumed with the same public ID, and retained its completed report after restart.
