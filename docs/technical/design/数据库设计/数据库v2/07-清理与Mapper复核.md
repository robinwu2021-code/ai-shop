# V2 三业态库表审查与清理

> 状态：已完成本地库表审查，发布前仍需核对目标库。

> 合并 v2@f208ad60d3 后，05、06、08 按现行分库口径重建。11 个库收录 399 表、8912 列，其中主链 189 表，2887 列待核。外部库存和支付不再纳入本地建库。餐饮分库按部署脚本安装，私有库按 Flyway 单独核对。原 4008 项分类保留在 10，[18 合并差异](18-V2合并字段变更.tsv)对照合并前的 3783 项与现行 06。1177 项退出范围，281 项新增待核，46 项信号变化。退出范围不能视为已整改。
>
> 2026-12-28 后续见 [Mapper、字段和三表联查整改](12-三表联查与整改.md)。本页原有数字为首轮基线，05、06、08 已随交易 V27 与会员 V18 重出。

2026-12-27 · 基线 v2@6b9c4f8cf7 · [工作流和节点](04-三业态工作流.md) · [实施及验收](../../../TDD-三业态工作流与库表清理.md)

## 一、这次核对了什么

先从需求核对零售、餐饮、美业的 19 个节点，再沿门店订单号串联收款、履约和逆向。用[表清单](05-工作流表清单.tsv)按节点筛选，可查到 193 张关联表，含各业态可选支线。查一张表时必须同时选库名。实体列只列出扫描器识别的同库实体绑定，横线也可能表示显式 SQL、JDBC 或外部端口。未挂主链的 274 张表保留，含行业提成规则及平台、支付等独立业务。

本机 MySQL 9 重建 14 库、467 张表、10,881 列。2026-11 的 01–03 记录当时的物理库，本次没有读取或改动共享实例。两次口径不同，不能用表数相减推算删表数。

| 范围 | 重放依据 | 边界 |
|---|---|---|
| n_trade_full，83 张 | n_trade 至 V26 | V23 已有 ord_industry_order_source，V24 含餐饮结账及退菜八表。没有混入旧单库或独立渠道插件迁移 |
| n_industry，86 张 | 06 行业设计中的非美业基础表，加 [food-tables](../../../../../deploy/ume/food-tables/README.md) 的 01、02、07–11、13、15、17、20、21 及美业至 V16 | 包含可选外送及渠道。04、05 的目标已反映在基础稿。餐饮私有 V53 在另一临时库单测 |
| n_member，48 张 | 会员至 V17 | 空库升级结果。旧库如有专题数据，仍可多两张 |
| 其余 11 库，250 张 | schema/ddl 当前设计 | 只说明设计归属。外部库存实际服务结构及主机路由需以部署为准 |

## 二、去掉什么，为什么保留其他表

| 节点 | 结论及依据 | 验证与例外 |
|---|---|---|
| F1–F5 | [私有 V53](../../../../../backend-plugins/shop-industry-food/food-core/src/main/resources/db/industry/food/V53__retire_empty_food_tables.sql) 对照 FoodIndustryTables 的 31 张已退役、17 张已合并、21 张已转商品域的表逐一查行。旧点餐库存账、钱箱、菜单不再承担写入。行业设计稿和生成器移除 fnb_banquet_plan | 仅删名单内无记录的 InnoDB 实体表，逻辑删除也算有记录。缺表跳过。两张原寄存表因改名取数保留。交易库独立时拒绝运行私有迁移 |
| R1 | [会员 V17](../../../../../backend/shop-core/src/main/resources/db/n_member/V17__retire_empty_topic_copies.sql) 处理 prd_topic 和 prd_topic_goods，TopicMappers 通过商品句柄写交易 V11 | 只对带会员标志和旧表特征、无交易标志、主从列序及业务唯一键均匹配 V1、且两表均为空的库执行。任一有行整组保留，用 backend/scripts/migrate-topic-slot-to-n-trade.sql 对账，来源不存在时跳过该来源 |
| F2、F3 | fnb_order_batch.frozen_request 冻结本轮提交，ord_item 保存计价成交行，fnb_core_line_allocation 表达跨轮次分摊 | 并桌、分账和退菜都可能打破一一对应。按原批次追溯，禁止用当前菜品回填历史行 |
| S4、B4、B5 | ord_payment 是实收依据，bty_service_submission.trade_paid_amount 是工单看到的交易结果。bty_service_aftersale 还管补做，ord_after_sale 负责交易逆向 | 以原提交号重查，禁止把两份金额相加。补做无需生成现金退款 |
| S5、F5 | biz_print_fact、fnb_print_fact 留业务打印事实，prn_job、prn_attempt 留投递与重试 | 同一次出品可能重打。按业务来源和打印请求核对，不能按打印次数重记营业额 |

**区分餐饮部署模式**　交易句柄独立时拒绝 MIGRATE。三库独立且使用 VALIDATE 时按实际表、列和唯一键校验，切换前留在主库的 V52 历史不会触发 V53。旧部署若主库同时承担交易，仍允许显式私有迁移，包括单独绑定行业库的混合模式。功能开关不代表迁移授权。

**发布条件**　备份结构与数据，停旧版本、导入任务和其他旧表写入方，直到迁移与核对完成。查空与 DROP 为两条语句，有并发写入时禁止运行。先在副本核对业务库和待删除清单。版本管理保持增量，DDL 不能依靠事务回滚，回退旧版前从备份恢复原结构及数据。已跳过的非空表后续需先归档再单独处理，Flyway 不会自动重跑。分库若曾在主库启用外送或渠道，须在停写期间按门店、购物车和渠道原单核对四表，迁入行业库并验证防重键后再切换。此变更未自动搬迁跨库历史。

### 重复索引

重放后比较 information_schema.statistics 中同表可见的 BTREE，按 seq_in_index 排序，比对列名与升降序，排除前缀长度、表达式索引。以普通索引为候选，检查其有序列是否被同表另一索引完整覆盖。下表列出 V25 时的六组。前缀相同的短索引可能更小，须结合真实查询频次、执行计划及写入开销复核，暂不删。

| 库表 | 普通索引 | 覆盖它的索引 | 处置 |
|---|---|---|---|
| n_trade_full.ord_store_order | idx_pickup_code | uk_ord_sub_order_pickup_no_verify_code | pickup_no、verify_code 完全同列同序，仓库未见按名称指定该索引的 Java 或 XML。交易 [V26](../../../../../backend/shop-core/src/main/resources/db/n_trade/V26__drop_duplicate_pickup_index.sql) 只删普通索引，保留唯一键，缺键或顺序有异则跳过 |
| n_trade_full.ord_store_order | idx_entity_status | idx_sub_order_entity_recv | 保留，后者多 created_at |
| n_trade_full.ord_item | idx_store_order | uk_ord_item_store_order_no_line_no | 保留，后者多 line_no |
| n_base.mch_role | idx_mch_role_entity | uk_mch_role | 保留，后者多 role_code |
| n_pay.pay_transaction | idx_stl_payment_order | idx_stl_refund_order_capacity | 保留，后者多 origin_payment_no |
| n_service.ivc_user_carrier | idx_ivc_user_carrier_user | uk_ivc_user_carrier | 保留，后者多 carrier_type、carrier_id |

## 三、字段审查

[字段清单](06-字段审查.tsv)按[规范 §3–4](../02-命名与字段规范.md)筛出 4,008 列，按列去重，多条规则可同时命中。表清单另标出 11 张缺公共列的表，先核只追加流水豁免。扫描只看结构，无法推断存量最大长度、重复值、外部协议、业务枚举或实际空间占用。

| 优先级 | 信号 | 如何处理 |
|---|---|---|
| P1 | 唯一键可空 271 列。ord_payment.record_no 允许空，uk_offline_record_no 不能对空值防重 | 先查离线与线上各来源的空值和重号，再决定分支强制赋值。fnb_check_cart.open_check_no、open_table_no 是进行中购物车的条件唯一键，bty_work_order.appointment_no 允许散客，保留可空 |
| P1 | 编号排序 1,285 列、长度 1,039 列。ord_payment.store_order_no 和 record_no 仍为 varchar(32) | 对照上下游值域及大小写冲突，先扩接收端再改写入端。租户、主体、门店按 32，其余字符串编号按 64 初筛，外部平台编号另核 |
| P1 | 金额后缀 256 列、币种类型 50 列、数量类型 28 列。如 ord_payment.amount_minor 是 bigint，quantity 是 decimal(20,6) | 目标为最小货币单位的 *_amount 与 currency。迁移需同步显式 SQL、报表和序列化，禁止重复换算。数量先验整数位上限再决定是否收窄 |
| P2 | 公共列类型 784 列、时间类型 770 列、时间后缀 101 列、状态宽度 279 列。ord_payment.status 为 varchar(10) | 对照 bigint unsigned 主键、版本与操作人类型。区分时间点和时长，核时区后迁 datetime(3)。与枚举对照再扩至 varchar(24) |

**已落地的字段修复**　B2、B3 用[美业 V16](../../../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V16__align_service_fields.sql) 对齐 3 张表、16 列。工单码与加项的 9 个业务编号扩至 64，加项开始、预计结束时间保留毫秒，状态扩至 24。ItemProposals 在待确认时把工单号写入 open_key，该列同时扩至 64，保留条件唯一约束。过敏提醒、工单码和加项的版本默认值改为 0，已有版本不重置，CustomerAllergyStore 显式设置首版 1 的语义不变。曾接管 Flyway 的行业库须先升至 V16 再启用新版本校验。执行 ALTER 前预留维护窗口，回退旧代码前检查长编号和时间精度，不直接缩列。

本轮未批量改名、缩列或把条件唯一列设成非空。金额别名、快照、只读投影应按写入契约逐项确认。

## 四、Mapper 对账

- F2 的 DiningDeliveryMapper 与三张 DiningChannelMappers 走行业句柄，外送和渠道装配注入行业事务管理器。启动按功能检查行业表和防重键。F3 八表仍走交易库。图片引用检查使用 ind_config_revision.policy_version_no。
- S6 的 RefundExecutionMapper 改用 TradeSqlMapper，取消不存在的 ord_refund_execution 的通用增删改查。现金退款继续用 ord_refund_obligation。积分分支仍需其独立协议表。
- B1、B2 的预约和工单及 R1 的主从专题已加入路由断言。脚本还会校验流程引用的库表和清单变化。

[三库 Mapper 待核](08-Mapper待核.tsv)逐条列出路径与方法，共 75 条信号。其中交易库的 68 条都追溯到过往或独立模块的建表稿，附来源路径和处置建议。建表来源仅作定位，不能直接在新库执行旧版脚本。按文件和方法计数，同表允许出现多次。扫描全仓识别 479 个 Mapper、1,803 条语句，其中 424 条动态或无法展开，未断言可用。无固定句柄的 JDBC 只尝试匹配库，不能证明运行时选库正确。

| 范围 | 现象 | 处置 |
|---|---|---|
| 行业 2 条 | ReservationPreorderMapper 实体缺 cutoff_at、selection_snapshot，FoodBusinessOperationsMapper 的显式插入已提供这两列 | 保留部分投影，禁止直接套用通用插入 |
| 会员 5 条 | PmtActivityParticipantMapper 的实体缺 pmt_quota.quota_no，ensure 已在显式插入时生成编号。BrandPromotionCostServiceImpl 的四处 SQL 需要 rule_version_no 或 payload_hash | 额度写入保留 ensure 路径，另核品牌规则版本和幂等摘要语义，不能把 rule_no 当版本号 |
| 交易 33 个实体、35 条 SQL | 包括 cim_* 独立插件、可选 fnb_menu_channel_binding、旧零售渠道、权益、履约及积分退款。其中 25 条涉及 ord_points_refund_binding、ord_points_refund_execution，另有两条涉及 ord_refund_coupon_scope | 先按启用模块核 CommerceSchemaValidator 和旧版迁移。仅装 V26 不足以支持这些分支。未将缺表映射到相似的现金或商品表，未在交易库擅自增加协议表 |

## 五、复验

在仓库根目录执行，PATH 先放 MySQL 9 的 bin。临时实例禁 TCP。更新节点时修改工作流 Markdown 和 SVG，执行第二行生成三张 TSV 后审查差异。后续检查用第三行。可加 --details 指向独立目录保留全量诊断。

```bash
python3 scripts/test-workflow-db.py
python3 scripts/review-workflow-db.py
python3 scripts/review-workflow-db.py --check
python3 scripts/check-ddl-vs-flyway.py --lib n_trade --lib n_member --lib n_industry --check
python3 scripts/ddl-standard.py --check
python3 scripts/gen-target-ddl.py --check
python3 backend/scripts/gen-trade-design-test-schema.py --check
python3 backend/scripts/gen-trade-entities.py --check
node scripts/check-sql-portability.mjs
```

三库设计与私有迁移差异登记仍有 96 处，其中交易 19、会员 3、行业 74。登记检查核对新增与过期项，设计一致性还需按差异表逐项处理。本次补登的既有差异含桌台先付、厨显主键、排队约束、赠送与份、通知、打印和退菜动作。
