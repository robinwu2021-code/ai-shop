# TDD · 会员营销通用能力：会员接口

> 状态：已实现，测试已写未跑（统一跑）、未部署 · 2026-12-22 · 档位：1（动端点、库表）
> 依据：[会员营销任务清单](会员营销-任务清单.md) 接口-06、接口-07、功能-03、功能-04、功能-12、功能-15；用户 12-22「先做通用功能，再做端上对接，最后统一跑测试」。

## 0 需求与验收

| AC | 验收 | 落点 |
|---|---|---|
| AC1 | 商户按会员号分页看消费记录，只有本主体成交过的单；别家会员、不是这家店的会员查不到 | `BizMemberSaleController.orders` |
| AC2 | 运营端发券记录里有平台发给单个人的，也有商家批量发的；只看某商家的运营看不到别家 | `OpsCouponIssueService` |
| AC3 | 扫会员码能拿到报价用的会员号；不是这家店的正常会员时为空，不给手机号 | `MemberCodeResolveServiceImpl` |
| AC4 | 按会员号查当前门店此刻能用的券，抵扣券、到店兑换券、次卡分得开；抵扣券的券号能直接进报价 | `CounterCouponService` |
| AC5 | `unlinkedBuyers` 是真实数字，按主体和按门店都对 | `MemberPurchaseService` |
| AC6 | 标签可设「多少天没来」：保存当场打上，每天重算，人来了就去掉；商家手工打的不动 | `MemberIdleTagService` |

不做：生日条件、自动发券（功能-15 的另外两项）；端上页面；`MemberServiceImpl` 拆分。

## 1 契约变化

| 接口 | 权限 | 入参 | 返回 |
|---|---|---|---|
| `GET /biz/member/order/list` | `biz:customer` | `memberNo` 必填，`storeNo`、`page`=1、`size`=20（≤100） | 分页，`MemberOrderVO` |
| `GET /biz/member/coupon/list` | `biz:order:create`（与报价相同） | `memberNo` 必填；门店取当前门店 | `CounterCouponVO[]` |
| `POST /biz/member-tag/idle-rule/update` | `biz:customer` | `{tagNo, idleDays}`；`idleDays` 1–3650，空 = 停掉 | `IdleTagVO{tagNo, idleDays, tagged, untagged, skippedFull}` |
| `GET /ops/promotion/coupon-issue/list` | `marketing:coupon:read` | `entityNo`、`couponNo`、`page`、`size` | 分页，`OpsCouponIssueVO` |
| `POST /biz/member-code/resolve`（原有） | 不变 | 不变 | 多一个可空的 `memberNo` |
| 标签相关接口（原有） | 不变 | 不变 | `TagVO` 多一个可空的 `autoIdleDays` |
| 会员统计（原有） | 不变 | 不变 | `unlinkedBuyers` 由固定 0 变成真实值 |

- `MemberOrderVO`：`orderNo, storeNo, storeName, orderChannel, status, currency, payAmount, refundedAmount, createdAt, paidAt, lines[]{title, spec, qty, saleQuantity, quantityUnit, amount, gift}`
- `CounterCouponVO`：`use, userCouponNo, couponNo, title, benefitText, benefitMode, benefitValue, maxDiscountAmount, minAmount, currency, totalTimes, remainingTimes, expireAt`
- `OpsCouponIssueVO`：`issueNo, documentNo, couponNo, title, entityNo, entityName, issueMode, targetDesc, segmentNo, audiences[], planned, issued, skipped, skipReasons[], maxExposureAmount, currency, operatorNo, issuedAt`
- 时刻都是毫秒。
- **库表**：`n_member` 的 V2，`mbr_tag` 加 `auto_idle_days int` 可空。换包前现场要先由 root 执行；没有这一列时标签查询会报错。
- **任务**：`member-idle-tag`，默认每天 03:30（等级重算之后），走任务系统。
- 错误码、权限码、文案键都不新增。

## 2 设计

- **订单从端口读**：`spi/trade/MemberPurchasePort` 由交易域实现，成交口径与商家营业额同一份（`TransactedOrders`），已退款的单也在。会员域不认识订单表。
- **不带门店 = 全主体**：与会员名单同一条规则，要对每家店都有客户权限。
- **「这家店的会员」**：首次成交在这家店，或在这家店有门店档案，与报价认会员同一个范围（`MemberRows.ofStore`）。
- **选券不给核销码**：到店兑换券和次卡的券号里就是核销码，码要由顾客出示，所以 `userCouponNo` 只有抵扣券有。包邮等只在线上下单有用的券不列。门槛够不够由报价判。
- **次卡**：这里指能核销多次的到店券（`times` > 1）。
- **未绑手机的顾客数**：沿用原字段。含义是成交过、名下没有手机号的买家账号数，不分月份；散客没有账号，不算。
- **沉睡标签**：规则存在标签上，一个标签一条。系统打的行 `tagged_by = SYSTEM`，去标签只去这些。按整个主体最近一次下单算；没下过单的不算「没来」；停掉规则后已打上的留着；系统标签不能设规则。
- **接口-07 两组都保留**：会员设置的 `PUT` 还有 b-app 和旧商户 App 在调；「我的券」两个地址内容不同（`/mp/coupon/mine` 只有能下单抵扣的，`/mp/my-coupons` 是整个券包、带核销码），c-app 都在用。

## 5 测试

| 测试类 | 覆盖 |
|---|---|
| `BizMemberSaleFlowTest` | AC1、AC4、AC5、AC6：正常、别家、另一家店、空数据、校验 |
| `OpsCouponIssueListFlowTest` | AC2：两种发放、筛选、受限运营 |
| `MemberCodeHttpFlowTest` | AC3：非会员、别家、同主体另一家店、已拉黑 |
| `MemberSchemaMysqlTest` | V2 在空库和存量库上都执行（要本机 MySQL） |
| `BizEndpointPermTest` | 三个商户端新接口的权限 |

按用户约定只保证编译通过，统一跑。

## 6 上线与遗留

1. 现场 `n_member` 先由 root 执行 `V2__mbr_tag_auto_idle_days.sql`，再换包。
2. 没有单独绑定会员营销库的本地单库模式，主库迁移里没有这一列，要手工加。
3. 会员设置的 `PUT` 等旧商户 App 停用后再删。
