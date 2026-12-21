# AnalystVerse backend

Python 3.12 + FastAPI。启动入口为 `worker_server:app`，固定开发端口 `8010`。

完整安装、示例数据和启动步骤见 [仓库首页](../README.md)。
`requirements.lock` 包含 API、演示分析、数据获取和聊天所需依赖；
可选神经网络预测工具另装 `requirements-model.txt`。真实分析需设置 `BACKEND_USE_REAL_MODEL=true` 和模型密钥。
配置模板为本目录 `.env.example`。密钥和运行时配置不纳入版本控制。
