# UME 批量迁移同步（2026-11-17）

把原系统（UME）已审核的商户逐个迁进 nearshop：主体、门店投影、支付商户、渠道账户、门店绑定。
Oscar（李昱達）单户流程的批量版，设计见 [TDD-商户迁移同步与渠道关联](../../../docs/technical/TDD-商户迁移同步与渠道关联.md) §8。

## 一、文件

| 文件 | 作用 |
|---|---|
| `build-plan-tables.sql` | 把三张原始导入表整理成 4 张**计划表**（门店、账号在 `ai_shop_ume`；商户、渠道在 `nearpay_prod`），只存编号、状态、标记，不复制个人资料 |
| `progress-tables.sql` | 2 张**进度表**：每户每步当前状态、只追加的事件日志 |
| `sync_batch.py` | 同步脚本。逐户逐步：检查 → 写入 → 回读验证，状态写回进度表，可续跑 |
| `test_sync_batch.py` | 14 个测试（假 API + 内存进度表）：`cd deploy/ume/batch-sync && python3 -I test_sync_batch.py` |

## 二、线上表

| 表 | 内容 |
|---|---|
| `ai_shop_ume.mig_ume_store_20261117` | 815 门店 ↔ 主体、属主账号、状态与问题标记 |
| `ai_shop_ume.mig_ume_account_20261117` | 1667 店员账号（手机只留末 3 位；是否开通店员账号待定，只整理） |
| `nearpay_prod.mig_ume_merchant_20261117` | 744 商户：个人/公司、审核状态、统一编号（取 `biz_lic`，8 位）、是否可代填 |
| `nearpay_prod.mig_ume_channel_20261117` | 1837 渠道：对应的 near-pay 渠道、渠道商户号、是否就绪及原因 |
| `nearpay_prod.mig_ume_run_20261117` | **进度**：每户每步 `status`（PENDING/DONE/SKIPPED/BLOCKED/FAILED）、`verified`、`ids_json`、`note` |
| `nearpay_prod.mig_ume_run_log_20261117` | **事件日志**：每次检查、写入、结果、中止 |

对应关系：`entity_no = 'MUME' + 来源商户号`；`store_no = 'STUME' + 来源门店号`；属主账号按邮箱对应。

## 三、每户的步骤（前一步没 DONE，后面的不执行）

| 步骤 | 写入 | 回读验证 |
|---|---|---|
| `ENTITY` | `POST /ops/merchants/apply-on-behalf`（带 `entityNo`、自然人、行业）→ `accept` → `audit(approved, PLATFORM)` | 主体 `ACTIVE` 且类型一致。申请单号先落库，崩溃重跑不重复代填 |
| `STORE_SYNC` | `POST /ops/stores/nearpay-sync` | 每家门店投影在 near-pay、主体一致（异步，轮询） |
| `PAY_MERCHANT` | `POST /ops/merchant/{entityNo}/pay-service/apply`（登记号取来源商户号） | 门店投影出现支付商户 |
| `CHANNEL_ACCOUNTS` | `POST /pay-ops/v2/channel-accounts`（只登记标识：LINEPAY、NEWEBPAY） | 回读到唯一账户，商户号末 4 位一致 |
| `STORE_BINDINGS` | `POST /pay-ops/v2/stores/{storeNo}/bindings` | 回读到 ACTIVE 绑定。账户未核验时接口拒绝 → `BLOCKED` |

幂等：写前先查；`requestNo = umesync-{来源商户号}-…` 稳定，重跑沿用；已 DONE 且已验证的步骤不再执行。

**不在本脚本里**（依赖密钥或人工审批）：渠道凭据与核验、开通产品、支付资料审批与来源核验、收款入口与收款码、店员账号。

## 四、用法

```bash
S=/path/to/mysql-db61.sh      # ssh 到 db61，以 root socket 登录 mysql（SQL 从 stdin 进）
export NEARSHOP_BASE=https://nearshop.umeshop.ai NEARSHOP_TOKEN="$(cat ~/.nearshop-token)"

python3 -I sync_batch.py --mysql "$S" --limit 5                 # 干跑：只调 GET，不写任何东西（含进度表）
python3 -I sync_batch.py --mysql "$S" --merchant 88600253990002308,... --apply   # 指定商户真正写入
python3 -I sync_batch.py --mysql "$S" --limit 3 --apply         # 小批量写入（试点）
python3 -I sync_batch.py --mysql "$S" --report                  # 进度汇总
```

- 默认排除李昱達（`88600253990002308`）：他走了专门的自然人主体与渠道账户转移路径，不能再批量一次。`--skip` 可再加。
- 行业映射在脚本 `DEFAULT_INDUSTRY_MAP`，可用 `--industry-map file.json` 覆盖。
- **安全阀**：连续 `--max-failures`（默认 3）户 `FAILED` 即中止；`BLOCKED`（需要人决定）不计入，不会中止。
- 令牌只从环境变量读；日志与进度表不含个人资料、证号、密钥；主体名称、邮箱只在内存里传给接口。
- 5xx、超时、网络错误 → `FAILED`（可重试）；4xx、业务码拒绝 → `BLOCKED`（要人看）。

## 五、全量干跑结果（2026-11-17，只读，379 户 = 380 减去李昱達）

| 结果 | 户数 | 说明 |
|---|---|---|
| 可进入代填（PLAN） | 288 | RETAIL 149、LIFE_SERVICE 120、CATERING 19 |
| 公司主体 BLOCKED | 77 | 需要营业执照影像等资料，脚本不代填 |
| 来源行业无对应 BLOCKED | 14 | 如 4812、5045，需先定映射 |

CATERING 的 19 户是自然人：李昱達当时发现「自然人不放行餐饮」，真实写入时这 19 户预计被接口拒绝并落 `BLOCKED`。

## 六、待决事项

1. **行业映射**：来源是 MCC 码，当前提案 5xxx 零售类 → RETAIL；7298（美容保健）、8999（其他服务）→ LIFE_SERVICE；5812（餐饮）→ CATERING。需确认；未映射的 14 户另定。
2. **自然人 + 餐饮**：19 户餐饮自然人是改用「个体工商户」主体（需营业执照资料），还是暂缓。
3. **公司主体 77 户**：营业执照影像与资质来源（来源只有统一编号，没有影像）。
4. **登记号**：个人工商户 303 户无统编，当前取来源商户号（李昱達同口径）。
5. **渠道凭据**：LINE Secret、蓝新 HashKey/IV 不在来源里，渠道账户登记后保持未核验，绑定与开通产品要等凭据。
6. **同一商户同一渠道有多个商户号**：脚本落 `BLOCKED` 等人决定登记哪个。
7. **范围**：先试点几户验证真实路径，再分批。

## 七、不可逆与回退

- 主体激活（`audit approved`）、建支付商户、登记渠道账户都不能用脚本撤销；回退要运营端逐项处理，所以先试点、分批。
- 计划表与进度表可随时 `DROP` 重建（计划表）；进度表删除会丢失续跑信息，不要删。
- 重跑只续未完成的步骤；进度表里 `FAILED`/`BLOCKED` 的步骤下次会重新执行。
