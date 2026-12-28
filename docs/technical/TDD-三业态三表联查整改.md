# TDD · 三业态三表联查整改

## §0 需求与验收

遵循 [上轮处置方案](design/数据库设计/数据库v2/12-三表联查与整改.md)。本轮基线 96cf380ac9 的 11 清单按原顺序编号 1–50。验收为单条 SQL 至多三表、零新增豁免、数据一致性及分批性能验证，不涉及共享库变更。

初轮验收按 §2 的 AC1–AC5 执行。后续性能验收见 AC6–AC8，涉及美业 V17、V18 与交易 V28。AC1 对应 F2–F4，AC2 对应 B1、B3–B5，AC3 对应 R1、F3、S1、S5–S6，AC4 对应平台 S1。AC5 由脚本、预推送和逐项清单核对。表名和查询入口按 [13 逐项清单](design/数据库设计/数据库v2/13-联查逐项整改.tsv) 的原涉及表及文件列查阅。

**上轮结果（V28 / V18）**　本机对照拆分前 96cf380ac9。合并后预约看板与逾期提醒组合 P50 降低 7.6%，已付复查与当前绑定组合降低 18.7%。交易 100 笔样本八个场景的 P50 降低 10.8%–80.6%。最终各组及 SKU 扩样的 P95 也低于基线。§5 保留初测波动、样本定义和各轮证据。未验证生产并发吞吐与触发器写放大。上线前按 §3 复核。

**本轮状态（AC22–AC24）**　餐饮后付、美业预留、确认、开工及看板在 §5 的 21 组正式对照中均达到对应的本机目标。并发按各轮中位数比较吞吐与 P95，单会话比较延迟。原 SQL 片段、端到端调用和持续热点不在这个结论内。见 [逐轮结果](design/数据库设计/数据库v2/16-两项性能复测.tsv)。

**AC18–AC21 历史结果**　美业 V20、交易 V31 和 V32 已在本机隔离库验证。AC19 延时与 AC20 无覆盖门店的 SKU 样本达到本轮读取目标。AC18 看板单会话 P95、AC21 后付建单及部分美业写入仍有退化。读写无退化门槛未通过，暂不放行。详见 §5 和 [逐轮结果](design/数据库设计/数据库v2/15-四项性能复测.tsv)。

**上轮四项遗留**　交易 V30 与美业 V19 代码已实现，原 25 个触发器保留 9 个，读投影列保留 5 个。三表和一致性回归通过。五项中四项未全部达标，详见 §5 AC13–AC17，暂不放行。

**上轮写入复核**　交易 V29 和美业 V19 已实现，25 个触发器保留 10 个，10 个读投影列保留 5 个。样本内死锁和超时为零，读写性能仍有未达项，详见 §5 AC9–AC12。

写入复核按 AC9–AC12 执行。零售关注类目改名、商品换类、门店销售与退款。餐饮关注点单、支付和退款。美业关注预约、接待、开工、履约、复查与解绑。沿用 §3 各表及 13 清单，审查上轮 25 个触发器与配套索引。目标为数据一致、单条不超过三张表，读写与拆分前对照，无样本依据的场景不作保证。

五项回退按 AC13–AC17 实施。对照拆分前、上轮和本轮，核对查询成本、锁、正确性及分位数。仅在本机隔离环境验收。

本轮追加 AC18–AC21，基线为 5a847968a5 和拆分前 96cf380ac9。按 §2 验证四项回退，保留上轮验收历史。

本轮 AC22–AC24 从 fdc5c103da 继续，按真实后付建单、预约与开工路径对照，保留原片段作为独立参照，不改变三表上限。

## §1 设计

优先在同一事务内按范围批取、用业务键缓存，避免逐行补读。保留租户、主体、门店、数据权限和软删过滤，分页前确定过滤和排序。权限不得跨请求缓存。涉及履约和支付的条件写先锁定相同事实、核对版本，保持并发互斥。不得通过包装视图、改名或漏扫规避上限。

## §2 实施计划

- [x] AC1 餐饮 13–34，优先按份、行、批次和原单追溯账单归属，再处理出品。验证并桌拆份、空单、订单状态与营业日。
- [x] AC2 美业 1–12，预约资源时段、履约原子写、交易绑定及售后重查。验证状态、时间边界、并发旧版本、缺失可选行。
- [x] AC3 交易 35–41，迁店阻断、商品快照、原支付和促销分摊、结账与渠道履约。验证退款、金额、排序及重复回调。
- [x] AC4 授权与门店 42–50，分段读取授予范围及门店主体，验证停用、撤权和跨店。
- [x] AC5 复跑严格扫描和库表清单，按原编号保留逐项去向。在本机 MySQL 9、Java 或等价夹具对照数据、SQL 次数和耗时。

### 性能复核与优化（起点 7eacc78c60）

目标是每组端到端查询耗时不高于拆分前 96cf380ac9，查询仍遵守三表限制。用原夹具在同实例按相同顺序与相同数据复跑，比较预热后中位数并报告 P95、查询数和差异。拒绝跨事务复用未核实的状态，保留读一致性和写锁。

- [x] AC6 预约占段与结算复查。先记录执行计划，再压缩批量读取，核对有效期、无效父记录、跨批排序及绑定版本。
- [x] AC7 交易七组。记录原始执行计划，减少冗余投影、重复参数和中间结果。核对会员、冲正、原单、类目、状态、金额与排序。仅在确需补索引时新增增量迁移。
- [x] AC8 用原夹具测交易及美业，严格三表扫描和库表检查回归。区分未达标项和已验证项。

### 写入性能复核（起点 380ac64e86）

- [x] AC9 在本机 MySQL 9 独立重放交易 V27、V28 与美业 V16、V18。并发提交相同工作流，记录吞吐、P50、P95、锁等待与死锁。另用两个事务交错验证热点，区分正常序列化、锁反转及超时。
- [x] AC10 零售和餐饮。核查交易七个触发器、五处索引变动的写入方、读路径与执行计划，先测改类目及退款归属。去掉引起放大且可按请求读取的投影，保留账单与门店隔离。
- [x] AC11 美业。核查送审八个、预约十个触发器及四个索引。先复现父子反向锁、空范围更新及多时段写入，再按已有业务键缩小写集。验证跨店、软删、换绑、冻结、全局排序及可见性。
- [x] AC12 清理用新增迁移，配套设计、启动核对、测试和回退说明同步更新。在独立库复测读写与锁，复跑三表检查，记录未达到的目标及适用范围。

### 五项性能回退（起点 ff88b46dff）

- [x] AC13 履约。追踪开工实际调用路径，先用 12 个时段验证逐条访问与关闭、缺量的异常语义。按资源与数量合并已确认时段的校验和扣减。在持有资源锁时执行，保留先校验全部再写和受影响行检查。对比原核销片段及含容量扣减的完整写入片段。
- [ ] AC14 SKU。逐对测 100 / 300 行快照，按执行计划和映射开销改善小页，验证类目变化、空价和双游标。只复用当前读快照内的数据。
- [ ] AC15 餐饮。核查后付建单的唯一写入口，复用已锁意图的幂等键，增量迁移取消重复查询。锁内只解析一次冻结的库存方案，按来源行与组件做本次建单的报价索引，核对套餐子项的数量、单位及分摊。验证普通单、跨店、历史回填、账单和支付归属。同步测试建库、清单、部署与回退说明。
- [ ] AC16 预约看板。按查询实际耗时优化占用、重复来源和逾期过滤，保留丢失项目、技师变更、结束和按份还原语义，避免恢复可变字段的索引锁反转。
- [ ] AC17 延时。减少不必要的往返或投影，核对跨店和已删除占用。两档并发每批报告 TPS、P95 和行锁等待。回归三表扫描、设计与迁移、生成器及原生测试，有波动或未达项单列，原始轮次见 [14 读写并发复测](design/数据库设计/数据库v2/14-读写并发复测.tsv)。

### 四项复测（起点 5a847968a5）

- [ ] AC18 预约看板。测量占用合并、技师与逾期的实际成本。试验有序覆盖和父记录同步的定向索引，核对丢失项目、改派、换人、跨店与先后顺序。测开段关段和锁交错后决定取舍。
- [x] AC19 延时。复用预约的逾期路径，优化跨度聚合与来源读取，保留时段边界和缺失来源语义。看板和延时按同样本复测 P95 和 4、8 并发吞吐。
- [x] AC20 商品快照。试验只读过程按门店覆盖记录分支，SKU 号分页时将类目名与商品同次取回，更新交易建库和三表扫描，保留门店覆盖、零值、软删除及增量游标。避免恢复写扩散或使用不保证一致性的长效缓存。
- [ ] AC21 餐饮建单。逐项评估订单索引重叠、核销码唯一性、门店查询和退款锁序。对比迁移前后并发成本，校验批次与账单归属。保留原来源行压力场景，另按后付建单写入支付组与行号，核验结账前来源批次为空。同步迁移、设计、生成物、工作流清单及原生测试，保留全库三表上限。所有试验均限独立本机实例，未达标项单列。

### 两项复核（起点 fdc5c103da）

- [x] AC22 餐饮后付。核对新支付组和点菜单的写入及后续刷新。用同事务的新单事实初始化投影，保留原刷新入口处理后续变更。核对店员、顾客、自取、零金额、重放与真实 SQL 刷新结果，按 4、8 并发验证。
- [x] AC23 美业写入。在原资源根锁及事务内批量写明细，合并时段读取，开工复用已锁定事实。验证缺格、关闭、超量回滚、多批次和争抢。比较相同业务动作的锁、吞吐与 P95。
- [x] AC24 看板。分析占用聚合和来源查询，控制中间结果和数据库往返，不跨快照缓存。核对缺失项目、跨店、换人、同源多时段和提交可见性。单会话及并发与上轮和拆分前对照，复查三表限制与设计清单。

## §3 兼容与回退

不创建业务表。若确需改字段，先在本节记录写入方、回填及回退依据。无公共接口和权限码变更。执行环境为独立工作树和本机测试实例。

### AC22–AC24 复用 V20 与 V32

无新迁移、索引、触发器、投影列或跨请求缓存。餐饮只在支付组与门店单同一建单事务内初始化投影。美业沿用占用版本、锁序与原有唯一键。服务及其 Mapper 同批部署或整批退回 fdc5c103da，保留原库表，不需要数据补写。灰度时核对新点菜单与通用刷新结果、桶计数与占用状态，分别观察热点资源锁等待、事务吞吐和 P95。若出现投影或容量不一致，或同负载读写退化，停止扩量并回退应用。

### AC18–AC21 美业 V20 与交易 V31、V32

本轮不新增触发器、读投影列或跨请求缓存。美业和交易各自按版本前滚，只在本机隔离库执行。上线前排空相关任务和写事务，记录原索引完整定义、迁移历史与权限，评估建索引空间和元数据锁。仍须满足下方 V30 写入方要求。

- **看板与延时**　[美业 V20](../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V20__overdue_access.sql) 将五列索引替换成九列不可见索引。只有逾期查询按语句启用，预约来源和人员改派继续从原路径定位待更新段。关闭段仍清空投影。执行 [V20 核对](../../deploy/ume/beauty-industry-cutover/08-verify-v20.sql)，结果应为 9、0、0，连接池和全局均不得开启 use_invisible_indexes。延时仅读取本次已查的本店资源，用资源号映射人员，允许房间和设备无人员。缺少资源上下文的排班异常保留原入口。回退时停写，配套恢复 V19 五列可见索引和 V19 应用，不能直接将九列索引改为可见。
- **餐饮建单**　[交易 V31](../../backend/shop-core/src/main/resources/db/n_trade/V31__trim_order_indexes.sql) 核对五个索引的完整列序、唯一性、方向和可见性，缺少替代键或有前缀截断时整组跳过。标准库 ord_store_order 从 21 个索引减为 19 个，含主键。升级后复核 SHOW INDEX，跳过的库不得套用实测收益。保留 ord_item 的 idx_store_order，退款锁定按 store_order_no、id 顺序读取，不能只靠中间隔有 line_no 的唯一键。若实际删除过，回退用纠正迁移恢复 idx_entity_status(entity_no,status) 与唯一键 uk_ord_sub_order_pickup_no_verify_code(pickup_no,verify_code)，不更改全局 uk_verify_code。
- **SKU 号分页**　[交易 V32](../../backend/shop-core/src/main/resources/db/n_trade/V32__snapshot_by_key.sql) 在商品数据源安装只读调用者权限过程。先核实应用账户有 EXECUTE 和底表 SELECT，再发布应用。无类型及变更时间过滤、商品号不超过 128 个时使用。仅关闭自动提交且会话为可重复读、门店无任何覆盖行时，商品和类目先关联，再由现有 idx_goods 取 SKU。其余情况取商品、SKU、门店行，页内补类目。全页无有效类目名也可能补读。增量与长清单保留原路径。回退先恢复旧 Mapper，待旧调用清空后用纠正迁移移除过程。不得修改已安装的迁移历史。

### AC13–AC17 交易 V30 与美业 V19

- 美业开工在既有资源锁内执行。以资源、数量和最多 128 个开始时刻为一组，先检查所有组，再按精确时刻扣减。每批写入行数不足即抛错回滚。间断时段之间不做范围扣减。保留 uk_resource_bucket_2。索引选择仍由优化器决定，应用的资源锁负责互斥。
- 逾期提醒使用现有 idx_rcs_overdue 过滤及排序，关联有效项目与预约后才截页。使用中查询按占用号、资源、份数和时间先分组，再核对占用与预约，保持原门店及软删判断，按计数展开。未将改派或换技师时变化的列重新加入索引。
- 收银快照保持一次分页、同一事务内按类目号补名。JDBC 使用基础类型读取金额和数量，立即检查 wasNull，区分零值和缺失。类目只在页内复用，跨请求不能沿用旧名称。
- [交易 V30](../../backend/shop-core/src/main/resources/db/n_trade/V30__write_dine_key_from_intent.sql) 只移除 trg_order_batch_insert。后付单由 IndustryOrderServiceImpl.persist 从已加锁意图取原始幂等键，通过 StoreOrderWriter 写入。OrdSubOrder 不对外序列化该字段，不参与默认选择或普通更新。普通单仍为空。未变更历史回填、退款归属或支付读取。保留 idx_item_batch_order 用于按来源批次查账单，idx_store_order 仍供按订单、主键顺序锁定退款行，不能用按行号排序的唯一键等价替换。

**切换**　先备份表、触发器与迁移历史，暂停后付建单、重试和补偿任务并排空事务。核实没有绕过该入口的旧写入方。V28 已回填存量，V30 不重写。升级前及用新应用写入测试订单后分别检查下列两个计数，均为零方可恢复流量。只在本机隔离库演练。

```sql
SELECT COUNT(*) AS missing_or_wrong_key
FROM ord_store_order s LEFT JOIN ord_create_intent c ON c.pay_no=s.pay_group_no
WHERE s.order_kind='DINE_BATCH'
  AND (c.pay_no IS NULL OR c.idem_key IS NULL
       OR NOT (CAST(s.dine_idem_key AS BINARY) <=> CAST(c.idem_key AS BINARY)));
SELECT COUNT(*) AS unexpected_key FROM ord_store_order
WHERE NOT (order_kind <=> 'DINE_BATCH') AND dine_idem_key IS NOT NULL;
```

**回退**　先停写。恢复 V28 的 trg_order_batch_insert 定义并验证，确认新写单归属正确后才能切回旧应用。采用后续纠正迁移记录恢复动作，不能删除已执行版本记录。若存在缺失意图或歧义，保留原始记录逐单核实，禁止批量猜测归属。美业和 SKU 无新增结构，应用可独立回退。

### AC9–AC12 历史方案，交易 V29 与美业 V19

以下为上轮结构，餐饮按上方 V30 执行。后面的 AC6、AC7 和 V28 回填 SQL 留作历史，只能在旧版本执行。V28 和 V18 先按原迁移安装，再执行增量升级。三业态仍共用原业务表。

|工作流|移除的触发器、字段和索引|保留项及使用依据|
|---|---|---|
|零售商品换类、类目改名、收银快照|trg_category_insert/update/delete、trg_goods_category_insert/update 共 5 个，prd_goods.category_name 和 idx_goods_category。改名无需更新每一件商品|商品、SKU、店价按原游标取整页，再按去重类目号读一次名称，仅在本页复用。全局类目号唯一，软删、缺失、空号返回空名。保留 prd_sku.idx_goods 的市场和租户覆盖，改价会重写索引|
|零售 POS、退款与餐饮结账|无|trg_order_batch_insert 取已创建的建单意图，保留 dine_idem_key。trg_refund_scope_insert 取同租户原门店订单，保留退款 entity_no、store_no。两者只在插入时写，依赖原单、幂等键与归属不变。idx_item_batch_order 支持来源批次，idx_order_store_paid 支持门店销售，idx_refund_store_time 支持门店隔离和日期范围|
|美业预约、接待、履约|bty_unit_scope_bi/bu 两个和 rsv_booking_unit.source_appointment_no。占用头不再反写每个时段单元。idx_rcs_overdue 从九列缩到五列，去掉主体、预约来源、技师和使用组|预约号从实际占用头批取。看板和异常按同一事务快照还原，合并重复投影时保留份数。逾期仍需用有效预约和技师过滤、排序及补齐，保留 rsv_booking_segment.source_appointment_no、resource_personnel_no。bty_segment_scope_bi/bu、bty_booking_segment_ai/au/ad、bty_resource_segment_ai/au/ad 共 8 个，随开段、结束、重开、换人、删除或重建同步|
|美业送审、退款结算复查|bty_submission_scope_bi/bu、bty_order_submission_ai/au/ad、bty_appt_submission_ai/au/ad 共 8 个。去掉送审 order_store_no、paid_opened_at、prepay_confirmed 及 idx_bty_submission_paid、idx_bty_submission_work|bty_current_binding 查有效门店工单后读取任务、当前绑定和送审。bty_due 对已挂单和预付两支取候选，再核对绑定和待开工任务。idx_bty_submission_prepay 的左前缀兼顾工单，idx_bty_binding_submission 用于按送审号查绑定|

两个过程使用调用者权限，单句最多三张表，JSON_TABLE 也计一张。过程按 MAIN 租户处理。每批最多 100 个候选，按观察时刻与主键翻页，返回不超过 100 条，越过无效批后继续补齐。三个截止入参使用微秒精度。只在自动提交且无外部事务时开启只读可重复读，已有事务沿用原隔离级别，调用方需要一致快照时应使用可重复读。一次 CALL 包含多条 SQL，多轮补页仍有扫描成本。应用账户需相应 SELECT 和两个过程的 EXECUTE。

升级前暂停旧读写和定时任务，排空事务并备份表、触发器、过程和迁移历史。用有结构修改和触发器权限的账户按顺序升级至 [交易 V29](../../backend/shop-core/src/main/resources/db/n_trade/V29__remove_category_fanout.sql)，保留下面两条批次与退款核对，结果须为 0。核实交易上表两个插入触发器及四个索引，确认类目触发器、列和索引均已删除。行业库按[美业升级与核对](../../deploy/ume/beauty-industry-cutover/README.md)及 [07 验收](../../deploy/ume/beauty-industry-cutover/07-verify-v19.sql)执行。须核实迁移账户例程权限，留足重建索引的磁盘和维护时间。库表变更隐式提交，旧版本读路径仍引用已删列。恢复流量前如需回退，成套恢复备份、版本历史与匹配的旧应用。恢复流量后先停写并保护新增业务数据，优先前向修复。此次未操作共享库。

### AC6 美业预约与结算（历史 V18）

看板共用有效占用与已用时段的事务快照，按本次预约号、项目号缓存。逾期提醒在 rsv_booking_segment 维护有效占用的 source_appointment_no 和在用资源的 resource_personnel_no，优先消除跨页重复查询。变更与删除在原事务内同步。独立冲突检查只查所需时段字段，未释放未核销的 rsv_booking_unit 保留来源预约号。部署前回填并核对。

在 bty_service_submission 冗余有效工单门店 order_store_no、符合复查条件的工单创建时间 paid_opened_at、预付预约确认状态 prepay_confirmed。通过工单和预约写入时的同步维护，验证删除、冻结、跨店及并发。通过送审、任务、绑定单句复查，参加外部事务。切换前停相关写入并核对三列与父记录。若尚未恢复写入，回退要同时恢复备份、迁移历史及匹配的应用版本。若已恢复写入，先停写保全增量，再按[美业升级说明](../../deploy/ume/beauty-industry-cutover/README.md)处理，旧包会校验版本。

切换时须以有触发器权限的账号执行 V17、V18，并按[美业核对脚本](../../deploy/ume/beauty-industry-cutover/06-verify-read-scope.sql)确认 18 个触发器齐备、四类差异均为 0。预约占用、资源、开工及送审链路在迁移和核对期间均需停写。

### AC7 交易库 V28

- 在原单写入时，从已创建、支付号唯一的建单意图取点菜单批次，写入 ord_store_order.dine_idem_key。结账按租户、门店、先后顺序和该批次查，不跨店认领。ord_item 按来源批次与单号建索引。POS 在门店订单按租户、门店、受理方式与支付时间限定范围。
- ord_refund_obligation.entity_no、store_no 取同租户原门店订单的归属，缺失时不授权。订单号、建单幂等键、订单原始归属均属建单事实，业务流不改写。退款页仍由数据库统一聚合、过滤状态并截页。
- prd_goods.category_name 只用于收银快照。类目号全局唯一，商品新增、改类目时读取当前有效名称，类目新增、改名、删除、恢复时按类目号索引同事务刷新。保留旧版 changed_at 计算。300 行实测增加回表耗时，原 idx_goods 扩为按商品、市场、租户过滤的覆盖索引，保留商品号左前缀。
- 先在独立库验证存量回填和新增。部署须具备触发器权限，暂停相关写入直至回填核对结束。升级前备份数据、触发器和迁移历史，未开放写入时可恢复成套备份和 7eacc78c60 代码。恢复写入后需先停写、保护新增数据并前向修复。如需另行设计回退迁移，需同步恢复旧读取和版本校验，移除触发器、新增索引及四列，将 idx_goods 恢复为仅 goods_no。所有回填保持原 updated_at。

### 回填验收（V28，V29 只执行前两条）

在交易库执行以下只读核对。所有不一致数应为 0，缺失原单的退款义务不得出现主体或门店归属。若有不一致，先保留原读路径并定位缺失的来源、触发器或越过正常建单流程的手工写入。平台类目改名会写入关联商品，SKU 覆盖索引会增加改价成本。美业的开工与释放需要同步派生字段。正式上线前需在实际数据规模上复核写锁时长和索引空间。

```sql
SELECT COUNT(*) AS batch_mismatch
FROM ord_store_order s LEFT JOIN ord_create_intent c ON c.pay_no=s.pay_group_no
WHERE s.order_kind='DINE_BATCH' AND NOT (CAST(s.dine_idem_key AS BINARY) <=> CAST(c.idem_key AS BINARY));

SELECT COUNT(*) AS refund_scope_mismatch
FROM ord_refund_obligation o LEFT JOIN ord_store_order s
  ON s.tenant_no=o.tenant_no AND s.store_order_no=o.store_order_no
WHERE NOT (s.entity_no <=> o.entity_no) OR NOT (s.store_no <=> o.store_no);

-- 仅限 V28
SELECT COUNT(*) AS category_mismatch
FROM prd_goods g LEFT JOIN prd_category c ON c.category_no=g.category_no AND c.deleted=0
WHERE NOT (CAST(g.category_name AS BINARY) <=> CAST(c.name AS BINARY));
```

## §4 验证口径

用原始结果集和业务断言校验。SQL 严格检查覆盖语句及原始片段。性能区分本机样本与生产吞吐，记录样本量、是否预热、测量范围及退化。

补充 AC3。部分 SQL 常量包含枚举，扫描只保留完整可展开常量时漏掉退款列表 page 和 legs。补查 51、52 初轮按业务范围缓存退款义务主键，V28 改为直接按退款义务上的原单归属筛选，保留原分组、紧急状态和游标。扩展只作用于联查原文核对，不能将部分 SQL 当成可执行语句。

## §5 验收与复测

### AC22–AC24 后付与美业

[逐轮结果](design/数据库设计/数据库v2/16-两项性能复测.tsv) 中 old 指该批对照，new 指相同输入下的改动版。before / prior 对照 fdc5c103da，orig / board 对照 96cf380ac9。单会话列出 P50 / P95 毫秒，并发列出每秒完成数 / P95 毫秒。吞吐和 P95 分别取各轮中位数，预热不计入。未采集项标为「—」。各场景仅在同批同输入内比较，单轮有波动。仅用本机隔离 MySQL 9.7.4、可重复读、提交刷盘 1。没有运行生产流量。

#### AC22 餐饮后付建单

IndustryOrderServiceImpl.persist 在支付组插入后创建门店单。旧路径插完门店单又执行通用投影更新和已收款账单检查。EXPLAIN 中主单定位走 uk_store_order_no，25 个相关子查询反复通过 uk_pay_group_no 读同一行。新增索引无法消除这些调用。新路径仅对同租户、同组、无截止时间、未收款的 WAIT_PAY 后付 DINE_BATCH 使用新建事实，沿用原有支付投影字段。预付、已有单及后续收款更新保留通用路径。

|并发|V27|V30|V32 旧路径|V32 一次初始化|
|---|---|---|---|---|
|4|2702.25 / 2.080|2558.4 / 2.218|2429.85 / 2.382|4714.1 / 1.294|
|8|2836.15 / 4.013|2864.25 / 4.024|2853.2 / 4.360|4644.05 / 2.472|

placement 先用同号数据初测，再按实际不同的支付组号和门店订单号正式复测。四版轮换，共用 512 MiB 缓冲池，每线程预热 8 笔，每轮每版 1200 笔，8 轮，两档合计每版 19,200 笔。测意图、支付组、点菜单、明细及原投影更新与账单检查的事务，6 条 SQL 降至 4 条。旧更新从编译后的 StoreOrderProjectionSql.SET 提取。每轮校验幂等键、空来源批次、支付组、行号、状态和投影。V32 每单 redo 中位数在 4 线程 4902 → 3733 字节，8 线程 4859 → 3648 字节。正式轮物理读、日志等待、行锁等待、死锁、超时、重试均为零。未包含库存、报价、远程调用或完整接口。AC21 的 postpay 三次 INSERT 片段没有通用刷新，保留原结果，不把跨口径差值算成收益。

IndustryOrderServiceTest.frozenMenuPriceWritesOriginalOrderItemsAndRealTaxSharesThenRetainsQuote 覆盖店员、顾客、自取、堂食、零金额、后付重放及先付仍刷投影。StoreOrderProjectionTest.newPostpayProjectionMatchesRefresh 对两种渠道逐列比较新建和强制刷新的整行。

#### AC23 美业预约与开工

保留排序后的资源根锁。预留按资源和数量分组，最多 128 格一次读桶号，新桶直接写数量和版本，已有桶仍按容量条件累加。12 行占用由 12 次写入合为 1 次。确认和开工先校验计划与开放状态，条件更新的命中数必须等于本批时段数。开工返回同一锁定行及成功更新后的状态、版本和时间。EXPLAIN 显示占用走 idx_booking_hold_unit_2 读 12 行，容量按 uk_resource_bucket_2 做 eq_ref，每行匹配 1 格。新资源的扣减走 idx_resource_bucket_1 范围 12 行，无新增索引。

|动作|并发|V19 索引对照|本轮|V20 上轮代码|本轮|
|---|---|---|---|---|---|
|预留|4|155.0 / 31.6545|234.6 / 21.2025|148.5 / 34.820|206.8 / 25.3175|
|预留|8|145.4 / 67.8475|232.8 / 43.327|133.9 / 77.1195|198.7 / 53.205|
|确认|4|264.0 / 18.782|356.3 / 13.388|243.55 / 20.2845|380.0 / 13.752|
|确认|8|281.4 / 37.4185|373.35 / 26.3675|226.05 / 48.6755|344.0 / 29.1565|
|开工|4|378.9 / 12.6595|388.85 / 12.0705|355.15 / 14.496|375.3 / 12.978|
|开工|8|385.05 / 25.654|387.95 / 24.9185|319.5 / 32.9905|339.3 / 30.1855|

两个独立夹具均调用真实 BeautyBookingServiceImpl 的 reserve、confirm、start 及事务提交，旧版取 fdc5c103da。V19 对照仅将旧夹具的 idx_rcs_overdue 恢复为五列可见定义，V20 扩样保持两端结构相同。每线程预热 6 次，正式每轮 35 次，8 轮轮换顺序。每组每版共 3360 个独立房间，每个预留一小时、确认、第十分钟开工。核对每次版本及最终占用状态、每格核销、桶计数和实际使用段来源。两组正式轮行锁等待、死锁均为零。初测每线程 21 次、6 轮，V20 八线程开工 372.2 / 25.3265 → 365.25 / 26.451，扩样后改善。V19 八线程开工吞吐余量不足 1%，仍需关注热点。旧 Python start 场景未执行完整服务校验，不能与这两组直接相减。

BeautyBookingIT.reserveConfirmStartEnd 断言写入次数、版本和时间。missingLastSlotOrInsufficientHoldCannotPartiallyConfirm 与 closedLastSlotOrInsufficientCapacityCannotPartiallyConsume 验证 132 格跨批、缺格、关闭及计数不足回滚。已有占用却缺格会触发 RESOURCE_DEPENDENCY_UNAVAILABLE。concurrentReservationsOnOneSlotAdmitOnlyOne、staleSnapshotBeforeTheLockCannotOverbook 单独验证抢同一格和旧快照。吞吐样本不覆盖同资源持续争抢或技师技能核验。

#### AC24 预约看板

ScheduleBoardServiceImpl.batch 传入本批资源与可空人员映射。看板占用和使用段共两张表，来源查询共三张表，逾期查询共三张表。排班异常仍按原路径查人员。只读本次请求已有的资源数据，无跨事务缓存。重复来源先按来源行合并时段，再按同一投影计数，还原份数。单资源时编号为常量，不参与三次分组。多资源仍按资源分组。执行计划去掉了资源联查与第二个派生表的自动索引。400 个预留、400 个使用段及 70 个失效候选下，扫描量仍为 400 和 470，返回 4 个分组。逾期按 idx_rcs_overdue 读取，关联项目和预约后取 40 条。全组合 3 次查询。上轮和本轮占用 SQL 单次 EXPLAIN ANALYZE 样本分别为 1.49 和 1.57 ms，组合的收益以重复调用计量。

|对照|会话|对照值|本轮|
|---|---|---|---|
|上轮|1|3.359 / 4.145|3.190 / 3.961|
|拆分前|1|4.015 / 4.817|3.461 / 4.298|
|上轮，交错修改 SKU|1|3.778 / 4.448|3.558 / 4.201|
|上轮|4|955.0 / 6.1855|1168.1 / 4.4265|
|上轮|8|1449.35 / 7.529|1571.25 / 7.015|
|拆分前|4|821.65 / 5.896|1241.85 / 3.878|
|拆分前|8|1004.45 / 10.356|1776.05 / 6.0975|

仅去资源联查时，单会话对上轮 501 对 P95 为 7.306 → 6.720，1001 对为 4.937 → 5.164。每线程 141 次四轮的 8 并发为 1356.7 / 8.356 → 1178.9 / 11.4695。单资源分组单独交错执行 500 次，P95 从 2.006 降至 1.866 ms 后采用。最终单会话预热 101 对、1501 对正式样本，混合组 401 对，每四对修改 SKU 并核对新值。并发每线程每轮预热 61 次、正式 181 次，六轮交替顺序。BeautyBatchReadIT.spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage 校验软删、跨店、缺失项目、快照及逾期补齐。boardKeepsBothResourcesForTheSameItemAndTime 对照单资源与两资源、人员替换和空人员。

#### 重放与范围

在仓库根目录用 JDK 21 编译 shop-core。Python 需 PyMySQL 与本机 MySQL 工具。先跑 BeautyBookingIT 和 BeautyBatchReadIT，比较程序沿用测试类路径。URL 仅指向 127.0.0.1 的临时实例，密码经 BEAUTY_NATIVE_MYSQL_PASSWORD 传入，不写入脚本和归档。

```bash
export PATH="$JAVA_HOME/bin:$PATH"
for w in 4 8; do
    python3 scripts/bench-workflow-writes.py --domain placement --workers "$w" --loops "$((1200/w))" --rounds 8 --dine-cache-mib 512
done
cd backend-plugins/shop-industry-beauty/beauty-core
for v in 19 20; do
    bash src/test/benchmark/compare-writes.sh "$url" 8 35 "$v"
done
for base in prior board; do
    bash src/test/benchmark/compare.sh "$url" 1501 paired 1 "$base"
    for w in 4 8; do
        bash src/test/benchmark/compare.sh "$url" 181 paired "$w" "$base"
    done
done
bash src/test/benchmark/compare.sh "$url" 401 mixed 1 prior
```

#### 最终回归

- 交易模块 88 + 25 项，美业模块 79 项，均无失败、错误或跳过。TradeMapperPrepareNativeTest.v2FailuresMatchReviewedBindingsAndStatements 对照已登记差异，prepared=1378、failed=202、undecided=387，不能解读为所有语句都能准备成功。美业计时后补入占用行数超限保护，最终集成测试包含该保护。
- 工作流扫描覆盖 14 库、467 表、10886 列。原有 49 项映射与 3783 列待复核。兼容夹具差异为 0。workflow_joins.py --strict 存量、候选和阻断均为 0。方言扫描无新增依赖。工作流与 V2 处置测试分别通过 15、11 项。V2 文档、三个测试结构生成器、交易迁移对照均通过，原有 19 项 DDL 差异均已登记。
- 归档含 478 条逐轮记录。正式组为异号正式 2 组、V19 索引对照与 V20 扩样共 12 组、看板两个基线各 3 组及 1 组交错更新。每个并发组同时核对吞吐不降、P95 不升。旧 AC18、AC21 的未通过标记保留作历史追溯。

### AC18–AC21 四项性能复测

[逐轮数据](design/数据库设计/数据库v2/15-四项性能复测.tsv) 含初测、扩样、执行计划调整前后和回归。拆分前为 96cf380ac9，上轮为 5a847968a5。本机 MySQL 9.7.4，可重复读，提交刷盘为 1。读为 Mapper 组合，写为数据库事务片段，不含网关、外部服务或生产并发。每轮先后交替，预热不计入。表中每格为每秒完成数 / P95 毫秒，分别取各轮中位数，不能推导生产分位数。单会话单列 P95。未把差距小于某个百分比视作通过。

#### AC18 看板与 AC19 延时

美业比较程序位于 beauty-core/src/test/benchmark。paired 测看板、使用段和逾期，direct 测延时所用的占用、运行和逾期。每次断言 400 / 400 / 40，首批有无效来源与缺失项目。延时使用已读资源映射，无跨请求缓存，SQL 从上轮 4 次到 3 次。看板仍为 3 次。拆分前和本轮共用同一数据集。上轮基线在同库另建五列 idx_prior 并调整旧语句提示，避免旧语句误用新索引。

EXPLAIN ANALYZE 显示，400 行占用经两层聚合得到 2 组，和使用段合计返回 4 组。逾期原计划从五列索引范围读取，替换后按 idx_rcs_overdue 覆盖扫描 460 条，关联有效项目、预约后取 40 条。样例 Limit 耗时 1.46 → 0.503 ms。仍会扫描不合格候选，不能在关联前截取 40 行。

|场景|线程|对照|旧版|V20|
|---|---|---|---|---|
|看板|4|拆分前|430.9 / 16.137|601.7 / 10.669|
|看板|4|上轮|457.4 / 14.43|564.8 / 11.014|
|看板|8|拆分前|627.85 / 22.196|1254.8 / 10.448|
|看板|8|上轮|650.9 / 26.952|948.6 / 16.052|
|延时|4|拆分前|368.0 / 21.178|606.1 / 12.68|
|延时|4|上轮|668.7 / 7.93|913.7 / 6.05|
|延时|8|拆分前|591.1 / 24.55|1199.3 / 11.543|
|延时|8|上轮|969.9 / 16.422|1391.7 / 8.392|

看板单会话另取 701 对，拆分前与本轮 P50 为 7.398 → 7.294 ms，P95 为 15.929 → 16.242 ms，仍有 0.313 ms 回退。

单会话预热 101 对，初测 501 对。看板相对拆分前 P95 一度从 36.415 升至 45.380，对上轮从 8.543 降至 7.710。延时对拆分前 13.580 → 11.254，对上轮 18.313 → 12.778。并发每组四轮，每线程每轮预热 61 次。对拆分前看板初测每线程 121 次，四线程 P95 9.362 → 10.416，扩大到 181 次。对上轮看板首次每线程 181 次，四线程吞吐 475.4 → 413.1，P95 15.373 → 23.927。复测每线程 201 次，记录上述波动。

#### AC20 SKU 号快照

取一家门店一件商品的 100 个 SKU，旧版独立库分别迁至 V27 和 V30。先核对整页每列与顺序，每线程一对独立 MyBatis 会话，每次清一级缓存，校验页长和类目名。单会话 701 对，并发预热 100 次、每线程 501 次、六轮。临时对照程序复用 ThreeTableTradeMysqlTest.batchFacts 的夹具与历史 Mapper，逐轮结果归档。调用数统计 JDBC 往返，过程内部有一次单表探测和一次三表读取。无覆盖样本从上轮 2 次往返降至 1 次。

|对照|线程|旧版|V32|
|---|---:|---:|---:|
|拆分前|4|3390.9 / 2.104|5507.4 / 1.451|
|拆分前|8|6092.1 / 2.166|10403.3 / 1.125|
|上轮|4|3335.5 / 1.866|5483.6 / 1.260|
|上轮|8|5591.2 / 2.824|9874.7 / 1.358|

初版八线程相对 V27 的 P95 从 2.083 升至 3.601。拆开过程逐句执行 EXPLAIN ANALYZE，门店探测使用 uk_store_sku_market。原无覆盖分支逐个 SKU 查商品 100 次，调整连接顺序后只查一次商品和类目，按商品、市场、租户用 idx_goods 覆盖取 100 行，样例从 0.514 降至 0.237 ms，仍有页内排序。覆盖门店使用 uk_store_sku_market 匹配价格与库存。最终单会话 P95 对 V27 为 2.546 → 2.506，对 V30 为 1.977 → 1.277。未将无覆盖样本结论外推到覆盖门店、增量游标或大量商品的整店快照。

#### AC21 餐饮建单与写入回归

意图、点菜单、来源行各一次 INSERT，三表核验原始幂等键、支付单及批次。V31 调整索引，V32 仅增加读取过程。100 单 EXPLAIN FORMAT=TRADITIONAL 显示，主体与状态按时间排序使用 idx_sub_order_entity_recv，取货与状态使用 idx_sub_pickup_status，取货与核销码使用 uk_verify_code，后者为 const。没有为写入牺牲退款的加锁顺序。

|样本|线程|V27|V30|V32|
|---|---|---|---|---|
|三版默认|4|3700.5 / 1.476|4012.9 / 1.419|4147.4 / 1.43|
|三版默认|8|4178.2 / 2.562|4085.8 / 3.805|4052.6 / 3.349|
|三版512MiB|4|3992.3 / 1.7|3778.95 / 1.47|3836.9 / 1.505|
|三版512MiB|8|4697.9 / 2.431|3640.8 / 3.473|4782.95 / 2.467|
|后付512MiB|4|2351.75 / 2.986|2530.7 / 2.884|2299.4 / 3.617|
|后付512MiB|8|3229.45 / 4.75|3535.5 / 4.156|3189.5 / 4.675|

三版默认和三版 512 MiB 使用历史来源行夹具。对照 IndustryOrderServiceImpl.persist 与 StoreOrderServiceImpl，后付点菜时未写 source_batch_no，结账明细才有来源。后付组单独写入 WAIT_PAY、支付组、行号、商品、SKU 与数量，每轮核验来源为空、原幂等键、行号、支付组及未支付状态。两组均保留，不能混合取中位数。

每线程预热 8 笔。五版初测每轮 1200 笔共八轮，八线程 V30 → V31 的 P95 为 12.936 → 16.578。固定三个版本轮转后，默认 64 MiB 缓冲池每轮约 1500 笔、九轮，512 MiB 每轮 1800 笔、十二轮。缓存只在独立临时实例调整，对所有版本同等生效，不改生产参数。两个批次同时改变了轮数和提交量，不能只凭跨批差异认定缓存是唯一原因。redo 为全实例日志字节增量除以提交数，含后台活动。

默认缓冲池八线程合计物理读 V27 / V30 / V32 为 44 / 59 / 273，扩大后同组为 0 / 0 / 0。512 MiB 来源行四线程每单 redo 约为 3081 / 3270 / 3196 字节，八线程为 2997 / 3187 / 3097 字节。V32 低于 V30，仍高于 V27，保留了门店实收及来源批次索引以支持销售和账单查询。来源行四线程吞吐仍低于 V27，八线程 P95 高出 0.036 ms。两个三版批次及后付组均无行锁等待、死锁、超时、重试或日志等待。

后付组每版两档合计 43,200 笔正式提交，全部核对通过。四线程每单 redo 从 V30 的 3305 降至 3243 字节，八线程从 3178 降至 3111 字节，两档物理读均为零。四线程 P95 比上轮多 0.733 ms，八线程多 0.519 ms，两档吞吐也低于上轮。现有证据不足以把差异归因于锁冲突或缓存缺页。保留核销唯一性、退款加锁次序与账单查询索引，当前版本不满足上线性能条件。

|开工双版扩样|线程|V19 批量|V20 批量|
|---|---|---|---|
|预约写入|4|2796.05 / 2.192|3012.15 / 2.131|
|预约写入|8|2799.2 / 5.48|2673.85 / 6.059|
|开工履约|4|2034.6 / 2.92|1766.45 / 3.713|
|开工履约|8|1707.45 / 7.495|1983.1 / 6.668|

每轮 400 笔，八轮。与上轮比，四线程开工、八线程预约写入仍有退化。与拆分前比较，五种路径同场开工时四线程从 218.8 / 29.815 到 1167.2 / 5.699，八线程从 400.1 / 25.736 到 2065.8 / 7.325。

美业开工测试初测五种路径，每轮 240 笔、三轮。两版扩样只选 start_workload 中的 V19_batch 和 V20_batch，均使用同一批量扣减路径。核对每资源 288 个历史时段不变、12 个有效时段容量与版本、占用行核销和关段投影清空。读写容量的计划均为 uk_resource_bucket_2 范围。另用两个线程各更新同一活跃段的来源或技师 20 次，25 轮核对最后人员、删除来源和关段。V18 复现 14 次死锁，V19 和 V20 都没有死锁和超时，行锁等待从 448 次 / 76 ms 升至 528 次 / 90 ms。不可见索引仍需维护，不能推断写放大已消失。

#### 重放与验收对账

```bash
for w in 4 8; do
  python3 scripts/bench-workflow-writes.py --domain dine --workers "$w" --loops $((1500/w)) --rounds 9
  for scene in dine postpay; do
    python3 scripts/bench-workflow-writes.py --domain "$scene" --workers "$w" --loops $((1800/w)) --rounds 12 --dine-cache-mib 512
  done
  python3 scripts/bench-workflow-writes.py --domain start --workers "$w" --loops $((240/w)) --rounds 3
done
python3 scripts/bench-workflow-writes.py --domain beauty --workers 2 --confirmed --hot-runs 25 --loops 4 --rounds 1
```

- AC18、AC19 对应 BeautyBatchReadIT.spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage、boardKeepsBothResourcesForTheSameItemAndTime 和 BeautySchemaMigrationIT.beautyFlywayBuildsTheDesignShapeOnAnIndustryDatabaseWithoutBeautyTables。对照缺失项目、跨店、空资源、人员变更、每组份数与一次查询。含预约、看板、排班异常、延期和行业库七组测试。
- AC20 对应 ThreeTableTradeMysqlTest.batchFacts、TradeSchemaMysqlTest.emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined 及 WorkflowTest.test_snapshot_procedure_counts_probe_and_both_branches。核对覆盖价零值、零库存、软删除、类目变化、大小写、游标、上下架和三表上限。
- AC21 对应 WorkflowTest.test_read_indexes_and_order_keys、ThreeTableTradeMysqlTest.batchFacts、StoreOrderProjectionTest.dineBatchFollowsItsBill 和 splitBatchIsPaidOnlyWhenBothTablesPaid。核对漂移库保留联合键、空核销码与非空全局唯一性、重复批次、跨店账单和支付状态。初跑临时库缺 Asia/Shanghai，导入时区后全组重跑通过。
- 三表扫描覆盖新过程探测和两个分支。TradeMapperPrepareNativeTest.v2FailuresMatchReviewedBindingsAndStatements 确认登记差异未增加。保留 49 项映射和 3783 列待核，本轮没有豁免新差异。独立工作树缺少 ai-shop-slim 原始 DDL，已同步生成器模板、05、06 和测试建库文件，未从外部草案完整重生成。交易设计与迁移、三份生成物及美业迁移结构分别校验。

```text
[INFO] Tests run: 78, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 88, Failures: 0, Errors: 0, Skipped: 0
trade prepare: prepared=1378 failed=202 undecided=387
[INFO] Tests run: 24, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
Ran 15 tests in 33.871s
OK
Ran 11 tests in 4.284s
OK
三表上限检查，存量及候选 0，本次阻断 0
差异 19 处；未登记 0；白名单过期 0。
0 项联查超限或需复核
49 项映射待核
14 库，467 表，10886 列，3783 列待核，主链 193 表
旧协议夹具补入 20 表，仍有 0 项差异
```

### AC13–AC17 五项回退复测

#### 写入

本机隔离 MySQL 9.7.4，REPEATABLE-READ，提交刷盘为 1。每版每线程预热 8 次。每轮轮换版本顺序，各轮 TPS 和 P95 分别取中位数，P95 单位毫秒。可按下列命令重放，依赖 PyMySQL。两个场景测数据库写入片段，不含服务、网络网关或真实支付。

```bash
for w in 4 8; do
  python3 scripts/bench-workflow-writes.py --domain start --workers "$w" --rounds 4 --loops $((600/w))
  python3 scripts/bench-workflow-writes.py --domain dine --workers "$w" --rounds 12 --loops $((2400/w))
done
```

|场景|线程|拆分前 V16 或 V27 TPS / P95|上轮 V19 或 V29 TPS / P95|本轮 TPS / P95|
|---|---:|---:|---:|---:|
|开工、核销与关段|4|379.15 / 15.221|352.70 / 16.741|987.50 / 6.571|
|开工、核销与关段|8|407.00 / 25.475|413.55 / 28.786|1619.50 / 7.867|
|餐饮建单|4|4476.95 / 1.411|4320.80 / 1.495|4165.65 / 1.490|
|餐饮建单|8|4548.20 / 2.865|4030.75 / 3.212|4311.80 / 2.985|

**AC13**　原先只测核销、开段及关段三条 SQL，未覆盖开工校验和容量扣减。本次用相同的三条加上容量操作逐版对照，V16、V18、V19 按单格读写，本轮在 V19 表结构上批量读写。每线程一项独立资源，每资源 288 个历史时段及 12 个五分钟时段。EXPLAIN 显示批量检查与更新都走 uk_resource_bucket_2 范围，预估 12 行。小样本可能选结束时间索引。没有增加新索引。每事务核对检查数及受影响行，每轮核对时段、版本、余量、逐个单元的时间和容量编号、核销及已结束段的投影清空。两档本轮分别验证 2,432 和 2,464 笔（含预热）。容量读写由 24 次降到 2 次。未单独加速原三条，不能将新测试的增益外推至单独核销。准备阶段旧 V18 预约分别有 22 / 67 次死锁重试，本轮为零。

**AC15**　意图、点菜单、来源行各一次 INSERT，批次与订单号不同，每版两档各 28,800 次正式提交。每轮关联三表按原始键核对。V30 从已有意图取值，移除插入时依 pay_no 再查的触发器。单次请求内复用冻结库存方案，报价按来源行与组件查找，保留首条匹配和原分摊顺序。该 Java 优化未计入数据库片段。初测每轮 1,200 笔共 8 轮，四线程 V29 → V30 为 4792.9 → 5291.35 TPS、1.368 → 1.179 ms，八线程为 5376.25 → 4765.3 TPS、2.237 → 3.194 ms。扩样后相对上轮四线程吞吐仍低 3.6%，八线程改善，均未全面超过 V27。保留支持账单归属和 POS 的索引。

上述两项正式写入批次中，本轮行锁等待次数和毫秒、死锁、超时与重试均为零。运行在独立资源及不同订单，不代表多人同时抢最后一个时段的等待上界。无锁等待不能证明吞吐差异一定来自某个索引。

#### 读并发

[14 读写并发复测](design/数据库设计/数据库v2/14-读写并发复测.tsv) 保留 240 组原始计时。start 为容量扣减、核销与开关段，beauty19_batch 为本轮；dine 为建单。读组 old 为拆分前 96cf380ac9，new 为本轮。读未按轮采集锁指标，空项用「—」表示。四轮按旧新、新旧交替，每线程每版先预热 10 次。表内为各轮统计量中位数，保留冷启动后的波动。下列性能包括 JDBC、对象映射和应用合并。

|组合|线程|吞吐 旧 → 新|P95 ms 旧 → 新|
|---|---:|---:|---:|
|100 行 SKU|4|2156.00 → 2248.20|3.292 → 3.771|
|100 行 SKU|8|4857.35 → 4308.20|2.695 → 4.847|
|预约看板及逾期提醒|4|534.80 → 469.80|13.726 → 16.239|
|预约看板及逾期提醒|8|658.10 → 887.65|22.123 → 17.112|
|延时及逾期提醒|4|518.50 → 669.25|11.197 → 8.050|
|延时及逾期提醒|8|521.05 → 653.60|29.720 → 29.827|

美业在 beauty-core 内执行 src/test/benchmark/compare.sh，使用本机独立 MySQL 管理 URL，第二参数 81，模式 paired 或 direct，第四参数 4 或 8。每次断言 400 个预约跨度、400 个使用段、40 条逾期，第一次有 70 个无占用来源和 350 个无项目的候选。并发模式跳过结算。SKU 用一次性 V27、V30 库和 ThreeTableTradeMysqlTest.batchFacts 同样的 100 条数据，各线程各版独立 MyBatis 会话、每次清一级缓存，每轮每线程正式调用 201 次。并发 SKU 为临时对照程序，计时不含建连和每页独立事务开销。比较结果无跨请求缓存。

#### 单会话交替复测

下表均为毫秒。拆分前为 96cf380ac9，交易用 V27。另把上轮 ff88b46dff 的 Mapper 配 V29 与本轮单独配对。美业用同一 V19 库、同一连接池，拆分前对照 801 对，上轮对照 601 对。混合看板每四对修改一次项目 SKU。交易按版本重建独立库，核对完整返回值、顺序，清会话缓存，预热 200 对再测 801 对，共三轮取中位数。各组独立运行，不能跨组对比绝对值。

|组合|基线|P50 旧 → 新|P95 旧 → 新|
|---|---|---:|---:|
|预约看板|拆分前|4.388 → 4.362|11.338 → 11.571|
|预约看板|上轮|4.789 → 4.696|9.129 → 10.102|
|混合看板|拆分前|4.431 → 4.427|8.936 → 8.585|
|延时|拆分前|4.532 → 4.737|7.701 → 7.965|
|延时|上轮|4.797 → 4.589|8.540 → 8.973|
|SKU 100 行|拆分前|0.719 → 0.793|1.131 → 1.276|
|SKU 300 行|拆分前|1.525 → 1.383|2.396 → 2.382|
|SKU 100 行|上轮|0.834 → 0.806|1.522 → 1.495|
|已付复查及当前绑定|拆分前|4.004 → 3.041|17.605 → 8.663|
|混合已付复查|拆分前|4.432 → 3.023|14.887 → 7.793|

**AC14**　旧库 idx_goods 只有 goods_no，当前覆盖索引按商品、市场和租户查 SKU，门店价单行匹配，仍有 SKU 排序。100 行小页只需再按唯一键取一个类目名，执行计划显示该值在执行前已取到，但 JDBC 仍有第二次往返。将首屏固定 SQL 预编译、尝试连接级语句缓存，均没解决小页退化，已撤回试验。未以跨请求缓存换取成绩，也未恢复会放大类目写入的同步触发器。

**AC16 / AC17**　EXPLAIN ANALYZE 显示逾期按 idx_rcs_overdue 范围有序扫描，原 JOIN_INDEX 改为 INDEX 后无需额外排序。仍需跳过无效项再返回 40 条，典型样本单次约 0.805 ms，旧查询约 0.433 ms。按占用先聚合可减少延时的重复关联，但不能免去占用头核对。延时组合仍为四次 SQL，看板三次。四线程看板首次新组 P95 达 67.801 ms，第四轮 6.932 ms，未剔除首轮。并发改善与单会话结果不完全一致，仍需在真实门店基数、网络时延和热点写入下复验。以上样本不能支持全量读写无回退结论。

#### 用例与门禁

|验收|执行用例及证据|
|---|---|
|AC13|BeautyBookingIT.reserveConfirmStartEnd 修改前期望 2 次实际 24 次，修改后通过。closedLastSlotOrInsufficientCapacityCannotPartiallyConsume 的第二批最后一格关闭时拒绝、缺量时回滚首批，均无核销。另测 ServiceTaskExtensionIT。|
|AC14|ThreeTableTradeMysqlTest.batchFacts 断言 100 行排序及名称，换类、改名、软删、恢复、物理删除、双游标，以及空库存、空价和零值。|
|AC15|IndustryOrderServiceTest.frozenMenuPriceWritesOriginalOrderItemsAndRealTaxSharesThenRetainsQuote 初测 15 处缺少 dineIdemKey，终测通过。diningBundlePersistsUnpricedPhysicalChildrenAndReservesOnlyTheirExactDemand 对同一套餐行调换组件报价顺序。TradeSchemaMysqlTest.emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined、StoreOrderProjectionTest.dineBatchFollowsItsBill 和 splitBatchIsPaidOnlyWhenBothTablesPaid 核对升级、支付、拆单与退款，另测 StoreOrderWriteGateTest 与 IndustryUntrackedOrderTest。|
|AC16、AC17|BeautyBatchReadIT.spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage 覆盖跨店、删除、改派、换技师、使用段开始边界及逾期 (from, to]。另测 ScheduleBoardIT、ScheduleExceptionIT。TradeMapperPrepareNativeTest.v2FailuresMatchReviewedBindingsAndStatements 核对既有差异集合。|

美业、交易核心、交易应用共 181 项通过。预编译的 202 项失败仍与既有登记一致，387 项未判定。全库 49 项待核和 3,783 个待核字段未在本轮销账。交易库设计与迁移 19 项登记差异仍存在。三份建库生成校验与工作流清单校验通过。

```text
[INFO] Tests run: 69, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 88, Failures: 0, Errors: 0, Skipped: 0
trade prepare: prepared=1378 failed=202 undecided=387
[INFO] Tests run: 24, Failures: 0, Errors: 0, Skipped: 0
三表上限检查，存量及候选 0，本次阻断 0
✓ 没有新增的方言依赖
差异 19 处；未登记 0；白名单过期 0。
```

### AC9–AC12 写入复核及读回归（V29 / V19）

**验收结论**　已实现迁移与查询调整，样本内一致性通过。性能目标仍有未达项，保留上线前复测要求。仅使用本机 MySQL 9.7.4 隔离实例和构造数据。不能从零次死锁推断任意事务组合安全。

|验收|测试方法和证据|
|---|---|
|AC9|[并发脚本](../../scripts/bench-workflow-writes.py) 的 bench、lock_order、verify、check_active_segment。逐版重放后按轮换序，两个连接固定父子行再交错写入。另用活动段同时改派与换技师，最后软删除占用并关段|
|AC10|ThreeTableTradeMysqlTest.batchFacts 及 checkScopeAndNames 核实类目大小写、补建、删除、跨店、双游标、售价与空值。TradeSchemaMysqlTest.emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined 同查空库与存量升级，覆盖批次、归属、类别原号与毫秒游标|
|AC11|BeautyBatchReadIT.readersSeeTheWholeOrderChangeOnlyAfterCommit、paidRefillsPastTwoInvalidBatchesWithoutTouchingCallerTransaction、submissionFollowsParentScopeAndPreservesAudit、spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage、boardKeepsBothResourcesForTheSameItemAndTime。覆盖跨批、原事务回滚、跨店、软删除、换人、份数和截止时间|
|AC12|BeautySchemaMigrationIT.readColumnsBackfillFromSixteenWithoutChangingAudit、beautyFlywayBuildsTheDesignShapeOnAnIndustryDatabaseWithoutBeautyTables、untrackedDatabasePassesTheStartupCheckAtEveryStepOfTheSecondBatch。WorkflowTest.test_budget_includes_sql_inside_beauty_routines 检查过程内子查询，含一个四表反例|

#### 并发写入

需 Python、PyMySQL、MySQL 9 的 mysqld 和 mysql。实例禁用 TCP，独立数据目录，REPEATABLE-READ，innodb_flush_log_at_trx_commit=1。交易 V27、美业 V16 为新增读投影前，V28、V18 为本轮清理前，V29、V19 为清理后。每版每线程预热 8 次，之后三轮轮换执行次序。各轮单独计算 TPS、P50、P95，取三轮各自统计量的中位数。锁和重试为三轮总计。含客户端、事务往返、提交和重试退避。仅压测重试 1213、1205，单笔最多 64 次尝试。旧版送审在八并发第二轮曾耗尽 16 次尝试，保留失败事实，表中为完整重跑。没有给线上写路径增加自动重试。

类目改名固定 100 件商品，写同一类目。换类为新增商品再改类目。改价各线程固定不同 SKU。餐饮建单包括意图、门店单和来源行，退款写入原单和退款义务。预约批量写 12 个时段，履约为核销 12 个单元、开段及关段。送审为创建工单、提交与冻结。每一轮校验总行数、价格增量、批次与归属、核销和结束、冻结、投影清空。下列为数据库写入片段，未模拟整个服务或支付网关。主批用预留单元直接写核销，另加已确认单元的业务条件复测。

```bash
python3 scripts/bench-workflow-writes.py --workers 4 --rounds 3 --loops 140
python3 scripts/bench-workflow-writes.py --workers 8 --rounds 3 --loops 75
python3 scripts/bench-workflow-writes.py --workers 4 --rounds 3 --loops 150 --domain beauty --confirmed --hot-runs 3
python3 scripts/bench-workflow-writes.py --workers 8 --rounds 3 --loops 75 --domain beauty --confirmed --hot-runs 3
```

四并发，每场景每版本 1,680 笔，含预热验数 1,712 笔。

|场景|版本|TPS|P50 毫秒|P95 毫秒|行锁等待次数|累计等待毫秒|死锁|超时|重试|
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
|类目改名|trade27|6239.5|0.602|0.897|1677|820|0|0|0|
|类目改名|trade28|652.6|5.903|6.79|1677|9688|0|0|0|
|类目改名|trade29|5987.1|0.636|0.905|1677|931|0|0|0|
|商品换类|trade27|6783.3|0.514|0.849|0|0|0|0|0|
|商品换类|trade28|6051.8|0.589|1.058|0|0|0|0|0|
|商品换类|trade29|7132.2|0.51|0.845|0|0|0|0|0|
|SKU 改价|trade27|8632.7|0.391|0.683|0|0|0|0|0|
|SKU 改价|trade28|9092.6|0.398|0.656|0|0|0|0|0|
|SKU 改价|trade29|8658.1|0.396|0.725|0|0|0|0|0|
|点单建单|trade27|5755.4|0.633|1.074|0|0|0|0|0|
|点单建单|trade28|4380.4|0.785|1.532|0|0|0|0|0|
|点单建单|trade29|5130.3|0.723|1.108|0|0|0|0|0|
|退款归属|trade27|6988.1|0.502|0.843|0|0|0|0|0|
|退款归属|trade28|5582.5|0.639|1.08|0|0|0|0|0|
|退款归属|trade29|6018.3|0.61|0.962|0|0|0|0|0|
|预约|beauty16|3658.1|1.024|1.647|0|0|0|0|0|
|预约|beauty18|2412.3|1.422|2.475|33|8|17|0|17|
|预约|beauty19|3604.4|1.03|1.597|0|0|0|0|0|
|履约|beauty16|3037.6|1.146|2.231|0|0|0|0|0|
|履约|beauty18|2589.8|1.419|2.217|0|0|0|0|0|
|履约|beauty19|2126.3|1.542|3.292|0|0|0|0|0|
|工单送审|beauty16|4583.4|0.808|1.279|0|0|0|0|0|
|工单送审|beauty18|1763.0|0.854|3.239|1343|224|200|0|200|
|工单送审|beauty19|4399.3|0.798|1.27|0|0|0|0|0|

八并发，每场景每版本 1,800 笔，含预热验数 1,864 笔。

|场景|版本|TPS|P50 毫秒|P95 毫秒|行锁等待次数|累计等待毫秒|死锁|超时|重试|
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
|类目改名|trade27|5536.8|1.298|2.291|1797|2385|0|0|0|
|类目改名|trade28|578.5|13.449|16.393|1797|20127|0|0|0|
|类目改名|trade29|5417.7|1.309|1.966|1797|2043|0|0|0|
|商品换类|trade27|7192.9|0.935|1.653|0|0|0|0|0|
|商品换类|trade28|6804.5|1.014|1.774|0|0|0|0|0|
|商品换类|trade29|7463.7|0.922|1.539|0|0|0|0|0|
|SKU 改价|trade27|9567.5|0.745|1.284|0|0|0|0|0|
|SKU 改价|trade28|8899.1|0.733|1.445|0|0|0|0|0|
|SKU 改价|trade29|10888.2|0.666|1.078|0|0|0|0|0|
|点单建单|trade27|5587.1|1.249|2.039|0|0|0|0|0|
|点单建单|trade28|5730.2|1.299|2.01|0|0|0|0|0|
|点单建单|trade29|5533.8|1.288|2.156|0|0|0|0|0|
|退款归属|trade27|6701.2|1.073|1.918|0|0|0|0|0|
|退款归属|trade28|6014.7|1.074|2.078|0|0|0|0|0|
|退款归属|trade29|6728.0|1.075|1.78|0|0|0|0|0|
|预约|beauty16|4421.6|1.596|2.716|0|0|0|0|0|
|预约|beauty18|2419.3|2.118|4.104|69|237|40|0|40|
|预约|beauty19|4400.1|1.591|2.747|0|0|0|0|0|
|履约|beauty16|3062.8|1.926|5.089|0|0|0|0|0|
|履约|beauty18|4649.7|1.623|2.431|0|0|0|0|0|
|履约|beauty19|3661.5|1.811|3.607|0|0|0|0|0|
|工单送审|beauty16|6182.6|1.189|1.868|0|0|0|0|0|
|工单送审|beauty18|1784.4|0.877|5.863|1756|303|349|0|349|
|工单送审|beauty19|6440.4|1.146|1.782|0|0|0|0|0|

已确认预约补测，核销增加门店、12 个来源行、已确认状态、未释放、未核销、未删除条件并递增版本，逐行核对版本和状态。每场景每版本各 1,800 笔。先列四并发，再列八并发。

|场景|版本|TPS|P50 毫秒|P95 毫秒|行锁等待次数|累计等待毫秒|死锁|超时|重试|
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
|预约|beauty16|4313.6|0.818|1.484|0|0|0|0|0|
|预约|beauty18|2746.8|1.218|2.139|30|7|13|0|13|
|预约|beauty19|3993.6|0.93|1.454|0|0|0|0|0|
|履约|beauty16|2715.0|1.239|2.631|0|0|0|0|0|
|履约|beauty18|3846.8|0.951|1.589|0|0|0|0|0|
|履约|beauty19|3189.7|1.071|2.243|0|0|0|0|0|
|工单送审|beauty16|6802.2|0.518|0.894|0|0|0|0|0|
|工单送审|beauty18|1961.4|0.777|2.909|1456|191|200|0|200|
|工单送审|beauty19|6798.2|0.526|0.912|0|0|0|0|0|

|场景|版本|TPS|P50 毫秒|P95 毫秒|行锁等待次数|累计等待毫秒|死锁|超时|重试|
|---|---|---:|---:|---:|---:|---:|---:|---:|---:|
|预约|beauty16|4413.6|1.594|2.73|0|0|0|0|0|
|预约|beauty18|2720.5|2.061|4.739|81|38|43|0|43|
|预约|beauty19|4032.0|1.634|3.222|0|0|0|0|0|
|履约|beauty16|3027.4|2.155|5.34|0|0|0|0|0|
|履约|beauty18|3483.8|1.919|3.583|0|0|0|0|0|
|履约|beauty19|3604.4|1.928|3.955|0|0|0|0|0|
|工单送审|beauty16|5818.0|1.248|2.168|0|0|0|0|0|
|工单送审|beauty18|1762.3|0.858|6.97|1726|319|379|0|379|
|工单送审|beauty19|5474.3|1.286|2.158|0|0|0|0|0|

- 类目热点仍须串行。八并发同样有 1,797 次等待，总等待从 20,127 降到 2,043 毫秒，原始 V27 为 2,385 毫秒。建单及退款保留的两个插入触发器仍有成本，四并发比 V27 吞吐低。改价四并发的 P95 高于 V27、V28，八并发反向。
- 已确认场景四、八并发，V19 相对 V18 预约与送审吞吐均提高。送审八并发 P50 上升，P95 下降。履约四并发 3,846.8 → 3,189.7 TPS，八并发 3,483.8 → 3,604.4 TPS，两个并发度均快于 V16，但 P95 仍慢于 V18。这些场景没有记录到行锁等待。数据不足以将全部差异归因于某一个索引。
- 反向锁序试验与正式计时分开，1213 表示死锁回滚，0 表示语句正常完成。V28 的类目和商品、V18 的工单和送审都可复现，清理后两组均正常。最初只删单元和送审触发器时，双连接改派与换技师还出现过死锁。InnoDB 显示改派持有 PRIMARY 并等 idx_rcs_overdue，换技师相反。去掉索引内可变投影等四列后，20 个段的小库重复 25 轮，每轮 40 次写入，零死锁和超时。已确认补测的 6 轮中 V18 有 3 次死锁，V19 有 89 次行锁等待，合计 11 毫秒，无死锁或超时。等待不等于死锁。

```text
verified trade29 1864
lock-order trade28 0 1213
lock-order trade29 0 0
lock-order trade27 0 0
verified beauty19 1864
lock-order beauty18 0 1213
lock-order beauty19 0 0
active-segment beauty19 {'Innodb_row_lock_time': 1, 'Innodb_row_lock_waits': 18, 'lock_deadlocks': 0, 'lock_timeouts': 0}
lock-order beauty16 0 0
```

#### 查询与执行计划

交易基线为 96cf380ac9 的 Mapper 配 V27，当前为 V29。用 ThreeTableTradeMysqlTest.batchFacts 的相同数据、两库两会话、同 JVM 交替先后执行，清理会话缓存，比较结果与顺序。100 笔预热 25 对、正式 101 对，300 笔预热 15 对、正式 41 对。三轮独立建库取中位数，单位毫秒。曾误按文件数量截取 V27，执行计划发现旧库也走了新覆盖索引，已舍弃那次对照。重新按迁移版本号选取，核对 idx_goods 分别 1 列与 9 列，旧版按 goods_no 回表，新版按商品、市场、租户覆盖读取。点单命中 idx_item_batch_order，POS 命中 idx_order_store_paid。小样本的退款路径还可能选择状态索引，不能假定永远命中门店索引。

```text
按顺序列出场景、轮数、P50 前后、P95 前后及 P50 变化。long100、long300 为 SKU 的 1,001 对和 601 对扩样。
v27_100 unpaid n=3 1.279 → 0.952 1.675 → 1.356 delta=-25.6%
v27_100 paid n=3 4.566 → 1.144 5.281 → 1.415 delta=-74.9%
v27_100 sku n=3 0.809 → 0.953 1.073 → 1.368 delta=17.8%
v27_100 refund n=3 1.511 → 0.868 2.452 → 1.325 delta=-42.6%
v27_100 heads n=3 1.118 → 0.959 1.553 → 1.203 delta=-14.2%
v27_100 legs n=3 1.193 → 1.011 1.429 → 1.239 delta=-15.3%
v27_100 pos n=3 2.035 → 1.799 2.972 → 3.400 delta=-11.6%
v27_100 quoted n=3 17.531 → 3.662 18.973 → 4.452 delta=-79.1%
v27_300 unpaid n=3 2.820 → 2.182 5.775 → 4.268 delta=-22.6%
v27_300 paid n=3 32.925 → 2.709 42.280 → 4.459 delta=-91.8%
v27_300 sku n=3 1.846 → 2.008 3.198 → 3.390 delta=8.8%
v27_300 refund n=3 3.507 → 2.053 4.864 → 3.056 delta=-41.5%
v27_300 heads n=3 2.213 → 1.671 3.369 → 2.496 delta=-24.5%
v27_300 legs n=3 2.765 → 2.231 4.571 → 3.815 delta=-19.3%
v27_300 pos n=3 4.891 → 4.141 6.944 → 5.784 delta=-15.3%
v27_300 quoted n=3 156.735 → 8.563 171.503 → 11.975 delta=-94.5%
long100 sku n=3 0.624 → 0.649 1.026 → 1.234 delta=4.0%
long300 sku n=3 1.475 → 1.305 2.130 → 2.072 delta=-11.5%
```

美业用 compare.sh 在同一个 V19 夹具中交替运行拆分前和当前 Mapper，比较 SQL 形态，旧读也能使用新索引。看板含 400 待开工、400 使用段及 40 逾期，前面有 70 个无效段。复查含 400 送审及 100 绑定。mixed 每四对修改一次 SKU 或绑定。SQL 数表示客户端往返次数。独立解释过程内部的 SELECT，共 7 个静态语句，含空结果和跨页分支。预付路径在已付样本上使用 idx_bty_submission_prepay，写压测数据未设置 PAID，解释时会选履约索引。逾期走缩短后的 idx_rcs_overdue 范围扫描，当前工单、任务、绑定、送审分别用唯一键或任务索引。执行计划只代表相关样本。

```text
perf paired booking old n=501 SQL=3 p50=5.423ms p95=9.727ms
perf paired booking new n=501 SQL=3 p50=5.837ms p95=10.046ms
perf paired paid old n=501 SQL=2 p50=4.307ms p95=18.112ms
perf paired paid new n=501 SQL=2 p50=3.048ms p95=6.710ms
perf direct booking old n=501 SQL=3 p50=4.258ms p95=7.207ms
perf direct booking new n=501 SQL=4 p50=4.471ms p95=7.393ms
perf mixed booking old n=501 SQL=3 p50=4.292ms p95=6.780ms
perf mixed booking new n=501 SQL=3 p50=4.284ms p95=6.609ms
perf mixed paid old n=501 SQL=2 p50=4.250ms p95=15.199ms
perf mixed paid new n=501 SQL=2 p50=2.846ms p95=5.400ms
perf paired booking old n=1001 SQL=3 p50=4.330ms p95=7.490ms
perf paired booking new n=1001 SQL=3 p50=4.379ms p95=7.791ms
perf paired paid old n=1001 SQL=2 p50=3.476ms p95=10.893ms
perf paired paid new n=1001 SQL=2 p50=2.611ms p95=4.461ms
perf direct booking old n=1001 SQL=3 p50=4.217ms p95=6.635ms
perf direct booking new n=1001 SQL=4 p50=4.372ms p95=6.677ms
perf mixed booking old n=1001 SQL=3 p50=4.337ms p95=7.696ms
perf mixed booking new n=1001 SQL=3 p50=4.282ms p95=7.052ms
perf mixed paid old n=1001 SQL=2 p50=4.096ms p95=12.372ms
perf mixed paid new n=1001 SQL=2 p50=2.825ms p95=5.369ms
```

已付复查和当前绑定的 1,001 对纯读 P50 降低 24.9%，P95 降低 59.0%。看板改为合并跨度后查技师，异常查询按份数还原使用段。混合读写的看板和复查均有所改善，但纯读看板 P50 增加 0.049 毫秒，P95 增加 0.301 毫秒。延时组合多一次读取占用头的往返，P50 增加 0.155 毫秒。没有恢复会导致锁反转的九列索引。

交易 8 组的两档样本中，除 SKU 外的 7 组 P50 都下降。100 笔普通 POS 的 P95 有回退。拆掉商品写放大后，每页 SKU 增加一次类目查询。扩样后三轮 300 行 SKU 的 P50 和 P95 均改善，但 100 行仍分别慢 4.0%、20.3%。跨请求缓存会引入改名、删除和恢复的可见性问题，本次只复用当前页结果。以上按本机样本报告，未对不同基数、网络往返、长事务、线上数据倾斜和持续混合负载给出保证。发布前应重点复测小页 SKU、预约与延时、履约、建单与退款，并确认性能门槛，不宜直接据此上线。

#### 数据库及测试结果

交易核心、集成和餐饮分组 87、8、31 项通过，应用层另有 11 项架构检查。第一次漏启商业插件导致编译失败，启用相关 Maven profile 后，发现元数据 UNION 分支内排序会被优化器忽略，存量库与新库列集合相同但返回顺序不同。改为在外层按类型、索引名及序号排序，保留结构和列序断言。启用 SHOP_TEST_DB=mysql 重跑迁移、原生 Mapper 核对和订单投影共 21 项，包含原先跳过的 1 项。美业初轮 159 项通过，微秒边界及异常分组复跑 43 项，最后索引和时段合并复跑 15 项。没有把重跑次数相加。截止时间小于实际观察时刻 1 微秒时，原毫秒入参会提前选入一行，改为微秒后返回零行。显式事务调用复查后回滚，外部写入未提交。07 脚本能检出旧九列索引，最终实例的 6 项结果如下。

```text
[INFO] Tests run: 159, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 43, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 15, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 87, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 31, Failures: 0, Errors: 0, Skipped: 0
trade prepare: prepared=1378 failed=202 undecided=387
[INFO] Tests run: 21, Failures: 0, Errors: 0, Skipped: 0
0 项联查超限或需复核
49 项映射待核
14 库，467 表，10886 列，3783 列待核，主链 193 表
旧协议夹具补入 20 表，仍有 0 项差异
07-verify-v19.sql
8
2
3
0
0
0
```

工作流脚本 13 项、处置脚本 11 项，SQL 方言、V2 文档、三份测试结构生成检查通过。设计与迁移对账中交易 19、行业 74 处已登记差异，未登记和过期白名单均为 0。原生 PREPARE 仍有 202 条失败及 387 条未判定，核对的是既存清单，不能解释为所有 Mapper 均可在独立交易库执行。全库仍有 49 项历史映射及 3,783 列待核。


### AC1–AC5 历史验收

在 [13 逐项清单](design/数据库设计/数据库v2/13-联查逐项整改.tsv) 追溯基线文件、位置、原表、改写和测试组。第 1–50 项按 96cf380ac9 原始记录保留。第 51、52 项为枚举常量遮住的退款列表，单列补查。[11 现状](design/数据库设计/数据库v2/11-联查超限.tsv) 由生成器输出，只剩表头。初轮未新增存储字段。性能复核新增的冗余列见 §3。无跨请求授权缓存或共享库操作。

|验收项|改动及代表性断言|实际运行|
|---|---|---|
|AC1|餐饮行业库。DiningBatchQueryServiceTest.splitPortionsFilterBeforePagingAndReadOncePerGroup 验证先按份归属再分页。CheckAmendmentGuardTest.lockedEvidenceKeepsMembershipVersionsOrderAndNullsAfterPortionMoves 核验锁定读。ProductionConsumptionListMapperTest.sameTimeReceiptsKeepIdOrderAndDoNotReloadSourcesPerDish 验证同时间排序及来源复用。HandoverReportsTest.limitAppliesAfterRemovingAlreadyReportedAndMissingHandovers 核验补报续查|17 类 468 例，464 通过，4 个并发用例另在 MySQL 通过。原生复测组 50/50 含 18 MySQL 和 32 H2，数量有交叠|
|AC2|美业行业库。BeautyBatchReadIT.spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage 与 dueScansKeepGlobalLimitAfterStaleParentsAndDuplicateSources 覆盖缺失项目、跨批去重与排序。ServiceTaskPersistenceIT.splitWritesRequireIndustryTransactionEvenIfAnotherDatabaseHasOne 和 closeKeepsAllocationAndParticipationLockedUntilCommit 覆盖错库事务、持锁与条件写|MySQL 9.7.4 四轮 64、28、27、21，去重 83 例，失败及跳过均为 0|
|AC3|交易库。ThreeTableTradeMysqlTest.batchFacts 校验 100 笔样本的表归属、金额、退款时间边界和查询次数。渠道缺表用连接级临时表模拟，验证来源版本不符、缺父记录、CAS 重放。PosSaleCanonicalMysqlTest.linksStableLinesAndReportsCommittedActivityWithPaymentTimeMembership 校验支付时会员快照和行分摊。StoreRefundListTest.pagesNeitherRepeatNorSkip 验证分页|交易核心选测 85 例通过。迁店 30 例涵盖孤单、同主体兄弟店、归档和缺表。应用层另跑 StoreOrderProjectionTest.dineBatchFollowsItsBill 和 backfill|
|AC4|平台与网关。MerchantSnapshotQueryTest.operatorDecisionUsesOneRepeatableReadConnection 校验 3 次同连接读取。chainStoresAvoidPerStoreQueriesAndRejectPreparingBindings 校验 64 店查询总数不超过 5 次。65 条岗位登录与账号列表合计不超过 4 次。探针分成两组，回滚不进入共享缓存|H2 定向 26 例通过。独立运营库 64 点权限 100 次判定共 200 次 SELECT、120 ms，移除目录点后拒绝|
|AC5|WorkflowTest.test_incomplete_constant_does_not_hide_join 验证外部枚举不再掩盖表名。DispositionTest.test_ledger 核对原编号与去向，test_join_budget 要求 11 空、预推送严格模式生效。TradeMapperPrepareNativeTest.v2FailuresMatchReviewedBindingsAndStatements 对照历史缺表|Python 两组各 11 例通过。无新增 SQL 方言。严格检查原 50 → 补查后 52 → 0|

### AC6 美业复测

#### V17、V18 合入后的初测（fa7569aa56）

在独立 MySQL 9.7.4 上运行 [compare.sh](../../backend-plugins/shop-industry-beauty/beauty-core/src/test/benchmark/compare.sh)。用 git show 加载 96cf380ac9 的 Mapper，同一 JVM、连接池和拦截器。更新统计信息后先对实际语句做 EXPLAIN，再预热 5 对、交替顺序测 201 对。表内为旧 → 新，单位毫秒，含 JDBC、映射、内存组装和样本断言。测试覆盖看板查询和逾期提醒的组合、已付复查和当前绑定的组合，未计入页面渲染和其他服务调用。

|场景|SQL|P50|P95|
|---|---:|---:|---:|
|占用 400、已用 400、逾期 40|3 → 3|4.235 → 4.076|7.065 → 5.282|
|延时与异常检查，含逾期提醒|3 → 3|4.392 → 3.890|7.560 → 6.821|
|400 送审候选取 30、当前绑定 100|2 → 2|3.453 → 2.825|15.619 → 10.025|
|每四对修改项目 SKU，看板|3 → 3|4.539 → 4.534|7.333 → 7.502|
|每四对修改绑定信息，结算|2 → 2|3.946 → 3.093|16.267 → 10.217|

原 V16 库配拆分前代码独立跑 201 次，看板 P50 / P95 为 5.559 / 8.920，结算为 4.256 / 29.831。上表采用同库交替以减少连接和运行环境差异。混合组在每四对查询前更新数据，耗时不包含变更本身。

执行计划中，看板先查占用和已用段，分别估算 400 和 470 行，资源命中唯一键，按相同投影归组后恢复份数。第二条批量取占用头、预约与项目，预约和占用头走唯一键。逾期提醒从 idx_rcs_overdue 覆盖索引查段，项目与预约用 eq_ref。已付复查在 idx_bty_submission_paid 范围扫描估算 51 行，按 idx_bty_binding_submission 估算每次 2 行，再用任务唯一键核对版本。当前绑定按工单取任务估算 50 行，绑定修订估算每次 2 行，再查送审唯一键。实际查询次数随看板批数增加。

BeautyBatchReadIT 的 spansKeepMissingItemsOnBoardButRefillOverdueAfterInvalidFirstPage 核对缺项目、无效父记录、看板共用快照，dueScansKeepGlobalLimitAfterStaleParentsAndDuplicateSources 核对跨批去重和全局排序。readersSeeTheWholeOrderChangeOnlyAfterCommit 使用两连接核对提交前、回滚和提交后可见性。submissionFollowsParentScopeAndPreservesAudit 核对父单变更及审计信息。BeautySchemaMigrationIT.readColumnsBackfillFromSixteenWithoutChangingAudit 从 V16 升级并核对存量。基准每轮校验行数、关键字段或顺序，未对美业返回值逐列做全量比对。

#### 混合负载的进一步整改

初版每四对改一次 SKU 时，看板 P95 曾多 0.169 ms。扩大至三轮各 501 对时，看板 P50 为 4.629 → 4.461、7.568 → 7.646、5.190 → 5.324，P95 为 12.169 → 12.990、16.221 → 16.003、10.660 → 9.669。额外一轮 P50 为 4.526 → 4.302，P95 为 9.409 → 9.589。结算三轮 P50 为 5.486 → 4.540、4.881 → 3.959、4.923 → 3.986，P95 为 20.699 → 14.975、17.229 → 13.705、14.611 → 12.626。

用 MyBatis 拦截器拆分计时，看板第一条合并占用查询的中位耗时约 1.924 ms，整组约 4.025 ms。执行计划显示有派生表分组，二次分组时用资源主键替代资源编号与技师号两个字符串。两列都由同一资源主键唯一确定，按相同的预约占用、资源、项目、时间及份数还原。提醒在覆盖索引上先排除无来源预约的在用段。新增 BeautyBatchReadIT.boardKeepsBothResourcesForTheSameItemAndTime，核对同一项目、同一时段的两位技师分别保留 398 与 2 份。

用相同 compare.sh 及数据，单独复测看板，省略后续结算阶段，每轮独立重建行业库。每轮预热 5 对后各测 501 对。下表均为拆分前 → 最终版本，单位毫秒。

|混合看板|P50|P95|
|---|---:|---:|
|第一轮|4.355 → 3.988|6.911 → 5.504|
|第二轮|3.958 → 3.568|5.465 → 4.903|
|第三轮|4.059 → 3.657|5.503 → 5.075|

#### 最终合并回归

在合并后的工作树从源码重新编译，11 个美业测试类覆盖预约、延时、排程、异常、送审、结算、退款、支付、建库、迁移与事务。下方为 Maven 运行结果及单独执行美业核对脚本的结果。独立库先重放至 V16，写入工单、已绑定及未绑定送审、资源、预约占用、单元和在用段，再升级。第二次核对前变更技师、冻结工单、释放占用单元并软删占用头。数组首项为已安装触发器数，其余依次为已绑定、未绑定、在用段、占用单元差异数。

```text
[INFO] Tests run: 158, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
backfill ['18', '0', '0', '0', '0']
change ['18', '0', '0', '0', '0']
```

在 beauty-core 下执行 bash src/test/benchmark/compare.sh "$url" 501 后接 paired、direct 或 mixed，使用仅限本机的临时 MySQL 测试连接。同一数据下逐对交替执行两个版本，结果含每次查询的样本断言。下方为原始输出节选。

```text
perf paired booking old n=501 SQL=3 p50=4.022ms p95=5.656ms
perf paired booking new n=501 SQL=3 p50=3.717ms p95=5.476ms
perf paired paid old n=501 SQL=2 p50=3.225ms p95=11.199ms
perf paired paid new n=501 SQL=2 p50=2.622ms p95=9.412ms
perf direct booking old n=501 SQL=3 p50=4.272ms p95=6.200ms
perf direct booking new n=501 SQL=3 p50=3.755ms p95=5.717ms
perf mixed booking old n=501 SQL=3 p50=4.022ms p95=5.976ms
perf mixed booking new n=501 SQL=3 p50=3.667ms p95=5.390ms
perf mixed paid old n=501 SQL=2 p50=3.775ms p95=14.304ms
perf mixed paid new n=501 SQL=2 p50=2.951ms p95=10.122ms
```

### AC7 交易复测

在本机 MySQL 9.7.4 上分别重建 V1–V27 和 V1–V28。取 96cf380ac9 的四个 Mapper 与 2570549a9d 同 JVM 运行，两个独立连接使用相同的会话时钟与初始化数据。ThreeTableTradeMysqlTest.batchFacts 的七组之外，再增加所有订单带报价及会员状态、每单一个活动分摊的样本，保留退款和现金冲正。先用绑定实参的 EXPLAIN ANALYZE 验证计划。全字段对比，未指定同值顺序的集合按多重集比对，其余按实际顺序逐行比对。两种规模各三轮均一致。

每对交替执行旧、新，下一对交换顺序，每次清空 MyBatis 一级缓存。每轮 100 笔预热 42 对再测 171 对，300 笔预热 15 对再测 51 对。单位毫秒，取各轮中位数和 P95 的中位数。每格为拆分前 → 优化后，计时含 JDBC、映射与内存合并，旧版各一条 SQL。SQL 列是新版整次调用的请求数。

|场景|SQL|100 笔 P50|100 笔 P95|300 笔 P50|300 笔 P95|
|---|---:|---:|---:|---:|---:|
|未付点菜单|1|1.034 → 0.745|1.434 → 1.105|2.567 → 1.737|3.383 → 2.274|
|已付账单归属|1|4.033 → 0.929|4.521 → 1.122|31.546 → 2.386|33.391 → 2.891|
|SKU 快照|1|0.669 → 0.597|0.846 → 0.756|1.568 → 1.384|1.841 → 1.870|
|退款归属|1|1.112 → 0.690|1.407 → 0.885|3.157 → 1.950|4.151 → 2.251|
|退款页头（取 50）|1|1.042 → 0.867|1.262 → 1.086|1.987 → 1.505|2.410 → 1.716|
|退款明细|1|1.129 → 0.936|1.306 → 1.133|2.349 → 1.802|3.057 → 2.396|
|POS 无报价|2|1.837 → 1.532|2.137 → 1.883|4.028 → 3.309|4.651 → 3.986|
|POS 有报价、活动及退款|3|16.919 → 3.281|17.805 → 3.863|144.359 → 7.922|162.835 → 11.028|

300 笔 SKU 短测 P95 慢 0.029 ms，单独按相同流程扩大至三轮、每轮预热 150 对再测 601 对，三轮的两个统计量都低于旧值。P50 汇总 1.449 → 1.246，P95 汇总 2.050 → 1.765。未删除原始短测结果。独立库样本的绝对时间受统计信息、并发负载和数据分布影响，尤其是旧版报价相关子查询，不用作生产延迟上界。

- 餐饮原先按不同排序规则的支付号反复匹配建单意图。现在从点菜单按 idx_item_batch_order 覆盖查原行，再按 uk_store_order_no 查账单。原意图的 idem_key 最长 128，dine_idem_key 等宽保留原键，和来源批次按原二进制排序规则比较。
- SKU 从 idx_goods 按商品、市场、租户覆盖读取，消除每行一次类目查找。类目改名、软删、恢复、换类目、补建和物理删除均验证。退款来源直接按已同步归属过滤，在 100 家店、10,000 条义务的核对库中，主体、店和日期条件命中 idx_refund_store_time 范围扫描，读取 50 行。先回填各 5,000 条点菜单、商品和退款义务，再改名、补建类目和追加 5,000 条义务，§3 三项差异均为零。
- POS 用 idx_order_store_paid 限定付款区间。按订单和报价归属校验会员及活动，按行号归集优惠，按原行主键归集退款。约 512 行一批，同单不拆，验证一单 513 行及另 100 单。BatchNumberDriver 每条语句最多复用 16 种占位符组合，逐次绑定，超 512 个编号回退普通 foreach，不保存交易结果。并发、空集合与不同退款子集由 BatchNumberDriverTest 覆盖。
- TradeSchemaMysqlTest.emptyDatabaseIsBuiltFromV1AndExistingOneIsOnlyBaselined 通过空库与存量升级。混合库测试补齐新列和 MySQL 触发器。重新生成时把已有分账和状态日志补丁移出生成区，保留 H2 的 attempt_count 宽度。StoreOrderProjectionTest 19 例与 StoreRefundListTest 25 例通过。模块顺序为 shop-core、shop-merchant、food-core、shop-app，共 158 例。预编译基线用例按登记的独立库缺口比对，202 为语句失败数，不等于 49 个映射条目。

```text
[INFO] Tests run: 87, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 31, Failures: 0, Errors: 0, Skipped: 0
trade prepare: prepared=1378 failed=202 undecided=387
[INFO] Tests run: 32, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
backfill ['0', '0', '0']
writes ['0', '0', '0']
```

### AC8 全库与三表回归

用 MySQL 9.7.4 禁用 TCP 的临时实例从空库重放。行业库先加载公共设计与餐饮安装脚本，再由美业迁移按版本安装美业表及触发器。WorkflowTest.test_beauty_triggers_are_installed_once_from_migrations 防止先建附属于美业表的触发器，也检查不移除餐饮触发器。美业迁移至 V18，交易迁移至 V28，六张表增加十列，字段审查与 4,008 项分类清单没有新增待核项。未改历史豁免。Mapper 的 49 项只在旧协议兼容夹具下清零。原始扫描中的动态片段未全部判定，不能推断所有运行期参数均通过预编译。

以下为 test-workflow-db.py、test-v2-disposition.py、review-workflow-db.py --check --compat、workflow_joins.py --strict、SQL 方言、V2 文档、三份交易测试建库脚本的核对输出节选。最后两行分别为交易与行业的 check-ddl-vs-flyway.py --check 结果。

```text
Ran 12 tests in 18.555s
OK
Ran 11 tests in 3.057s
OK
三表上限检查，存量及候选 0，本次阻断 0
✓ 没有新增的方言依赖
✅ V2 文档守卫通过（70 份文档：断链 · 表名集合 · 自称数字 · 能力码 · 设计⇄真实 schema）
✓ MySQL 测试建表脚本是最新的
✓ 交易设计结构测试脚本与 05-n_trade.sql 一致
✓ 交易设计表段落与 05-n_trade.sql 一致（381 条）
0 项联查超限或需复核
49 项映射待核
14 库，467 表，10891 列，3783 列待核，主链 193 表
旧协议夹具补入 20 表，仍有 0 项差异
差异 19 处；未登记 0；白名单过期 0。
差异 74 处；未登记 0；白名单过期 0。
```

### 初轮性能与数据一致性（7eacc78c60，供追溯）

本机回环连接，单位为毫秒。SQL 条数为整个样本的数据库请求次数，与一条 SQL 的表数分开。不同测试组的连接、缓存和负载不同。以下为同组对照，不外推生产吞吐。

|场景|SQL 旧→新|旧版中位|新版中位|观察|
|---|---:|---:|---:|---|
|餐饮当前桌筛选，100 批|4→7|33.864|29.413|复用纯当前账单的筛后数量及本页归属证据|
|餐饮扣料，40 条取第二页 20 条|124→10|385.101 / 430.801|91.394 / 79.783|反序复测同方向，移除逐条补读|
|餐饮补报，3 批候选，H2|1→3|3.079 / 1.538|1.851 / 5.007|样本小、波动大，无法确认加速|
|美业占用 400、使用 400、逾期 40，另有 70 条缺预约|3→9|21.50 / 20.77|35.96 / 37.02|缺预约后续取，事务和往返有额外成本|
|美业 400 送审候选、100 绑定|2→6|17.40 / 22.74|25.10 / 47.48|保留全局前 N，多个候选批次需逐批核对|

餐饮预热 5 次测 11 次。美业按旧、新、新、旧各预热 1 次测 11 次。美业低效计划曾使绑定查询耗时超过一秒，已调整为按任务主键读取并指定绑定版本索引。17 份 EXPLAIN 中绑定和送审均命中预期索引，任务 13 次主键范围、2 次租户索引、2 次大范围全扫。送审复查的成本仍随符合条件的任务数增长。后续可按真实租户的候选数量分位数评估送审号索引，或在同事务维护待复查投影。时段看板可按门店、资源和营业日缓存稳定的人员资料。占用释放、撤销和履约状态仍需读当前事务事实。

交易用 96cf380ac9 的已编译 Mapper 和新版运行同一套 ThreeTableTradeMysqlTest 数据，固定数据库会话时钟，重复旧、新、新、旧、旧、新。每次独立建库重放 V1–V27，单连接，清 MyBatis 一级缓存，预热 5 次，测 31 次。各取 3 轮中位数及各轮 P95 的中位数。7 组返回记录排序规范化后 6 轮完全相同，另以用例断言顺序、跨店、退款与回调。

|场景，每组 100 条|SQL 旧→新|中位 旧→新|P95 旧→新|
|---|---:|---:|---:|
|账单查未付点菜单|1→2|3.207→3.944|5.573→5.561|
|已付账单反查|1→2|7.765→6.698|10.604→11.834|
|SKU 类目|1→2|2.673→3.462|6.224→5.324|
|原支付来源|1→2|3.819→4.364|5.514→5.954|
|退款列表取 50 条|1→2|3.152→4.123|6.169→5.683|
|退款明细|1→2|4.462→4.538|8.884→6.175|
|POS 无报价行|1→3|4.289→6.317|7.432→8.442|

POS 每 256 单批读，有报价时每批增加一次分摊查询。金额按原行、报价号和单号隔离。先在库内按售后原行聚合，防止优惠与退款相乘。退款列表的范围缓存随日期区间内退款义务数增长，大店长区间需关注参数数量及内存。未引入异步同步或新索引。

### 可复验范围

在仓库根目录将 MySQL 9 的 bin 放入 PATH，运行以下命令。预推送以 HEAD 为准。检查统计不同物理表，另拦截同一片段 3 个及以上 JOIN。动态分支取可见表的并集，部分常量展开不算作成功 PREPARE。扫描不能证明运行时所有拦截器改写及任意动态字符串。独立 V2 加载旧协议夹具前的 49 项与 08 登记一致。旧协议夹具仅说明映射能对上。

```sh
python3 scripts/test-workflow-db.py
python3 scripts/test-v2-disposition.py
python3 scripts/review-workflow-db.py --check --compat
python3 scripts/workflow_joins.py --strict
node scripts/check-sql-portability.mjs
```

原生测试仅在独立本机实例运行。ThreeTableTradeMysqlTest 使用已重放交易迁移的空库，设置 TRADE_V2_MYSQL_URL 指向 127.0.0.1 的 3308 或 3309 端口及 cm_trade_v2_ 前缀的库，凭据变量同 TradeMapperPrepareNativeTest。应用测试用 SHOP_TEST_DB=mysql 和 SHOP_TEST_MYSQL_URL 单独建库，服务器会话时区要支持 JVM 的 Asia/Shanghai。共用开发库不执行测试脚本。

### 实跑摘录

初轮合并运行由 shop-core、shop-merchant、food-core、shop-app 依次输出，共 155 例，和分批结果有重叠。MySQL 初次建测试库缺少时区数据，给临时实例导入 Asia/Shanghai 后 19 条投影测试全部通过，含历史回填。日志中的 food down 来自测试主动模拟餐饮不可用，验证交易已提交和补扫恢复。交易原生 202 条失败是 09 已列出的缺表映射展开项，测试核对集合完全相等。392 条因参数等原因未能直接预编译。全仓扫描 478 个 Mapper、1851 条语句，有 448 条静态预编译未判定，不能解读为全部 SQL 可执行。

```text
sample unpaid n=100 sql=2 median=1.944ms p95=2.876ms
sample paid n=100 sql=2 median=2.549ms p95=3.258ms
sample sku n=100 sql=2 median=1.556ms p95=2.272ms
sample refund n=100 sql=2 median=2.270ms p95=3.533ms
sample heads n=50 sql=2 median=2.157ms p95=2.367ms
sample legs n=100 sql=2 median=2.418ms p95=3.292ms
sample pos n=100 sql=3 median=3.250ms p95=3.488ms
[INFO] Tests run: 85, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] Tests run: 31, Failures: 0, Errors: 0, Skipped: 0
trade prepare: prepared=1383 failed=202 undecided=392
[INFO] Tests run: 31, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
Ran 11 tests in 19.648s
Ran 11 tests in 3.010s
0 项联查超限或需复核
49 项映射待核
14 库，467 表，10881 列，3783 列待核，主链 193 表
旧协议夹具补入 20 表，仍有 0 项差异
三表上限检查，存量及候选 0，本次阻断 0
✓ 没有新增的方言依赖
```

## §6 实现对账

初轮 AC1、AC2、AC3、AC4 分模块提交。AC5 额外增加 SQL 常量解析和退款两处检查，归档原记录后预推送不再接受历史基线。一律按请求或事务缓存，未改数据库契约。下列为各实现提交的 git show --stat 输出。本节验收文字另行提交。

```text
9b0ae91297 餐饮按批解析账单归属、交接与扣料，单条查询限制为三表
 .../java/ai/neargo/shop/food/mapper/DiningBatchQueryMapper.java     | 135 ++++++--------
 .../src/main/java/ai/neargo/shop/food/mapper/DishOwnership.java     | 119 +++++++++++--
 .../ai/neargo/shop/food/mapper/FoodBusinessOperationsMapper.java    | 150 ++++------------
 .../src/main/java/ai/neargo/shop/food/mapper/FoodMappers.java       | 287 ++++++++++++++++--------------
 .../ai/neargo/shop/food/mapper/FoodProductionEvidenceMapper.java    |  10 ++
 .../src/main/java/ai/neargo/shop/food/mapper/JdbcDishOwnership.java | 144 +++++++++++++++
 .../src/main/java/ai/neargo/shop/food/mapper/ServiceFormMapper.java |  24 ++-
 .../shop/food/service/impl/CheckBusinessGuardServiceImpl.java       |   4 +-
 .../neargo/shop/food/service/impl/DiningBatchQueryServiceImpl.java  |  34 +++-
 .../shop/food/service/impl/ProductionConsumptionServiceImpl.java    | 200 ++++++++++++---------
 .../ai/neargo/shop/food/service/support/ProductionSourceQuery.java  |   9 +-
 .../ai/neargo/shop/food/scenario/BusinessCloseEvidenceTest.java     |   3 +-
 .../java/ai/neargo/shop/food/scenario/CheckAmendmentGuardTest.java  |  60 ++++++-
 .../test/java/ai/neargo/shop/food/scenario/CheckServiceTest.java    |  12 +-
 .../ai/neargo/shop/food/scenario/DiningBatchQueryServiceTest.java   |  36 +++-
 .../src/test/java/ai/neargo/shop/food/scenario/FoodReadBudget.java  |  44 +++++
 .../test/java/ai/neargo/shop/food/scenario/HandoverReportsTest.java |  18 +-
 .../ai/neargo/shop/food/scenario/OrderOperationsAcceptanceTest.java |   1 +
 .../shop/food/scenario/ProductionConsumptionListMapperTest.java     |  23 +++
 .../shop/food/scenario/ServiceEntitlementPersistenceTest.java       |  13 +-
 20 files changed, 856 insertions(+), 470 deletions(-)

686224181a 美业时段和交易按批读取，履约在行业库锁定校验后按版本更新
 .../java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java   | 219 +++++++++--
 .../neargo/shop/beauty/config/BeautyPersistenceConfiguration.java   |   2 +
 .../src/main/java/ai/neargo/shop/beauty/mapper/BeautyMappers.java   | 625 ++++++++++++++++++++----------
 .../shop/beauty/service/impl/ServiceTaskWorkflowServiceImpl.java    |   2 +-
 .../neargo/shop/beauty/service/impl/TradeExceptionServiceImpl.java  |  10 +-
 .../test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java | 124 ++++++
 .../ai/neargo/shop/beauty/scenario/ServiceTaskPersistenceIT.java    |  36 ++
 7 files changed, 774 insertions(+), 244 deletions(-)

8228de964c 按账单、订单行与页缓存拆分交易查询，锁定渠道履约来源并覆盖退款列表
 .../ai/neargo/shop/platform/port/StoreRelinkHostFactsPortImpl.java  |  22 ++--
 .../java/ai/neargo/shop/product/mapper/StoreSnapshotSqlMapper.java  |  37 +++++-
 .../java/ai/neargo/shop/trade/mapper/PosActivitySaleMapper.java     | 168 +++++++++++++++++-------
 .../java/ai/neargo/shop/trade/mapper/StoreRefundListMapper.java     |  58 +++++++--
 .../java/ai/neargo/shop/trade/order/mapper/DineBatchMapper.java     |  75 +++++++++--
 .../java/ai/neargo/shop/trade/order/mapper/StatusCasMapper.java     |  27 ++--
 .../ai/neargo/shop/trade/order/transition/TradeStatusWriter.java    |  13 +-
 .../neargo/shop/trade/service/impl/PosSaleCanonicalMysqlTest.java   |   4 +-
 .../ai/neargo/shop/trade/service/impl/ThreeTableTradeMysqlTest.java | 208 ++++++++++++++++++++++++++++++
 docs/technical/TDD-三业态三表联查整改.md                            |  27 ++++
 10 files changed, 537 insertions(+), 102 deletions(-)

dfbd4ce8eb fix(access): 在同一事务快照内分批核对商户授权、连锁和履约范围
 .../java/ai/neargo/shop/gateway/core/end/GatewayEndRuntimes.java    |  19 ++-
 .../java/ai/neargo/shop/gateway/iam/resource/JdbcResourceStore.java |  55 ++++--
 .../main/java/ai/neargo/shop/merchant/mapper/MerchantMappers.java   | 197 ++++++++++++++--------
 .../main/java/ai/neargo/shop/merchant/mapper/ReachMatchMapper.java  |  29 ++--
 .../ai/neargo/shop/merchant/port/MemberOperatingScopePortImpl.java  | 124 +++++++++++---
 .../main/java/ai/neargo/shop/merchant/reach/ReachSnapshotCache.java |  60 ++++---
 .../java/ai/neargo/shop/merchant/service/impl/StoreRoleGrants.java  |  63 +++++--
 .../ai/neargo/shop/merchant/port/MerchantSnapshotQueryTest.java     | 267 ++++++++++++++++++++++++++++++
 8 files changed, 647 insertions(+), 167 deletions(-)

fcdc3a8f7a 三表检查展开部分 SQL 常量并严格拦截全部超限，归档逐项整改依据
 .githooks/pre-push                                             |  6 ++--
 docs/technical/design/数据库设计/数据库v2/11-联查超限.tsv      | 50 ----------------------------------
 docs/technical/design/数据库设计/数据库v2/12-三表联查与整改.md | 10 ++++---
 docs/technical/design/数据库设计/数据库v2/13-联查逐项整改.tsv  | 53 ++++++++++++++++++++++++++++++++++++
 scripts/check-mapper-schema.py                                 | 28 ++++++++++++++++++-
 scripts/test-v2-disposition.py                                 | 10 ++++---
 scripts/test-workflow-db.py                                    | 11 ++++++++
 7 files changed, 106 insertions(+), 62 deletions(-)
```


### 性能复核实现对账

AC6、AC7 采用增量迁移与原表同步列，未建新的业务表。初轮事务内批量查询的开销超过预期，按实测追加覆盖索引、数据库同步及分组优化。AC8 的清单生成器随迁移调整。下列为实现提交的 git show --stat，本文最后单独提交。

```text
2570549a9d 交易 V28 同步批次、退款归属和类目，按支付时间与原行批读 POS
 backend/scripts/gen-mysql-test-schema.py                            |   5 +-
 backend/scripts/gen-trade-design-test-overlay.py                    |   6 +
 .../src/test/java/ai/neargo/shop/config/TradeSchemaMysqlTest.java   |  23 +++-
 .../shop/trade/order/projection/StoreOrderProjectionTest.java       |   3 +-
 backend/shop-app/src/test/resources/schema-mysql-test.sql           | 202 ++++++++++++++++++------------
 backend/shop-app/src/test/resources/schema-test-extra.sql           | 161 ++++++++++++------------
 .../shop-app/src/test/resources/schema-trade-design-mysql-test.sql  |  10 +-
 .../java/ai/neargo/shop/product/mapper/StoreSnapshotSqlMapper.java  |  39 +-----
 .../java/ai/neargo/shop/trade/mapper/PosActivitySaleMapper.java     | 155 ++++++++++++-----------
 .../java/ai/neargo/shop/trade/mapper/StoreRefundListMapper.java     |  69 +++-------
 .../java/ai/neargo/shop/trade/order/mapper/DineBatchMapper.java     |  94 ++++----------
 .../main/java/ai/neargo/shop/trade/support/BatchNumberDriver.java   |  62 +++++++++
 .../src/main/resources/db/n_trade/V28__trade_read_projections.sql   |  60 +++++++++
 .../neargo/shop/trade/service/impl/PosSaleCanonicalMysqlTest.java   |   4 +
 .../java/ai/neargo/shop/trade/service/impl/StoreRefundListTest.java |   7 +-
 .../ai/neargo/shop/trade/service/impl/ThreeTableTradeMysqlTest.java |  66 ++++++++--
 .../java/ai/neargo/shop/trade/support/BatchNumberDriverTest.java    |  44 +++++++
 docs/technical/design/schema/ddl/05-n_trade.sql                     |  10 +-
 scripts/gen-retail-ddl.py                                           |  18 +++
 19 files changed, 635 insertions(+), 403 deletions(-)
fa7569aa56 perf(beauty): 在同一快照拼排程并同步送审和活动占用的查询字段
 .../java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java   | 410 ++++++++++++++----------------
 .../ai/neargo/shop/beauty/config/BeautyIndustrySchemaCheck.java     |  12 +-
 .../main/java/ai/neargo/shop/beauty/config/BeautySchemaCheck.java   |   2 +-
 .../ai/neargo/shop/beauty/config/BeautySourceConfiguration.java     |   4 +-
 .../src/main/java/ai/neargo/shop/beauty/mapper/BeautyMappers.java   | 116 ++++-----
 .../main/java/ai/neargo/shop/beauty/service/impl/OverrunReader.java |   4 +-
 .../neargo/shop/beauty/service/impl/ScheduleBoardServiceImpl.java   |  12 +-
 .../shop/beauty/service/impl/ScheduleExceptionServiceImpl.java      |   2 +-
 .../src/main/resources/db/industry/beauty/V17__submission_scope.sql | 158 ++++++++++++
 .../src/main/resources/db/industry/beauty/V18__overdue_scope.sql    | 148 +++++++++++
 .../beauty-core/src/test/benchmark/BeautyReadComparison.java        | 159 ++++++++++++
 .../shop-industry-beauty/beauty-core/src/test/benchmark/compare.sh  |  32 +++
 .../test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java | 201 ++++++++++++++-
 .../ai/neargo/shop/beauty/scenario/BeautyIndustryDatabaseIT.java    |  12 +-
 .../ai/neargo/shop/beauty/scenario/BeautySchemaMigrationIT.java     |  61 ++++-
 .../src/test/resources/db/n_industry/V1__industry_design.sql        | 275 ++++++++++++++++++++
 deploy/ume/beauty-industry-cutover/06-verify-read-scope.sql         |  38 +++
 deploy/ume/beauty-industry-cutover/README.md                        |  10 +
 docs/technical/design/schema/ddl/06-n_industry.sql                  | 275 ++++++++++++++++++++
 docs/technical/design/schema/retail-ddl/beauty-execution-tables.sql |   6 +
 scripts/gen-retail-ddl.py                                           |  17 ++
 21 files changed, 1633 insertions(+), 321 deletions(-)
30a692793b 美业看板按资源主键分组，逾期提醒提前排除无预约来源的段
 .../src/main/java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java         | 13 ++++++++-----
 .../src/test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java            | 16 ++++++++++++++++
 2 files changed, 24 insertions(+), 5 deletions(-)
7d5c62572c 重放行业库时按迁移安装美业触发器，更新工作流列数与逐项处置
 docs/technical/design/数据库设计/数据库v2/05-工作流表清单.tsv | 338 ++++++++++++++++++------------------
 docs/technical/design/数据库设计/数据库v2/13-联查逐项整改.tsv |  26 +--
 scripts/review-workflow-db.py                                 |   8 +-
 scripts/test-workflow-db.py                                   |  18 ++
 4 files changed, 207 insertions(+), 183 deletions(-)
```

### AC9–AC12 写入复核实现对账

AC9 对应并发脚本。AC10 对应交易 V29、收银 Mapper、交易测试与结构生成器。AC11 对应美业 V19、时段和结算 Mapper、启动核对及场景测试。AC12 对应验收脚本、设计 DDL、两份工作流清单、过程内 SQL 扫描和回退说明。

偏差说明　复查改为两个只读过程，增加应用调用权限和对过程内部 SQL 的扫描。一次调用内可能多次补页。双连接交错试验促使逾期索引再缩短四列。交易迁移测试显式排序以避免优化器消除分支排序。没有改动共享库、前端、公共接口或生产重试策略。性能未达项见 §5。以下为实现提交，验收记录单独提交。

```text
d322059520 精简交易与美业写入触发器并验证并发锁序和复查一致性
 .../java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java   | 107 +++++----
 .../ai/neargo/shop/beauty/config/BeautyIndustrySchemaCheck.java     |  19 +-
 .../main/java/ai/neargo/shop/beauty/config/BeautySchemaCheck.java   |   2 +-
 .../src/main/java/ai/neargo/shop/beauty/mapper/BeautyMappers.java   |  42 +---
 .../resources/db/industry/beauty/V19__reduce_booking_writes.sql     | 180 +++++++++++++++
 .../beauty-core/src/test/benchmark/BeautyReadComparison.java        |   5 +
 .../test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java | 117 ++++++----
 .../ai/neargo/shop/beauty/scenario/BeautyIndustryDatabaseIT.java    |   9 +-
 .../ai/neargo/shop/beauty/scenario/BeautySchemaMigrationIT.java     |  36 ++-
 .../src/test/resources/db/n_industry/V1__industry_design.sql        | 311 +++++++++++--------------
 backend/scripts/gen-mysql-test-schema.py                            |   4 +-
 backend/scripts/gen-trade-design-test-overlay.py                    |   3 -
 .../src/test/java/ai/neargo/shop/config/TradeSchemaMysqlTest.java   |  29 ++-
 backend/shop-app/src/test/resources/schema-mysql-test.sql           |  24 --
 backend/shop-app/src/test/resources/schema-test-extra.sql           |   1 -
 .../shop-app/src/test/resources/schema-trade-design-mysql-test.sql  |   2 -
 .../java/ai/neargo/shop/product/mapper/StoreSnapshotSqlMapper.java  |  98 +++++++-
 .../src/main/resources/db/n_trade/V29__remove_category_fanout.sql   |   7 +
 .../ai/neargo/shop/trade/service/impl/ThreeTableTradeMysqlTest.java |  36 ++-
 deploy/ume/beauty-industry-cutover/07-verify-v19.sql                |  34 +++
 deploy/ume/beauty-industry-cutover/README.md                        |   9 +-
 docs/technical/design/schema/ddl/05-n_trade.sql                     |   2 -
 docs/technical/design/schema/ddl/06-n_industry.sql                  | 311 +++++++++++--------------
 docs/technical/design/schema/retail-ddl/beauty-execution-tables.sql |   6 +-
 docs/technical/design/数据库设计/数据库v2/05-工作流表清单.tsv       | 338 ++++++++++++++--------------
 docs/technical/design/数据库设计/数据库v2/13-联查逐项整改.tsv       |   8 +-
 scripts/bench-workflow-writes.py                                    | 363 ++++++++++++++++++++++++++++++
 scripts/gen-retail-ddl.py                                           |  23 +-
 scripts/review-workflow-db.py                                       |   3 +-
 scripts/test-workflow-db.py                                         |  14 ++
 scripts/workflow_joins.py                                           |  23 ++
 31 files changed, 1388 insertions(+), 778 deletions(-)
```

### AC13–AC17 实现对账

```text
cc783d0f04 批量扣减美业时段并优化延时查询和餐饮建单锁内处理
 .../java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java   |  40 ++++---
 .../shop/beauty/booking/service/impl/BeautyBookingServiceImpl.java  |  36 +++++--
 .../beauty-core/src/test/benchmark/BeautyReadComparison.java        |  47 +++++++++
 .../shop-industry-beauty/beauty-core/src/test/benchmark/compare.sh  |   3 +-
 .../test/java/ai/neargo/shop/beauty/booking/BeautyBookingIT.java    |  40 +++++++
 .../test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java |   6 ++
 backend/scripts/gen-mysql-test-schema.py                            |   3 +-
 .../src/test/java/ai/neargo/shop/config/TradeSchemaMysqlTest.java   |   5 +
 backend/shop-app/src/test/resources/schema-mysql-test.sql           |   4 -
 .../java/ai/neargo/shop/product/mapper/StoreSnapshotSqlMapper.java  |  14 ++-
 .../src/main/java/ai/neargo/shop/trade/entity/OrdSubOrder.java      |   6 ++
 .../ai/neargo/shop/trade/service/impl/IndustryOrderServiceImpl.java |  42 ++++----
 .../main/resources/db/n_trade/V30__write_dine_key_from_intent.sql   |   3 +
 .../test/java/ai/neargo/shop/trade/IndustryOrderServiceTest.java    |   5 +-
 .../ai/neargo/shop/trade/service/impl/ThreeTableTradeMysqlTest.java |  11 +-
 docs/technical/design/数据库设计/数据库v2/05-工作流表清单.tsv       | 166 +++++++++++++++---------------
 scripts/bench-workflow-writes.py                                    | 153 +++++++++++++++++++++++----
 17 files changed, 426 insertions(+), 158 deletions(-)
```

AC13 对应美业预约服务和时段 Mapper，AC14 对应商品快照及交易测试，AC15 对应 V30、订单实体、行业建单、测试建库与 05 清单，AC16、AC17 对应 BookingMappers、场景测试和基准程序。14 清单随本节归档。未新增索引或公共接口。偏差为部分性能门槛未达到，保留上文测量结果，未勾选对应验收项。


### AC18–AC21 实现对账

AC18–AC19 对应美业 Mapper、服务、V20 和行业库校验。AC20 对应商品 Mapper、V32、交易建库与过程扫描。AC21 对应 V31、并发脚本、05 及 06 设计、工作流和字段清单。对账命令为 `git -c core.quotePath=false show --stat=106 --format=oneline --abbrev-commit <提交>`。

```text
8a1ab87ad3 优化美业逾期和延时读取，按门店覆盖选择 SKU 快照路径并精简建单索引
 .../java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java   |  62 +++++-
 .../ai/neargo/shop/beauty/config/BeautyIndustrySchemaCheck.java     |  10 +
 .../main/java/ai/neargo/shop/beauty/config/BeautySchemaCheck.java   |   2 +-
 .../main/java/ai/neargo/shop/beauty/service/impl/OverrunReader.java |  13 +-
 .../src/main/resources/db/industry/beauty/V20__overdue_access.sql   |   4 +
 .../beauty-core/src/test/benchmark/BeautyReadComparison.java        |   3 +-
 .../test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java |  11 +
 .../ai/neargo/shop/beauty/scenario/BeautySchemaMigrationIT.java     |  13 +-
 .../src/test/resources/db/n_industry/V1__industry_design.sql        |   2 +-
 backend/scripts/gen-mysql-test-schema.py                            |   5 +-
 backend/scripts/gen-trade-design-test-schema.py                     |   1 +
 .../src/test/java/ai/neargo/shop/config/TradeSchemaMysqlTest.java   |   3 +
 backend/shop-app/src/test/resources/schema-mysql-test.sql           |  49 +++++
 .../shop-app/src/test/resources/schema-trade-design-mysql-test.sql  |  52 ++++-
 .../java/ai/neargo/shop/product/mapper/StoreSnapshotSqlMapper.java  |  31 ++-
 .../src/main/resources/db/n_trade/V31__trim_order_indexes.sql       |  25 +++
 .../src/main/resources/db/n_trade/V32__snapshot_by_key.sql          |  52 +++++
 .../ai/neargo/shop/trade/service/impl/ThreeTableTradeMysqlTest.java |  21 +-
 deploy/ume/beauty-industry-cutover/08-verify-v20.sql                |  10 +
 deploy/ume/beauty-industry-cutover/README.md                        |   6 +
 docs/technical/design/schema/ddl/05-n_trade.sql                     |  55 ++++-
 docs/technical/design/schema/ddl/06-n_industry.sql                  |   2 +-
 docs/technical/design/数据库设计/数据库v2/05-工作流表清单.tsv       | 338 +++++++++++++++---------------
 docs/technical/design/数据库设计/数据库v2/06-字段审查.tsv           |   4 +-
 docs/technical/design/数据库设计/数据库v2/10-字段分类.tsv           |   4 +-
 docs/technical/design/数据库设计/数据库v2/12-三表联查与整改.md      |   2 +
 docs/technical/design/数据库设计/数据库v2/13-联查逐项整改.tsv       |   6 +-
 scripts/bench-workflow-writes.py                                    |  46 +++-
 scripts/gen-retail-ddl.py                                           |   8 +-
 scripts/test-workflow-db.py                                         |  41 ++++
 scripts/workflow_joins.py                                           |  28 ++-
 31 files changed, 681 insertions(+), 228 deletions(-)
b4934b4f66 按实际后付点菜行补测支付组、行号和来源批次
 scripts/bench-workflow-writes.py | 34 +++++++++++++++++++++++++---------
 1 file changed, 25 insertions(+), 9 deletions(-)
```

15 清单与本节同步归档。数据库、测试和生成物已对账，外部草案未完整重生成。未达性能条件保留在 §5，未在共享库执行迁移。

### AC22–AC24 实现对账

AC22 对应交易建单、投影一致性及 placement。AC23 对应美业锁内写入和预约流程压测。AC24 对应看板、Mapper 与两基线对照。以下为 `git -c core.quotePath=false show --stat=106 --format=oneline --abbrev-commit d880ab991b` 的输出。

```text
d880ab991b 后付建单复用新支付组，批量写预约时段并精简开工与看板查询
 .../java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java   | 144 ++++++++++++++++++++---------
 .../shop/beauty/booking/service/impl/BeautyBookingServiceImpl.java  | 141 ++++++++++++++++-------------
 .../neargo/shop/beauty/service/impl/ScheduleBoardServiceImpl.java   |  10 +-
 .../beauty-core/src/test/benchmark/BeautyReadComparison.java        |  23 ++++-
 .../beauty-core/src/test/benchmark/BookingWriteComparison.java      | 146 ++++++++++++++++++++++++++++++
 .../beauty-core/src/test/benchmark/compare-writes.sh                |  34 +++++++
 .../shop-industry-beauty/beauty-core/src/test/benchmark/compare.sh  |   8 +-
 .../test/java/ai/neargo/shop/beauty/booking/BeautyBookingIT.java    |  31 +++++++
 .../test/java/ai/neargo/shop/beauty/scenario/BeautyBatchReadIT.java |  27 ++++--
 .../shop/trade/order/projection/StoreOrderProjectionTest.java       |  45 +++++++++
 .../src/main/java/ai/neargo/shop/trade/order/StoreOrderWriter.java  |  36 +++++++-
 .../ai/neargo/shop/trade/service/impl/IndustryOrderServiceImpl.java |   3 +-
 .../test/java/ai/neargo/shop/trade/IndustryOrderServiceTest.java    |  14 +++
 scripts/bench-workflow-writes.py                                    |  82 +++++++++++++++--
 14 files changed, 610 insertions(+), 134 deletions(-)
```
