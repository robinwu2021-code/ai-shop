# ai-shop · 会话须知

> 只写**每个会话都必须遵守、且靠记性会漏**的几条。其余约定在 `docs/` 里，不复制到这儿。

## 流程走 superpowers，文档与分档看 `ai-shop-dev-standards`

动手前 brainstorming → writing-plans → test-driven-development → verification-before-completion。
写代码前先看 `.claude/skills/ai-shop-dev-standards/SKILL.md`：**按「契约动没动」分三档** ——
改文案不写文档，动了端点/库表/权限码/i18n/配置就必须先有 TDD（计划写进 TDD §2，不写 `docs/plans/`），
三份产物三处对账。Java 另见它的 `references/java.md`。

## 简洁实现与增量验证

先读取一次[项目记忆](MEMORY.md)。统一正文见[Java规范§八](.claude/skills/ai-shop-dev-standards/references/java.md#八简洁实现框架校验与增量验证2026-10-30-用户确认)：输入校验交给统一框架，异常默认由框架层处理；同一事实同一阶段不重复检查，已有有效证据不因提交或文档变化重跑。该用户约定优先于通用技能中的强制消融、重复验证及额外流程。按任务档位和实际影响应用上述开发流程，不为规范/记忆更新另建业务设计或运行业务测试。

## 改了界面，就要更新界面清单

三端所有页面有一份唯一索引：`docs/technical/design/ui-catalog.json`
（可视化版：[三端界面清单](https://claude.ai/code/artifact/7438f613-7e28-4093-b244-bd80fb13aaa5)）。

**下面任何一件事做完，都要重跑生成器并把 JSON 一起提交：**

- 新增 / 删除页面（`b-app|c-app/src/pages.json`）
- 改页面标题（`pages.json` 或 `<sh-scaffold title-key>` 指向的词条）
- 运营端加菜单或子功能（`ops-web/lib/nav.ts`）
- 画了新的界面原型（真源放 `prototypes/<slug>.html`，在 `prototypes/registry.json` 登记，
  再跑 `python3 scripts/gen-proto-index.py`；路由还没建的屏会自动列成「原型」行，
  页面落地后什么都不用删，它会自动从 `pages.json` 里出现）

```bash
python3 scripts/gen-ui-catalog.py          # 重新生成
python3 scripts/gen-ui-catalog.py --check  # 只校验（pre-push 会自动跑）
```

**`pre-push` 里有闸门**：清单与代码对不上就推不上去，并会直接列出差在哪一条
（新增 / 删除 / 改名）。它是纯读文件，几十毫秒，不要因为「这次只改了一行」而跳过。

原型稿也在清单里：每条目的「原型」链接直接跳到设计稿对应那一屏，
「预览」链接跳本机 dev server 的那一页。**新画的原型要挂锚点**：每屏 `<figure id="sNN">`，
在 `prototypes/registry.json` 的 `screens[]` 里写上 `client` 与 `route`，清单才点得进去。
原型的唯一入口是 `prototypes/index.html`（发布版 [原型总览](https://claude.ai/artifact/B9kA5pc3EQvRo4hoK8YQC9)；`prototypes/README.md` 有三条规矩：样式只在 `proto.css`、
每屏一个锚点、状态写在登记表里）。

## 改了 `.vue`，跑的是 `vue-tsc` 不是 `tsc`

`npx tsc --noEmit` **不检查 `.vue`** —— SFC 里的 script 与模板它一行都看不到。
于是「空输出」被当成「类型通过」，而那恰恰是最容易相信的一种假信号：
你确实跑了工具，工具确实没报错。

```bash
cd b-app && npx vue-tsc --noEmit    # c-app 同理；两端加起来不到 5 秒（元器件小程序已迁到 ../ai-hxkey）
```

`pre-push` 第九道闸跑的就是它。**挂上去当天就抓到一个已经在 HEAD 里的缺陷**：
两个页面把 `showModal` 换成 `confirm()` 时留了 `content:`，而 `ConfirmOptions`
没有这个字段 —— 说明文字被静默丢掉（盘点看不到差异件数、收货看不到数量和去向），
而页面照跑、H5 照构建、零报错。

## 正式数据库只有一份清单

写新表、改结构、配数据源之前先看 [正式数据库清单](docs/technical/reference/正式数据库清单.md)，不在表里的库不要连。
最容易错的两个：库存是 `n_inventory_svc`（不是 `n_inventory`），交易是 `n_trade_full`（不是 `n_trade`、`n_trade_v2`）。

## 进销存服务不在这个仓库

`backend/inventory/` 已整目录迁到独立仓库 **`../inventory`**（codeup `p2027/inventory`，TDD-进销存独立服务与多业态 §2.37）。
改服务端（领域、迁移、`inventory-svc`、`inventory-api` / `-client` 契约）去那边改、那边提交，再 `mvn install`；
本仓库只有商城侧的适配 `shop-inventory`，以 `inventory.version` 从本机仓库取 `inventory-api` / `inventory-client`。

## 共享工作区

这个目录常有多个会话同时在改。提交前 `git diff HEAD -- <file>` 自己读一遍，
只提交自己认得的行；`git add <目录>` 与 `git checkout <共享文件>` 都会伤到别人。
