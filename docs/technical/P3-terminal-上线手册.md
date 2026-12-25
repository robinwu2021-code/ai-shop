# P3 刷卡一期 · 上线手册（.61 脚本 30 → .81 换包与 MQ 绑定 → NearPay 开新事件）

> 2026-12-11，R-S2（Pocket `10-P3刷卡-剩余开发与上线计划.md` §2）。**本手册只写步骤，一步都还没执行。**
> 每一步都要用户在执行会话里逐项批准：① .61 执行脚本 30；② .81 换包 + 加 MQ 绑定；③ 推送 v2 / release。
> 166 有正式商户、.81 是验收实例：不发起扣款；不打印任何密钥；看配置时 grep 要排除 `password|secret|token|key|credential`。

## 0. 顺序与理由

| 步 | 动作 | 为什么在这一步 |
|---|---|---|
| 1 | .61 `n_trade_full` 执行脚本 30（`ord_terminal_payment` 加 4 列） | 新包的实体读这 4 列，缺列启动后第一次读尝试就报错；旧包 `12dbfea42` 不读它们，先加列对旧包无影响 |
| 2 | .81 换包 + 路由键加 `MALL.PAYMENT_CLOSED`、`MALL.REFUND_SUCCEEDED` | NearPay 以 mandatory 发布，路由不到就退回、判失败；绑定必须先于 NearPay 发新事件就位 |
| 3 | NearPay 部署 166 并打开新事件（NearPay 会话做） | 两边都就绪后才发 |

## 1. 现场基线（2026-12-11 只读核对，执行前再核一遍）

- .81 `/data0/app/ai-shop-v2-beauty`：`release-ref` = `12dbfea42`（本地分支 `release/p3-terminal-81-20261211` = 美业 `e7fe64797` 底 + P3 两个 P0 提交，**不含 v2 上的交易 T0-a `21745028e`**）。
- .81 `conf/payment-sse.private.properties`：`shop.payment-collections.mq.routing-keys=MALL.PAYMENT_SUCCEEDED,MERCHANT_COLLECTION.PAYMENT_SUCCEEDED`；`run.sh` 带 `--shop.pay.acquiring.mode=v2`（`MALL.*` 键的前提）。
- 166 NearPay：`near-pay.results.destinations.MALL.transports=MQ,HTTP`，`MALL.http-url=http://127.0.0.1:18082/internal/payment-results/orders`；166 nginx `ai-shop-v1-to-v2.conf` 把 `127.0.0.1:18082` 转到 `192.168.3.81:18190`。MQ 与 HTTP 两路都要成功。
- 补偿任务的锁表 `n_base.shedlock` 已在（12-07 发票传输任务在用）。

## 2. .61 · 脚本 30

脚本：`deploy/ume/v2-166-release/30-trade-terminal-payment-card-refund.sql`（审查单 `docs/technical/审查单-交易库-ord_terminal_payment-加列-2026-12-11.md`）。只加可空列 / 带默认值的列，`ALGORITHM=INSTANT`，可重复执行。

```bash
# 本机：算 sha256，上传
shasum -a 256 deploy/ume/v2-166-release/30-trade-terminal-payment-card-refund.sql
scp -F ~/work/env/ume/ssh.config deploy/ume/v2-166-release/30-trade-terminal-payment-card-refund.sql ume-db61:~/deploy/v2-166-release-91ce0a3a6/
```

```bash
# .61：核对 sha256、没有在跑的长语句、表现状
ssh -F ~/work/env/ume/ssh.config ume-db61
cd ~/deploy/v2-166-release-91ce0a3a6 && sha256sum 30-trade-terminal-payment-card-refund.sql
./mysqlw -e "SELECT id,user,time,LEFT(info,80) FROM information_schema.processlist WHERE command<>'Sleep' AND time>5"
./mysqlw n_trade_full -e "SELECT COUNT(*) FROM ord_terminal_payment; SHOW CREATE TABLE ord_terminal_payment\G"
```

```bash
# .61：备份（结构 + 本表数据），再执行；不加 --force，遇错即停
# mysqldumpw 是容器内 mysqldump 的包装；该目录没有就用 29 号备份时的同一方式（README「.61 n_trade_full · 2026-12-11」）
T=$(date -u +%Y%m%dT%H%M%SZ); B=~/backup/p3-terminal-30-$T; mkdir -p $B
./mysqldumpw --no-data --triggers --routines n_trade_full > $B/n_trade_full-schema.sql
./mysqldumpw --single-transaction --skip-extended-insert n_trade_full ord_terminal_payment > $B/ord_terminal_payment.sql
cp 30-trade-terminal-payment-card-refund.sql $B/ && (cd $B && sha256sum * > SHA256SUMS)
./mysqlw n_trade_full < 30-trade-terminal-payment-card-refund.sql; echo EXIT=$?
```

验收：脚本末尾的复核查询列出 6 列，`auth_code varchar(16)`、`card_source varchar(8)`、`paid_at datetime(3)` 可空，`refunded_minor bigint NOT NULL DEFAULT 0`；表行数不变。在 `deploy/ume/v2-166-release/README.md` 末尾登记（依据、执行人、sha256、备份目录、结果、回退）。

**回退**（只在 .81 已回到旧包之后，且新列没有业务数据时）：

```sql
SELECT COUNT(*) FROM n_trade_full.ord_terminal_payment
 WHERE auth_code IS NOT NULL OR card_source IS NOT NULL OR paid_at IS NOT NULL OR refunded_minor <> 0;  -- 必须为 0
ALTER TABLE n_trade_full.ord_terminal_payment
  DROP COLUMN auth_code, DROP COLUMN card_source, DROP COLUMN paid_at, DROP COLUMN refunded_minor;
```

有数据就不删列：旧包不读这些列，留着无害。

## 3. .81 · 换包与 MQ 绑定

### 3.1 包

v2 HEAD 仍带不能上线的 T0-a，所以**沿用 release 分支的做法**：以 `release/p3-terminal-81-20261211`（`12dbfea42`）为底，cherry-pick 本分支的代码提交。2026-12-11 已在临时工作树演练：

| 提交 | 内容 | 演练结果 |
|---|---|---|
| `a9adf3e9b` S-3、`f96479f2f` S-4、`2ac9cd978` S-5、`a4e21cdf9` S-6、`320b06979` S-8、`67973cc78` S-7、`fe835eedb` 契约修正 | 代码 + 测试 | 干净 |
| `87bec2abc` R-S1 | 代码 + 测试 + 设计文档 | 只有设计文档冲突（release 上没有该文件），取本提交版本即可 |
| `1b2ae2210`、`ba9312463`、`004bca238`、`8362aac79`、`f6783ed92` | 只有文档 | 不进包，跳过 |

演练后 30 个后端主代码与测试文件和本分支逐字一致（只差两份测试库结构 `schema-*-mysql-test.sql`，来自 v2 别的改动），`mvn -o -pl shop-app -am -DskipTests test-compile` 通过。

```bash
# 本机：临时工作树构建（不在共享主目录里做）
git worktree add -b release/p3-terminal-81-<日期> <临时目录> release/p3-terminal-81-20261211
cd <临时目录>
git cherry-pick -x a9adf3e9b f96479f2f 2ac9cd978 a4e21cdf9 320b06979 67973cc78 fe835eedb
git cherry-pick -x 87bec2abc   # 设计文档冲突：git checkout --theirs -- <该文件> && git add <该文件> && git cherry-pick --continue
cd backend && mvn -o -pl shop-app -am package -DskipTests -P beauty-embedded,commerce-embedded,retail-commerce-embedded
REF=$(git rev-parse --short=9 HEAD)
shasum -a 256 shop-app/target/shop-app-*.jar
```

构建前在同一工作树跑一遍终端收款相关测试（本机 MySQL）：`StoreOrderMysqlTest`、`OrderPaymentResultServiceTest`、`StoreTerminalPaymentReconcileJobTest`、`AcquiringStoreTerminalPaymentPortTest`、`BizStoreOrderTerminalPaymentControllerTest`、`InvoiceRefundAdjustConsumerTest`、发票域 `InvoiceServiceMysqlTest`。

### 3.2 换包前核对（只读）

```bash
ssh -F ~/work/env/ume/ssh.config -o HostName=192.168.3.81 ume-db61
B=/data0/app/ai-shop-v2-beauty
cat $B/release-ref                         # 应为 12dbfea42；不是就停，先找当前包的主人
ls -la $B/.claude-*-release.lock 2>/dev/null # 有别人的锁就停
ls -la $B/releases | tail -5
grep -n "routing-keys" $B/conf/payment-sse.private.properties
grep -c "store-terminal-payment\|refund-adjust" $B/run.sh   # 预期 0
```

### 3.3 换包

```bash
# 本机 → .81（经 /tmp 再 sudo 放入，属主与原包一致）
scp -F ~/work/env/ume/ssh.config -o HostName=192.168.3.81 shop-app/target/shop-app-*.jar ume-db61:/tmp/shop-app-v2-$REF-beauty.jar
```

```bash
# .81
T=$(date -u +%Y%m%dT%H%M%SZ); B=/data0/app/ai-shop-v2-beauty
sudo touch $B/.claude-$REF-release.lock
sha256sum /tmp/shop-app-v2-$REF-beauty.jar          # 与本机一致
sudo install -o 65534 -g 65534 -m 0644 /tmp/shop-app-v2-$REF-beauty.jar $B/releases/
sudo cp -p $B/release-ref $B/release-ref.before-$REF-$T
sudo cp -p $B/conf/payment-sse.private.properties $B/conf/payment-sse.private.properties.before-$REF-$T
# 路由键加两条（只改这一行）
sudo sed -i 's/^shop.payment-collections.mq.routing-keys=MALL.PAYMENT_SUCCEEDED,MERCHANT_COLLECTION.PAYMENT_SUCCEEDED$/shop.payment-collections.mq.routing-keys=MALL.PAYMENT_SUCCEEDED,MALL.PAYMENT_CLOSED,MALL.REFUND_SUCCEEDED,MERCHANT_COLLECTION.PAYMENT_SUCCEEDED/' $B/conf/payment-sse.private.properties
grep -n "routing-keys" $B/conf/payment-sse.private.properties   # 确认一行、四个键
echo $REF | sudo tee $B/release-ref
sudo $B/run.sh restart
```

绑定由应用启动时声明（`RabbitInboundQueues`：队列 `shop.payment-results` 按每个路由键绑到交换机 `nearpay.results`），不需要另去 broker 手工加。

### 3.3a 收单调用方凭据（2026-12-11 C1 联调补）

ai-shop 调 NearPay 收单接口前在本机检查 `shop.pay.internal-caller-credentials.MALL`，缺了直接报 `PAY_INTERNAL_CALLER_NOT_CONFIGURED: MALL`，请求不发出。写在配置文件里（如 `conf/payment-sse.private.properties`）或环境变量 `SHOP_PAY_INTERNAL_CALLER_CREDENTIALS_MALL` 都可以，键不分大小写；**两处都写时环境变量那把生效**，所以只留一处，登记哈希时以生效的那把为准。启动日志出现 `[near-pay] shop.pay.internal-caller-credentials.MALL 未配置` 就是缺了。

2026-12-25 之前的包（含首店包）没有这些：只写环境变量绑不进、键写成小写退款发不出去，必须在配置文件里写大写的 `MALL`。

```bash
sudo grep -c "^shop.pay.internal-caller-credentials.MALL=" $B/conf/payment-sse.private.properties   # 应为 1
```

NearPay 开启调用方鉴权（`near-pay.internal.open=false`）时，须在 NearPay 登记同一把凭据的哈希。

### 3.4 两个开关（`run.sh` 不改就是下面的默认）

| 开关 | 默认 | .81 本次 | 说明 |
|---|---|---|---|
| `shop.store-terminal-payment.reconcile.enabled` | **true** | 保持 true | S-3 起补偿自带定时器（每 30 秒、每轮 200 条，锁 `store-terminal-payment-recon` 在 `n_base.shedlock`），不再依赖 .81 没开的 `shop.job.enabled`。要关：`run.sh` 的 `ARGS` 加 `--shop.store-terminal-payment.reconcile.enabled=false` 再 restart |
| `shop.store-terminal-payment.reconcile.local-worker` | **true** | 保持 true | 只管自带定时器。任务系统启用这个任务并跑稳后才设 `false`，步骤见[定时任务-上线手册](定时任务-上线手册.md) §5 |
| `shop.invoice.refund-adjust.enabled` | **false** | 保持 false | 退款后自动作废 / 折让发票（R-S1）。.81 另有 `--shop.invoice.stub.enabled=true`；正式打开须用户另行批准 |

### 3.5 验收

```bash
sudo $B/run.sh status; curl -s -o /dev/null -w '%{http_code}\n' http://192.168.3.81:18190/actuator/health   # 200
sudo $B/run.sh logs 400 | grep -E "Started|\[inbound\] RabbitMQ 已启动|store-terminal-payment-recon|ERROR" | head -20
docker inspect ai-shop-v2-beauty --format '{{index .Config.Labels "ai-shop.release"}}'               # v2-$REF-beauty
sudo rm $B/.claude-$REF-release.lock
```

预期：约 55 秒起好；`[inbound] RabbitMQ 已启动：1 条外部订阅`；ERROR 只有原有的 ship-track 密钥未配；补偿任务每轮不报错。broker 上看绑定（只读；管理端账号由 broker 管理员提供，不写进任何文件）：队列 `shop.payment-results` 应有 4 条到 `nearpay.results` 的绑定。之后在 README 末尾登记。

### 3.6 回退

```bash
B=/data0/app/ai-shop-v2-beauty   # <T> 为 3.3 的时间戳
sudo cp -p $B/release-ref.before-$REF-<T> $B/release-ref
sudo cp -p $B/conf/payment-sse.private.properties.before-$REF-<T> $B/conf/payment-sse.private.properties
sudo $B/run.sh restart
```

- 应用不会删 broker 上已声明的绑定：回退后 `MALL.PAYMENT_CLOSED` / `MALL.REFUND_SUCCEEDED` 仍会进队列。旧包对非 `PAYMENT_SUCCEEDED` 的 MALL 事件回 400，按永久错误进死信，**不会误入账**；HTTP 那一路同样 400。所以回退时同时请 NearPay 会话关掉这两类新事件，再请 broker 管理员解绑这两个键。
- 库：列留着（见 §2 回退）。

## 4. S-2 推送链路核对命令（只读，换包前后各跑一遍）

```bash
# 166：NearPay 对 MALL 的投递设定（排除密钥）
ssh -F ~/work/env/ume/ssh.config ume-app166 \
  "grep -rn 'near-pay.results' /data0/app/nearpay-v2-test-*/cloud.properties | grep -viE 'password|secret|token|key=|credential'"
# 166：HTTP 那一路的转发
ssh -F ~/work/env/ume/ssh.config ume-app166 "grep -n 'proxy_pass\|listen\|location' /etc/nginx/conf.d/ai-shop-v1-to-v2.conf"
# 166 → .81：转发可达（不带签名，预期 4xx 而不是 502/超时）
ssh -F ~/work/env/ume/ssh.config ume-app166 \
  "curl -s -o /dev/null -w '%{http_code}\n' -X POST http://127.0.0.1:18082/internal/payment-results/orders"
# .81：订阅的路由键、收单模式
ssh -F ~/work/env/ume/ssh.config -o HostName=192.168.3.81 ume-db61 \
  "grep -n 'routing-keys\|mq.exchange\|mq.queue' /data0/app/ai-shop-v2-beauty/conf/payment-sse.private.properties; grep -o 'acquiring.mode=[a-z0-9]*' /data0/app/ai-shop-v2-beauty/run.sh"
# .81：最近的结果消息处理
ssh -F ~/work/env/ume/ssh.config -o HostName=192.168.3.81 ume-db61 \
  "sudo /data0/app/ai-shop-v2-beauty/run.sh logs 2000 | grep -E '支付结果消息|payment result|terminal' | tail -20"
```

判读：NearPay MALL 两路（MQ、HTTP）都配着；nginx 指向 `192.168.3.81:18190`；.81 的路由键含新两条且 `acquiring.mode=v2`；空请求 4xx 说明链路通。第 3 步 NearPay 开新事件后，用一笔测试终端的撤销看 .81 日志与订单详情 `refunds[]`（不在正式商户上发起扣款）。
