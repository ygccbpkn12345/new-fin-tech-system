# 智能分析平台重构接口文档 v1

日期：2026-12-04。状态：**v1 接口契约；对应实现位于本目录，具体验证范围见 README 和 docs/progress.md**。本文以实际 Python 路由和前端调用为依据，设计 Vue + Java 的新接口。

配套文件：`analyst-refactor-openapi-v1.json`（OpenAPI 3.1）。可导入支持 OpenAPI 3.1 的 Apifox/Swagger 工具。所有股票、日期、UUID、报告文本和数值仅为协议示例，不表示实际行情、可用日期或分析结果。

2026-12-07 新增数据目录、数据内容预览、抓取历史三个查询接口，详见 [数据管理](data-management.md)，已同步到配套 OpenAPI。

## 1. 范围与责任

| 服务 | 本轮职责 |
| --- | --- |
| Vue前端 | 调用Java公开接口，展示聊天、分析、资料、历史与配置 |
| Java后端 | 对外ID、校验、任务记录、幂等、消息历史、报告快照与事件持久化 |
| Python分析服务 | 保留模型、工具、工作流、资料处理、运行配置和算法注册的执行能力 |
| 回测平台 | 完全保持原样，不修改代码、接口、数据结构与启动端口 |

新基础地址拟定为 `http://127.0.0.1:8080/api/v1`；Python现有 `http://127.0.0.1:8000/api` 由Java内部访问。旧React调用迁移期间可保留；本文新路径目前不可当作已部署接口调用。

不定义虚拟账户、持仓、订单、成交、策略自动交易接口。FinPortfolio的8001 API、5174页面、训练、实验和回测接口不在本次范围。智能分析已有的两个 `/api/analyze/{task_id}/entry-validation` 联动接口保留原状，不增加v1映射，也不作为本轮验收前提。

本地单用户版本默认只监听本机；OpenAPI的 `security: []` 表示当前方案不包含登录接口，不是公网鉴权设计。

## 2. 全局约定

### 2.1 请求、类型与时间

- UTF-8；普通请求 `Content-Type: application/json`，上传用multipart。
- camelCase字段。请求对象拒绝未声明字段；模块增量、工具result.data、可视化series是明确可扩展部分。
- 股票代码为六位字符串，保留前导零。Java先校验再传Python，不依赖旧normalize_symbol防止非法值。
- 日期 `YYYY-MM-DD`，业务日按Asia/Shanghai解释；时间RFC3339，统一返回UTC。
- positionRatio/weight/confidence的0.2表示20%；changePercent的2.5表示2.5%。confidence不是胜率。
- 缺失用null，不能用0、--、固定值或随机值伪装真实结果。字段字典中标记必填的可空字段仍须返回键和值null。
- 分页page从1开始；size默认20，范围1～100。空列表正常200，返回items/page/size/total。

### 2.2 普通响应

成功：

```json
{"code":"OK","message":"成功","data":{},"requestId":"req-example-001","timestamp":"2026-12-04T03:00:00Z"}
```

失败：

```json
{"code":"DATA_NOT_READY","message":"资料尚未准备完整","data":null,"requestId":"req-example-001","timestamp":"2026-12-04T03:00:00Z","errors":[{"field":"stockCode","message":"缺少新闻和财报资料"}]}
```

HTTP状态表示请求结果，code表示具体业务原因；不能统一HTTP200隐藏错误。HTTP204无响应体，前端不要调用response.json()；SSE成功是事件流，不用上述JSON包裹。

### 2.3 幂等、重复请求与超时

分析创建、抓取和上传必须带Idempotency-Key（1～64字符），键域为接口操作+本地用户。同键同规范化请求返回首次资源、保持首次成功状态；异参409 IDEMPOTENCY_CONFLICT。上传摘要包含表单字段和文件哈希。数据源省略时，将首次解析的数据源和配置版本存入记录；重放不重新解析新配置。

Java在外部副作用前先保存占位记录，使用数据库唯一键处理并发。分析SUBMITTING请求重放返回同一资源。聊天按conversationId+clientMessageId去重，不另要求Idempotency-Key。

跨Java/Python/文件系统不是分布式事务；超时无法确认Python是否接收时标记UNKNOWN/CHAT_TURN_UNKNOWN，不自动重复调用，不承诺exactly-once。客户端不能因为HTTP超时就换幂等键立即重试。已知原执行尚未发生时可修正后重提；结果不明先核查状态。

## 3. 生命周期

### 3.1 主分析

SUBMITTING → RUNNING → COMPLETED/FAILED；提交结果不明为UNKNOWN；已确认Python内存任务丢失为INTERRUPTED。COMPLETED必须晚于Java报告快照成功提交，resultAvailable才能为true。Python现有running/completed/failed不等于Java已有这些新增能力。

删除历史不是取消运行；本版不提供取消分析接口。Java保存外部taskId不代表Python重启后能恢复执行。报告快照已存则仍可读，运行中丢失必须明确中断。

### 3.2 反思

PENDING → RUNNING → COMPLETED/FAILED；无适用事后结果为NOT_APPLICABLE；状态不明或执行丢失为UNKNOWN/INTERRUPTED。主分析完成后，反思可以继续运行；Vue分开查询。

主分析尚未完成，反思返回PENDING；主分析失败/中断时Java补齐NOT_APPLICABLE及原因，避免永久等待。当天没有事后结果，不启动反思。反思失败不回滚主报告。

### 3.3 会话与历史

历史读取Java数据库，旧localStorage不会自动导入。消息可恢复不代表Python的待补参数、确认和工具执行状态可恢复。Python会话过期或重启后RUNTIME_LOST，canContinue=false；保留历史，提示新建会话，不静默替换上下文。

## 4. 接口总览

P0=首批分析链路；P1=历史、聊天、配置、抓取；P2=上传、工具管理、历史维护。优先级不是已实现状态。


| 方法 | 路径（省略/api/v1） | 功能 | 优先级 |
| --- | --- | --- | --- |
| GET | `/health` | 依赖健康检查 | P0 |
| GET | `/stocks` | 查询已有股票 | P0 |
| GET | `/stocks/{stockCode}/data-status` | 查询资料状态 | P0 |
| GET | `/stocks/{stockCode}/available-dates` | 查询可分析日期 | P0 |
| POST | `/data/uploads` | 上传分析资料 | P2 |
| POST | `/data/fetch-jobs` | 创建资料抓取任务 | P1 |
| GET | `/data/fetch-jobs/{jobId}` | 查询抓取任务 | P1 |
| POST | `/analyses` | 创建分析任务 | P0 |
| GET | `/analyses` | 分页查询分析历史 | P1 |
| GET | `/analyses/{analysisId}` | 查询任务与已完成模块 | P0 |
| GET | `/analyses/{analysisId}/result` | 读取主分析报告 | P0 |
| GET | `/analyses/{analysisId}/events` | 订阅分析SSE | P1 |
| GET | `/analyses/{analysisId}/reflection` | 查询反思状态与内容 | P1 |
| DELETE | `/analyses/{analysisId}` | 删除历史展示记录 | P2 |
| POST | `/conversations` | 创建聊天会话 | P1 |
| GET | `/conversations` | 分页查询会话 | P1 |
| GET | `/conversations/{conversationId}` | 查询会话与编排状态 | P1 |
| PATCH | `/conversations/{conversationId}` | 修改会话标题 | P2 |
| DELETE | `/conversations/{conversationId}` | 删除会话 | P2 |
| GET | `/conversations/{conversationId}/messages` | 分页查询消息历史 | P1 |
| POST | `/conversations/{conversationId}/messages` | 发送消息并取得本轮结果 | P1 |
| GET | `/algorithms` | 查询聊天工具注册表 | P2 |
| GET | `/algorithms/local-tools` | 查询可信本地实现 | P2 |
| GET | `/algorithms/{name}` | 查询工具定义 | P2 |
| POST | `/algorithms` | 注册聊天工具 | P2 |
| PUT | `/algorithms/{name}` | 完整替换工具定义 | P2 |
| DELETE | `/algorithms/{name}` | 删除工具登记 | P2 |
| GET | `/settings` | 读取脱敏配置 | P1 |
| PATCH | `/settings` | 局部更新运行配置 | P1 |

## 5. 逐接口定义


### 5.1 依赖健康检查

`GET /api/v1/health`

Java正常但Python/数据库不可达返回200和DEGRADED；不包含连接串和凭据。

迁移来源：GET /api/health；新增Java依赖状态。优先级：P0。


成功：HTTP200；统一响应data为`Health`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "status": "UP",
    "service": "analyst-api",
    "version": "1.0.0",
    "dependencies": [
      {
        "name": "database",
        "status": "UP",
        "message": null
      },
      {
        "name": "analysisWorker",
        "status": "UP",
        "message": null
      }
    ]
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500；业务码见第8节。


### 5.2 查询已有股票

`GET /api/v1/stocks`

仅查询已准备本地资料的股票，不是全市场证券搜索。keyword按代码/名称包含匹配；推荐优先、代码升序。

迁移来源：GET /api/symbols；Java搜索与分页。优先级：P0。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| page | query | 否 | integer | 最小 1；默认 1 |
| size | query | 否 | integer | 最小 1；最大 100；默认 20 |
| keyword | query | 否 | string | 最长 100 |
| available | query | 否 | boolean |  |

成功：HTTP200；统一响应data为`StockPage`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "items": [
      {
        "stockCode": "000063",
        "stockName": "中兴通讯",
        "hasTechnicalData": true,
        "hasNewsData": true,
        "hasFundamentalData": true,
        "hasResultData": true,
        "hasTrainMemory": false,
        "hasTestMemory": true,
        "available": true,
        "recommended": true,
        "missing": [],
        "message": "协议示例：文件级检查通过，仍需核对日期与资料质量"
      }
    ],
    "page": 1,
    "size": 20,
    "total": 1
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500, 502, 503, 504；业务码见第8节。


### 5.3 查询资料状态

`GET /api/v1/stocks/{stockCode}/data-status`

合法代码但资料不存在返回200和available=false，不是服务器故障。

迁移来源：GET /api/symbols/{symbol}/data-status。优先级：P0。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| stockCode | path | 是 | string | 格式 ^\d{6}$ |

成功：HTTP200；统一响应data为`StockDataStatus`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "stockCode": "000063",
    "stockName": "中兴通讯",
    "hasTechnicalData": true,
    "hasNewsData": true,
    "hasFundamentalData": true,
    "hasResultData": true,
    "hasTrainMemory": false,
    "hasTestMemory": true,
    "available": true,
    "recommended": true,
    "missing": [],
    "message": "协议示例：文件级检查通过，仍需核对日期与资料质量"
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500, 502, 503, 504；业务码见第8节。


### 5.4 查询可分析日期

`GET /api/v1/stocks/{stockCode}/available-dates`

技术数据与result日期交集，升序；缺基础文件422 DATA_NOT_READY，交集为空返回200空数组。

迁移来源：GET /api/symbols/{symbol}/available-dates；旧缺文件404映射422。优先级：P0。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| stockCode | path | 是 | string | 格式 ^\d{6}$ |

成功：HTTP200；统一响应data为`AvailableDates`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "stockCode": "000063",
    "stockName": "中兴通讯",
    "dates": [
      "2025-11-27",
      "2025-11-28"
    ],
    "count": 2
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500, 502, 503, 504；业务码见第8节。


### 5.5 上传分析资料

`POST /api/v1/data/uploads`

multipart/form-data。单文件20MiB；CSV按类型校验必需列；ZIP只用于记忆库，解压总量200MiB并校验结构。成功返回资料状态，不返回服务器绝对路径。

迁移来源：POST /api/data/upload；stockCode→symbol。优先级：P2。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| Idempotency-Key | header | 是 | string | 创建幂等键；同键异参409；最短 1；最长 64 |

请求体：`UploadRequest`，详细字段见第10节。

Content-Type：`multipart/form-data`。

成功：HTTP201；统一响应data为`UploadReceipt`。

失败HTTP：400, 409, 413, 415, 422, 500, 502, 503, 504；业务码见第8节。


### 5.6 创建资料抓取任务

`POST /api/v1/data/fetch-jobs`

Java新增异步记录，202表示已接收。开始日期≤结束日期≤上海当天；不从本请求接收凭据。抓取会更新本地资料，页面应明确提示。

迁移来源：POST /api/data/fetch；Java异步包装。优先级：P1。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| Idempotency-Key | header | 是 | string | 创建幂等键；同键异参409；最短 1；最长 64 |

请求体：`FetchCreate`，详细字段见第10节。

Content-Type：`application/json`。

请求示例：

```json
{
  "stockCode": "000063",
  "startDate": "2025-11-01",
  "endDate": "2025-11-28",
  "dataSource": "baostock"
}
```

成功：HTTP202；统一响应data为`FetchJob`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "jobId": "33333333-3333-4333-8333-333333333333",
    "stockCode": "000063",
    "dataSource": "baostock",
    "startDate": "2025-11-01",
    "endDate": "2025-11-28",
    "status": "RUNNING",
    "result": null,
    "errorCode": null,
    "errorMessage": null,
    "createdAt": "2026-12-04T03:00:00Z",
    "updatedAt": "2026-12-04T03:00:00Z"
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 409, 422, 500, 503；业务码见第8节。


### 5.7 查询抓取任务

`GET /api/v1/data/fetch-jobs/{jobId}`

建议2秒轮询；终态停止。成功仍须检查dataStatus，tushare路径不一定补齐新闻和财报。

迁移来源：Java新增，无直接旧接口。优先级：P1。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| jobId | path | 是 | string (uuid) |  |

成功：HTTP200；统一响应data为`FetchJob`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "jobId": "33333333-3333-4333-8333-333333333333",
    "stockCode": "000063",
    "dataSource": "baostock",
    "startDate": "2025-11-01",
    "endDate": "2025-11-28",
    "status": "RUNNING",
    "result": null,
    "errorCode": null,
    "errorMessage": null,
    "createdAt": "2026-12-04T03:00:00Z",
    "updatedAt": "2026-12-04T03:00:00Z"
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 404, 422, 500；业务码见第8节。


### 5.8 创建分析任务

`POST /api/v1/analyses`

先校验本地资料和日期，省略dataSource取配置；不接收每请求密钥或服务器路径。模型模式以实际结果为准。同键同参返回首次资源；同股票同日期不同键已有运行任务时409 ANALYSIS_ALREADY_RUNNING。

迁移来源：POST /api/analyze/start；Java任务记录、幂等和公开ID。优先级：P0。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| Idempotency-Key | header | 是 | string | 创建幂等键；同键异参409；最短 1；最长 64 |

请求体：`AnalysisCreate`，详细字段见第10节。

Content-Type：`application/json`。

请求示例：

```json
{
  "stockCode": "000063",
  "analysisDate": "2025-11-28",
  "dataSource": "local_file"
}
```

成功：HTTP202；统一响应data为`AnalysisTask`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "analysisId": "11111111-1111-4111-8111-111111111111",
    "stockCode": "000063",
    "stockName": "中兴通讯",
    "analysisDate": "2025-11-28",
    "dataSource": "local_file",
    "analysisMode": "unknown",
    "status": "RUNNING",
    "progress": 0,
    "currentNode": "init",
    "currentStep": 0,
    "modules": [],
    "reflectionStatus": "PENDING",
    "resultAvailable": false,
    "errorCode": null,
    "errorMessage": null,
    "createdAt": "2026-12-04T03:00:00Z",
    "updatedAt": "2026-12-04T03:00:00Z"
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 409, 422, 500, 503；业务码见第8节。


### 5.9 分页查询分析历史

`GET /api/v1/analyses`

查询Java持久化记录，createdAt降序、analysisId升序。keyword匹配代码/名称，日期筛选包含两端，不自动导入浏览器历史。

迁移来源：Java新增，无直接旧接口。优先级：P1。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| page | query | 否 | integer | 最小 1；默认 1 |
| size | query | 否 | integer | 最小 1；最大 100；默认 20 |
| keyword | query | 否 | string | 最长 100 |
| status | query | 否 | string | 枚举：SUBMITTING, RUNNING, COMPLETED, FAILED, UNKNOWN, INTERRUPTED |
| analysisMode | query | 否 | string | 枚举：unknown, mock, model |
| dateFrom | query | 否 | string (date) |  |
| dateTo | query | 否 | string (date) |  |

成功：HTTP200；统一响应data为`AnalysisPage`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "items": [
      {
        "analysisId": "11111111-1111-4111-8111-111111111111",
        "stockCode": "000063",
        "stockName": "中兴通讯",
        "analysisDate": "2025-11-28",
        "dataSource": "local_file",
        "analysisMode": "unknown",
        "status": "RUNNING",
        "progress": 0,
        "currentNode": "init",
        "currentStep": 0,
        "modules": [],
        "reflectionStatus": "PENDING",
        "resultAvailable": false,
        "errorCode": null,
        "errorMessage": null,
        "createdAt": "2026-12-04T03:00:00Z",
        "updatedAt": "2026-12-04T03:00:00Z"
      }
    ],
    "page": 1,
    "size": 20,
    "total": 1
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500；业务码见第8节。


### 5.10 查询任务与已完成模块

`GET /api/v1/analyses/{analysisId}`

读取Java状态并协调同步；建议2秒轮询。UNKNOWN禁止自动重提，Python任务丢失标记INTERRUPTED。关闭页面不取消任务。

迁移来源：GET /api/analyze/status/{task_id}；Java模块快照。优先级：P0。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| analysisId | path | 是 | string (uuid) |  |

成功：HTTP200；统一响应data为`AnalysisTask`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "analysisId": "11111111-1111-4111-8111-111111111111",
    "stockCode": "000063",
    "stockName": "中兴通讯",
    "analysisDate": "2025-11-28",
    "dataSource": "local_file",
    "analysisMode": "unknown",
    "status": "RUNNING",
    "progress": 0,
    "currentNode": "init",
    "currentStep": 0,
    "modules": [],
    "reflectionStatus": "PENDING",
    "resultAvailable": false,
    "errorCode": null,
    "errorMessage": null,
    "createdAt": "2026-12-04T03:00:00Z",
    "updatedAt": "2026-12-04T03:00:00Z"
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 404, 410, 422, 500；业务码见第8节。


### 5.11 读取主分析报告

`GET /api/v1/analyses/{analysisId}/result`

报告快照已提交才200；未就绪、失败、状态不确定或中断均409并给具体业务码。反思单独读取，不阻塞主报告。

迁移来源：GET /api/analyze/result/{task_id}；Java规范化与持久化。优先级：P0。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| analysisId | path | 是 | string (uuid) |  |

成功：HTTP200；统一响应data为`AnalysisReport`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "analysisId": "11111111-1111-4111-8111-111111111111",
    "reportVersion": 1,
    "stockCode": "000063",
    "analysisDate": "2025-11-28",
    "analysisMode": "mock",
    "generatedAt": "2026-12-04T03:00:00Z",
    "stock": {
      "stockCode": "000063",
      "stockName": "中兴通讯",
      "analysisDate": "2025-11-28",
      "currentPrice": null,
      "changePercent": null,
      "high": null,
      "low": null,
      "volumeText": null
    },
    "chartData": [],
    "analysts": [],
    "routerWeights": [],
    "managerDecision": {
      "summary": "示例方案",
      "rawText": null,
      "action": "HOLD",
      "positionRatio": 0
    },
    "riskAssessment": {
      "summary": "示例风险",
      "rawText": null,
      "keyRisks": []
    },
    "finalDecision": {
      "action": "HOLD",
      "positionRatio": 0,
      "confidence": 0.5,
      "confidenceSource": "MOCK",
      "riskScore": null,
      "holdingPeriod": null,
      "targetPrice": null,
      "stopLoss": null,
      "coreReason": "协议示例：资料矛盾，暂观望",
      "keyRisks": [],
      "rawText": null
    },
    "warnings": [
      "全部为协议演示，不代表该股票实际情况"
    ]
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 404, 409, 410, 422, 500；业务码见第8节。


### 5.12 订阅分析SSE

`GET /api/v1/analyses/{analysisId}/events`

text/event-stream，不用JSON成功包裹。Java事件先持久化再发；主任务终态后关闭，反思另行轮询。

迁移来源：GET /api/analyze/events/{task_id}；Java自有游标。优先级：P1。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| analysisId | path | 是 | string (uuid) |  |
| Last-Event-ID | header | 否 | string | Java事件ID，优先于query；格式 ^\d+$ |
| afterEventId | query | 否 | integer | 首次恢复游标；最小 0；默认 0 |

成功：HTTP200，text/event-stream，详见第7节。

失败HTTP：400, 404, 410, 422, 500；业务码见第8节。


### 5.13 查询反思状态与内容

`GET /api/v1/analyses/{analysisId}/reflection`

主分析未完成也返回200 PENDING；当天无事后结果NOT_APPLICABLE。反思失败不回滚报告。原当天涨跌模拟明确不是未来验证。

迁移来源：GET /api/analyze/reflection/{task_id}。优先级：P1。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| analysisId | path | 是 | string (uuid) |  |

成功：HTTP200；统一响应data为`ReflectionState`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "analysisId": "11111111-1111-4111-8111-111111111111",
    "status": "PENDING",
    "reason": null,
    "content": null,
    "environmentSimulation": null,
    "errorCode": null,
    "errorMessage": null,
    "updatedAt": "2026-12-04T03:00:00Z"
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 404, 410, 422, 500；业务码见第8节。


### 5.14 删除历史展示记录

`DELETE /api/v1/analyses/{analysisId}`

逻辑归档，不是取消；主任务与反思均终止后才允许，否则409 RESOURCE_BUSY。保留会话引用，不删Python记忆或数据。重复删除204，后续读取410。

迁移来源：Java新增，无直接旧接口。优先级：P2。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| analysisId | path | 是 | string (uuid) |  |

成功：HTTP204，无响应体。

失败HTTP：400, 404, 409, 422, 500；业务码见第8节。


### 5.15 创建聊天会话

`POST /api/v1/conversations`

Java持久化元数据，第一条消息时懒创建Python会话。省略title默认新会话。

迁移来源：Java新增，无直接旧接口。优先级：P1。


请求体：`ConversationCreate`，详细字段见第10节。

Content-Type：`application/json`。

请求示例：

```json
{
  "title": "中兴通讯分析"
}
```

成功：HTTP201；统一响应data为`Conversation`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "conversationId": "22222222-2222-4222-8222-222222222222",
    "title": "中兴通讯分析",
    "messageCount": 0,
    "runtimeState": "NEW",
    "canContinue": true,
    "pendingTool": null,
    "missingParameters": [],
    "awaitingConfirmation": false,
    "latestAnalysisId": null,
    "createdAt": "2026-12-04T03:00:00Z",
    "updatedAt": "2026-12-04T03:00:00Z"
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500；业务码见第8节。


### 5.16 分页查询会话

`GET /api/v1/conversations`

updatedAt降序、conversationId升序；不依赖浏览器localStorage。

迁移来源：Java新增，无直接旧接口。优先级：P1。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| page | query | 否 | integer | 最小 1；默认 1 |
| size | query | 否 | integer | 最小 1；最大 100；默认 20 |

成功：HTTP200；统一响应data为`ConversationPage`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "items": [
      {
        "conversationId": "22222222-2222-4222-8222-222222222222",
        "title": "中兴通讯分析",
        "messageCount": 0,
        "runtimeState": "NEW",
        "canContinue": true,
        "pendingTool": null,
        "missingParameters": [],
        "awaitingConfirmation": false,
        "latestAnalysisId": null,
        "createdAt": "2026-12-04T03:00:00Z",
        "updatedAt": "2026-12-04T03:00:00Z"
      }
    ],
    "page": 1,
    "size": 20,
    "total": 1
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500；业务码见第8节。


### 5.17 查询会话与编排状态

`GET /api/v1/conversations/{conversationId}`

Python会话丢失时RUNTIME_LOST且canContinue=false；历史可读，不静默创建新执行上下文。

迁移来源：Java新增，无直接旧接口。优先级：P1。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| conversationId | path | 是 | string (uuid) |  |

成功：HTTP200；统一响应data为`Conversation`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "conversationId": "22222222-2222-4222-8222-222222222222",
    "title": "中兴通讯分析",
    "messageCount": 0,
    "runtimeState": "NEW",
    "canContinue": true,
    "pendingTool": null,
    "missingParameters": [],
    "awaitingConfirmation": false,
    "latestAnalysisId": null,
    "createdAt": "2026-12-04T03:00:00Z",
    "updatedAt": "2026-12-04T03:00:00Z"
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 404, 410, 422, 500；业务码见第8节。


### 5.18 修改会话标题

`PATCH /api/v1/conversations/{conversationId}`

仅更新Java元数据；trim后不允许空标题。

迁移来源：Java新增，无直接旧接口。优先级：P2。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| conversationId | path | 是 | string (uuid) |  |

请求体：`ConversationRename`，详细字段见第10节。

Content-Type：`application/json`。

请求示例：

```json
{
  "title": "中兴通讯复盘"
}
```

成功：HTTP200；统一响应data为`Conversation`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "conversationId": "22222222-2222-4222-8222-222222222222",
    "title": "中兴通讯分析",
    "messageCount": 0,
    "runtimeState": "NEW",
    "canContinue": true,
    "pendingTool": null,
    "missingParameters": [],
    "awaitingConfirmation": false,
    "latestAnalysisId": null,
    "createdAt": "2026-12-04T03:00:00Z",
    "updatedAt": "2026-12-04T03:00:00Z"
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 404, 410, 422, 500；业务码见第8节。


### 5.19 删除会话

`DELETE /api/v1/conversations/{conversationId}`

逻辑删除，不取消关联分析。正在执行一轮消息时409。重复删除204；后续读取410。没有执行的待确认会话可删除。

迁移来源：Java新增，无直接旧接口。优先级：P2。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| conversationId | path | 是 | string (uuid) |  |

成功：HTTP204，无响应体。

失败HTTP：400, 404, 409, 422, 500；业务码见第8节。


### 5.20 分页查询消息历史

`GET /api/v1/conversations/{conversationId}/messages`

sequence升序，读取Java历史；与发送接口的本轮增量不同。

迁移来源：Java新增，无直接旧接口。优先级：P1。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| conversationId | path | 是 | string (uuid) |  |
| page | query | 否 | integer | 最小 1；默认 1 |
| size | query | 否 | integer | 最小 1；最大 100；默认 20 |

成功：HTTP200；统一响应data为`MessagePage`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "items": [],
    "page": 1,
    "size": 20,
    "total": 0
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 404, 410, 422, 500；业务码见第8节。


### 5.21 发送消息并取得本轮结果

`POST /api/v1/conversations/{conversationId}/messages`

同步JSON，不是token流。本轮messages含新增用户消息。clientMessageId同会话唯一；同ID同文本重放完成结果，异文本409；同会话串行。确认/取消继续发送“确认”/“取消”。触发分析时返回Java analysisId，不允许前端绕过Java使用Python taskId。

迁移来源：POST /api/chat/messages；Java幂等、消息历史与任务认领。优先级：P1。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| conversationId | path | 是 | string (uuid) |  |

请求体：`MessageCreate`，详细字段见第10节。

Content-Type：`application/json`。

请求示例：

```json
{
  "clientMessageId": "msg-example-001",
  "message": "帮我分析中兴通讯"
}
```

成功：HTTP200；统一响应data为`ChatTurn`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "conversationId": "22222222-2222-4222-8222-222222222222",
    "clientMessageId": "msg-example-001",
    "replayed": false,
    "messages": [
      {
        "messageId": "44444444-4444-4444-8444-444444444444",
        "sequence": 1,
        "role": "user",
        "type": "text",
        "content": "帮我分析中兴通讯",
        "tool": null,
        "missingParameters": [],
        "analysisId": null,
        "result": null,
        "createdAt": "2026-12-04T03:00:00Z"
      },
      {
        "messageId": "55555555-5555-4555-8555-555555555555",
        "sequence": 2,
        "role": "assistant",
        "type": "parameter_request",
        "content": "希望分析哪个交易日？",
        "tool": "stock_prediction",
        "missingParameters": [
          "analysisDate"
        ],
        "analysisId": null,
        "result": null,
        "createdAt": "2026-12-04T03:00:00Z"
      }
    ],
    "state": {
      "conversationId": "22222222-2222-4222-8222-222222222222",
      "title": "中兴通讯分析",
      "messageCount": 2,
      "runtimeState": "ACTIVE",
      "canContinue": true,
      "pendingTool": "stock_prediction",
      "missingParameters": [
        "analysisDate"
      ],
      "awaitingConfirmation": false,
      "latestAnalysisId": null,
      "createdAt": "2026-12-04T03:00:00Z",
      "updatedAt": "2026-12-04T03:00:00Z"
    }
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 404, 409, 410, 422, 500, 502, 503, 504；业务码见第8节。


### 5.22 查询聊天工具注册表

`GET /api/v1/algorithms`

智能分析工具，不是回测算法插件。Python registry为唯一生效源，Java不重复维护配置。

迁移来源：GET /api/algorithms。优先级：P2。


成功：HTTP200；统一响应data为`AlgorithmList`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "items": [
      {
        "name": "stock_prediction",
        "description": "启动股票分析",
        "requiredParameters": [
          "stockCode",
          "analysisDate"
        ],
        "kind": "python",
        "localTool": "stock_prediction",
        "http": null
      }
    ]
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500, 502, 503, 504；业务码见第8节。


### 5.23 查询可信本地实现

`GET /api/v1/algorithms/local-tools`

仅绑定现有服务端实现，不接收任意Python模块路径或代码。

迁移来源：GET /api/algorithms/local-tools。优先级：P2。


成功：HTTP200；统一响应data为`LocalToolList`。

失败HTTP：400, 422, 500, 502, 503, 504；业务码见第8节。


### 5.24 查询工具定义

`GET /api/v1/algorithms/{name}`

公开camelCase，适配层与Python snake_case互转。

迁移来源：GET /api/algorithms/{name}。优先级：P2。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| name | path | 是 | string | 格式 ^[a-zA-Z][a-zA-Z0-9_-]{0,63}$ |

成功：HTTP200；统一响应data为`AlgorithmDefinition`。

失败HTTP：400, 404, 422, 500, 502, 503, 504；业务码见第8节。


### 5.25 注册聊天工具

`POST /api/v1/algorithms`

general_chat/local-tools为保留名称。python必填参数覆盖实现要求，http配置固定地址。下一轮聊天生效，同名409。

迁移来源：POST /api/algorithms。优先级：P2。


请求体：`AlgorithmDefinition`，详细字段见第10节。

Content-Type：`application/json`。

请求示例：

```json
{
  "name": "stock_prediction",
  "description": "启动股票分析",
  "requiredParameters": [
    "stockCode",
    "analysisDate"
  ],
  "kind": "python",
  "localTool": "stock_prediction",
  "http": null
}
```

成功：HTTP201；统一响应data为`AlgorithmDefinition`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "name": "stock_prediction",
    "description": "启动股票分析",
    "requiredParameters": [
      "stockCode",
      "analysisDate"
    ],
    "kind": "python",
    "localTool": "stock_prediction",
    "http": null
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 409, 422, 500, 502, 503, 504；业务码见第8节。


### 5.26 完整替换工具定义

`PUT /api/v1/algorithms/{name}`

完整替换，body.name必须等于path.name；不能移除本地实现必需参数。

迁移来源：PUT /api/algorithms/{name}。优先级：P2。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| name | path | 是 | string | 格式 ^[a-zA-Z][a-zA-Z0-9_-]{0,63}$ |

请求体：`AlgorithmDefinition`，详细字段见第10节。

Content-Type：`application/json`。

请求示例：

```json
{
  "name": "stock_prediction",
  "description": "启动股票分析",
  "requiredParameters": [
    "stockCode",
    "analysisDate"
  ],
  "kind": "python",
  "localTool": "stock_prediction",
  "http": null
}
```

成功：HTTP200；统一响应data为`AlgorithmDefinition`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "name": "stock_prediction",
    "description": "启动股票分析",
    "requiredParameters": [
      "stockCode",
      "analysisDate"
    ],
    "kind": "python",
    "localTool": "stock_prediction",
    "http": null
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 404, 409, 422, 500, 502, 503, 504；业务码见第8节。


### 5.27 删除工具登记

`DELETE /api/v1/algorithms/{name}`

不删实现代码；下一轮聊天不再路由该工具，待补参应提示不可用。不存在404。

迁移来源：DELETE /api/algorithms/{name}。优先级：P2。

| 参数 | 位置 | 必填 | 类型 | 说明 |
| --- | --- | --- | --- | --- |
| name | path | 是 | string | 格式 ^[a-zA-Z][a-zA-Z0-9_-]{0,63}$ |

成功：HTTP204，无响应体。

失败HTTP：400, 404, 422, 500, 502, 503, 504；业务码见第8节。


### 5.28 读取脱敏配置

`GET /api/v1/settings`

由Python runtime_config统一持久化，Java分组并检查脱敏。masked值只能展示。

迁移来源：GET /api/config + GET /api/config/data-source。优先级：P1。


成功：HTTP200；统一响应data为`Settings`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "llmConfig": {
      "baseUrl": "https://api.deepseek.com",
      "quickThinkLlm": "deepseek-chat",
      "deepThinkLlm": "deepseek-reasoner",
      "timeout": 120,
      "maxRetries": 3,
      "apiKeyConfigured": true,
      "maskedApiKey": "sk-****demo"
    },
    "dataConfig": {
      "dataSource": "local_file",
      "crawlUrl": "https://finance.eastmoney.com/",
      "dataDir": "./data",
      "dataCache": "./data_cache",
      "resultDir": "./result",
      "tushareTokenConfigured": false,
      "maskedTushareToken": null
    }
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500, 502, 503, 504；业务码见第8节。


### 5.29 局部更新运行配置

`PATCH /api/v1/settings`

省略不变，null不作清除。clear=true清除凭据，同次清除与新值冲突422；空白或****不能作为新密钥。仅影响后续任务，返回脱敏Settings。

迁移来源：POST /api/config + POST /api/config/data-source；Java转PATCH语义。优先级：P1。


请求体：`SettingsPatch`，详细字段见第10节。

Content-Type：`application/json`。

请求示例：

```json
{
  "llmConfig": {
    "quickThinkLlm": "deepseek-chat",
    "timeout": 120
  }
}
```

成功：HTTP200；统一响应data为`Settings`。

成功响应示例：

```json
{
  "code": "OK",
  "message": "成功",
  "data": {
    "llmConfig": {
      "baseUrl": "https://api.deepseek.com",
      "quickThinkLlm": "deepseek-chat",
      "deepThinkLlm": "deepseek-reasoner",
      "timeout": 120,
      "maxRetries": 3,
      "apiKeyConfigured": true,
      "maskedApiKey": "sk-****demo"
    },
    "dataConfig": {
      "dataSource": "local_file",
      "crawlUrl": "https://finance.eastmoney.com/",
      "dataDir": "./data",
      "dataCache": "./data_cache",
      "resultDir": "./result",
      "tushareTokenConfigured": false,
      "maskedTushareToken": null
    }
  },
  "requestId": "req-example-001",
  "timestamp": "2026-12-04T03:00:00Z"
}
```

失败HTTP：400, 422, 500, 502, 503, 504；业务码见第8节。


## 6. 业务细则

### 6.1 资料和上传

股票列表来自本地数据和缓存，不是全市场搜索。available/recommended仅是文件级状态。可分析日期是技术数据与result日期交集，不保证该日新闻完整、财报已按公告时间过滤。

当前Python即使dataSource为baostock/tushare，也会先检查本地资料，因此不能假定选在线源就跳过准备。需要时先创建抓取任务，查看dataStatus，再选日期分析。

| dataType | 允许文件及最低要求 |
| --- | --- |
| technical_indicators | CSV；date及close/current_price/price之一；日期有效且不重复，文件存在不代表包含完整技术指标 |
| result | CSV；date、pct_change |
| news | CSV；Publish Time、Title；只有标题不能宣称全文新闻研究 |
| fundamentals_balance | 资产负债表CSV；至少统计截止日期，财务字段需匹配工具 |
| fundamentals_income | 利润表CSV；至少统计截止日期 |
| fundamentals_cashflow | 现金流量表CSV；至少统计截止日期 |
| train_memory_zip/test_memory_zip | ZIP；模式目录下四个router_memory/manager_memory/risk_memory/final_memory目录与Chroma版本兼容 |

CSV支持UTF-8/UTF-8 BOM。后缀不支持415，空文件/坏日期/缺列422，超限413。单文件20MiB，ZIP解压总量200MiB。fundamentals旧别名只写资产负债表，新类型明确拆分；没有对应解析器的任意JSON不再作为资料接收。

原ZIP解压会扁平化成员目录，不能直接沿用。安全解压、结构与版本校验属于待实现工作。上传应暂存、校验再替换，失败不损坏原可用文件；返回uploadId和文件名，不返回服务器绝对路径。

抓取会覆盖资料文件；同股票抓取/上传/分析需要协调。Java在提交分析时持有股票输入租约直至主分析及其需要读输入的反思终止；期间写资料返回409 DATA_IN_USE。若使用不可变输入快照可提前释放租约。同股票上传和抓取互斥，不同股票可并行。迁移后所有新写入口走Java；旧本地直连写入不在这套并发保证内。

### 6.2 抓取任务

原Python /data/fetch为同步接口，可能HTTP200但status=error/partial；Java异步worker必须检查业务体。行情无产物或保存失败为FAILED；部分模块失败且已有产物为PARTIAL；请求模块成功为SUCCEEDED。成功仍检查dataStatus.available；tushare不一定自动补新闻和财报。

Java重启可保留job记录，但不能凭同步调用断开判断其未执行。无法恢复外部执行状态时记录UNKNOWN/INTERRUPTED和原因，不自动再抓。创建job后执行失败通过GET的200+FAILED返回，不使“查询失败任务”本身变成HTTP500。

### 6.3 报告字段

- analysisMode取实际执行结果，不凭dataSource判断。v1暂不开放按请求切换模式；真实分析失败不能回退mock而声称成功。
- action为BUY/CAUTIOUS_BUY/HOLD/UNKNOWN；原实现的谨慎买入是仓位映射标签，不是独立预测模型。
- positionRatio是当前可用现金投入比例，20%转0.2；原文无法解析则null，不擅自解释为空仓或全仓。
- confidence主要是模型自报或自报平均，标注来源；默认回填而无法追溯真实值时null，不当作校准胜率。
- 当前写死riskScore=40、holdingPeriod=1-3个月，及historicalWeight=finalWeight-0.05没有相应可靠计算。新DTO返回null并在warnings说明；目标价/止损缺失也为null。
- rawText只能来自完整模块增量或快照，否则null，不能将截断摘要冒充全文。模块增量只允许九个模块的报告和路由结果，递归移除配置、路径及凭据。
- 不规范的权重/置信度（NaN、越界、不能解析）映射null并warnings；不通过夹逼或归一化伪装原输出有效。缺失action映射UNKNOWN。
- 主报告首次reportVersion=1；再次分析创建新ID，不原地覆盖旧报告。反思另存，不悄悄变更主报告。原波动率等展示派生值未定义为可靠金融指标。

### 6.4 聊天

一轮可返回多条消息，messages仅是本轮新增，包含持久化的user消息；完整历史另查GET messages。前端按messageId/sequence去重。

补参：同会话发送“帮我分析中兴通讯”可得到parameter_request和missingParameters=[analysisDate]；下一轮发送日期继续原工具。确认和取消继续发送普通消息“确认”/“取消”，不增加虚假的confirm/cancel接口。

旧Python虽然接受clientMessageId，实际未去重；Java必须实现唯一键和本轮结果快照。同ID同内容重放已完成结果，异内容409；处理中409 CHAT_TURN_RUNNING。同会话其他消息并发返回CHAT_CONVERSATION_BUSY，不交叉覆盖pending状态。上游等待预算可配，如120秒；超时先查会话，不自动换消息ID重发。

聊天启动分析必须纳入Java任务管理。可在Python工具start_task回调中向Java统一入口申请任务；若过渡期Python已经创建，Java须可靠认领该外部任务，不能再提交第二次。所有结构化taskId，包括result.data和actions，转为公开analysisId；前端只访问Java。

当前Python无会话状态HTTP探测接口，且过期ID可能被静默新建替换。需新增仅内部的运行态探测，或在无法确认上下文时保守设RUNTIME_LOST。Java不能仅根据旧缓存宣称ACTIVE。普通聊天保留同步JSON，本版不声称实现token流。

### 6.5 工具注册和设置

Python AlgorithmManager是唯一生效源；Java不另存一套不同步注册表。python类型localTool必须在local-tools中，requiredParameters覆盖实现要求，名称general_chat/local-tools保留。HTTP requestMapping为内部入参→外部字段，responseMapping为本地结果字段→外部a.b路径。PUT全量替换，名称不可变；变更下一轮生效。

Python runtime_config是唯一有效配置源；Java分组读写，仅展开PATCH实际提交字段。GET返回masked展示值；apiKey/tushareToken只写，不进入任务、消息、SSE、快照和日志。省略不变；clear=true清除，和新值同时提交422。null不作清除，空白或****作为新凭据422。不要将GET返回体原样PATCH。

旧clear行为可能删除加密文件后重新回退.env。目标契约要求clear后effective configured=false，因此需要显式禁用覆盖而不能只删文件键。这是智能分析配置解析的待实现修正。新设置影响后续任务，已有任务使用原快照。

## 7. SSE线路、重连和终态

分析SSE是模块/状态事件，不是模型token流。线路示例：

```text
id: 1
event: module_completed
data: {"analysisId":"11111111-1111-4111-8111-111111111111","eventId":1,"eventType":"module_completed","occurredAt":"2026-12-04T03:00:00Z","status":"RUNNING","progress":null,"module":"market_analyst","moduleResult":{"market_report":"协议示例"},"errorCode":null,"message":null}

```

- Java事件ID在每个analysisId下单调递增，先入库再发送，不直接沿用Python sequence。
- event名称为status_changed/module_completed/completed/failed/interrupted，data符合AnalysisEvent。
- 15秒无事件发送注释`: heartbeat`，不占eventId；Cache-Control:no-cache，X-Accel-Buffering:no。
- Last-Event-ID优先于afterEventId。负数、非整数、大于最新ID返回400 INVALID_EVENT_CURSOR；只重放大于游标的事件。v1在未归档任务存在期间保留全部事件。
- 客户端断线不取消任务，重连按eventId去重。主任务终态重放完关闭，反思另轮询；已读完全部终态事件则空流结束，前端用状态接口停止继续重连。
- 流打开前错误按JSON/HTTP；流打开后不能修改HTTP状态。网络断流不等于任务失败，仅明确任务失败才发failed。
- Python completed后Java仍需拉报告入库，因此Java completed晚于快照事务提交；同步失败时先核查，不提前发完成。真实流程若无可靠进度只返回null，不按等待时间伪造进度。

```javascript
const es = new EventSource(`/api/v1/analyses/${analysisId}/events?afterEventId=0`)
es.addEventListener('module_completed', e => mergeModule(JSON.parse(e.data)))
es.addEventListener('completed', () => { es.close(); loadReport(); pollReflection() })
es.addEventListener('failed', () => { es.close(); loadTask() })
es.addEventListener('interrupted', () => { es.close(); loadTask() })
// onerror仅表示连接问题，不直接把任务设为FAILED。
```

## 8. 业务错误码

| HTTP | code | 含义 |
| --- | --- | --- |
| 400 | INVALID_REQUEST / INVALID_EVENT_CURSOR | 请求、路径或游标格式错误 |
| 404 | RESOURCE_NOT_FOUND | ID或工具不存在 |
| 409 | IDEMPOTENCY_CONFLICT | 相同键对应不同请求 |
| 409 | ANALYSIS_ALREADY_RUNNING | 同股票同日期已有任务 |
| 409 | ANALYSIS_NOT_READY / ANALYSIS_FAILED / ANALYSIS_INTERRUPTED / ANALYSIS_SUBMISSION_UNKNOWN | 报告不能读取，需展示主任务状态 |
| 409 | RESOURCE_BUSY / DATA_IN_USE | 运行中不可归档或输入资料正在读取 |
| 409 | CHAT_TURN_RUNNING / CHAT_CONVERSATION_BUSY / CHAT_TURN_UNKNOWN | 消息处理中或提交不确定，不盲重试 |
| 409 | CHAT_RUNTIME_LOST | 历史可读但不可继续原上下文 |
| 410 | RESOURCE_ARCHIVED | 已逻辑删除 |
| 413 | UPLOAD_TOO_LARGE | 文件/解压内容超限 |
| 415 | UNSUPPORTED_FILE_TYPE | 文件格式不支持 |
| 422 | VALIDATION_ERROR / DATA_NOT_READY / ANALYSIS_DATE_UNAVAILABLE | 字段或资料校验失败 |
| 500 | INTERNAL_ERROR | Java内部错误，按requestId排查 |
| 502 | WORKER_RESPONSE_INVALID / WORKER_CALL_FAILED | Python返回无效或同步调用失败 |
| 503 | WORKER_UNAVAILABLE / MODEL_NOT_CONFIGURED / CONFIG_ENCRYPTION_UNAVAILABLE | 依赖/配置不可用 |
| 504 | WORKER_TIMEOUT | 同步等待超时，不等于未执行 |

异步任务202被接受后，任务执行失败用查询200+FAILED/errorCode表达。JSON语法错误400，字段约束422；旧FastAPI detail必须转换，不直接把Python堆栈透出。

## 9. 迁移映射


| 新接口 | 原接口/新增归属 |
| --- | --- |
| `GET /health` | GET /api/health；新增Java依赖状态 |
| `GET /stocks` | GET /api/symbols；Java搜索与分页 |
| `GET /stocks/{stockCode}/data-status` | GET /api/symbols/{symbol}/data-status |
| `GET /stocks/{stockCode}/available-dates` | GET /api/symbols/{symbol}/available-dates；旧缺文件404映射422 |
| `POST /data/uploads` | POST /api/data/upload；stockCode→symbol |
| `POST /data/fetch-jobs` | POST /api/data/fetch；Java异步包装 |
| `GET /data/fetch-jobs/{jobId}` | Java新增，无直接旧接口 |
| `POST /analyses` | POST /api/analyze/start；Java任务记录、幂等和公开ID |
| `GET /analyses` | Java新增，无直接旧接口 |
| `GET /analyses/{analysisId}` | GET /api/analyze/status/{task_id}；Java模块快照 |
| `GET /analyses/{analysisId}/result` | GET /api/analyze/result/{task_id}；Java规范化与持久化 |
| `GET /analyses/{analysisId}/events` | GET /api/analyze/events/{task_id}；Java自有游标 |
| `GET /analyses/{analysisId}/reflection` | GET /api/analyze/reflection/{task_id} |
| `DELETE /analyses/{analysisId}` | Java新增，无直接旧接口 |
| `POST /conversations` | Java新增，无直接旧接口 |
| `GET /conversations` | Java新增，无直接旧接口 |
| `GET /conversations/{conversationId}` | Java新增，无直接旧接口 |
| `PATCH /conversations/{conversationId}` | Java新增，无直接旧接口 |
| `DELETE /conversations/{conversationId}` | Java新增，无直接旧接口 |
| `GET /conversations/{conversationId}/messages` | Java新增，无直接旧接口 |
| `POST /conversations/{conversationId}/messages` | POST /api/chat/messages；Java幂等、消息历史与任务认领 |
| `GET /algorithms` | GET /api/algorithms |
| `GET /algorithms/local-tools` | GET /api/algorithms/local-tools |
| `GET /algorithms/{name}` | GET /api/algorithms/{name} |
| `POST /algorithms` | POST /api/algorithms |
| `PUT /algorithms/{name}` | PUT /api/algorithms/{name} |
| `DELETE /algorithms/{name}` | DELETE /api/algorithms/{name} |
| `GET /settings` | GET /api/config + GET /api/config/data-source |
| `PATCH /settings` | POST /api/config + POST /api/config/data-source；Java转PATCH语义 |

## 10. 字段字典

以下定义普通响应data、请求体及其嵌套对象；可空字段标记为null。


### FieldError

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| field | string | 是 |  |
| message | string | 是 |  |

### Error

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| code | string | 是 | 稳定业务码 |
| message | string | 是 |  |
| data | null | 是 |  |
| requestId | string | 是 |  |
| timestamp | string (date-time) | 是 | RFC3339 UTC |
| errors | FieldError[] | 是 |  |

### Dependency

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| name | string | 是 | 枚举：database, analysisWorker |
| status | string | 是 | 枚举：UP, DOWN, UNKNOWN |
| message | string / null | 是 |  |

### Health

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| status | string | 是 | 枚举：UP, DEGRADED |
| service | string | 是 |  |
| version | string | 是 |  |
| dependencies | Dependency[] | 是 |  |

### StockDataStatus

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| stockName | string | 是 |  |
| hasTechnicalData | boolean | 是 | 文件存在，不等于含完整指标 |
| hasNewsData | boolean | 是 |  |
| hasFundamentalData | boolean | 是 | 三张财报文件存在 |
| hasResultData | boolean | 是 |  |
| hasTrainMemory | boolean | 是 |  |
| hasTestMemory | boolean | 是 |  |
| available | boolean | 是 | 文件级准备情况，不代表所有日期可分析 |
| recommended | boolean | 是 | 资料可用推荐，不是买入推荐 |
| missing | string[] | 是 |  |
| message | string | 是 |  |

### StockPage

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| items | StockDataStatus[] | 是 |  |
| page | integer | 是 | 从1开始；最小 1 |
| size | integer | 是 | 最小 1；最大 100 |
| total | integer | 是 | 最小 0 |

### AvailableDates

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| stockName | string | 是 |  |
| dates | string (date)[] | 是 |  |
| count | integer | 是 | 最小 0 |

### UploadRequest

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| dataType | string | 是 | 枚举：technical_indicators, news, fundamentals_balance, fundamentals_income, fundamentals_cashflow, result, train_memory_zip, test_memory_zip |
| file | string (binary) | 是 | CSV或记忆ZIP |

### UploadReceipt

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| uploadId | string (uuid) | 是 | Java公开ID，不等于Python内部ID |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| dataType | string | 是 | 枚举：technical_indicators, news, fundamentals_balance, fundamentals_income, fundamentals_cashflow, result, train_memory_zip, test_memory_zip |
| fileName | string | 是 |  |
| sizeBytes | integer | 是 | 最小 1 |
| uploadedAt | string (date-time) | 是 | RFC3339 UTC |
| dataStatus | StockDataStatus | 是 |  |

### FetchCreate

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| startDate | string (date) | 是 | 上海业务日期 |
| endDate | string (date) | 是 | 上海业务日期 |
| dataSource | string | 否 | 枚举：baostock, tushare；默认 baostock |

### FetchModule

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| status | string | 是 | 枚举：OK, FAILED, SKIPPED |
| count | integer / null | 是 |  |
| message | string / null | 是 |  |

### FetchResult

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| startDate | string (date) | 是 | 上海业务日期 |
| endDate | string (date) | 是 | 上海业务日期 |
| latestDate | string (date) / null | 是 | 上海业务日期 |
| marketRowCount | integer | 是 | 最小 0 |
| modules | object | 是 |  |
| failedModules | string[] | 是 |  |
| dataStatus | StockDataStatus | 是 |  |
| message | string | 是 |  |

### FetchJob

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| jobId | string (uuid) | 是 | Java公开ID，不等于Python内部ID |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| dataSource | string | 是 | 枚举：baostock, tushare |
| startDate | string (date) | 是 | 上海业务日期 |
| endDate | string (date) | 是 | 上海业务日期 |
| status | string | 是 | 枚举：SUBMITTING, RUNNING, SUCCEEDED, PARTIAL, FAILED, UNKNOWN, INTERRUPTED |
| result | FetchResult / null | 是 |  |
| errorCode | string / null | 是 |  |
| errorMessage | string / null | 是 |  |
| createdAt | string (date-time) | 是 | RFC3339 UTC |
| updatedAt | string (date-time) | 是 | RFC3339 UTC |

### AnalysisCreate

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| analysisDate | string (date) | 是 | 上海业务日期 |
| dataSource | string | 否 | 枚举：mysql, local_file, baostock, tushare |

### ModuleSnapshot

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| module | string | 是 | 模块名；枚举：market_analyst, news_analyst, fundamentals_analyst, industry_analyst, momentum_analyst, router, manager, risk_manager, final_decision |
| status | string | 是 | 枚举：WAITING, RUNNING, COMPLETED, FAILED |
| completedAt | string (date-time) / null | 是 | RFC3339 UTC |
| result | object / null | 是 | 经白名单与递归脱敏的模块增量，不能含凭据、配置或服务器路径 |

### AnalysisTask

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| analysisId | string (uuid) | 是 | Java公开ID，不等于Python内部ID |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| stockName | string | 是 |  |
| analysisDate | string (date) | 是 | 上海业务日期 |
| dataSource | string | 是 | 枚举：mysql, local_file, baostock, tushare |
| analysisMode | string | 是 | 执行前unknown；mock为演示；model为实际调用模型；枚举：unknown, mock, model |
| status | string | 是 | 枚举：SUBMITTING, RUNNING, COMPLETED, FAILED, UNKNOWN, INTERRUPTED |
| progress | integer / null | 是 | 无可靠进度为null |
| currentNode | string / null | 是 |  |
| currentStep | integer / null | 是 |  |
| modules | ModuleSnapshot[] | 是 |  |
| reflectionStatus | string | 是 | 枚举：PENDING, RUNNING, COMPLETED, FAILED, NOT_APPLICABLE, UNKNOWN, INTERRUPTED |
| resultAvailable | boolean | 是 | 报告快照已提交才为true |
| errorCode | string / null | 是 |  |
| errorMessage | string / null | 是 |  |
| createdAt | string (date-time) | 是 | RFC3339 UTC |
| updatedAt | string (date-time) | 是 | RFC3339 UTC |

### AnalysisPage

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| items | AnalysisTask[] | 是 |  |
| page | integer | 是 | 从1开始；最小 1 |
| size | integer | 是 | 最小 1；最大 100 |
| total | integer | 是 | 最小 0 |

### StockSnapshot

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| stockName | string | 是 |  |
| analysisDate | string (date) | 是 | 上海业务日期 |
| currentPrice | number / null | 是 |  |
| changePercent | number / null | 是 | 百分数，2.5表示2.5% |
| high | number / null | 是 |  |
| low | number / null | 是 |  |
| volumeText | string / null | 是 | 只作展示，不参与计算 |

### ChartPoint

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| date | string (date) | 是 | 上海业务日期 |
| price | number | 是 | 最小 0 |
| ma5 | number / null | 是 |  |
| ma10 | number / null | 是 |  |
| volume | number / null | 是 |  |
| up | boolean | 是 |  |

### AnalystReport

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| module | string | 是 | 模块名；枚举：market_analyst, news_analyst, fundamentals_analyst, industry_analyst, momentum_analyst, router, manager, risk_manager, final_decision |
| name | string | 是 |  |
| status | string | 是 | 枚举：WAITING, RUNNING, COMPLETED, FAILED |
| signal | string | 是 | 枚举：BULLISH, NEUTRAL, BEARISH, UNKNOWN |
| confidence | number / null | 是 | 模型自报，不是预测胜率 |
| routeWeight | number / null | 是 | 比例，0.2表示20% |
| summary | string / null | 是 |  |
| report | string / null | 是 |  |

### RouterWeight

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| module | string | 是 | 模块名；枚举：market_analyst, news_analyst, fundamentals_analyst, industry_analyst, momentum_analyst, router, manager, risk_manager, final_decision |
| finalWeight | number / null | 是 | 比例，0.2表示20% |
| confidenceWeight | number / null | 是 | 比例，0.2表示20% |
| historicalWeight | number / null | 是 | 无真实历史计算来源为null |

### ManagerDecision

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| summary | string / null | 是 |  |
| rawText | string / null | 是 | 有完整模块文本才返回，不以摘要代替 |
| action | string | 是 | 枚举：BUY, CAUTIOUS_BUY, HOLD, UNKNOWN |
| positionRatio | number / null | 是 | 比例，0.2表示20% |

### RiskAssessment

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| summary | string / null | 是 |  |
| rawText | string / null | 是 |  |
| keyRisks | string[] | 是 |  |

### FinalDecision

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| action | string | 是 | 枚举：BUY, CAUTIOUS_BUY, HOLD, UNKNOWN |
| positionRatio | number / null | 是 | 投入当前可用现金的比例，不是总资产比例 |
| confidence | number / null | 是 | 比例，0.2表示20% |
| confidenceSource | string | 是 | 枚举：AGGREGATED_SELF_REPORTED, MOCK, UNAVAILABLE |
| riskScore | number / null | 是 | 旧写死40映射为null |
| holdingPeriod | string / null | 是 | 旧写死持有期不作为真实建议 |
| targetPrice | number / null | 是 |  |
| stopLoss | number / null | 是 |  |
| coreReason | string / null | 是 |  |
| keyRisks | string[] | 是 |  |
| rawText | string / null | 是 |  |

### AnalysisReport

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| analysisId | string (uuid) | 是 | Java公开ID，不等于Python内部ID |
| reportVersion | integer | 是 | 最小 1 |
| stockCode | string | 是 | 六位A股代码，保留前导零；格式 ^\d{6}$ |
| analysisDate | string (date) | 是 | 上海业务日期 |
| analysisMode | string | 是 | 枚举：mock, model |
| generatedAt | string (date-time) | 是 | RFC3339 UTC |
| stock | StockSnapshot | 是 |  |
| chartData | ChartPoint[] | 是 |  |
| analysts | AnalystReport[] | 是 |  |
| routerWeights | RouterWeight[] | 是 |  |
| managerDecision | ManagerDecision | 是 |  |
| riskAssessment | RiskAssessment | 是 |  |
| finalDecision | FinalDecision | 是 |  |
| warnings | string[] | 是 |  |

### RoleReflection

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| role | string | 是 |  |
| content | string | 是 |  |

### WeightAdjustment

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| module | string | 是 | 模块名；枚举：market_analyst, news_analyst, fundamentals_analyst, industry_analyst, momentum_analyst, router, manager, risk_manager, final_decision |
| currentWeight | number / null | 是 | 比例，0.2表示20% |
| suggestedWeight | number / null | 是 | 比例，0.2表示20% |
| reason | string | 是 |  |

### ReflectionContent

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| summary | string | 是 |  |
| fullText | string | 是 |  |
| routerReflection | string | 是 |  |
| roleReflections | RoleReflection[] | 是 |  |
| weeklySummary | string | 是 |  |
| weightAdjustments | WeightAdjustment[] | 是 |  |
| managerBlindSpots | string[] | 是 |  |
| riskSuggestions | string[] | 是 |  |
| promptOptimizations | string[] | 是 |  |

### EnvironmentSimulation

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| outcomeDescription | string / null | 是 |  |
| cash | number / null | 是 |  |
| method | string | 是 | 固定：LEGACY_SAME_DAY_CHANGE |
| isForwardValidation | boolean | 是 | 固定：False |

### ReflectionState

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| analysisId | string (uuid) | 是 | Java公开ID，不等于Python内部ID |
| status | string | 是 | 枚举：PENDING, RUNNING, COMPLETED, FAILED, NOT_APPLICABLE, UNKNOWN, INTERRUPTED |
| reason | string / null | 是 |  |
| content | ReflectionContent / null | 是 |  |
| environmentSimulation | EnvironmentSimulation / null | 是 |  |
| errorCode | string / null | 是 |  |
| errorMessage | string / null | 是 |  |
| updatedAt | string (date-time) | 是 | RFC3339 UTC |

### AnalysisEvent

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| analysisId | string (uuid) | 是 | Java公开ID，不等于Python内部ID |
| eventId | integer | 是 | 最小 1 |
| eventType | string | 是 | 枚举：status_changed, module_completed, completed, failed, interrupted |
| occurredAt | string (date-time) | 是 | RFC3339 UTC |
| status | string | 是 | 枚举：SUBMITTING, RUNNING, COMPLETED, FAILED, UNKNOWN, INTERRUPTED |
| progress | integer / null | 是 |  |
| module | string / null | 是 | 模块名 |
| moduleResult | object / null | 是 | 经白名单与递归脱敏的模块增量，不能含凭据、配置或服务器路径 |
| errorCode | string / null | 是 |  |
| message | string / null | 是 |  |

### ConversationCreate

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| title | string | 否 | 默认新会话；最短 1；最长 100 |

### ConversationRename

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| title | string | 是 | 最短 1；最长 100 |

### Conversation

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| conversationId | string (uuid) | 是 | Java公开ID，不等于Python内部ID |
| title | string | 是 |  |
| messageCount | integer | 是 | 最小 0 |
| runtimeState | string | 是 | 枚举：NEW, ACTIVE, BUSY, RUNTIME_LOST, TURN_UNKNOWN |
| canContinue | boolean | 是 |  |
| pendingTool | string / null | 是 |  |
| missingParameters | string[] | 是 |  |
| awaitingConfirmation | boolean | 是 |  |
| latestAnalysisId | string (uuid) / null | 是 | Java公开ID，不等于Python内部ID |
| createdAt | string (date-time) | 是 | RFC3339 UTC |
| updatedAt | string (date-time) | 是 | RFC3339 UTC |

### ConversationPage

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| items | Conversation[] | 是 |  |
| page | integer | 是 | 从1开始；最小 1 |
| size | integer | 是 | 最小 1；最大 100 |
| total | integer | 是 | 最小 0 |

### ChatAction

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| type | string | 是 | 枚举：navigate, retry, confirm, cancel |
| label | string | 是 |  |
| target | string / null | 是 | 固定前端路由 |
| value | string / null | 是 |  |

### Visualization

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| type | string | 是 | 枚举：line, bar, metric |
| title | string | 是 |  |
| x | string[] | 是 |  |
| series | object[] | 是 |  |

### ToolResult

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| tool | string | 是 |  |
| status | string | 是 | 枚举：completed, partial, failed, running |
| summary | string | 是 |  |
| data | object | 是 | 按工具定义；结构化taskId转换为Java analysisId |
| visualizations | Visualization[] | 是 |  |
| actions | ChatAction[] | 是 |  |

### ChatMessage

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| messageId | string (uuid) | 是 | Java公开ID，不等于Python内部ID |
| sequence | integer | 是 | 会话内单调递增；最小 1 |
| role | string | 是 | 枚举：user, assistant, tool |
| type | string | 是 | 枚举：text, parameter_request, confirmation, tool_progress, result, error |
| content | string | 是 |  |
| tool | string / null | 是 |  |
| missingParameters | string[] | 是 |  |
| analysisId | string (uuid) / null | 是 | Java公开ID，不等于Python内部ID |
| result | ToolResult / null | 是 |  |
| createdAt | string (date-time) | 是 | RFC3339 UTC |

### MessagePage

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| items | ChatMessage[] | 是 |  |
| page | integer | 是 | 从1开始；最小 1 |
| size | integer | 是 | 最小 1；最大 100 |
| total | integer | 是 | 最小 0 |

### MessageCreate

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| clientMessageId | string | 是 | 会话内唯一的幂等标识；最短 1；最长 64 |
| message | string | 是 | trim后不能为空；最短 1；最长 8000 |

### ChatTurn

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| conversationId | string (uuid) | 是 | Java公开ID，不等于Python内部ID |
| clientMessageId | string | 是 |  |
| replayed | boolean | 是 |  |
| messages | ChatMessage[] | 是 | 仅本轮新增，含user消息，不是完整历史 |
| state | Conversation | 是 |  |

### HttpSettings

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| url | string (uri) | 是 | 固定服务端http(s)地址 |
| method | string | 否 | 枚举：GET, POST；默认 POST |
| timeoutSeconds | number | 否 | 最大 300；大于 0；默认 10 |
| requestMapping | object | 否 | 内部入参名→对方请求字段 |
| responseMapping | object | 否 | 本地结果名→对方响应a.b路径 |
| summaryField | string / null | 否 |  |

### AlgorithmDefinition

python必须绑定localTool且http为空；http类型相反。名称不可修改。

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| name | string | 是 | 格式 ^[a-zA-Z][a-zA-Z0-9_-]{0,63}$ |
| description | string | 是 | 最短 1；最长 2000 |
| requiredParameters | string[] | 否 | 最多项 50 |
| kind | string | 是 | 枚举：python, http |
| localTool | string / null | 否 |  |
| http | HttpSettings / null | 否 |  |

附加约束：python/http实现配置互斥，详见第6.5节与OpenAPI allOf。

### AlgorithmList

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| items | AlgorithmDefinition[] | 是 |  |

### LocalTool

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| name | string | 是 |  |
| description | string | 是 |  |
| requiredParameters | string[] | 是 |  |

### LocalToolList

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| items | LocalTool[] | 是 |  |

### LlmSettings

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| baseUrl | string (uri) | 是 |  |
| quickThinkLlm | string | 是 |  |
| deepThinkLlm | string | 是 |  |
| timeout | integer | 是 | 秒；最小 1 |
| maxRetries | integer | 是 | 最小 0 |
| apiKeyConfigured | boolean | 是 |  |
| maskedApiKey | string / null | 是 |  |

### DataSettings

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| dataSource | string | 是 | 枚举：mysql, local_file, baostock, tushare |
| crawlUrl | string (uri) | 是 |  |
| dataDir | string | 是 |  |
| dataCache | string | 是 |  |
| resultDir | string | 是 |  |
| tushareTokenConfigured | boolean | 是 |  |
| maskedTushareToken | string / null | 是 |  |

### Settings

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| llmConfig | LlmSettings | 是 |  |
| dataConfig | DataSettings | 是 |  |

### LlmSettingsPatch

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| baseUrl | string (uri) | 否 |  |
| quickThinkLlm | string | 否 | 最短 1 |
| deepThinkLlm | string | 否 | 最短 1 |
| timeout | integer | 否 | 最小 1 |
| maxRetries | integer | 否 | 最小 0 |
| apiKey | string | 否 | 只写，不回显；最短 1；只写 |
| clearApiKey | boolean | 否 | 默认 False |

### DataSettingsPatch

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| dataSource | string | 否 | 枚举：mysql, local_file, baostock, tushare |
| crawlUrl | string (uri) | 否 |  |
| dataDir | string | 否 | 最短 1 |
| dataCache | string | 否 | 最短 1 |
| resultDir | string | 否 | 最短 1 |
| tushareToken | string | 否 | 只写；最短 1；只写 |
| clearTushareToken | boolean | 否 | 默认 False |

### SettingsPatch

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| llmConfig | LlmSettingsPatch | 否 |  |
| dataConfig | DataSettingsPatch | 否 |  |

## 11. 实施优先级和验收

1. P0：公共响应/校验，股票资料，分析创建/状态/报告；持久化任务、幂等键与报告，完成Vue选股→日期→分析→报告。
2. P1：历史、独立反思、持久化SSE、设置、抓取任务、聊天会话和消息；统一聊天分析任务归属。
3. P2：工具CRUD、CSV/记忆上传、标题修改、逻辑删除。

必须验证：重复请求不重复模型调用；主分析不等待反思；Python重启不伪称恢复；已存报告可读；SSE重连不漏持久化事件；mock明确标记；写死指标不当实测；凭据不泄漏且清除有效；上传失败不损坏旧资料。回测代码、接口与启动方式保持原状。

| 待补齐的适配工作 | 当前现状 | 目标 |
| --- | --- | --- |
| Java任务/事件/消息/报告 | 尚无Java服务 | 数据库持久化、公开ID、幂等 |
| 聊天启动分析 | 直接创建Python任务 | Java统一申请或可靠认领，避免重复 |
| 会话运行态 | 无HTTP探测，可能静默替换会话 | 内部探测或保守RUNTIME_LOST |
| 输入文件并发 | 独立入口未统一协调 | 同股票租约或不可变快照 |
| 反思结束状态 | 主任务失败可能仍pending | Java补齐NOT_APPLICABLE及原因 |
| 凭据清除 | 可能再次读取.env | 明确禁用覆盖 |
| ZIP/CSV上传 | 后缀宽松、ZIP扁平解压 | 类型校验、结构保留、上限与失败保护 |
| 报告来源 | 部分固定值/截断摘要 | null、warnings和真实全文 |

这些是后续智能分析重构要求，文档存在不表示接口已实现。本次只新增文档和OpenAPI，没有修改应用行为。

## 12. 源码依据

- `analyst/Analyst/api_server.py`：现有22个非回测HTTP操作、任务与反思。
- `analyst/Analyst/services/algorithm_api.py`、`algorithm_manager.py`：工具注册。
- `analyst/Analyst/services/chat_models.py`、`chat_orchestrator.py`、`chat_session_store.py`：消息和会话。
- `analyst/Analyst/services/symbol_service.py`、`data_upload_service.py`、`market_data_crawler.py`：资料与抓取。
- `analyst/Analyst/services/runtime_config.py`：配置与凭据。
- `analyst/Analyst/services/analysis_runner.py`、`reflection_payload.py`、`task_event_stream.py`：报告与事件。
- `analyst/frontend/src/utils/analysisStorage.js`、`chatStorage.js`：当前浏览器历史。

