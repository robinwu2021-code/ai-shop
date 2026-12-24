# 运营端网页发到 166

线上目录 `/data/www/ai-shop-ops-v2`，`current` 指向 `releases/<版本>`。只换静态文件，不重启，不动库。

**发版前先看线上是哪个提交，确认它在要发的分支里。** 12-17 的三个 P3 提交只在 `codex/p3-store-binding-1217`，没合进 v2，直接从 v2 发会丢掉。`scripts/deploy-frontend.sh` 发的是另一台机器，不能用。

构建（干净工作树的 `ops-web` 里）：

```bash
NEXT_PUBLIC_USE_MOCK=0 NEXT_PUBLIC_API_BASE=/ops-shop-v2 NEXT_PUBLIC_BASE_PATH=/ops-shop-v2 NEXT_PUBLIC_PAY_OPS_API_BASE=/ops-shop-v2/ops/pay-ops/v2 NEXT_PUBLIC_NEARPAY_ACCESS_URL=/ops-shop-v2/ops/pay-ops/v2/me/access npm run build -- --webpack
```

## 执行记录：`v2-3e9f638fff`（2026-12-24 12:49:55Z，用户批准）

- **内容**：`66755bacf1`（与 .81 后端同一提交），合入 `ad107a7544` 的三个 P3 提交，再改一处字阶。含运营端任务清单 A1–A10、C1；不含 B 组与 C2–C6。
- **包**：sha256 `066f0a3be94eb5890351c74eb30d2180c3046a4145c2ab3e7fd20f9c24eba349`，本机与 166 一致。另补上旧版带哈希名的静态文件，不覆盖新文件。
- **切换**：`p3-ad107a7544` → `v2-3e9f638fff`，旧目标记在 `previous-v2-3e9f638fff.txt`。
- **核对**：公网 145 个文件（全部页面与它们引用的静态文件）与包逐字节一致；两个域名的登录、风控、支付中心页 200；`/ops/auth/me` 未登录 401。
- **没有验证**：登录后的页面，待用户登录看。
- **退回**：

```bash
sudo ln -sfn /data/www/ai-shop-ops-v2/releases/p3-ad107a7544 /data/www/ai-shop-ops-v2/.current.new && sudo mv -T /data/www/ai-shop-ops-v2/.current.new /data/www/ai-shop-ops-v2/current
```
