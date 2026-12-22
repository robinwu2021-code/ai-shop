# TDD · 会员营销通用能力：归因、邀请奖与迁表

> 状态：已实现（未部署，测试待统一跑）· 2026-12-22 · 档位：1（动库表、配置、换读写的库）
> 依据：[会员营销任务清单](会员营销-任务清单.md) 库-11、代码-12、库-09 其余、库-10、代码-09 剩下的包；用户 2026-12-22 五条决定。

## 0 需求与验收

| AC | 验收 | 落点 |
|---|---|---|
| AC1 | 一个顾客扫了 A、B 两家店的码，两家的归因都在；同一家店只有一条，由唯一键保证 | `n_member` V6 |
| AC2 | 好友登记时不发奖；好友首单付清满 7 天、期间没有整单退掉，双方各得一次券 | 任务 `fission-reward-grant` |
| AC3 | 任务重复跑、中途失败后重跑，不多发；改动前登记的邀请不再发 | `pmt_invite` |
| AC4 | 集单、求团、报价修订、首页推荐位读写门店交易库；到店访问读写会员营销库；主库的旧表没有代码再碰 | `n_trade` V11、`n_member` V7 |
| AC5 | 求团、到店访问、运营发券不在 `marketing` 包里；接口地址、方法、权限码一个不变 | 搬包 |
| AC6 | `period-cutoff` 没有自带的定时触发，只由任务系统调 | 任务 |

不做：拼团、集单的商户页面；旧营销活动 `mkt_campaign` 的下线；现场执行任何脚本；临客登记的实际搬迁（归美业那条线，这里只把两处文档写成一致）。

## 1 契约变化

- **库表**
  - `n_member` V6：`mkt_attribution` 唯一键从 `(user_no)` 改成 `(user_no, entity_no)`，`entity_no` 非空、默认空串。
  - `n_member` V7：`pmt_invite` 加 `reward_on`、`first_paid_order_no`、`first_paid_at`、`reward_retry_at` 和一个索引；新建 `mkt_store_visit`。
  - `n_trade` V11：`cmt_period`、`rfq_request`、`rfq_request_interest`、`rfq_quote` 的毫秒列改 `datetime(3)`（UTC），金额列改 `_amount`；新建 `rfq_quote_revision`、`prd_topic`、`prd_topic_goods`。
- **配置**：加 `shop.fission.reward-after-days`（环境变量 `SHOP_FISSION_REWARD_AFTER_DAYS`，默认 7）；删 `shop.job.period-cutoff.cron`（`SHOP_JOB_PERIOD_CUTOFF_CRON`）。
- **任务**：新增 `fission-reward-grant`（建议每小时第 10 分钟）；`period-cutoff` 改由任务系统触发（原来每分钟第 30 秒）。
- **端口**：`AttributionPort` 加 `attributedMerchants`；`ContentSlotPort` 删除，首页取货在商品域内部完成。
- **接口、权限码、文案**：不变。对外返回的时间仍是毫秒。

## 2 设计

### 2.1 归因每个主体一条（库-11）

- 裁决规则不变，只在同一主体内比较。下单按订单所属主体取归因，「我的店」列出全部有效归因，最近的在前。
- 只带邀请人或渠道的归因没有主体，存空串。空值不参与唯一比较，存空值挡不住重复。
- `attributedMerchant` 保留，含义是「最近一次归因的那家」。

### 2.2 邀请奖（代码-12）

| 状态 | 含义 | 怎么来 |
|---|---|---|
| `INVITED` | 已登记，没有付清的单 | 好友登记 |
| `QUALIFIED` | 首单已付清，等满期限 | 付清事件 |
| `REWARDED` | 双方都发了 | 任务 |
| `INVALID` | 首单在期限内整单退掉 | 退款事件 |

- 首单是付清时间最早的那张，线上单和柜台单都算。事件乱序到达时，更早的一张会换掉已记的那张。
- 首单在期限内整单退掉就不发，之后再下单也不补。满期限以后才退的照发，发了不收回。
- 防重分两层：行状态变成 `REWARDED` 后不再被挑中；券带固定的键，状态没写成时重跑也只发一次。
- 发不出（券停用、超量）时记下原因，6 小时后再试，不挡后面的行。
- `reward_on` 默认 `REGISTER`：已有的行和换包期间旧程序写的行，奖励在登记时发过，任务不碰。

### 2.3 迁表（库-09 其余、库-10）

| 旧表（主库，专题在会员营销库） | 新表 | 搬数脚本 |
|---|---|---|
| `pmt_period` | `n_trade.cmt_period` | [migrate-period-rfq-to-n-trade.sql](../../backend/scripts/migrate-period-rfq-to-n-trade.sql) |
| `mkt_request`、`mkt_request_interest`、`mkt_quote` | `n_trade.rfq_request`、`rfq_request_interest`、`rfq_quote` | 同上 |
| `mkt_quote_revision` | `n_trade.rfq_quote_revision` | 同上 |
| `n_member.prd_topic`、`prd_topic_goods` | `n_trade` 同名 | [migrate-topic-slot-to-n-trade.sql](../../backend/scripts/migrate-topic-slot-to-n-trade.sql) |
| `mkt_content_slot` | `n_trade.prd_topic`、`prd_topic_goods` | 同上 |
| `mkt_store_visit` | `n_member.mkt_store_visit` | [migrate-store-visit-to-n-member.sql](../../backend/scripts/migrate-store-visit-to-n-member.sql) |

- **推荐位并进专题**：位子的 `kind` 就是 `topic_type`，货号从 JSON 列拆成一行一个。运营端的推荐位接口只看推荐位类型，专题接口只看专题类型，互不混。归档由推荐位服务自己做，不再经通用归档。
- **跨库 join**：报价、专题商品原来 join 商品表，专题搬到商品所在的库后可以直接 join；求团不再借库名前缀跨库。
- **到店访问**：时间列 `visited_at` 存 UTC，取代毫秒列 `at`。

### 2.4 搬包（代码-09）

| 内容 | 新位置 |
|---|---|
| 求团与报价 | `trade.rfq`，控制器在 `trade.api` |
| 到店访问、运营发券 | `promotion` 现有分层 |
| 首页推荐位 | `product` 现有分层 |

`marketing` 没有拆空，剩旧营销活动：`CampaignPortImpl`、`CampaignJson`、`MktCampaign` 及其 Mapper、`CounterCampaignFence` 及其 Mapper。`CounterCampaignFence` 的类名登记在 `h2-fixture-policy.json` 里，旧活动下线时与表一起删。

### 上线先后

1. 停写窗口开始：停掉集单、求团、专题、推荐位的写入。
2. root 执行 `n_member` V6、V7 和 `n_trade` V11。旧程序不读写 V11 改动的表；V6 之后旧程序照旧每人一条，空主体写成空串（按代码判断，没有实跑）。
3. 执行前两份搬数脚本，按脚本里的核对决定提交还是回滚。
4. 换包。
5. 执行到店访问的搬数脚本。换包后旧表不再增长，所以放在换包后。
6. 在任务系统里登记并启用 `fission-reward-grant`、`period-cutoff`。**不登记，邀请奖就不会发，集单到点也不会截单、不会退款。**
7. 旧表留作核对，删除另排。`n_member` 的 `prd_topic`、`prd_topic_goods` 确认搬完后再加迁移删。

## 5 验证

按约定这次不跑 Java 测试，最后统一跑。已做的：

- `mvn -pl shop-app -am test-compile` 通过。
- 搬包前后 `shop-core` 的接口映射与权限注解逐条比对，相同。
- 测试建表脚本、交易库实体的生成器 `--check` 通过。
- 三份搬数脚本和迁移没有在 MySQL 上执行过。

| AC | 测试（待跑） |
|---|---|
| AC1 | `M6aStoreAttributionFlowTest`、`ProxyOrderFlowTest` |
| AC2、AC3 | `FissionRewardFlowTest`、`CouponMarketAndUsageFlowTest`、`MerchantCouponTemplateFlowTest` |
| AC4 | `TradeSchemaMysqlTest`（要 MySQL）、`ContentSlotFlowTest`、`StoreAcquisitionFlowTest`、`BizDashboardAndReviewFlowTest`、`PhaseOnePointsCampaignTest`、`DesignTableNameTest` |
| AC5 | `ArchitectureTest`、`MemberMapperRoutingTest`、`ModuleTxManagerConventionTest`、`EndpointSnapshotTest`、`ApiContractTest` |
| AC6 | `ScheduledJobConventionTest` |

## 6 遗留

- `MemberServiceImpl.scannedInto` 仍按「最近一次归因的那家」判断，顾客在多家店有归因时，先扫的那家会判成没扫过。应改成按主体查归因来源；`member` 包不在本次范围。
- 按活动发奖的券和份数取发放时活动上的配置，不是登记时的。
- `mkt_attribution.expire_at` 仍是毫秒列。
- `MemberSchemaMysqlTest` 写的迁移条数还是只有 V1 时的数，要等 V2–V7 各条线合到一起再改。
- `gen-trade-design-test-overlay.py --check` 在本次改动前就不通过（`uk_ord_split_share_share_no`），没有处理。
- 临客登记的归属统一写成行业库 `ind_guest_registration`（用户 2026-11-29 定），表和代码还没搬。
