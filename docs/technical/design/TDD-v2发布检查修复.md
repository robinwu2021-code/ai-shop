# v2 发布检查修复

状态：已实施

## 1. 边界

检查覆盖本仓实际装配模块，独立服务与本地路由分开核对。保留旧客户端可访问的已发布路径和权限。数据库核对只在临时实例执行，不变更共享库。

## 2. 实施计划

- 门店单 MySQL 验收复用指定模板。仅当未指定且默认模板缺失时，使用仓内 schema-mysql-test.sql 在回环实例创建随机模板，复制表结构后清理。显式模板缺表时报告错误。

1. 官网以 V150、V221、V649 的新订阅额度为准，核对旧种子升级与空库补种。发票校验保留原错误码，去掉无占位符的多余参数。
2. 核对运营端导航、接口角色矩阵和非 ORM 持久化归属。独立服务的契约不代表本地实现，待接入的能力仍由运营端禁用。
3. 对照行业库迁移、独立部署脚本与现行设计，核对表名和唯一性。旧版表设计仅供追溯。
4. 重建文档，运行共享检查、官网测试、生产构建、临时库对比及干净 HEAD 的推送检查。

## 3. 兼容路径

由网关现有路径别名过滤器在进入控制器前改写。方法、参数和权限保持不变。

| 旧地址 | 现行地址 |
|---|---|
| `/biz/funds/overview` | `/biz/fund/overview` |
| `/biz/funds/daily` | `/biz/fund/daily` |
| `/biz/funds/reconcile` | `/biz/fund/reconcile` |
| `/biz/funds/payouts` | `/biz/fund/payout/list` |
| `/biz/funds/rates` | `/biz/fund/rate/list` |
| `/biz/funds/accounts` | `/biz/fund/account/list` |
| `/biz/store/settings/public-phone` | `/biz/store-public-phone/update` |
| `/biz/x/beauty/customer-allergy/save` | `/biz/x/beauty/customer-allergy/update` |

## 4. 核对边界

- 实体按模块迁移、主库合并脚本和仓内建表快照核对。审计表依配置区分两种列结构。服务库快照中的发票申请和开票档案各有三列在独立 invoice 迁移中缺失，独立部署需另核对。
- 行业库核对在临时库依次回放模块迁移与 flyway-map.json 登记的独立部署 SQL。通过不代表线上已执行。
- 打印提交回调按导出号认领，批处理仍按队列顺序。首次认领时间截断到毫秒。发票同号重开与期末提醒使用独立测试场景。

## 5. 门店订单回归

已有模板时，5 个门店订单与库存测试类共 228 项通过。将行业订单用到的 ord_pricing_definition 一并复制后，空 MySQL 9 实例上同样通过 228 项，无跳过。结束后只保留系统库。
