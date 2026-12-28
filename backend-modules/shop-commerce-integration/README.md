# 第三方销售渠道

处理外卖等第三方渠道的接单、履约和售后。门店采购商城由 `ai.neargo.commerce` 独立提供。

从仓库根目录构建并核对成品。

```bash
BUILD_PROFILES=commerce-embedded python3 scripts/check-business-modules.py --package
```

`commerce-api` 定义契约， `commerce-channel` 适配平台， `commerce-core` 管理渠道数据， `commerce-web` 提供宿主入口。独立 `commerce-server` 只提供内部调用。门店授权、平台凭据和回调验签仍须单独满足。

[业务模块与部署说明](../README.md)
