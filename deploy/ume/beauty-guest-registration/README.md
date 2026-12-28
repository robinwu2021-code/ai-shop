# 散客登记迁行业库：现场步骤

2026-12-28 复核 .61。行业库新表于 12 月 23 日建表，现有 25 条，旧表 18 条。按 03-verify.sql 核对，旧表缺失或差异为 0，行业库新增 7 条。旧表已备份并验证恢复。回退仍需旧表，保留原名，未执行第 7、8 步。观察起点以新包实际稳定运行时间为准。
依据：[TDD-散客登记迁行业库](../../../docs/technical/TDD-散客登记迁行业库.md) §2.6。每一步执行前另行批准。

.61 上散客登记从 `n_member.mbr_guest_registration` 搬到 `n_industry.ind_guest_registration`，.81 同时换包。12-23 只读查过：登记 18 行，受影响的历史散客单 0 张。

| 顺序 | 文件 | 做什么 | 能退回吗 |
|---|---|---|---|
| 0 | [`01-precheck.sql`](01-precheck.sql) | 预检，只读；备份旧表 | 没有改动 |
| 1 | [`V11__guest_registration.sql`](../../../backend-plugins/shop-industry-beauty/beauty-core/src/main/resources/db/industry/beauty/V11__guest_registration.sql) | 建新表。**必须在换包之前** | 能，旧包不认识这张表 |
| 2 | [`02-copy.sql`](02-copy.sql) | 旧包还在跑，先搬一遍 | 能，清空新表 |
| 3 | 停 .81 旧包 | | 能，起旧包 |
| 4 | `02-copy.sql`，再跑 [`03-verify.sql`](03-verify.sql) | 补搬并核对，**两个数都为 0 才换包** | 能，起旧包 |
| 5 | 起新包 | 切读写 | 能，要先补数据，见「退回旧包」 |
| 6 | 观察 7 天 | 旧表不该再有写入 | 同上 |
| 7 | [`05-retire-old-table.sql`](05-retire-old-table.sql) | 旧表改名 | 能，改回原名 |
| 8 | 删旧表 | 再过 7 天，另行批准，这里不放脚本 | 只能从备份恢复 |

## 与 V8–V10 的先后

现场顺序是 **V8 → V9 → V11 → 换新包 → 跑稳后 V10**。V9 在 V8 之后、V10 之前随时可做。

- V11 不依赖 V10：它只建一张表、改一处列注释，不碰 V10 要删的列。
- 有 V11、没有 V10 时新包能启动：新代码不读写 V10 要删的三列。本机跑过这种顺序。
- .61 没有美业迁移历史表，都由 root 手工执行，不开自动迁移。以后要让迁移工具接管，等 V8–V11 全部执行完，再把基线记成 11；基线记成 11 而 V10 还没做，V10 就再也不会自动执行。

## 执行方法

`mysqlw` 的用法与备份方法见[更早一批的说明](../beauty-industry-standard/README.md)。仓库文件原样执行，不另抄。V11 和这里的脚本都自带 `SET NAMES utf8mb4`。遇错即停，不要加 `--force`。

```bash
mysqlw n_industry < V11__guest_registration.sql
```

### 执行前

跑 `01-precheck.sql`，逐项看：

1. 两个库在同一个实例上。不在的话停下来，改走导出再导入。
2. 散客号重复：没有结果。
3. 搬过去会违反约束的行：0。不为 0 就逐行查明原因，不猜着补。
4. 时区：差值应为 0。不为 0，先找出让它为 0 的会话 `time_zone`，后面每个脚本都在同一会话设置下执行。
5. 备份旧表，打开备份确认有 `INSERT` 行。
6. 确认新包拿到的 `shop.member.guest.credential-key` 与旧包是同一个值。只比对，不打印。值不同，旧的联系方式就解不开了；没配，登记不可用。

### 换包

- 停包前看有没有停在半路的认领，有也不阻塞：

  ```sql
  SELECT action, phase, COUNT(*) FROM n_industry.bty_reception_operation
   WHERE action = 'CLAIM_GUEST' AND phase NOT IN ('SUCCEEDED', 'REJECTED') GROUP BY action, phase;
  ```

- 停包后确认没有别的实例在写旧表，.80 的 v2 也要查。
- **不能直接用 `beauty81/swap.sh`**：它换完标签立刻重启，中间没有停包、补搬、核对的空档；120 秒起不来还会自动退回。要先停包，做完第 4 步再跑它。
- 仓库里的 `beauty81/run.sh` 已去掉 `--shop.member.guest.existing-schema=n_member`。现场那份在换包时改；新包不认识这个参数，忘了去掉也不影响。

冒烟：登记一位散客 → 同一请求重发，得到相同的散客号和令牌 → 认领 → 用认领账号看服务记录。新登记只出现在新表。

### 观察

第 4 步 `03-verify.sql` 最后一行给出旧表的行数和最后更新时间，记下来。观察期内这两个数必须不变，变了说明还有旧实例在写。

## 退回旧包

停新包 → [`04-rollback-copy-back.sql`](04-rollback-copy-back.sql) → `03-verify.sql` 两个数都为 0 → 启动参数加回 `--shop.member.guest.existing-schema=n_member` → 起旧包。

新包一次都没写过时（比如根本没起来），不用补数据，直接起旧包。

执行过 V10 就不能再退回旧包，见 [TDD-美业库表第二批](../../../docs/technical/TDD-美业库表第二批.md)。

## 中断了怎么接着做

| 断在哪 | 接着做 |
|---|---|
| V11 | 整份重跑，可重复执行。表已存在但结构不对且为空，删掉重建 |
| `02-copy.sql` | 事务没提交，会自动撤销；整份重跑，再核对 |
| 停包之后、换包之前 | 旧表完整。赶时间就起旧包，下次从第 2 步重来 |

本机按 .61 的列结构试跑过：首次搬、重跑、没提交就断开、搬后又认领、新包写入后退回，核对都归零。.61 的真实数据以预检结果为准。
