# 智能分析平台重构 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** 在新目录内交付可启动的 Vue + Java 智能分析平台，覆盖已批准的 29 个接口，保持旧项目及回测平台不变。

**Architecture:** Vue 只访问 Java。Java 管理公开资源、持久化、幂等、任务生命周期与报告；新目录内复制的 Python worker 保留模型和工具执行，增加内部探测，避免修改旧平台。Java 使用 MyBatis、Flyway；本地文件 H2 即开即用，MySQL 由独立配置启用。

**Tech Stack:** Java 17、Spring Boot、MyBatis、Flyway、H2/MySQL；Vue 3、TypeScript、Vite、Element Plus、ECharts；Python FastAPI。

**Spec:** `../../../api/analyst-refactor-api-v1.md`、`../../../api/analyst-refactor-openapi-v1.json`（实施时复制到本项目 docs/api）。

## Global Constraints

- 全部新增/修改仅限 `analyst-refactor/`；原智能分析与回测平台不动。
- 新 Java 8080、Vue 5176、复制后的 Python 8010，均仅监听本机且可配置。
- 接口前缀 `/api/v1`；遵守 UTC 时间、上海业务日、响应包裹、204 空体、camelCase 和六位代码。
- 所有状态持久化；跨服务不宣称 exactly-once。UNKNOWN 不自动重发。
- 模型凭据不复制、不打印、不进入分析请求；首次启动演示模式，不假称真实分析。
- 不提交/推送仓库、不更改现有数据库与全局开发环境。

## Review Focus

- 并发或重复分析/聊天不能重复发起模型调用。
- Worker 重启时历史可读，但丢失运行任务和会话必须明确提示。
- 数据更新与分析/反思输入不能竞争，失败上传不能破坏旧文件。
- SSE 恢复、完成事件与报告事务提交顺序一致。
- 归档、秘钥清除与固定指标映射不误导前端。

## 文件与接口分工

- `backend/.../common/`：错误、响应、输入校验、JSON 辅助。
- `backend/.../store/`：MyBatis 资源、幂等、事件持久化。
- `backend/.../worker/`：HTTP 适配与故障分类。
- `backend/.../analysis/`：任务、主报告、反思、事件流。
- `backend/.../chat/`：会话与消息。
- `backend/.../data/`：股票、资料抓取、上传协调。
- `backend/.../config/`：工具和设置代理。
- `python-worker/`：独立复制的原分析源码及适配。
- `frontend/src/`：类型化客户端、工作台、历史、聊天、数据、工具、配置。
- `scripts/`：初始化、启动、测试与联调。

## Task 1: 基础持久化与请求契约

Consumes: OpenAPI。
Produces: `ResourceStore`（JSON 资源/事件/幂等）、`WorkerClient`、统一错误响应。

- [x] 建立 Maven 与 Flyway 配置、H2 本地和 MySQL 可选配置。
- [x] 先写测试：健康与校验、幂等冲突和持久化；运行确认失败。
- [x] 实现基础模块，验证数据库重启记录保留。
- [x] `mvn test` 通过。

## Task 2: 新目录内 Python worker

Consumes: 已有 Python 分析源码；不修改原目录。
Produces: 兼容原 `/api` 与新增 `/internal/health`、任务、会话探测、文件校验和明确凭据清除。

- [x] 复制受版本管理的应用源码与小型示例，不复制环境、密钥、模型和运行缓存。
- [x] 针对会话丢失、输入保护、ZIP 结构与凭据清除写失败测试。
- [x] 实现新 worker 的适配，运行针对性测试。

## Task 3: 分析和资料业务

Consumes: ResourceStore、WorkerClient。
Produces: 股票、抓取、上传、分析、历史、报告、反思与 SSE。

- [x] 用测试 HTTP worker 驱动失败测试：幂等、丢失任务、报告落库后完成、游标校验、输入竞争。
- [x] 实现后台同步和状态恢复；报告字段严格规范化，不转发固定指标。
- [x] 实现持久化事件重放和异步资料任务。
- [x] 运行 Java 集成测试及对应 OpenAPI 响应校验。

## Task 4: 聊天、工具与配置

Consumes: 分析任务认领接口、ResourceStore、WorkerClient。
Produces: 全部剩余 v1 操作。

- [x] 先写会话串行、消息幂等、旧 worker 丢失、工具 ID 映射与密钥脱敏测试。
- [x] 实现会话历史、增量消息、工具和配置适配。
- [x] 运行 Java 与 Python 测试。

## Task 5: Vue 页面与运行脚本

Consumes: 全部公开 Java API。
Produces: 独立前端、类型客户端、可复现启动方式。

- [x] 先测试客户端错误/204、历史增量合并和模式标识。
- [x] 实现分析工作台、历史、聊天、资料、工具、配置页面。
- [x] 类型检查、前端测试与生产构建通过。
- [x] 提供复制文档、README、配置示例与 PowerShell 启动脚本。

## Task 6: 联调与复核

- [x] 启动新 Python + Java，完成示例分析、历史、SSE、聊天、配置与故障恢复联调。
- [x] 用 OpenAPI schema 校验实际 HTTP 响应；核对全部 29 条路由。
- [x] 新上下文只读复核后修正重要问题并跑全套检查。
- [x] 记录环境限制和真实模型未验证的范围，提供新项目路径与启动说明。
