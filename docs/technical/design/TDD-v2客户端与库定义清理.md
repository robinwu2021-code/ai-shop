# v2 客户端与库定义清理

状态：v2 仓库已拆分，生产部署和数据库操作不在此次变更范围。

## 1. 客户端范围

1. 运营后台、独立收银台 H5、官网保留。消费者小程序、H5 和 iOS 离线资源迁至 [c-miniapp](https://codeup.aliyun.com/67221143cff8dd759318ddd9/p2027/c-miniapp)，商家 App 下线。独立发布的消费者 H5 仍挂载到 `/c/`。
2. 用 `npm run type-check` 和 `npm run build:web` 检查三个站点，用 `python3 scripts/tests/test-v2-cleanup.py` 检查依赖和迁移映射。
3. 按[正式数据库清单](../reference/正式数据库清单.md)区分部署库、独立服务和历史设计。保留用于兼容测试的迁移。检查迁移路径和[分库清单](../reference/数据库表清单.md)，禁止在业务数据库执行清理脚本。

## 2. 回退

从 v2-bak 恢复需要的文件和配套锁文件。仓库备份不包含签名私钥、服务器数据或外部离线工程。

## 3. 启动配置兼容

`GET /mp/config/bootstrap` 继续返回 `merchantApp` 原有三个字符串字段。只读取 `SHOP_MERCHANT_APP_IOS`。移除 Android 地址和版本清单文件配置，`android` 和 `androidVersion` 固定为空串。用测试检查旧配置不再绑定、iOS 地址保持可用且缺省为空。
