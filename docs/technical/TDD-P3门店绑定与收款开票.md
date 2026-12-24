# P3 门店绑定与收款开票
2026-12-17 · 设计已确认，分阶段验证 · [需求](../requirements/PRD-P3门店绑定与收款开票.md) · [决策](ADR/ADR-P3门店绑定与收款开票.md)

![跨端流程](design/P3门店绑定与收款开票.svg)

## §0 需求与设计

| 编号 | 对应模块 |
|---|---|
| AC1 | 支付门店 → OpsTerminalRegistryController.options/register → TerminalRegistry.register → mer_terminal、mer_terminal_product、mer_terminal_channel_config |
| AC2 | 支付终端 → TerminalRegistry.retire → requireNoOpenOrders、释放 sn_key、审计 |
| AC3 | Pocket P3DeviceConfig、P3TerminalAccess、TerminalV1、Android Keystore |
| AC4 | CardCollect、RemotePayments、StandeeOrderController、StandeeOrderService、NearPay |
| AC5 | 发票服务、RemoteInvoices、LocalProof、P3 本机打印队列 |

## §1 Oscar 候选门店核查
2026-12-17 通过运营界面只读核查，未查生产数据库，未迁移设备。

- 以用户昵称 Oscar 搜索，账号详情列出两家标记“舊·待下架”的早餐店。该视图与设备当前能进入的门店不一致，不能将同名门店直接视作账号授权清单。按门店名搜索有三家，其中 Oscar Beauty QA 1124、創科業務收款Oscar 均未关联支付商户。
- 首选 Oscar Retail QA 1121（ST2611210W463ZZ12A）。当前 Pocket 已进入过该店。运营端显示 NEWEBPAY 与 LINEPAY 同时有正式和测试账户。蓝新测试账户 CANWP1121SB01。登记选项、门店 POS 实际路由以及发票服务环境仍须分别核对，不能因 QA 店名放行。
- 历史蓝新模拟器单 PO26121201412771QHAV2555C1CKX0 已支付；固定码 oscar-1121 的 H5 单 PO261217000406 已支付，均 NT$1。现金单 OS261216000022 对应 HR-22644563 ，发票查询 ISSUED / SENT。Pocket 仓库《P3-20261216-发票本机打印》记载 v97 补印完整，未证明付款自动打印。
- 现机尾号 0375 已绑定 ume早餐店 TA0B4…，不对其做解绑、重置、挂失或测试交易。应使用空闲 P3。

## §2 实施计划和调用
1. 运营端在支付门店行增加绑定抽屉。按门店权限请求 GET /pay-ops/v2/terminals/options，展示商户、门店、可用账户环境。明确选择账户，校验 SN 后 POST /pay-ops/v2/terminals。服务端再次验证权限、门店归属及账户；现役重号返回 409 SN_IN_USE。登记成功显示待激活。
2. 支付终端行单独提供解绑，明确不可逆与具体终端，POST /pay-ops/v2/terminals/{terminalNo}/retire。使用 pay:terminal:register 和 pay:terminal:manage。审批中刷新状态，未生效不允许跳过。保留后端交易检查。
3. Pocket 首次安装由可信部署配置提供端点和读卡套件。避免将门店永久写死在设备包。登录门店通过受信服务映射为 NearPay 门店，服务端在发放密钥前原子核对目标门店、SN、激活批次与授权。POST /terminal/pay/v1/activation，随后签名 POST /terminal/pay/v1/me。仅成功后开放终端；离线或未配置明确提示原因。旧版激活请求缺少可信门店证明，跨店保护需后端同步升级。
4. CardCollect 走 /terminal/pay/v1/payment/card 或 /payment/code，状态未知查 /payment/get。RemotePayments.storeQr 对纯金额走 /biz/payment/collection，商品走 /biz/store-orders/collections，按 /biz/payment/order/get 核对。立牌走 POST /public/standee/order 或兼容 /public/standee/{code}/orders，服务端按立牌归属选店。快捷收银不为打印补建商品订单。
5. 服务端按门店、支付号和开票规则生成唯一开票请求。纸本资格通过后，原设备或固定码指定设备按门店、发票号、联次、版本领取唯一打印权。RemoteInvoices 获取 /biz/invoice/print-facts 和正式证明联，LocalProof 交本机打印。保留打印回执，回执丢失需人工核对。换店后废弃旧授权，原店手动重新指定设备。无默认设备时转待处理，不广播打印。

## §3 一致性与安全
SN 去空白并大写，现役唯一以数据库约束裁决。测试与正式显式分开，路由与选中环境不一致时禁止发起交易。设备只使用商米 SDK 读取 SN。禁止将密钥、卡号、顾客码写入日志。后台负责鉴权和数据范围，门店切换清理旧表单与缓存。

## §4 上线与回退
先在隔离测试门店和空闲设备验证。先部署后端校验，再开放前端入口。回退时关闭新入口，保留历史和打印事实，不自动回滚已经退役的终端，不恢复旧密钥。

## §5 验收清单
| AC | 测试场景 | 证据要求 |
|---|---|---|
| 1 | 账户不可用、跨店、环境混用、SN 冲突 | 未登记或返回明确错误 |
| 2 | 未结单拦截、退役后重登 | 旧密钥拒绝，原店可查历史 |
| 3 | 非本店激活、换店首次激活 | 发密钥前拒绝错店，正确店签名成功 |
| 4 | 刷卡、主扫、被扫、立牌重复通知 | 每笔单一支付终态，门店和金额相符 |
| 5 | 多机抢单、载具、补纸、回执丢失 | 无重复出纸，无二次开票 |

## §6 实施差异
本页列出的流程是目标设计。历史验证只见 §1，各环节不能拼接为同一笔端到端成功。

### 运营端本地验证
以 ai-shop 900e71b333 为基线，隔离分支 codex/p3-store-binding-1217。支付门店的登记抽屉与支付终端的退役操作使用现有 NearPay API。测试及正式账户均不默认选中。列表取有 POS 产品且无阻断项的商户账户，提交前重新查询。需注意 options 只验证商户账户能力，不能证明门店实际 POS 路由环境。线上未启用新入口。

- AC1 的 eligibleAccounts 和 normalizeSn 单测，以及 AC1/AC2 的 HTTP 请求路径与载荷测试先失败后通过。支付中心 Vitest 17 个文件 128 项通过，TypeScript 检查通过，界面清单 339 个界面校验通过。未验证线上权限和审批。
- AC2 退役检查继续委托 NearPay，未实际执行。AC3 跨店激活保护、AC4 同机全流程、AC5 固定码单机派印仍待落地或联调。现有手动补印记录只说明本机打印能力。
