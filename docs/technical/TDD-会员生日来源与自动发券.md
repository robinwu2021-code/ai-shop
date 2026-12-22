# TDD-会员生日、来源补写与自动发券

状态：已实现，未部署 · 2026-12-23 · 档 2（动了库表、端点、任务）

依据：会员营销任务清单功能-15 余下部分；需求 A05、A11、B07、E08。

## §0 对账一 · 需求 → 设计

| AC | 说明 | 落点 |
|---|---|---|
| AC1 | 会员本人能填、改、清空生日；商家也能代填。只收月日，不收年份 | `MemberProfiles#setBirthday` |
| AC2 | 2 月 29 日出生的，平年在 2 月 28 日算生日 | `AutoCouponServiceImpl#birthdays` |
| AC3 | 新会员的首次来源记下分享人和活动号；有分享人时来源记为 `SHARE` | `AttributionPort#acquiredBy`、`MemberServiceImpl#onOrderPaid` |
| AC4 | 活动带来的新会员自动打上「来自某活动」；标签满了只跳过，不影响入会 | `MemberTagService#tagFromActivity` |
| AC5 | 商家能配生日、沉睡唤醒、复购三条自动发券规则，默认关闭，必须填总量上限 | `AutoCouponService#save` |
| AC6 | 同一人同一周期只发一次；任务重复跑、补跑结果一致 | 发放号由「规则号 + 人 + 周期」算出 |
| AC7 | 发够总量就停；一轮处理的人数有上限，进度存库，下一轮接着来 | `pmt_auto_coupon_rule.scan_after_id` |

**孤立项**：没有。
**不做**：Pocket 与 H5 页面；按类目定义「复购」；把生日做成人群筛选条件；收藏来源。

## §1 现状

- 全系统没有生日字段。
- `mbr_member_source` 有分享人、分享人身份、活动号三列，从来没有代码写过。
- 券只能手工选人发。活动奖励发券（`CouponGrantService#reward`）按键防重，正好可用。

## §2 方案

### 2.1 生日

`mbr_member.birthday`，`char(5)`，格式 `MM-DD`，空 = 没填。

- **只存月日**：用途只有「生日当天送券」，用不到年份。带年份的生日能推出年龄，还常用作核对身份的信息，泄露的后果重得多。
- **存在会员表，不存平台人档**：顾客把生日告诉的是这家店，不等于同意告诉平台上所有商家。
  这与 [TDD-会员营销库收敛](TDD-会员营销库收敛.md) AC12「生日从平台人档读取」不同，列为待用户确认；要改只动读写这一处。
- 自愿填写，可随时清空。商家端只在会员详情里看得到，不进名单列表，不能按它搜人。

### 2.2 来源与标签

新会员首单付清时，向营销域问一次「谁带来的、哪场活动」：

| 要问的 | 从哪来 |
|---|---|
| 分享人 | 裂变邀请台账（首单付清发奖的那种，好友的首单就是这一单；注册发奖的不记首单，认不出来），没有再看这家店的归因里有没有邀请人 |
| 活动 | 邀请所属的活动；没有就取这一单用到的活动（`ent_usage`） |

邀请人的身份只有裂变里能确定是顾客，归因里的邀请人分不清员工还是顾客，留空。

首次来源的先后：扫店铺码 → 有分享人记 `SHARE` → 其余记 `ORDER`。只写首次来源那一行；老会员后续下单不再问。

标签名为「来自「活动名」」，超过 32 字截断，属于商家标签，打标人记系统。商家停用或合并过同名标签的，不再打。

### 2.3 自动发券

新表 `pmt_auto_coupon_rule`，每个主体每种规则最多一条：

| 规则 | 谁会收到 | 一个周期 |
|---|---|---|
| `BIRTHDAY` 生日 | 今天生日的会员；往前补 3 天，漏跑或当天才填的也收得到 | 一年 |
| `IDLE` 沉睡唤醒 | 上次下单满 N 天的会员 | 一次沉睡：再下单、再沉睡才会再收到 |
| `REPURCHASE` 复购 | 上次下单刚满 N 天的会员，往前补 3 天 | 一次下单 |

- 发放号由「规则号 + 顾客 + 周期」算出，不另建流水表；已发张数按规则号数发放记录。
- 券自己的库存、每人限领、有效期照样判。发不出去的人跳过，规则上记下最近一次的原因。
  所以用来送生日的券，每人限领要设得够：限领 1 张的，第二年就发不出了。
- 线索会员、被拉黑的、没有账号的不发。关了消息的照样有券，只是不发消息。
- 发完一批给这批人发一条站内消息；消息由会员触达的分钟任务投递，免打扰规则照旧。

### 2.4 契约

| 端点 | 权限 | 入参 | 返回 |
|---|---|---|---|
| `POST /mp/my-membership/birthday/update` | 登录 | `entityNo`、`birthday`（`MM-DD`，空 = 清空） | 无 |
| `POST /biz/member/birthday/update` | `biz:customer` | `memberNo`、`birthday` | 无 |
| `GET /biz/auto-coupon/list` | `biz:campaign` | 无 | 规则列表 |
| `POST /biz/auto-coupon/update` | `biz:campaign` | `triggerType`、`couponNo`、`days`、`totalLimit`、`enabled` | 这条规则 |

`GET /biz/members/{memberNo}` 多返回 `birthday`；`GET /mp/my-memberships` 每行多返回 `birthday`。

**库表**：`V10__member_birthday_and_auto_coupon.sql`，给 `mbr_member` 加 `birthday` 与索引，建 `pmt_auto_coupon_rule`。

**任务**（都默认停用，由任务系统触发）：

| 任务 | 做什么 | 默认时间（台湾） |
|---|---|---|
| `member-birthday-benefit` | 生日券 | 每天 09:00 |
| `member-recall-coupon` | 沉睡唤醒券、复购券 | 每天 10:30 |

### 2.5 回滚

代码回滚后新列、新表没有人读写，不用动库。已发出的券照常可用。

## §3 测试

`MemberBirthdayAndSourceFlowTest`、`AutoCouponFlowTest`、`AutoCouponBirthdaysTest`（shop-app）。
