# TDD-首次报价自动建定价配置（交接清单 X22）

状态：**代码写好、测试跑过，在分支 `claude/pricing-definition-switch` 上，等合入**。口径用户已定（2026-12-23）。正式库还要先改表（`V22`）、再由平台发布一次餐饮模板，见 §2.4
档位：1（改报价行为，加一个配置项；不动端点、权限码、错误码、三语文案；库表见 [零售-定价定义换表-短方案](零售-定价定义换表-短方案.md)）
关联：[零售-餐饮开业前待定方案](零售-餐饮开业前待定方案.md) §1、[TDD-试算与报价统一](TDD-试算与报价统一.md) §3.5 与 §6.12
创建：2026-12-23

## 0 对账一 · 需求 → 设计

| AC | 需求 | 落点 |
|---|---|---|
| A1 | 台湾商家没设过税，按含税 5% 报价 | `PricingTaxSettingServiceImpl#merchantView` |
| A2 | 台湾商家自己设过的，照他设的 | 同上，不改 |
| A3 | 台湾以外的商家，仍继承平台默认值 | 同上，不改 |
| A4 | 餐饮新店第一次报价，自动用平台默认模板建一份定价配置，再接着报价 | 新类 `DefaultPricingConfig`，由 `PricingPreparationServiceImpl#prepare` 调 |
| A5 | 平台没有发布过这个行业的模板，或不只一份，仍回 40190 | `DefaultPricingConfig` |
| A6 | 两个请求同时到，只建一份，两个都报得了价 | 数据库唯一键；撞键的一方重读 |
| A7 | 老板已经有配置的店，一个字都不改 | `DefaultPricingConfig` 见到有配置就返回 |
| A8 | 美业不会因此被切到试算那条路 | 配置项只列 `FOOD`；`configured()` 不建 |

## 1 现状

新店送单回 40190，因为缺两样东西，缺一样就回：

1. **税设置**。商家自己的，或平台默认的。平台默认全平台只有一份，不分市场；台湾只收「含税，5% 或 0」。
2. **这家店的定价配置**。只有调 `POST /biz/pricing-configs/initialize` 才会建，开店时没有人调。

## 2 设计

### 2.1 台湾的税默认值

- `PricingTaxSettingServiceImpl#merchantView`：商家没有自己的设置、且主体市场是 `TW` 时，生效值固定是含税、`rateBp=500`，**不看平台默认值**。
- 来源仍写 `PLATFORM_DEFAULT`，`ownerNo` 是 `PLATFORM`，版本写 0。不加新的来源类型，报价、开票、端上都不用改。
- 设置页读到的是「没有自己设过，生效值 5%」。免用统一发票的店由老板改成 0。
- 判断放在这一层，商品报价来源（`CatalogPriceSourcePortImpl`）也一起生效：它现在遇到没有税设置同样会拒。

正式库的 `sys_setting` 里没有任何 `pricing.` 开头的设置（主会话 2026-12-23 只读查过），平台默认税从没设过：没有自己设过税的商家现在都报不了价。

**没有平台默认税时，新店怎么表现**：

| 主体市场 | 商家没设过税 | 谁来设 |
|---|---|---|
| 台湾 | 按含税 5% 报价，不用任何人设 | 只有免用统一发票的店要改：老板在「商家税设置」改成 0（`/biz/pricing-tax-settings/update`，只有主体的属主能改） |
| 其他市场 | 仍回 40190 | 平台设一次默认税（`/ops/pricing-tax-settings`），或商家自己设 |

所以**平台默认税不设，也不挡台湾的店开业**。

**影响**：现在继承平台默认、且平台默认正好是含税 5% 的台湾商家，金额不变；税的版本号从平台那版变成 0，上线那一刻手上没提交的报价会冲突一次，重新报价即可。

### 2.2 自动建配置

`PricingPreparationServiceImpl#prepare` 取配置之前调一次 `DefaultPricingConfig#ensure(scope, industry)`：

1. 这个行业不在 `shop.pricing.default-config.industries` 里：直接返回，后面照旧。
2. 这家店在这个行业已经有配置，不管哪种状态：直接返回。
3. 找平台已发布的这个行业的模板。正好一份才继续；没有或不只一份就返回，后面照旧回 40190，日志写明是哪一种。
4. 用这份模板建门店配置，第 1 版直接生效，操作人写 `SYSTEM`，说明写「首次报价自动建立」。
   **覆盖项不能空着**（写代码时发现，原稿写的是空）：平台模板默认开着券，而现在的能力凭证里券是 0，空的覆盖项通不过编译，还是 40190。所以凭证里不能用券时，覆盖项把券的几项写成 0，其余都照模板。手工初始化本来也要这么填。以后凭证支持券了，这些店要把这几项「恢复默认」（`/biz/pricing-configs/{no}/reset`）才会跟着开。
5. 撞唯一键：别的请求刚建好，返回，后面读到的就是那一份。

要点：

- 模板或凭证通不过核对，回 40190，不留半份配置。
- **不走防重回执。** 回执表在主库，配置在交易库，不是同一个事务；建失败会留下一条没完成的回执。这里每店每行业只有一份，唯一键就够。
- **编译与核对照旧。** 复用 `PricingPublicationPolicy#initialize` 里「编译 → 校验 → 写第 1 版」那一段，凭证同样从 `PricingConfigEvidencePort` 取，不另写一套规则。
- **只在报价时建。** `configured()` 是问「有没有启用」，不能一问就启用。
- 顾客扫码报价也会触发。建什么由平台模板决定，不受请求内容影响。
- 老店走同一条路，不用补数据。

### 2.3 配置项

| 项 | 默认 | 说明 |
|---|---|---|
| `shop.pricing.default-config.industries` | `FOOD` | 哪些行业首次报价自动建。环境变量 `SHOP_PRICING_DEFAULT_CONFIG_INDUSTRIES`；设成空就关掉 |

**为什么要这一项**：美业送审先问「这家店启用试算了没有」，有配置就走试算。人工改价接口会先取一次报价准备；没有这一项，美业店改一次价就会被自动建出配置，之后的送审都换了一条路。

### 2.4 平台要先做的一件事

发布一份**第 3 版结构**的餐饮模板，步骤是导入（`/ops/pricing-templates/seed-import`）→ 预览 → 发布。运营端没有页面，要调接口。完整步骤、核对与撤回见 [零售-餐饮默认定价发布步骤](零售-餐饮默认定价发布步骤.md)。

仓库里有两份示例数据，**只能用** `pricing-merchant-tax-initial-data.example.json`（第 3 版）。`pricing-initial-data.example.json` 是第 2 版，导入也收，但报价只认第 3 版，用它仍然 40190。

导入会带进三个行业的草稿，只发布餐饮那一份。

## 3 对别人的影响

| 谁 | 影响 |
|---|---|
| 餐饮 | 插件不用改。整链测试里手工设税、手工初始化门店配置的两段已删，只留平台发布模板那一步 |
| 美业 | 自动建配置不碰。税默认值对台湾美业店同样生效，只影响启用试算的店，现在一家都没有 |
| 零售柜台 | 不读这两样，没有影响 |

## 4 计划与测试

先写红的，再改代码。

| 步 | 做什么 | 测试 |
|---|---|---|
| 1 | 税默认值 | `PricingTaxSettingMarketTest`：台湾没设过得 5% 含税（平台没有默认、平台默认是未税，各一条）；自己设成 0 仍是 0；阿联酋仍继承平台默认 |
| 2 | `DefaultPricingConfig` | `PricingConfigServiceTest`（真 MySQL）：建一份；已有不动；没有模板、只有草稿、两份模板都不建；行业不在名单里不建 |
| 3 | 接进 `prepare` | `PricingPreparationServiceTest`：`configured()` 不触发；来源被拒不触发；先建再取配置。美业由上一条的行业名单挡住 |
| 4 | 真 MySQL | 两个线程同时首次报价，库里只有一份，两个都成功 |
| 5 | 餐饮整链 | 去掉手工初始化的新店，下一张后付单成功 |


## 5 对账三 · 计划 → 实现

| 步 | 落点 | 测试 | 结果（2026-12-24） |
|---|---|---|---|
| 1 税默认值 | `PricingMarketPolicy#defaultTax`、`PricingTaxSettingServiceImpl#merchantView` | `PricingTaxSettingMarketTest` 新加 3 条，先红后绿；`PricingTaxSettingServiceTest` | 4 条、18 条全过 |
| 2 建配置 | `DefaultPricingConfig`、`PricingPublicationPolicy#createDefault`、`PricingAccessPolicy#proven` | `PricingConfigServiceTest` 新加 4 条，MySQL 8.4 | 32 条全过 |
| 3 接进报价 | `PricingPreparationServiceImpl#prepare` | `PricingPreparationServiceTest` 新加 1 条 | 过 |
| 4 两个请求同时到 | 同第 2 步 | `concurrentFirstQuotesShareOneConfig`：两个线程都等到「还没有配置」再一起写 | 只建一份，两个都报得出 |
| 5 餐饮整链 | `FoodNonPaymentNativeHttpIT` 去掉手工设税、手工初始化；报价前核对库里没有税设置、没有门店配置；平台发布模板改走运营端 HTTP 接口 | 单库 12 条；三库照正式表名单 18 + 15 条（MySQL 9.7） | 全过。另跑限量、套餐、改价、附加费、先付几组，共 23 条，全过 |

其他相关的：迁移 1 条、种子 8 条、报价存储 31 条、行业订单 21 条、门店接口放行 33 条、架构守门 36 条（1 条原本就跳过），全过。

v2 上原本就红、与这次无关的两处：`CommonTableAccessTest`（`InvoiceRefundAdjustConsumer` 没登记）；`FoodPrepayChargeNativeIT` 接在附加费那一组后面跑会红一条，单独跑全过，原样的 v2 也这样。

**没验到的**：没有连正式库；台湾以外的市场只有单元测试。
