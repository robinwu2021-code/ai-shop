# 餐饮渠道桥接

把餐饮菜单和履约接入第三方销售渠道。餐饮域管理菜单、出餐与库存，渠道域管理外部连接和订单。

从仓库根目录构建并核对成品。

```bash
BUILD_PROFILES=food-embedded,commerce-embedded,food-commerce-embedded python3 scripts/check-business-modules.py --package
```

餐饮服务单独部署时，将 `food-embedded` 换为 `food-standalone`。缺少餐饮入口或销售渠道时构建失败。排除此桥接后，店内点餐不受影响，Pocket 隐藏餐饮平台入口。

[业务模块与部署说明](../../README.md)
