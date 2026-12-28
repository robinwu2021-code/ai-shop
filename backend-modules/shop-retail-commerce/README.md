# 零售渠道桥接

连接零售商品选品、渠道订单导入与履约事件。渠道侧保存渠道事实，零售订单和库存仍由零售域管理。

从仓库根目录构建并核对成品。

```bash
BUILD_PROFILES=commerce-embedded,retail-commerce-embedded python3 scripts/check-business-modules.py --package
```

选品草稿、发布版本与命令记录映射宿主库的 `rtl_channel_selection` 系列表。排除此桥接后不提供零售渠道入口及履约事件消费，零售交易和采购商城照常运行。

[业务模块与部署说明](../README.md)
