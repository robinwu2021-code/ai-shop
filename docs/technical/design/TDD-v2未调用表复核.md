# v2 未调用表复核

状态：已实施

## 1. 范围

复核 a32c9c7688 清单中的 10 张仅映射表和 11 张未见调用表。对照生产 Java、Mapper、SQL、集成测试、生成器和部署脚本。仅处理仓库，未查线上数据、未执行删表。

## 2. 实施方案

- 已有替代实现的 9 张表退出当前设计、实体待补登记和业务清单。原版本迁移及它们的独立结构预期继续接受回放验证，单独放在 ddl/history 下的文件仅用于核对。重新出现生产引用时报错。
- 去掉旧营销防重建表脚本和补默认值步骤。保留现场核对及备份流程。历史版本的发布脚本 65 可能仍修改旧表，现场处理时要核对使用的版本。
- 另 12 张表保留并写明用途和当前状态。保留不代表已经上线。详见[分库主清单](../reference/数据库表清单.md)和[历史清单](旧库调用清单.md)。

## 3. 判定依据

| 范围 | 现行路径 | 处理 |
|---|---|---|
| 营销指令防重 | ActivityCommandDeduplicator 调用 RequestIdempotencyPort，统一使用 sys_idempotent | 旧表退出当前定义 |
| 发票通道申请、修订与事件 | InvoiceChannelRequestServiceImpl 通过 ivc_channel_request 记录请求、处理人和状态 | 原三表仅保留迁移与历史审计依据 |
| 发票账户修订、通道路由与事件 | InvoiceChannelServiceImpl 使用 ivc_channel_account 及 ivc_regime_profile 的 active_account_no 和 route_version | 原三表退出当前定义 |
| 开票申请事件 | InvoiceApplicationServiceImpl 写申请主表的操作人、状态和驳回原因，修订表仍用 | 旧事件表退出当前定义 |
| 邮件交付 | InvoiceDeliveryServiceImpl 经 NotifyDeliveryPort 访问 notify_message、notify_delivery | 旧投递表退出当前定义，税务传输记录仍用 |
| 渠道五表、核销明细 | TableHasProducerTest 明确尚未切换，渠道插件仍使用 cim 系列表 | 保留目标映射 |
| 购物车头、订单行组成、到货批次 | 购物车使用行表，头表去留待决。组合商品建单及团购代收尚未启用 | 保留映射 |
| 打印设备日志 | PrintSchemaMysqlTest 校验结构，打印 M4 预留 | 保留映射 |
| 储值发行方及适用门店 | 会员储值迁移方案明确第一期不读写，MemberTargetSchemaMysqlTest 校验发行方约束 | 保留结构 |

## 4. 回退与限制

回退本批提交即可恢复仓库清单。线上是否仍有其他版本、外部消费者或审计数据，需单独核实。旧请求的完整事件历史不能由当前状态字段重建。

## 5. 验收

复核 21 张表互斥分类及替代路径，校验历史表没有新增生产引用。按库重出两份清单、目标结构和字段文档。执行隔离 MySQL 全量回放、实体对齐、清单测试与文档检查。
