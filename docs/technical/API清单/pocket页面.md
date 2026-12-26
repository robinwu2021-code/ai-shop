# pocket 页面 → 后端接口

> 由 `backend/scripts/gen-api-catalog.py` 生成，不要手改。页面与调用来自 pocket 仓库 `android/app/src/debug/assets/api-catalog.json`（静态调用关系推得，是上界）。规则见 [README](README.md)。

「要改」：是 = 新路径与 pocket 现调用不同，pocket 要换；是·后端已上线 = 后端已接新路径（旧路径留作别名），pocket 可以换了；否 = 不变；后端缺 = pocket 在调、后端没有。

## AccountEntitiesRoute （路由，未標頁面編號）（13 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/entity/command` | GET | `/biz/entity/command` |  | 主体 | 否 |
| GET | `/biz/entity/create-result` | GET | `/biz/entity/create-result` |  | 主体 | 否 |
| GET | `/biz/entity/profile-draft` | GET | `/biz/entity/profile-draft` |  | 主体 | 否 |
| GET | `/biz/entity/profile-template` | GET | `/biz/entity/profile-template` |  | 主体 | 否 |
| GET | `/biz/merchant/store-creation-context` | GET | `/biz/merchant/store-creation-context` |  | 门店 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/entities` | POST | `/biz/entities` |  | 主体 | 否 |
| POST | `/biz/entity/files` | POST | `/biz/entity/files` |  | 主体 | 否 |
| POST | `/biz/entity/profile-draft` | POST | `/biz/entity/profile-draft` |  | 主体 | 否 |
| POST | `/biz/entity/review-submissions` | POST | `/biz/entity/review-submissions` |  | 评价与客服 | 否 |

## B01 預約（17 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/schedule-board/get` | GET | `/biz/x/beauty/schedule-board/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-history/list` | GET | `/biz/x/beauty/service-history/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## B02 服務中（39 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/plans` | GET | `/biz/business-type/plans（建议）` |  | 套餐与计划 | 后端缺 |
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/customer-allergy/get` | GET | `/biz/x/beauty/customer-allergy/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/item-proposal/list` | GET | `/biz/x/beauty/item-proposal/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/operation/get` | GET | `/biz/x/beauty/operation/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-history/list` | GET | `/biz/x/beauty/service-history/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-task/mine` | GET | `/biz/x/beauty/service-task/mine` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/trace/get` | GET | `/biz/x/beauty/trace/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/member-code/resolve` | POST | `/biz/member-code/resolve` |  | 会员 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/guest-registration/claim` | POST | `/biz/x/beauty/guest-registration/claim` |  | 美业 | 否 |
| POST | `/biz/x/beauty/item-proposal/create` | POST | `/biz/x/beauty/item-proposal/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/item-proposal/withdraw` | POST | `/biz/x/beauty/item-proposal/withdraw` |  | 美业 | 否 |
| POST | `/biz/x/beauty/operation/resume` | POST | `/biz/x/beauty/operation/resume` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order-goods/update` | POST | `/biz/x/beauty/work-order-goods/update` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order-item/create` | POST | `/biz/x/beauty/work-order-item/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order-pass/issue` | POST | `/biz/x/beauty/work-order-pass/issue` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order-pass/revoke` | POST | `/biz/x/beauty/work-order-pass/revoke` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/cancel` | POST | `/biz/x/beauty/work-order/cancel` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/close` | POST | `/biz/x/beauty/work-order/close` |  | 美业 | 否 |

## B03 服務單詳情（26 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/plans` | GET | `/biz/business-type/plans（建议）` |  | 套餐与计划 | 后端缺 |
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/item-proposal/list` | GET | `/biz/x/beauty/item-proposal/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-history/list` | GET | `/biz/x/beauty/service-history/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/trace/get` | GET | `/biz/x/beauty/trace/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/work-order/close` | POST | `/biz/x/beauty/work-order/close` |  | 美业 | 否 |

## B04 簽到（35 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/customer-allergy/get` | GET | `/biz/x/beauty/customer-allergy/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/operation/get` | GET | `/biz/x/beauty/operation/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/schedule-board/get` | GET | `/biz/x/beauty/schedule-board/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-history/list` | GET | `/biz/x/beauty/service-history/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-task/mine` | GET | `/biz/x/beauty/service-task/mine` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/member-code/resolve` | POST | `/biz/member-code/resolve` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/appointment/cancel` | POST | `/biz/x/beauty/appointment/cancel` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/change/create` | POST | `/biz/x/beauty/appointment/change/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/change/preview` | POST | `/biz/x/beauty/appointment/change/preview` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/customer/update` | POST | `/biz/x/beauty/appointment/customer/update` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/no-show/create` | POST | `/biz/x/beauty/appointment/no-show/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/arrival-challenge/issue` | POST | `/biz/x/beauty/arrival-challenge/issue` |  | 美业 | 否 |
| POST | `/biz/x/beauty/arrival/create` | POST | `/biz/x/beauty/arrival/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/availability/list` | POST | `/biz/x/beauty/availability/list` |  | 美业 | 否 |
| POST | `/biz/x/beauty/guest-registration/claim` | POST | `/biz/x/beauty/guest-registration/claim` |  | 美业 | 否 |
| POST | `/biz/x/beauty/guest-registration/create` | POST | `/biz/x/beauty/guest-registration/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/operation/resume` | POST | `/biz/x/beauty/operation/resume` |  | 美业 | 否 |
| POST | `/biz/x/beauty/reception-exception/create` | POST | `/biz/x/beauty/reception-exception/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/create` | POST | `/biz/x/beauty/work-order/create` |  | 美业 | 否 |

## B05 結帳（32 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/member/coupon/list` | GET | `/biz/member/coupon/list` |  | 营销活动 | 否 |
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order/outcome` | GET | `/biz/store-order/outcome` |  | 订单 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-history/list` | GET | `/biz/x/beauty/service-history/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/member-code/resolve` | POST | `/biz/member-code/resolve` |  | 会员 | 否 |
| POST | `/biz/store-order/cancel` | POST | `/biz/store-order/cancel（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/service-submission/create` | POST | `/biz/x/beauty/service-submission/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-submission/quote` | POST | `/biz/x/beauty/service-submission/quote` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-submission/resume` | POST | `/biz/x/beauty/service-submission/resume` |  | 美业 | 否 |

## B10 美業門店（24 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/affected-appointment/list` | GET | `/biz/x/beauty/affected-appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/reception-exception/list` | GET | `/biz/x/beauty/reception-exception/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/schedule-board/get` | GET | `/biz/x/beauty/schedule-board/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/schedule-exception/list` | GET | `/biz/x/beauty/schedule-exception/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-aftersale/get` | GET | `/biz/x/beauty/service-aftersale/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-aftersale/list` | GET | `/biz/x/beauty/service-aftersale/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/stale-appointment/list` | GET | `/biz/x/beauty/stale-appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/store-policy` | GET | `/biz/x/beauty/store-policy` |  | 美业 | 否 |
| GET | `/biz/x/beauty/trade-exception/list` | GET | `/biz/x/beauty/trade-exception/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## B12 代客預約（8 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/schedule-board/get` | GET | `/biz/x/beauty/schedule-board/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/availability/list` | POST | `/biz/x/beauty/availability/list` |  | 美业 | 否 |

## B13 服務項目（15 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## B14 編輯服務項目（16 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/service-definition/publish` | POST | `/biz/x/beauty/service-definition/publish` |  | 美业 | 否 |

## B15 技師（24 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/affected-appointment/list` | GET | `/biz/x/beauty/affected-appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/resource/list` | GET | `/biz/x/beauty/resource/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/personnel` | POST | `/biz/personnel` |  | 预约与排班 | 否 |
| POST | `/biz/personnel/status-changes` | POST | `/biz/personnel/status-changes` |  | 预约与排班 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/resource/create` | POST | `/biz/x/beauty/resource/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/resource/update` | POST | `/biz/x/beauty/resource/update` |  | 美业 | 否 |

## B16 停約（9 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/affected-appointment/list` | GET | `/biz/x/beauty/affected-appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/schedule-exception/list` | GET | `/biz/x/beauty/schedule-exception/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| POST | `/biz/x/beauty/schedule-exception/cancel` | POST | `/biz/x/beauty/schedule-exception/cancel` |  | 美业 | 否 |
| POST | `/biz/x/beauty/schedule-exception/create` | POST | `/biz/x/beauty/schedule-exception/create` |  | 美业 | 否 |

## B17 技師排班（8 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/schedule/get` | GET | `/biz/x/beauty/schedule/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/skill/list` | GET | `/biz/x/beauty/skill/list` |  | 美业 | 否 |
| POST | `/biz/x/beauty/schedule/update` | POST | `/biz/x/beauty/schedule/update` |  | 美业 | 否 |
| POST | `/biz/x/beauty/skill/update` | POST | `/biz/x/beauty/skill/update` |  | 美业 | 否 |

## B18 業績與提成（16 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/report/scheduling` | GET | `/biz/x/beauty/report/scheduling` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## B20 療程卡（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## B21 顧客檔案（18 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/customer-allergy/get` | GET | `/biz/x/beauty/customer-allergy/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-history/list` | GET | `/biz/x/beauty/service-history/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-task/mine` | GET | `/biz/x/beauty/service-task/mine` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## B22 線上預約設定（17 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/store-policy` | GET | `/biz/x/beauty/store-policy` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/store-policy/publish` | POST | `/biz/x/beauty/store-policy/publish` |  | 美业 | 否 |

## B23 技師的今天（24 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/my-schedule/get` | GET | `/biz/x/beauty/my-schedule/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-task/mine` | GET | `/biz/x/beauty/service-task/mine` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/service-task/complete` | POST | `/biz/x/beauty/service-task/complete` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-task/pause` | POST | `/biz/x/beauty/service-task/pause` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-task/start` | POST | `/biz/x/beauty/service-task/start` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-task/step/complete` | POST | `/biz/x/beauty/service-task/step/complete` |  | 美业 | 否 |

## B24 現場開單（27 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/operation/get` | GET | `/biz/x/beauty/operation/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/schedule-board/get` | GET | `/biz/x/beauty/schedule-board/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/appointment/change/create` | POST | `/biz/x/beauty/appointment/change/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/change/preview` | POST | `/biz/x/beauty/appointment/change/preview` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/create` | POST | `/biz/x/beauty/appointment/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/preview` | POST | `/biz/x/beauty/appointment/preview` |  | 美业 | 否 |
| POST | `/biz/x/beauty/arrival/create` | POST | `/biz/x/beauty/arrival/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/availability/list` | POST | `/biz/x/beauty/availability/list` |  | 美业 | 否 |
| POST | `/biz/x/beauty/guest-registration/create` | POST | `/biz/x/beauty/guest-registration/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/walk-in/create` | POST | `/biz/x/beauty/walk-in/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/create` | POST | `/biz/x/beauty/work-order/create` |  | 美业 | 否 |

## B25 顧客（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## B26 待處理（13 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/affected-appointment/list` | GET | `/biz/x/beauty/affected-appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/reception-exception/list` | GET | `/biz/x/beauty/reception-exception/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/stale-appointment/list` | GET | `/biz/x/beauty/stale-appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/trade-exception/list` | GET | `/biz/x/beauty/trade-exception/list` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/reception-exception/resolve` | POST | `/biz/x/beauty/reception-exception/resolve` |  | 美业 | 否 |

## B27 換技師（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/service-task/assignee-candidate/list` | GET | `/biz/x/beauty/service-task/assignee-candidate/list` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-task/assign` | POST | `/biz/x/beauty/service-task/assign` |  | 美业 | 否 |

## B28 提前結束（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/x/beauty/service-task/stop` | POST | `/biz/x/beauty/service-task/stop` |  | 美业 | 否 |

## B29 延長（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/service-task/extension/get` | GET | `/biz/x/beauty/service-task/extension/get` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-task/extension/update` | POST | `/biz/x/beauty/service-task/extension/update` |  | 美业 | 否 |

## B30 售後（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/service-aftersale/get` | GET | `/biz/x/beauty/service-aftersale/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-aftersale/list` | GET | `/biz/x/beauty/service-aftersale/list` |  | 美业 | 否 |

## B31 申請售後（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/service-aftersale/get` | GET | `/biz/x/beauty/service-aftersale/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-aftersale/quote/get` | GET | `/biz/x/beauty/service-aftersale/quote/get` |  | 美业 | 否 |
| POST | `/biz/upload/image` | POST | `/biz/upload/image` |  | 内容与媒体 | 否 |
| POST | `/biz/x/beauty/service-aftersale/create` | POST | `/biz/x/beauty/service-aftersale/create` |  | 美业 | 否 |

## B32 售後詳情（9 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/service-aftersale/get` | GET | `/biz/x/beauty/service-aftersale/get` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-aftersale/approve` | POST | `/biz/x/beauty/service-aftersale/approve` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-aftersale/close` | POST | `/biz/x/beauty/service-aftersale/close` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-aftersale/complete` | POST | `/biz/x/beauty/service-aftersale/complete` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-aftersale/reject` | POST | `/biz/x/beauty/service-aftersale/reject` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-aftersale/retry` | POST | `/biz/x/beauty/service-aftersale/retry` |  | 美业 | 否 |

## B33 技師的登入帳號（9 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| POST | `/biz/personnel/account-links` | POST | `/biz/personnel/account-links` |  | 预约与排班 | 否 |

## B34 操作紀錄（10 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/audit-log/list` | GET | `/biz/x/beauty/audit-log/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## B35 過敏提醒（16 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/customer-allergy/get` | GET | `/biz/x/beauty/customer-allergy/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-task/mine` | GET | `/biz/x/beauty/service-task/mine` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| POST | `/biz/x/beauty/customer-allergy/delete` | POST | `/biz/x/beauty/customer-allergy/delete` |  | 美业 | 否 |
| POST | `/biz/x/beauty/customer-allergy/save` | POST | `/biz/x/beauty/customer-allergy/save` |  | 美业 | 否 |

## C02 整單優惠（9 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## C03 會員識別（8 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-code/resolve` | POST | `/biz/member-code/resolve` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## C07 查價與庫存（45 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/sale-restriction/list` | GET | `/biz/sale-restriction/list` |  | 其他 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## CardRefundRoute （路由，未標頁面編號）（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## E01 現金進出（8 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/cash-entry/list` | GET | `/biz/cash-entry/list` |  | 其他 | 否 |
| GET | `/biz/cash-shift/current` | GET | `/biz/cash-shift/current` |  | 其他 | 否 |
| GET | `/biz/cash-shift/get` | GET | `/biz/cash-shift/get` |  | 其他 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/cash-entry/create` | POST | `/biz/cash-entry/create` |  | 其他 | 否 |
| POST | `/biz/cash-shift/open` | POST | `/biz/cash-shift/open` |  | 其他 | 否 |

## E02 點鈔對帳（12 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/cash-entry/list` | GET | `/biz/cash-entry/list` |  | 其他 | 否 |
| GET | `/biz/cash-shift/current` | GET | `/biz/cash-shift/current` |  | 其他 | 否 |
| GET | `/biz/cash-shift/get` | GET | `/biz/cash-shift/get` |  | 其他 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/cash-count/create` | POST | `/biz/cash-count/create` |  | 其他 | 否 |
| POST | `/biz/cash-entry/create` | POST | `/biz/cash-entry/create` |  | 其他 | 否 |
| POST | `/biz/cash-shift/open` | POST | `/biz/cash-shift/open` |  | 其他 | 否 |

## E03 交班報表（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/cash-shift/get` | GET | `/biz/cash-shift/get` |  | 其他 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## E04 刷卡批次（9 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/cash-entry/list` | GET | `/biz/cash-entry/list` |  | 其他 | 否 |
| GET | `/biz/cash-shift/current` | GET | `/biz/cash-shift/current` |  | 其他 | 否 |
| GET | `/biz/cash-shift/get` | GET | `/biz/cash-shift/get` |  | 其他 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/cash-entry/create` | POST | `/biz/cash-entry/create` |  | 其他 | 否 |
| POST | `/biz/cash-shift/close` | POST | `/biz/cash-shift/close` |  | 其他 | 否 |
| POST | `/biz/cash-shift/open` | POST | `/biz/cash-shift/open` |  | 其他 | 否 |

## E05 日結（12 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/cash-shift/list` | GET | `/biz/cash-shift/list` |  | 其他 | 否 |
| GET | `/biz/day-close/get` | GET | `/biz/day-close/get` |  | 其他 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/day-close/create` | POST | `/biz/day-close/create` |  | 其他 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |

## F01 點餐（45 个接口，19 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/confirm-packing` | POST | `/biz/x/food/batch/confirm-packing` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/handover` | POST | `/biz/x/food/batch/handover` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/pickup-call/send` | POST | `/biz/x/food/batch/pickup-call/send` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/pickup-verification/get` | POST | `/biz/x/food/batch/pickup-verification/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/unpaid-pickup/list` | POST | `/biz/x/food/batch/unpaid-pickup/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/verify-pickup` | POST | `/biz/x/food/batch/verify-pickup` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/get` | POST | `/biz/x/food/cart/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/open` | POST | `/biz/x/food/check/open` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/party/get` | POST | `/biz/x/food/party/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/arrive` | POST | `/biz/x/food/reservation/arrive（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/no-show/create` | POST | `/biz/x/food/reservation/no-show/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/clean` | POST | `/biz/x/food/table/clean` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/ready` | POST | `/biz/x/food/task/ready（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/start` | POST | `/biz/x/food/task/start（建议）` |  | 餐饮 | 后端缺 |

## F02 桌台點餐（61 个接口，25 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/cancel` | POST | `/biz/x/food/batch/cancel` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/handover` | POST | `/biz/x/food/batch/handover` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/place` | POST | `/biz/x/food/batch/place` |  | 餐饮 | 否 |
| POST | `/biz/x/food/business-operations/checkCollaboration/releaseService` | POST | `/biz/x/food/business-operations/checkCollaboration/releaseService` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive` | POST | `/biz/x/food/cart/archive` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive-line` | POST | `/biz/x/food/cart/archive-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/create` | POST | `/biz/x/food/cart/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/replace-line` | POST | `/biz/x/food/cart/replace-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/clear` | POST | `/biz/x/food/check/clear` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/combine-tables` | POST | `/biz/x/food/check/combine-tables` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/gift/revoke` | POST | `/biz/x/food/check/gift/revoke` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/seat/update` | POST | `/biz/x/food/check/seat/update` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/transfer` | POST | `/biz/x/food/check/transfer` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/status/update` | POST | `/biz/x/food/course/status/update` |  | 餐饮 | 否 |
| POST | `/biz/x/food/gift/list` | POST | `/biz/x/food/gift/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/party/create` | POST | `/biz/x/food/party/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/party/revoke` | POST | `/biz/x/food/party/revoke` |  | 餐饮 | 否 |
| POST | `/biz/x/food/quote/confirm` | POST | `/biz/x/food/quote/confirm（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/quote/create` | POST | `/biz/x/food/quote/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/approval/get` | POST | `/biz/x/food/return/approval/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/approve` | POST | `/biz/x/food/return/approve` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/cancel` | POST | `/biz/x/food/return/cancel` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/create` | POST | `/biz/x/food/return/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/get` | POST | `/biz/x/food/return/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/kitchen/decide` | POST | `/biz/x/food/return/kitchen/decide（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/clean` | POST | `/biz/x/food/table/clean` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/batch/fire` | POST | `/biz/x/food/task/batch/fire` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/cancel` | POST | `/biz/x/food/task/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/hold` | POST | `/biz/x/food/task/hold（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/ready` | POST | `/biz/x/food/task/ready（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/start` | POST | `/biz/x/food/task/start（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/urge` | POST | `/biz/x/food/task/urge（建议）` |  | 餐饮 | 后端缺 |

## F04 點菜（45 个接口，18 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/place` | POST | `/biz/x/food/batch/place` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive` | POST | `/biz/x/food/cart/archive` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive-line` | POST | `/biz/x/food/cart/archive-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/create` | POST | `/biz/x/food/cart/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/get` | POST | `/biz/x/food/cart/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/replace-line` | POST | `/biz/x/food/cart/replace-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/checks/checkout` | POST | `/biz/x/food/checks/checkout` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/create` | POST | `/biz/x/food/course/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/party/create` | POST | `/biz/x/food/party/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/party/get` | POST | `/biz/x/food/party/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/quote/confirm` | POST | `/biz/x/food/quote/confirm（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/quote/create` | POST | `/biz/x/food/quote/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/approve` | POST | `/biz/x/food/return/approve` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/get` | POST | `/biz/x/food/return/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F07 外送單（38 个接口，22 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/operation` | GET | `/biz/x/commerce/operation（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/commerce/order/accept` | POST | `/biz/x/commerce/order/accept（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/x/commerce/order/reject` | POST | `/biz/x/commerce/order/reject（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/handover` | POST | `/biz/x/food/batch/handover` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/cancel` | POST | `/biz/x/food/task/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/hold` | POST | `/biz/x/food/task/hold（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/ready` | POST | `/biz/x/food/task/ready（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/start` | POST | `/biz/x/food/task/start（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/urge` | POST | `/biz/x/food/task/urge（建议）` |  | 餐饮 | 后端缺 |

## F10 餐飲門店（34 个接口，15 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/money-summary` | GET | `/biz/order/money-summary` |  | 订单 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/get` | POST | `/biz/x/food/cart/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/party/get` | POST | `/biz/x/food/party/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F11 菜品（19 个接口，10 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/item-by-sku` | GET | `/biz/inventory/item-by-sku` |  | 库存 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/store/settings` | GET | `/biz/store/settings` |  | 门店 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/bundle/list` | POST | `/biz/x/food/bundle/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/dish/list` | POST | `/biz/x/food/dish/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/menu/get` | POST | `/biz/x/food/menu/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/menu/list` | POST | `/biz/x/food/menu/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/recipe/list` | POST | `/biz/x/food/recipe/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/sku-route/list` | POST | `/biz/x/food/sku-route/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |

## F12 編輯菜品（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## F13 沽清（30 个接口，15 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/sales-restriction/update` | POST | `/biz/x/food/sales-restriction/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F14 桌區與桌台（36 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/create` | POST | `/biz/x/food/table-area/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/set-status` | POST | `/biz/x/food/table-area/set-status` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/update` | POST | `/biz/x/food/table-area/update` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/archive` | POST | `/biz/x/food/table/archive` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/create` | POST | `/biz/x/food/table/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/set-status` | POST | `/biz/x/food/table/set-status` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/update` | POST | `/biz/x/food/table/update` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F15 出品看板（35 个接口，20 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/sales-restriction/update` | POST | `/biz/x/food/sales-restriction/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/cancel` | POST | `/biz/x/food/task/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/hold` | POST | `/biz/x/food/task/hold（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/ready` | POST | `/biz/x/food/task/ready（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/start` | POST | `/biz/x/food/task/start（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/urge` | POST | `/biz/x/food/task/urge（建议）` |  | 餐饮 | 后端缺 |

## F16 外送平台（29 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F17 預訂（31 个接口，16 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/arrive` | POST | `/biz/x/food/reservation/arrive（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/no-show/create` | POST | `/biz/x/food/reservation/no-show/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F18 新增預訂（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## F19 分開付（37 个接口，17 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders/split-plans/cancel` | POST | `/biz/store-orders/split-plans/cancel` |  | 订单 | 否 |
| POST | `/biz/store-orders/split-plans/create` | POST | `/biz/store-orders/split-plans/create` |  | 订单 | 否 |
| POST | `/biz/store-orders/split-plans/get` | POST | `/biz/store-orders/split-plans/get` |  | 订单 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/checks/checkout` | POST | `/biz/x/food/checks/checkout` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/approve` | POST | `/biz/x/food/return/approve` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/get` | POST | `/biz/x/food/return/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/settlement/get` | POST | `/biz/x/food/settlement/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F20 掃碼點餐（32 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/authorize` | POST | `/biz/x/food/session/authorize` |  | 餐饮 | 否 |
| POST | `/biz/x/food/session/reject` | POST | `/biz/x/food/session/reject` |  | 餐饮 | 否 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F21 帳單（47 个接口，19 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/member/coupon/list` | GET | `/biz/member/coupon/list` |  | 营销活动 | 否 |
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/member-code/resolve` | POST | `/biz/member-code/resolve` |  | 会员 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/print/requests` | POST | `/biz/print/requests` |  | 打印与设备 | 否 |
| POST | `/biz/store-order/cancel` | POST | `/biz/store-order/cancel（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders/split-plans/get` | POST | `/biz/store-orders/split-plans/get` |  | 订单 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/print` | POST | `/biz/x/food/check/print` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/quote` | POST | `/biz/x/food/check/quote` |  | 餐饮 | 否 |
| POST | `/biz/x/food/checks/checkout` | POST | `/biz/x/food/checks/checkout` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/approve` | POST | `/biz/x/food/return/approve` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/get` | POST | `/biz/x/food/return/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/settlement/get` | POST | `/biz/x/food/settlement/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F22 退菜申請（42 个接口，23 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/approval/get` | POST | `/biz/x/food/return/approval/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/approve` | POST | `/biz/x/food/return/approve` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/cancel` | POST | `/biz/x/food/return/cancel` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/create` | POST | `/biz/x/food/return/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/get` | POST | `/biz/x/food/return/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/kitchen/decide` | POST | `/biz/x/food/return/kitchen/decide（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/refund/retry` | POST | `/biz/x/food/return/refund/retry` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/reject` | POST | `/biz/x/food/return/reject` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/cancel` | POST | `/biz/x/food/task/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/hold` | POST | `/biz/x/food/task/hold（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/ready` | POST | `/biz/x/food/task/ready（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/start` | POST | `/biz/x/food/task/start（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/urge` | POST | `/biz/x/food/task/urge（建议）` |  | 餐饮 | 后端缺 |

## F23 先付單（58 个接口，23 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/cancel` | POST | `/biz/store-order/cancel（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/cancel` | POST | `/biz/x/food/batch/cancel` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/confirm-packing` | POST | `/biz/x/food/batch/confirm-packing` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/handover` | POST | `/biz/x/food/batch/handover` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/pickup-verification/get` | POST | `/biz/x/food/batch/pickup-verification/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/settlement/create` | POST | `/biz/x/food/batch/settlement/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/settlement/quote` | POST | `/biz/x/food/batch/settlement/quote` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/unpaid-pickup/cancel` | POST | `/biz/x/food/batch/unpaid-pickup/cancel` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/unpaid-pickup/list` | POST | `/biz/x/food/batch/unpaid-pickup/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/verify-pickup` | POST | `/biz/x/food/batch/verify-pickup` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/get` | POST | `/biz/x/food/cart/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/checks/checkout` | POST | `/biz/x/food/checks/checkout` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/party/get` | POST | `/biz/x/food/party/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/approve` | POST | `/biz/x/food/return/approve` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/get` | POST | `/biz/x/food/return/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/settlement/get` | POST | `/biz/x/food/settlement/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/occupancy/list` | POST | `/biz/x/food/table/occupancy/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/transfer` | POST | `/biz/x/food/table/transfer` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/cancel` | POST | `/biz/x/food/task/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/hold` | POST | `/biz/x/food/task/hold（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/ready` | POST | `/biz/x/food/task/ready（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/start` | POST | `/biz/x/food/task/start（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/urge` | POST | `/biz/x/food/task/urge（建议）` |  | 餐饮 | 后端缺 |

## F24 服務提醒（36 个接口，19 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/handover` | POST | `/biz/x/food/batch/handover` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/authorize` | POST | `/biz/x/food/session/authorize` |  | 餐饮 | 否 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/cancel` | POST | `/biz/x/food/task/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/hold` | POST | `/biz/x/food/task/hold（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/ready` | POST | `/biz/x/food/task/ready（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/start` | POST | `/biz/x/food/task/start（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/urge` | POST | `/biz/x/food/task/urge（建议）` |  | 餐饮 | 后端缺 |

## F25 提醒規則（33 个接口，15 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/device/list` | POST | `/biz/x/food/device/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/devices` | POST | `/biz/x/food/devices` |  | 餐饮 | 否 |
| POST | `/biz/x/food/notice-rule/get` | POST | `/biz/x/food/notice-rule/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/notice-rule/save` | POST | `/biz/x/food/notice-rule/save` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F26 候位（41 个接口，22 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/open` | POST | `/biz/x/food/check/open` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/queue-ticket/call` | POST | `/biz/x/food/queue-ticket/call（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/queue-ticket/call/retry` | POST | `/biz/x/food/queue-ticket/call/retry` |  | 餐饮 | 否 |
| POST | `/biz/x/food/queue-ticket/cancel` | POST | `/biz/x/food/queue-ticket/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/queue-ticket/get` | POST | `/biz/x/food/queue-ticket/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/queue-ticket/list` | POST | `/biz/x/food/queue-ticket/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/queue-ticket/no-show/create` | POST | `/biz/x/food/queue-ticket/no-show/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/queue-ticket/seat` | POST | `/biz/x/food/queue-ticket/seat（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/queue-ticket/seating/resume` | POST | `/biz/x/food/queue-ticket/seating/resume（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/queue-tickets` | POST | `/biz/x/food/queue-tickets` |  | 餐饮 | 否 |
| POST | `/biz/x/food/queue-tickets:call-next` | POST | `/biz/x/food/queue-tickets/call-next` |  | 餐饮 | 是 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F27 桌台操作紀錄（31 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/action/list` | POST | `/biz/x/food/check/action/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/record/list` | POST | `/biz/x/food/table/record/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F28 待上菜（34 个接口，19 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/cancel` | POST | `/biz/x/food/task/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/hold` | POST | `/biz/x/food/task/hold（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/ready` | POST | `/biz/x/food/task/ready（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/start` | POST | `/biz/x/food/task/start（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/urge` | POST | `/biz/x/food/task/urge（建议）` |  | 餐饮 | 后端缺 |

## F29 桌碼（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |

## F30 點餐設定（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/store-policy/create` | POST | `/biz/x/food/store-policy/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |

## F31 供應菜單（13 个接口，8 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/menu/create` | POST | `/biz/x/food/menu/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/menu/definition/update` | POST | `/biz/x/food/menu/definition/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/menu/get` | POST | `/biz/x/food/menu/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/menu/list` | POST | `/biz/x/food/menu/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/menu/status/update` | POST | `/biz/x/food/menu/status/update` |  | 餐饮 | 否 |
| POST | `/biz/x/food/menu/update` | POST | `/biz/x/food/menu/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/menus/disable` | POST | `/biz/x/food/menus/disable（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |

## F32 發布菜單（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## F33 口味（12 个接口，6 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/dish/get` | POST | `/biz/x/food/dish/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/dish/list` | POST | `/biz/x/food/dish/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/modifier/list` | POST | `/biz/x/food/modifier/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/list` | POST | `/biz/x/food/option-group/list（建议）` |  | 餐饮 | 后端缺 |

## F34 編輯口味（13 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/spec-dims` | POST | `/biz/spec-dims` |  | 规格与类目 | 否 |
| POST | `/biz/spec-values` | POST | `/biz/spec-values` |  | 规格与类目 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/option-group/create` | POST | `/biz/x/food/option-group/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/get` | POST | `/biz/x/food/option-group/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/item/update` | POST | `/biz/x/food/option-group/item/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/status/update` | POST | `/biz/x/food/option-group/status/update` |  | 餐饮 | 否 |
| POST | `/biz/x/food/option-group/update` | POST | `/biz/x/food/option-group/update` |  | 餐饮 | 否 |

## F35 套餐內容（8 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/bundle/create` | POST | `/biz/x/food/bundle/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/bundle/definition/update` | POST | `/biz/x/food/bundle/definition/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |

## F36 出品站（9 个接口，6 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/sku-route/update` | POST | `/biz/x/food/sku-route/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/get` | POST | `/biz/x/food/station/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/publish` | POST | `/biz/x/food/station/publish（建议）` |  | 餐饮 | 后端缺 |

## F37 編輯出品站（10 个接口，7 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/sku-route/update` | POST | `/biz/x/food/sku-route/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/create` | POST | `/biz/x/food/station/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/get` | POST | `/biz/x/food/station/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/publish` | POST | `/biz/x/food/station/publish（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/update` | POST | `/biz/x/food/station/update（建议）` |  | 餐饮 | 后端缺 |

## F38 廚房列印（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## F40 訂單異常（45 个接口，20 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/cancel` | POST | `/biz/store-order/cancel（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/cancel` | POST | `/biz/x/food/check/cancel` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/quote` | POST | `/biz/x/food/check/quote` |  | 餐饮 | 否 |
| POST | `/biz/x/food/checks/checkout` | POST | `/biz/x/food/checks/checkout` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/order-exception/list` | POST | `/biz/x/food/order-exception/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/order-exception/resolve` | POST | `/biz/x/food/order-exception/resolve` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/approve` | POST | `/biz/x/food/return/approve` |  | 餐饮 | 否 |
| POST | `/biz/x/food/return/get` | POST | `/biz/x/food/return/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/settlement/get` | POST | `/biz/x/food/settlement/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/cancel` | POST | `/biz/x/food/task/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/loss/create` | POST | `/biz/x/food/task/loss/create（建议）` |  | 餐饮 | 后端缺 |

## F41 餐飲訂單（40 个接口，17 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/confirm-packing` | POST | `/biz/x/food/batch/confirm-packing` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/handover` | POST | `/biz/x/food/batch/handover` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/pickup-call/send` | POST | `/biz/x/food/batch/pickup-call/send` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/pickup-verification/get` | POST | `/biz/x/food/batch/pickup-verification/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/verify-pickup` | POST | `/biz/x/food/batch/verify-pickup` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/get` | POST | `/biz/x/food/cart/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/party/get` | POST | `/biz/x/food/party/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/ready` | POST | `/biz/x/food/task/ready（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/task/start` | POST | `/biz/x/food/task/start（建议）` |  | 餐饮 | 后端缺 |

## F42 加料（39 个接口，26 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/detail` | GET | `/biz/goods/detail（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/goods/draft` | GET | `/biz/goods/draft（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/goods/skus/pricing-policy` | GET | `/biz/goods/skus/pricing-policy（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/inventory/item-by-sku` | GET | `/biz/inventory/item-by-sku` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/goods/inv-mode` | POST | `/biz/goods/inv-mode（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/publish` | POST | `/biz/goods/publish（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/save` | POST | `/biz/goods/save` |  | 商品 | 否 |
| POST | `/biz/goods/skus/pricing-policy/update` | POST | `/biz/goods/skus/pricing-policy/update（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/store-price` | POST | `/biz/goods/store-price（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/submit` | POST | `/biz/goods/submit（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/toggle` | POST | `/biz/goods/toggle（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/dish/get` | POST | `/biz/x/food/dish/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/dish/list` | POST | `/biz/x/food/dish/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/dish/update` | POST | `/biz/x/food/dish/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/modifier/create` | POST | `/biz/x/food/modifier/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/modifier/list` | POST | `/biz/x/food/modifier/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/modifier/status/update` | POST | `/biz/x/food/modifier/status/update` |  | 餐饮 | 否 |
| POST | `/biz/x/food/modifier/update` | POST | `/biz/x/food/modifier/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/create` | POST | `/biz/x/food/option-group/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/get` | POST | `/biz/x/food/option-group/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/item/update` | POST | `/biz/x/food/option-group/item/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/list` | POST | `/biz/x/food/option-group/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/status/update` | POST | `/biz/x/food/option-group/status/update` |  | 餐饮 | 否 |
| POST | `/biz/x/food/recipe/list` | POST | `/biz/x/food/recipe/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/sku-route/list` | POST | `/biz/x/food/sku-route/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sku-route/update` | POST | `/biz/x/food/sku-route/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/get` | POST | `/biz/x/food/station/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/publish` | POST | `/biz/x/food/station/publish（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |

## F43 套餐（7 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/dish/get` | POST | `/biz/x/food/dish/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/dish/update` | POST | `/biz/x/food/dish/update（建议）` |  | 餐饮 | 后端缺 |

## F45 費用（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/pricing/fee-rule` | POST | `/biz/pricing/fee-rule（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/business-operations/foodFeeSource/bind` | POST | `/biz/x/food/business-operations/foodFeeSource/bind` |  | 餐饮 | 否 |

## F46 分類與菜品（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## F47 餐飲設定（17 个接口，9 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/store/settings` | GET | `/biz/store/settings` |  | 门店 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/bundle/list` | POST | `/biz/x/food/bundle/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/config-revision/list` | POST | `/biz/x/food/config-revision/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/dish/list` | POST | `/biz/x/food/dish/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/menu/get` | POST | `/biz/x/food/menu/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/menu/list` | POST | `/biz/x/food/menu/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/modifier/list` | POST | `/biz/x/food/modifier/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/option-group/list` | POST | `/biz/x/food/option-group/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/sku-route/list` | POST | `/biz/x/food/sku-route/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |

## F48 營業時間（6 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/store/settings/hours` | POST | `/biz/store/settings/hours` |  | 门店 | 否 |

## F49 餐飲日結（33 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/business-day/close/confirm` | POST | `/biz/x/food/business-day/close/confirm` |  | 餐饮 | 否 |
| POST | `/biz/x/food/business-day/close/preview` | POST | `/biz/x/food/business-day/close/preview` |  | 餐饮 | 否 |
| POST | `/biz/x/food/business-day/report/get` | POST | `/biz/x/food/business-day/report/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F50 桌台使用紀錄（31 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/occupancy/list` | POST | `/biz/x/food/table/occupancy/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F51 餐飲日報（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/business-day/report/get` | POST | `/biz/x/food/business-day/report/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |

## F52 贈送（41 个接口，16 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/place` | POST | `/biz/x/food/batch/place` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive` | POST | `/biz/x/food/cart/archive` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive-line` | POST | `/biz/x/food/cart/archive-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/create` | POST | `/biz/x/food/cart/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/replace-line` | POST | `/biz/x/food/cart/replace-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/clear` | POST | `/biz/x/food/check/clear` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/gift/create` | POST | `/biz/x/food/check/gift/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/split` | POST | `/biz/x/food/check/line/split` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/merge` | POST | `/biz/x/food/check/merge` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/open` | POST | `/biz/x/food/check/open` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/quote/confirm` | POST | `/biz/x/food/quote/confirm（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/quote/create` | POST | `/biz/x/food/quote/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F53 併台（41 个接口，16 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/place` | POST | `/biz/x/food/batch/place` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive` | POST | `/biz/x/food/cart/archive` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive-line` | POST | `/biz/x/food/cart/archive-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/create` | POST | `/biz/x/food/cart/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/replace-line` | POST | `/biz/x/food/cart/replace-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/clear` | POST | `/biz/x/food/check/clear` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/gift/create` | POST | `/biz/x/food/check/gift/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/split` | POST | `/biz/x/food/check/line/split` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/merge` | POST | `/biz/x/food/check/merge` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/open` | POST | `/biz/x/food/check/open` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/quote/confirm` | POST | `/biz/x/food/quote/confirm（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/quote/create` | POST | `/biz/x/food/quote/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F54 拆單（41 个接口，16 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/place` | POST | `/biz/x/food/batch/place` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive` | POST | `/biz/x/food/cart/archive` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/archive-line` | POST | `/biz/x/food/cart/archive-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/create` | POST | `/biz/x/food/cart/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/cart/replace-line` | POST | `/biz/x/food/cart/replace-line` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/clear` | POST | `/biz/x/food/check/clear` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/gift/create` | POST | `/biz/x/food/check/gift/create` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/split` | POST | `/biz/x/food/check/line/split` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/merge` | POST | `/biz/x/food/check/merge` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/open` | POST | `/biz/x/food/check/open` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/quote/confirm` | POST | `/biz/x/food/quote/confirm（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/quote/create` | POST | `/biz/x/food/quote/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## F55 贈菜紀錄（31 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/gift/list` | POST | `/biz/x/food/gift/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/store-policy/get` | POST | `/biz/x/food/store-policy/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## H00a 啟動與版本檢查（8 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/features` | GET | `/biz/store/features（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/common/app/version` | GET | `/common/app/version` |  | 系统 | 否 |

## H01 員工登入（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |

## H01b 輸入員工編號（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |

## H01c 帳號登入（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/auth/identities` | POST | `/biz/auth/identities` |  | 登录与身分 | 否 |
| POST | `/biz/auth/identities/enter` | POST | `/biz/auth/identities/enter` |  | 登录与身分 | 否 |

## H01e 忘記密碼（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/auth/password/reset` | POST | `/biz/auth/password/reset` |  | 登录与身分 | 否 |
| POST | `/biz/auth/password/reset/otp` | POST | `/biz/auth/password/reset/otp` |  | 登录与身分 | 否 |

## H01f 選擇門店（7 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/features` | GET | `/biz/store/features（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## H01g 滑塊驗證（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/auth/captcha/challenge` | POST | `/biz/auth/captcha/challenge` |  | 登录与身分 | 否 |
| POST | `/biz/auth/captcha/verify` | POST | `/biz/auth/captcha/verify` |  | 登录与身分 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |

## H02 輸入 PIN（8 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/features` | GET | `/biz/store/features（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/auth/pos-pin/verify` | POST | `/biz/auth/pos-pin/verify` |  | 登录与身分 | 否 |

## H02c 驗證身分（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## H02d 設定新 PIN（8 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/features` | GET | `/biz/store/features（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## H03 開班（11 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/cash-shift/current` | GET | `/biz/cash-shift/current` |  | 其他 | 否 |
| GET | `/biz/cash-shift/get` | GET | `/biz/cash-shift/get` |  | 其他 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/features` | GET | `/biz/store/features（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/cash-entry/create` | POST | `/biz/cash-entry/create` |  | 其他 | 否 |
| POST | `/biz/cash-shift/open` | POST | `/biz/cash-shift/open` |  | 其他 | 否 |

## H04 門店（30 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/business-type/feature-matrix` | GET | `/biz/business-type/feature-matrix（建议）` |  | 其他 | 后端缺 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/invoice-applications` | GET | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | GET | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/message` | GET | `/biz/message` |  | 消息通知 | 否 |
| GET | `/biz/message/unread-count` | GET | `/biz/message/unread-count` |  | 消息通知 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/store/plan-status` | GET | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## H04p 純收款門店（30 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/business-type/feature-matrix` | GET | `/biz/business-type/feature-matrix（建议）` |  | 其他 | 后端缺 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/invoice-applications` | GET | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | GET | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/message` | GET | `/biz/message` |  | 消息通知 | 否 |
| GET | `/biz/message/unread-count` | GET | `/biz/message/unread-count` |  | 消息通知 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/store/plan-status` | GET | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## H05 收銀・掃碼（62 个接口，16 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/offline-record/outcome` | GET | `/biz/offline-record/outcome` |  | 其他 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/holds` | GET | `/biz/register/holds` |  | 其他 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/sale-restriction/list` | GET | `/biz/sale-restriction/list` |  | 其他 | 否 |
| GET | `/biz/sku-identity/lookup` | GET | `/biz/sku-identity/lookup` |  | 规格与类目 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store-order/outcome` | GET | `/biz/store-order/outcome` |  | 订单 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/offline-records` | POST | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/register/hold-claims` | POST | `/biz/register/hold-claims` |  | 其他 | 否 |
| POST | `/biz/register/hold-releases` | POST | `/biz/register/hold-releases` |  | 其他 | 否 |
| POST | `/biz/register/holds` | POST | `/biz/register/holds` |  | 其他 | 否 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## H05b 收銀・快速收款（62 个接口，16 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/offline-record/outcome` | GET | `/biz/offline-record/outcome` |  | 其他 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/holds` | GET | `/biz/register/holds` |  | 其他 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/sale-restriction/list` | GET | `/biz/sale-restriction/list` |  | 其他 | 否 |
| GET | `/biz/sku-identity/lookup` | GET | `/biz/sku-identity/lookup` |  | 规格与类目 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store-order/outcome` | GET | `/biz/store-order/outcome` |  | 订单 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment/get` | GET | `/biz/x/beauty/appointment/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointment/list` | GET | `/biz/x/beauty/appointment/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definition/list` | GET | `/biz/x/beauty/service-definition/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service/get` | GET | `/biz/x/beauty/service/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/offline-records` | POST | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/register/hold-claims` | POST | `/biz/register/hold-claims` |  | 其他 | 否 |
| POST | `/biz/register/hold-releases` | POST | `/biz/register/hold-releases` |  | 其他 | 否 |
| POST | `/biz/register/holds` | POST | `/biz/register/holds` |  | 其他 | 否 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |

## H06 選付款方式（23 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/offline-record/outcome` | GET | `/biz/offline-record/outcome` |  | 其他 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/sale-restriction/list` | GET | `/biz/sale-restriction/list` |  | 其他 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store-order/outcome` | GET | `/biz/store-order/outcome` |  | 订单 | 否 |
| GET | `/biz/store-order/quote/get` | GET | `/biz/store-order/quote/get` |  | 订单 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/payment/offline-records` | POST | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/register/hold-claims` | POST | `/biz/register/hold-claims` |  | 其他 | 否 |
| POST | `/biz/register/hold-releases` | POST | `/biz/register/hold-releases` |  | 其他 | 否 |
| POST | `/biz/store-order/quote/confirm` | POST | `/biz/store-order/quote/confirm` |  | 订单 | 否 |
| POST | `/biz/store-order/quote/create` | POST | `/biz/store-order/quote/create` |  | 订单 | 否 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## H07 刷卡（19 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | GET | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/export` | GET | `/biz/print/export（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/invoice/proof-history` | GET | `/biz/print/invoice/proof-history（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/invoice/documents` | POST | `/biz/invoice/documents（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/print/export/download-grants` | POST | `/biz/print/export/download-grants（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## H08b 顯示收款碼（15 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/collect-status` | GET | `/biz/payment/collect-status` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store-order/outcome` | GET | `/biz/store-order/outcome` |  | 订单 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/start` | POST | `/biz/order/delivery-task/start` |  | 履约与物流 | 否 |
| POST | `/biz/payment/collection` | POST | `/biz/payment/collection` |  | 收款支付 | 否 |
| POST | `/biz/payment/link/void` | POST | `/biz/payment/link/void（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store-orders/collections` | POST | `/biz/store-orders/collections` |  | 订单 | 否 |

## H08c 付款連結（10 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store-order/outcome` | GET | `/biz/store-order/outcome` |  | 订单 | 否 |
| POST | `/biz/payment/collection` | POST | `/biz/payment/collection` |  | 收款支付 | 否 |
| POST | `/biz/payment/link/void` | POST | `/biz/payment/link/void（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store-orders/collections` | POST | `/biz/store-orders/collections` |  | 订单 | 否 |

## H09 現金（17 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/offline-record/outcome` | GET | `/biz/offline-record/outcome` |  | 其他 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store-order/outcome` | GET | `/biz/store-order/outcome` |  | 订单 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/payment/offline-records` | POST | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## H10 收款結果（57 个接口，23 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice` | GET | `/biz/invoice（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/invoice-applications` | GET | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | GET | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/export` | GET | `/biz/print/export（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/invoice/proof-history` | GET | `/biz/print/invoice/proof-history（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/service-submission/list` | GET | `/biz/x/beauty/service-submission/list` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/get` | GET | `/biz/x/beauty/work-order/get` |  | 美业 | 否 |
| GET | `/biz/x/commerce/order/lines` | GET | `/biz/x/commerce/order/lines（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/provider/profiles` | GET | `/biz/x/commerce/provider/profiles（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/providers` | GET | `/biz/x/commerce/providers` |  | 渠道对接 | 否 |
| GET | `/biz/x/commerce/store/connections` | GET | `/biz/x/commerce/store/connections（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/orders` | GET | `/biz/x/commerce/store/orders（建议）` |  | 渠道对接 | 后端缺 |
| GET | `/biz/x/commerce/store/resource-mappings` | GET | `/biz/x/commerce/store/resource-mappings（建议）` |  | 渠道对接 | 后端缺 |
| POST | `/biz/invoice-application/issuances` | POST | `/biz/invoice-application/issuances（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-applications` | POST | `/biz/invoice-applications` |  | 发票 | 否 |
| POST | `/biz/invoice/documents` | POST | `/biz/invoice/documents（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/provider-checks` | POST | `/biz/invoice/provider-checks（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoices` | POST | `/biz/invoices` |  | 发票 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/print/export/download-grants` | POST | `/biz/print/export/download-grants（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/service-submission/create` | POST | `/biz/x/beauty/service-submission/create` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-submission/resume` | POST | `/biz/x/beauty/service-submission/resume` |  | 美业 | 否 |
| POST | `/biz/x/food/batch/custody-receipt/list` | POST | `/biz/x/food/batch/custody-receipt/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/get` | POST | `/biz/x/food/batch/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/batch/list` | POST | `/biz/x/food/batch/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/catalog/get` | POST | `/biz/x/food/catalog/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/check/get` | POST | `/biz/x/food/check/get` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/line/list` | POST | `/biz/x/food/check/line/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/check/list` | POST | `/biz/x/food/check/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/course/list` | POST | `/biz/x/food/course/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/reservation/get` | POST | `/biz/x/food/reservation/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/list` | POST | `/biz/x/food/reservation/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/return/list` | POST | `/biz/x/food/return/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/sales-restriction/list` | POST | `/biz/x/food/sales-restriction/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/session/waiting/list` | POST | `/biz/x/food/session/waiting/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/settlement/get` | POST | `/biz/x/food/settlement/get（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/station/list` | POST | `/biz/x/food/station/list（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-area/list` | POST | `/biz/x/food/table-area/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table/list` | POST | `/biz/x/food/table/list` |  | 餐饮 | 否 |
| POST | `/biz/x/food/task/list` | POST | `/biz/x/food/task/list（建议）` |  | 餐饮 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## H11 訂單列表（26 个接口，9 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/after-sale/worklist` | GET | `/biz/after-sale/worklist` |  | 售后退款 | 否 |
| GET | `/biz/context` | GET | `/biz/context` |  | 登录与身分 | 否 |
| GET | `/biz/invoice` | GET | `/biz/invoice（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/order/summary` | GET | `/biz/order/summary` |  | 订单 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/store/mall/orders` | GET | `/biz/store/mall/orders（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/payment/collection` | POST | `/biz/payment/collection` |  | 收款支付 | 否 |
| POST | `/biz/payment/link/void` | POST | `/biz/payment/link/void（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store-order/terminal-payment/list` | POST | `/biz/store-order/terminal-payment/list（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## H12 訂單詳情（22 个接口，8 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice` | GET | `/biz/invoice（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/offline-record/outcome` | GET | `/biz/offline-record/outcome` |  | 其他 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store-orders/refund` | GET | `/biz/store-orders/refund` |  | 售后退款 | 否 |
| GET | `/biz/store-orders/split-plan` | GET | `/biz/store-orders/split-plan` |  | 订单 | 否 |
| POST | `/biz/payment/link/reissue` | POST | `/biz/payment/link/reissue（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/link/void` | POST | `/biz/payment/link/void（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/offline-records` | POST | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store-order/cancel` | POST | `/biz/store-order/cancel（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-payment/list` | POST | `/biz/store-order/terminal-payment/list（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders/collections` | POST | `/biz/store-orders/collections` |  | 订单 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H12b 查詢交易狀態（9 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/payment/order/query` | POST | `/biz/payment/order/query（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H13 退單・選商品（15 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-orders/refund` | GET | `/biz/store-orders/refund` |  | 售后退款 | 否 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H14 退款確認（15 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-orders/refund` | GET | `/biz/store-orders/refund` |  | 售后退款 | 否 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H15 店長授權（15 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-orders/refund` | GET | `/biz/store-orders/refund` |  | 售后退款 | 否 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H16 退款結果（15 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-orders/refund` | GET | `/biz/store-orders/refund` |  | 售后退款 | 否 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H17 交班結帳（9 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/cash-entry/list` | GET | `/biz/cash-entry/list` |  | 其他 | 否 |
| GET | `/biz/cash-shift/current` | GET | `/biz/cash-shift/current` |  | 其他 | 否 |
| GET | `/biz/cash-shift/get` | GET | `/biz/cash-shift/get` |  | 其他 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/cash-entry/create` | POST | `/biz/cash-entry/create` |  | 其他 | 否 |
| POST | `/biz/cash-shift/close` | POST | `/biz/cash-shift/close` |  | 其他 | 否 |
| POST | `/biz/cash-shift/open` | POST | `/biz/cash-shift/open` |  | 其他 | 否 |

## I01 發票設定（21 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/provider-tracks` | GET | `/biz/invoice-setup/provider-tracks` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | GET | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/invoice-channel-account/credentials` | POST | `/biz/invoice-channel-account/credentials（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-channel-accounts` | POST | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| POST | `/biz/invoice-channel-request/cancellation` | POST | `/biz/invoice-channel-request/cancellation（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-channel-requests` | POST | `/biz/invoice-channel-requests` |  | 发票 | 否 |
| POST | `/biz/invoice-channel-routes/activations` | POST | `/biz/invoice-channel-routes/activations` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/provider-ranges` | POST | `/biz/invoice-setup/provider-ranges` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/provider-verification` | POST | `/biz/invoice-setup/provider-verification` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/ranges` | POST | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/profile` | PUT | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## I02 發票紀錄（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoices` | GET | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/invoices/upload-backlog` | GET | `/biz/invoices/upload-backlog` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## I03 發票詳情（9 个接口，6 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice/documents` | GET | `/biz/invoice/documents（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/invoice/timeline` | GET | `/biz/invoice/timeline（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/export` | GET | `/biz/print/export（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/invoice/proof-history` | GET | `/biz/print/invoice/proof-history（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/invoice/documents` | POST | `/biz/invoice/documents（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/print/export/download-grants` | POST | `/biz/print/export/download-grants（建议）` |  | 打印与设备 | 后端缺 |

## I04 字軌管理（13 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/provider-tracks` | GET | `/biz/invoice-setup/provider-tracks` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/invoice-setup/provider-ranges` | POST | `/biz/invoice-setup/provider-ranges` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/ranges` | POST | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## I05 廠商帳號（16 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-requests` | GET | `/biz/invoice-channel-requests` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes/activations/check` | GET | `/biz/invoice-channel-routes/activations/check` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/invoice-channel-account/verification` | POST | `/biz/invoice-channel-account/verification（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-channel-routes/activations` | POST | `/biz/invoice-channel-routes/activations` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/provider-verification` | POST | `/biz/invoice-setup/provider-verification` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/profile` | PUT | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## I06 發票申請（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-applications` | GET | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## I07 發票申請詳情（10 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-application` | GET | `/biz/invoice-application（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/invoice-application/events` | GET | `/biz/invoice-application/events（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/invoice-application/revisions` | GET | `/biz/invoice-application/revisions（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/invoice-application/issuances` | POST | `/biz/invoice-application/issuances（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-application/revisions` | POST | `/biz/invoice-application/revisions（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-applications` | POST | `/biz/invoice-applications` |  | 发票 | 否 |

## I09 新增廠商帳號（19 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-requests` | GET | `/biz/invoice-channel-requests` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/provider-tracks` | GET | `/biz/invoice-setup/provider-tracks` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/invoice-channel-account/credentials` | POST | `/biz/invoice-channel-account/credentials（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-channel-accounts` | POST | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| POST | `/biz/invoice-channel-requests` | POST | `/biz/invoice-channel-requests` |  | 发票 | 否 |
| POST | `/biz/invoice-channel-routes/activations` | POST | `/biz/invoice-channel-routes/activations` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/provider-ranges` | POST | `/biz/invoice-setup/provider-ranges` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/ranges` | POST | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/profile` | PUT | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## J01 庫存（12 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/inventory/safety-stock` | PUT | `/biz/inventory/safety-stock` |  | 库存 | 否 |

## J02 庫存調整（12 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/inventory/adjust` | POST | `/biz/inventory/adjust` |  | 库存 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J03 進貨收貨（36 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/count` | GET | `/biz/inventory/count（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/inventory/documents` | GET | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | GET | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | GET | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | GET | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | GET | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfer` | GET | `/biz/inventory/transfer（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/inventory/count/post` | POST | `/biz/inventory/count/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/count/void` | POST | `/biz/inventory/count/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/counts` | POST | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/inbound/post` | POST | `/biz/inventory/inbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbound/void` | POST | `/biz/inventory/inbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbounds` | POST | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbound/post` | POST | `/biz/inventory/outbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbound/void` | POST | `/biz/inventory/outbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbounds` | POST | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/transfer/receive` | POST | `/biz/inventory/transfer/receive（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/ship` | POST | `/biz/inventory/transfer/ship（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/void` | POST | `/biz/inventory/transfer/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfers` | POST | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/start` | POST | `/biz/order/delivery-task/start` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J04 收貨（36 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/count` | GET | `/biz/inventory/count（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/inventory/documents` | GET | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | GET | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | GET | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | GET | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | GET | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfer` | GET | `/biz/inventory/transfer（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/inventory/count/post` | POST | `/biz/inventory/count/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/count/void` | POST | `/biz/inventory/count/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/counts` | POST | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/inbound/post` | POST | `/biz/inventory/inbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbound/void` | POST | `/biz/inventory/inbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbounds` | POST | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbound/post` | POST | `/biz/inventory/outbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbound/void` | POST | `/biz/inventory/outbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbounds` | POST | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/transfer/receive` | POST | `/biz/inventory/transfer/receive（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/ship` | POST | `/biz/inventory/transfer/ship（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/void` | POST | `/biz/inventory/transfer/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfers` | POST | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/start` | POST | `/biz/order/delivery-task/start` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J05 盤點單（36 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/count` | GET | `/biz/inventory/count（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/inventory/documents` | GET | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | GET | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | GET | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | GET | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | GET | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfer` | GET | `/biz/inventory/transfer（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/inventory/count/post` | POST | `/biz/inventory/count/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/count/void` | POST | `/biz/inventory/count/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/counts` | POST | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/inbound/post` | POST | `/biz/inventory/inbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbound/void` | POST | `/biz/inventory/inbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbounds` | POST | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbound/post` | POST | `/biz/inventory/outbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbound/void` | POST | `/biz/inventory/outbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbounds` | POST | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/transfer/receive` | POST | `/biz/inventory/transfer/receive（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/ship` | POST | `/biz/inventory/transfer/ship（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/void` | POST | `/biz/inventory/transfer/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfers` | POST | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/start` | POST | `/biz/order/delivery-task/start` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J06 效期管理（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J07 調撥（36 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/count` | GET | `/biz/inventory/count（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/inventory/documents` | GET | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | GET | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | GET | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | GET | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | GET | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfer` | GET | `/biz/inventory/transfer（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/inventory/count/post` | POST | `/biz/inventory/count/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/count/void` | POST | `/biz/inventory/count/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/counts` | POST | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/inbound/post` | POST | `/biz/inventory/inbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbound/void` | POST | `/biz/inventory/inbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbounds` | POST | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbound/post` | POST | `/biz/inventory/outbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbound/void` | POST | `/biz/inventory/outbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbounds` | POST | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/transfer/receive` | POST | `/biz/inventory/transfer/receive（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/ship` | POST | `/biz/inventory/transfer/ship（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/void` | POST | `/biz/inventory/transfer/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfers` | POST | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/start` | POST | `/biz/order/delivery-task/start` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J08 調撥單（36 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/count` | GET | `/biz/inventory/count（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/inventory/documents` | GET | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | GET | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | GET | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | GET | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | GET | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfer` | GET | `/biz/inventory/transfer（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/inventory/count/post` | POST | `/biz/inventory/count/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/count/void` | POST | `/biz/inventory/count/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/counts` | POST | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/inbound/post` | POST | `/biz/inventory/inbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbound/void` | POST | `/biz/inventory/inbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbounds` | POST | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbound/post` | POST | `/biz/inventory/outbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbound/void` | POST | `/biz/inventory/outbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbounds` | POST | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/transfer/receive` | POST | `/biz/inventory/transfer/receive（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/ship` | POST | `/biz/inventory/transfer/ship（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/void` | POST | `/biz/inventory/transfer/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfers` | POST | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/start` | POST | `/biz/order/delivery-task/start` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J09 退貨給供應商（36 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/count` | GET | `/biz/inventory/count（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/inventory/documents` | GET | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | GET | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | GET | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | GET | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | GET | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfer` | GET | `/biz/inventory/transfer（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/inventory/count/post` | POST | `/biz/inventory/count/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/count/void` | POST | `/biz/inventory/count/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/counts` | POST | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/inbound/post` | POST | `/biz/inventory/inbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbound/void` | POST | `/biz/inventory/inbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/inbounds` | POST | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbound/post` | POST | `/biz/inventory/outbound/post（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbound/void` | POST | `/biz/inventory/outbound/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/outbounds` | POST | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/transfer/receive` | POST | `/biz/inventory/transfer/receive（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/ship` | POST | `/biz/inventory/transfer/ship（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfer/void` | POST | `/biz/inventory/transfer/void（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/inventory/transfers` | POST | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/start` | POST | `/biz/order/delivery-task/start` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J10 庫存同步設定（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J11 同步紀錄與對帳（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J12 庫存報表（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/inventory/report/monthly` | GET | `/biz/inventory/report/monthly` |  | 库存 | 否 |
| GET | `/biz/inventory/report/ranking` | GET | `/biz/inventory/report/ranking` |  | 库存 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J13 申請調貨（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J14 可售量（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J15 可售量對齊（17 个接口，8 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/store/stock-alignment` | GET | `/biz/store/stock-alignment（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/store/stock-alignment/batch` | GET | `/biz/store/stock-alignment/batch（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/store/stock-sync` | GET | `/biz/store/stock-sync（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/store/stock-alignment/batch/confirm` | POST | `/biz/store/stock-alignment/batch/confirm（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/store/stock-alignment/preview` | POST | `/biz/store/stock-alignment/preview（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/store/stock-overview/batch` | POST | `/biz/store/stock-overview/batch（建议）` |  | 库存 | 后端缺 |

## K04 小票版面（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |

## K07 設為列印主機（12 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/agent` | GET | `/biz/print/agent（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/agents` | GET | `/biz/print/agents` |  | 打印与设备 | 否 |
| GET | `/biz/print/printer` | GET | `/biz/print/printer（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/printers` | GET | `/biz/print/printers` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/print/agent/enrollments` | POST | `/biz/print/agent/enrollments（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/agents` | POST | `/biz/print/agents` |  | 打印与设备 | 否 |
| POST | `/biz/print/printer/probes` | POST | `/biz/print/printer/probes（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/printer/status-changes` | POST | `/biz/print/printer/status-changes（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/printers` | POST | `/biz/print/printers` |  | 打印与设备 | 否 |

## K08 列印主機狀態（9 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/agent` | GET | `/biz/print/agent（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/agents` | GET | `/biz/print/agents` |  | 打印与设备 | 否 |
| GET | `/biz/print/job/document` | GET | `/biz/print/job/document（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/jobs` | GET | `/biz/print/jobs` |  | 打印与设备 | 否 |
| GET | `/biz/print/printer` | GET | `/biz/print/printer（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/print/printer/probes` | POST | `/biz/print/printer/probes（建议）` |  | 打印与设备 | 后端缺 |

## K09 沒印出來的單（13 个接口，6 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/agent` | GET | `/biz/print/agent（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/agents` | GET | `/biz/print/agents` |  | 打印与设备 | 否 |
| GET | `/biz/print/job/document` | GET | `/biz/print/job/document（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/jobs` | GET | `/biz/print/jobs` |  | 打印与设备 | 否 |
| GET | `/biz/print/monitor/alerts` | GET | `/biz/print/monitor/alerts` |  | 打印与设备 | 否 |
| GET | `/biz/print/printers` | GET | `/biz/print/printers` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/print/job/cancellations` | POST | `/biz/print/job/cancellations（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/job/manual-confirmations` | POST | `/biz/print/job/manual-confirmations（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/job/reprints` | POST | `/biz/print/job/reprints（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/job/stale-releases` | POST | `/biz/print/job/stale-releases（建议）` |  | 打印与设备 | 后端缺 |

## L01 方案（11 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/feature-matrix` | GET | `/biz/business-type/feature-matrix（建议）` |  | 其他 | 后端缺 |
| GET | `/biz/business-type/plans` | GET | `/biz/business-type/plans（建议）` |  | 套餐与计划 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/store/plan-status` | GET | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## L02 比較方案（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/feature-matrix` | GET | `/biz/business-type/feature-matrix（建议）` |  | 其他 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## L03 平台商城（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/mall/products` | GET | `/biz/store/mall/products（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## L04 商品詳情（7 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/mall/products` | GET | `/biz/store/mall/products（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## L05 確認訂單（12 个接口，9 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/mall/order` | GET | `/biz/store/mall/order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store/mall/orders` | GET | `/biz/store/mall/orders（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store/mall/products` | GET | `/biz/store/mall/products（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/store/mall/offline/order/instructions` | POST | `/biz/store/mall/offline/order/instructions（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/mall/offline/quotes` | POST | `/biz/store/mall/offline/quotes（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/mall/offline/upgrade-quotes` | POST | `/biz/store/mall/offline/upgrade-quotes（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/store/mall/orders` | POST | `/biz/store/mall/orders（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/mall/quotes` | POST | `/biz/store/mall/quotes（建议）` |  | 订单 | 后端缺 |

## L06 採購訂單（7 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/mall/orders` | GET | `/biz/store/mall/orders（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## L07 採購訂單詳情（16 个接口，9 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/feature-matrix` | GET | `/biz/business-type/feature-matrix（建议）` |  | 其他 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/mall/offline/order/claims` | GET | `/biz/store/mall/offline/order/claims（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store/mall/offline/order/instructions` | GET | `/biz/store/mall/offline/order/instructions（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store/mall/order` | GET | `/biz/store/mall/order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/store/plan-status` | GET | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/store/mall/offline/order/claims` | POST | `/biz/store/mall/offline/order/claims（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/mall/offline/order/evidence` | POST | `/biz/store/mall/offline/order/evidence（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/mall/offline/order/evidence/content` | POST | `/biz/store/mall/offline/order/evidence/content（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/mall/offline/order/instructions` | POST | `/biz/store/mall/offline/order/instructions（建议）` |  | 订单 | 后端缺 |

## L08 用量（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## L09 平台點數（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## M03 通知（6 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/message` | GET | `/biz/message` |  | 消息通知 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/message/read` | POST | `/biz/message/read（建议）` |  | 消息通知 | 后端缺 |
| POST | `/biz/message/read-all` | POST | `/biz/message/read-all` |  | 消息通知 | 否 |

## M04 裝置管理（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## M08 離線資料（13 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/snapshots/beauty-products` | GET | `/biz/store/snapshots/beauty-products` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/beauty-services` | GET | `/biz/store/snapshots/beauty-services` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/dine-menu` | GET | `/biz/store/snapshots/dine-menu` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/members` | GET | `/biz/store/snapshots/members` |  | 会员 | 否 |

## M12 員工 PIN（6 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/auth/pos-pin` | GET | `/biz/auth/pos-pin` |  | 登录与身分 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| PUT | `/biz/auth/pos-pin` | POST | `/biz/auth/pos-pin/update` |  | 登录与身分 | 是·后端已上线 |
| PUT | `/biz/auth/pos-pin/policy` | POST | `/biz/auth/pos-pin/policy/update` |  | 登录与身分 | 是·后端已上线 |

## M14 我的（20 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/service-task/mine` | GET | `/biz/x/beauty/service-task/mine` |  | 美业 | 否 |
| GET | `/biz/x/beauty/staff/list` | GET | `/biz/x/beauty/staff/list` |  | 美业 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/start` | POST | `/biz/order/delivery-task/start` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/verify` | POST | `/biz/pickup/verify` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/staff/password-target` | POST | `/biz/staff/password-target` |  | 员工与角色 | 否 |
| POST | `/biz/staff/temp-password` | POST | `/biz/staff/temp-password` |  | 员工与角色 | 否 |
| POST | `/biz/x/beauty/service-task/complete` | POST | `/biz/x/beauty/service-task/complete` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-task/pause` | POST | `/biz/x/beauty/service-task/pause` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-task/start` | POST | `/biz/x/beauty/service-task/start` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-task/step/complete` | POST | `/biz/x/beauty/service-task/step/complete` |  | 美业 | 否 |

## O01 無單據退貨（17 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## O03 退款單（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order/refund/list` | GET | `/biz/store-order/refund/list` |  | 售后退款 | 否 |
| GET | `/biz/store-orders/refund` | GET | `/biz/store-orders/refund` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## O04 換貨（16 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## O06 線上訂單（10 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/after-sale/worklist` | GET | `/biz/after-sale/worklist` |  | 售后退款 | 否 |
| GET | `/biz/context` | GET | `/biz/context` |  | 登录与身分 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/order/summary` | GET | `/biz/order/summary` |  | 订单 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## O07 線上訂單詳情（23 个接口，11 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/after-sale/by-order` | GET | `/biz/after-sale/by-order（建议）` |  | 售后退款 | 后端缺 |
| GET | `/biz/context` | GET | `/biz/context` |  | 登录与身分 | 否 |
| GET | `/biz/order/delivery-task/courier/list` | GET | `/biz/order/delivery-task/courier/list` |  | 履约与物流 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/order/store-delivery-task/list` | GET | `/biz/order/store-delivery-task/list` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/after-sale/approve` | POST | `/biz/after-sale/approve（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/after-sale/confirm-refund` | POST | `/biz/after-sale/confirm-refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/after-sale/receive` | POST | `/biz/after-sale/receive（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/after-sale/reject` | POST | `/biz/after-sale/reject（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/order/cancel` | POST | `/biz/order/cancel` |  | 订单 | 否 |
| POST | `/biz/order/delivered` | POST | `/biz/order/delivered（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/order/delivery-task/assign` | POST | `/biz/order/delivery-task/assign` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/cancel` | POST | `/biz/order/delivery-task/cancel` |  | 履约与物流 | 否 |
| POST | `/biz/order/offline-pay/confirm` | POST | `/biz/order/offline-pay/confirm` |  | 订单 | 否 |
| POST | `/biz/order/prepare` | POST | `/biz/order/prepare（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/order/remark/update` | POST | `/biz/order/remark/update` |  | 订单 | 否 |
| POST | `/biz/order/ship` | POST | `/biz/order/ship（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/pickup/verify` | POST | `/biz/pickup/verify` |  | 履约与物流 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## O08 配送任務（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-task/courier/list` | GET | `/biz/order/delivery-task/courier/list` |  | 履约与物流 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/store-delivery-task/list` | GET | `/biz/order/store-delivery-task/list` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/order/delivery-task/assign` | POST | `/biz/order/delivery-task/assign` |  | 履约与物流 | 否 |
| POST | `/biz/order/delivery-task/cancel` | POST | `/biz/order/delivery-task/cancel` |  | 履约与物流 | 否 |

## OpeningPlanRoute （路由，未標頁面編號）（5 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/plans` | GET | `/biz/business-type/plans（建议）` |  | 套餐与计划 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |

## P01 退款狀態查詢（11 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/full` | GET | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/order` | GET | `/biz/payment/order（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-orders/refund` | GET | `/biz/store-orders/refund` |  | 售后退款 | 否 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## P02 合併付款（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## P05 補開票資料（5 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store-order` | GET | `/biz/store-order（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/invoice-data/update` | POST | `/biz/store-order/invoice-data/update（建议）` |  | 发票 | 后端缺 |

## P06 分開付（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## P3TerminalRoute （路由，未標頁面編號）（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Q01 營業報表（16 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/money-summary` | GET | `/biz/order/money-summary` |  | 订单 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/report/daily` | GET | `/biz/report/daily` |  | 报表 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## Q02 商品排行（15 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/report/goods` | GET | `/biz/report/goods` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## Q03 退款與折扣（14 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## Q05 收款報表（14 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## R01 註冊（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/auth/email-otp/send` | POST | `/biz/auth/email-otp/send` |  | 登录与身分 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |
| POST | `/biz/auth/otp/send` | POST | `/biz/auth/otp/send` |  | 登录与身分 | 否 |

## R02 輸入驗證碼（8 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/auth/password` | GET | `/biz/auth/password` |  | 登录与身分 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/auth/email-otp/send` | POST | `/biz/auth/email-otp/send` |  | 登录与身分 | 否 |
| POST | `/biz/auth/login` | POST | `/biz/auth/login` |  | 登录与身分 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |
| POST | `/biz/auth/otp/send` | POST | `/biz/auth/otp/send` |  | 登录与身分 | 否 |

## R03 設定密碼（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |
| POST | `/biz/auth/password` | POST | `/biz/auth/password` |  | 登录与身分 | 否 |

## R04 註冊成功（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |

## S02 店長授權（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/auth/manager-grants` | POST | `/biz/auth/manager-grants` |  | 登录与身分 | 否 |

## SYS-BOOT 啟動：版本檢查與連線探測（1 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/common/app/version` | GET | `/common/app/version` |  | 系统 | 否 |

## SYS-OTHER 未歸屬（沒有頁面或系統資源追到）（62 个接口，33 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/auth/pos-pin/recovery/methods` | GET | `/biz/auth/pos-pin/recovery/methods` |  | 登录与身分 | 否 |
| GET | `/biz/invoice-setup/store-items` | GET | `/biz/invoice-setup/store-items` |  | 发票 | 否 |
| GET | `/biz/invoice/print-facts` | GET | `/biz/invoice/print-facts（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/payment/orders/summary` | GET | `/biz/payment/orders/summary` |  | 收款支付 | 否 |
| GET | `/biz/pricing/fee-rule` | GET | `/biz/pricing/fee-rule（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/print/exports` | GET | `/biz/print/exports` |  | 打印与设备 | 否 |
| GET | `/biz/print/route/versions` | GET | `/biz/print/route/versions（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/routes` | GET | `/biz/print/routes` |  | 打印与设备 | 否 |
| GET | `/biz/print/scene-policies` | GET | `/biz/print/scene-policies` |  | 打印与设备 | 否 |
| GET | `/biz/print/simulations` | GET | `/biz/print/simulations` |  | 打印与设备 | 否 |
| GET | `/biz/role-template/diff` | GET | `/biz/role-template/diff` |  | 员工与角色 | 否 |
| GET | `/biz/role-templates` | GET | `/biz/role-templates` |  | 员工与角色 | 否 |
| GET | `/biz/store/stock-overview` | GET | `/biz/store/stock-overview（建议）` |  | 库存 | 后端缺 |
| GET | `/biz/x/beauty/day-overview/get` | GET | `/biz/x/beauty/day-overview/get` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-task-ticket/list` | GET | `/biz/x/beauty/service-task-ticket/list` |  | 美业 | 否 |
| POST | `/biz/auth/manager-grants/offline` | POST | `/biz/auth/manager-grants/offline` |  | 登录与身分 | 否 |
| POST | `/biz/auth/pos-pin/recovery/challenge/verify` | POST | `/biz/auth/pos-pin/recovery/challenge/verify（建议）` |  | 登录与身分 | 后端缺 |
| POST | `/biz/auth/pos-pin/recovery/challenges` | POST | `/biz/auth/pos-pin/recovery/challenges` |  | 登录与身分 | 否 |
| POST | `/biz/goods/store-stock` | POST | `/biz/goods/store-stock（建议）` |  | 库存 | 后端缺 |
| POST | `/biz/invoice-setup/store-items` | POST | `/biz/invoice-setup/store-items` |  | 发票 | 否 |
| POST | `/biz/invoice/allowance/cancel` | POST | `/biz/invoice/allowance/cancel（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/allowances` | POST | `/biz/invoice/allowances（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/reissue` | POST | `/biz/invoice/reissue（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/retransmissions` | POST | `/biz/invoice/retransmissions（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/revocation` | POST | `/biz/invoice/revocation（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/void` | POST | `/biz/invoice/void（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/payment/offline-record/void` | POST | `/biz/payment/offline-record/void（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/terminal-profile` | POST | `/biz/payment/terminal-profile` |  | 收款支付 | 否 |
| POST | `/biz/print/printer/connection-changes` | POST | `/biz/print/printer/connection-changes（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/printer/test-jobs` | POST | `/biz/print/printer/test-jobs（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/printer/update` | POST | `/biz/print/printer/update（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/route/version/publish` | POST | `/biz/print/route/version/publish（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/route/versions` | POST | `/biz/print/route/versions（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/routes` | POST | `/biz/print/routes` |  | 打印与设备 | 否 |
| POST | `/biz/print/scene-policy/update` | POST | `/biz/print/scene-policy/update（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/print/simulations` | POST | `/biz/print/simulations` |  | 打印与设备 | 否 |
| POST | `/biz/realtime/ack` | POST | `/biz/realtime/ack` |  | 其他 | 否 |
| POST | `/biz/realtime/inbox/claim` | POST | `/biz/realtime/inbox/claim` |  | 其他 | 否 |
| POST | `/biz/role-template/adopt` | POST | `/biz/role-template/adopt` |  | 员工与角色 | 否 |
| POST | `/biz/role-template/apply` | POST | `/biz/role-template/apply` |  | 员工与角色 | 否 |
| POST | `/biz/store-order/terminal-payment/cancel` | POST | `/biz/store-order/terminal-payment/cancel（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-payment/create` | POST | `/biz/store-order/terminal-payment/create（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-payment/get` | POST | `/biz/store-order/terminal-payment/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-payment/return` | POST | `/biz/store-order/terminal-payment/return（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-refund/create` | POST | `/biz/store-order/terminal-refund/create（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/store-order/terminal-refund/get` | POST | `/biz/store-order/terminal-refund/get（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/store/entity` | POST | `/biz/store/entity` |  | 主体 | 否 |
| POST | `/biz/x/beauty/service-task-ticket/print` | POST | `/biz/x/beauty/service-task-ticket/print` |  | 美业 | 否 |
| POST | `/biz/x/beauty/service-task-ticket/reprint` | POST | `/biz/x/beauty/service-task-ticket/reprint` |  | 美业 | 否 |
| POST | `/biz/x/food/bundle/publish` | POST | `/biz/x/food/bundle/publish（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/business-operations/foodFeeSource/bindings` | POST | `/biz/x/food/business-operations/foodFeeSource/bindings` |  | 餐饮 | 否 |
| POST | `/biz/x/food/menu/publish` | POST | `/biz/x/food/menu/publish（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/modifier/publish` | POST | `/biz/x/food/modifier/publish（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/notice/acknowledge` | POST | `/biz/x/food/notice/acknowledge` |  | 餐饮 | 否 |
| POST | `/biz/x/food/notice/claim` | POST | `/biz/x/food/notice/claim` |  | 餐饮 | 否 |
| POST | `/biz/x/food/option-group/publish` | POST | `/biz/x/food/option-group/publish（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/cancel` | POST | `/biz/x/food/reservation/cancel（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/create` | POST | `/biz/x/food/reservation/create（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/reservation/update` | POST | `/biz/x/food/reservation/update（建议）` |  | 餐饮 | 后端缺 |
| POST | `/biz/x/food/table-token/revoke` | POST | `/biz/x/food/table-token/revoke` |  | 餐饮 | 否 |
| POST | `/biz/x/food/table-token/rotate` | POST | `/biz/x/food/table-token/rotate` |  | 餐饮 | 否 |
| PUT | `/biz/auth/pos-pin/recovery` | POST | `/biz/auth/pos-pin/recovery/update` |  | 登录与身分 | 是·后端已上线 |

## SYS-P3 P3 刷卡終端（NearPay 終端接口）（10 个接口，10 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| POST | `/terminal/pay/v1/me` | POST | `/terminal/pay/v1/me（建议）` |  | 收款支付 | 后端缺 |
| POST | `/terminal/pay/v1/orders/pending` | POST | `/terminal/pay/v1/orders/pending（建议）` |  | 收款支付 | 后端缺 |
| POST | `/terminal/pay/v1/payment/card` | POST | `/terminal/pay/v1/payment/card（建议）` |  | 收款支付 | 后端缺 |
| POST | `/terminal/pay/v1/payment/checkout` | POST | `/terminal/pay/v1/payment/checkout（建议）` |  | 收款支付 | 后端缺 |
| POST | `/terminal/pay/v1/payment/code` | POST | `/terminal/pay/v1/payment/code（建议）` |  | 收款支付 | 后端缺 |
| POST | `/terminal/pay/v1/payment/get` | POST | `/terminal/pay/v1/payment/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/terminal/pay/v1/refund/card` | POST | `/terminal/pay/v1/refund/card（建议）` |  | 售后退款 | 后端缺 |
| POST | `/terminal/pay/v1/refund/get` | POST | `/terminal/pay/v1/refund/get（建议）` |  | 售后退款 | 后端缺 |
| POST | `/terminal/pay/v1/refund/void` | POST | `/terminal/pay/v1/refund/void（建议）` |  | 售后退款 | 后端缺 |
| POST | `/terminal/pay/v1/store/methods` | POST | `/terminal/pay/v1/store/methods（建议）` |  | 收款支付 | 后端缺 |

## SYS-ROSTER 員工清單與 PIN 資料刷新（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |

## SYS-SESSION 登入後的門店上下文與行業端頭（6 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## SYS-SNAPSHOT 離線快照下載（商品、會員、訂單、美業）（13 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/snapshots/beauty-products` | GET | `/biz/store/snapshots/beauty-products` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/beauty-services` | GET | `/biz/store/snapshots/beauty-services` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/dine-menu` | GET | `/biz/store/snapshots/dine-menu` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/members` | GET | `/biz/store/snapshots/members` |  | 会员 | 否 |

## SYS-SYNC 背景補傳（離線單據、補開發票、沽清）（40 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/cash-entry/list` | GET | `/biz/cash-entry/list` |  | 其他 | 否 |
| GET | `/biz/cash-shift/current` | GET | `/biz/cash-shift/current` |  | 其他 | 否 |
| GET | `/biz/cash-shift/get` | GET | `/biz/cash-shift/get` |  | 其他 | 否 |
| GET | `/biz/cash-shift/list` | GET | `/biz/cash-shift/list` |  | 其他 | 否 |
| GET | `/biz/day-close/get` | GET | `/biz/day-close/get` |  | 其他 | 否 |
| GET | `/biz/day-close/list` | GET | `/biz/day-close/list` |  | 其他 | 否 |
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/shift-cash` | GET | `/biz/payment/shift-cash` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/report/daily` | GET | `/biz/report/daily` |  | 报表 | 否 |
| GET | `/biz/report/goods` | GET | `/biz/report/goods` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/snapshots/beauty-products` | GET | `/biz/store/snapshots/beauty-products` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/beauty-services` | GET | `/biz/store/snapshots/beauty-services` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/dine-menu` | GET | `/biz/store/snapshots/dine-menu` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/members` | GET | `/biz/store/snapshots/members` |  | 会员 | 否 |
| POST | `/biz/cash-count/create` | POST | `/biz/cash-count/create` |  | 其他 | 否 |
| POST | `/biz/cash-entry/create` | POST | `/biz/cash-entry/create` |  | 其他 | 否 |
| POST | `/biz/cash-shift/close` | POST | `/biz/cash-shift/close` |  | 其他 | 否 |
| POST | `/biz/cash-shift/open` | POST | `/biz/cash-shift/open` |  | 其他 | 否 |
| POST | `/biz/day-close/create` | POST | `/biz/day-close/create` |  | 其他 | 否 |
| POST | `/biz/invoices` | POST | `/biz/invoices` |  | 发票 | 否 |
| POST | `/biz/members` | POST | `/biz/members` |  | 会员 | 否 |
| POST | `/biz/number/segment/allocate` | POST | `/biz/number/segment/allocate` |  | 其他 | 否 |
| POST | `/biz/payment/offline-records` | POST | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/print/ticket/local/report` | POST | `/biz/print/ticket/local/report` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store-orders/offline-import` | POST | `/biz/store-orders/offline-import` |  | 订单 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store/offline-sale` | POST | `/biz/store/offline-sale（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/sales-restriction/update` | POST | `/biz/x/food/sales-restriction/update（建议）` |  | 餐饮 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## T01 活動與優惠券（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/auto-coupon/list` | GET | `/biz/auto-coupon/list` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T02 活動詳情（14 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/activities` | POST | `/biz/activities` |  | 营销活动 | 否 |
| POST | `/biz/coupon/issue` | POST | `/biz/coupon/issue（建议）` |  | 营销活动 | 后端缺 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/activity/status` | PUT | `/biz/activity/status（建议）` |  | 营销活动 | 后端缺 |
| PUT | `/biz/coupon/status` | PUT | `/biz/coupon/status（建议）` |  | 营销活动 | 后端缺 |

## T03 新增活動（12 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/activities` | POST | `/biz/activities` |  | 营销活动 | 否 |
| POST | `/biz/activity-conflicts` | POST | `/biz/activity-conflicts` |  | 营销活动 | 否 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T04 新增優惠券（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/coupons` | POST | `/biz/coupons` |  | 营销活动 | 否 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T05 活動類型與常用活動（10 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T06 自訂活動類型（10 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T07 推送活動（12 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/member-reach/schedule` | POST | `/biz/member-reach/schedule` |  | 预约与排班 | 否 |
| POST | `/biz/member-reach/send` | POST | `/biz/member-reach/send` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T08 券核銷紀錄（10 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupon/usage/list` | GET | `/biz/coupon/usage/list` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T09 團購取貨（13 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/orders` | GET | `/biz/pickup/orders` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/pickup/verify` | POST | `/biz/pickup/verify` |  | 履约与物流 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T10 活動成效（10 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/activity/effect` | GET | `/biz/activity/effect（建议）` |  | 营销活动 | 后端缺 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T11 核銷兌換券（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/coupon-redeem` | GET | `/biz/coupon-redeem（建议）` |  | 营销活动 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/coupon-redeem` | POST | `/biz/coupon-redeem` |  | 营销活动 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T12 推送紀錄（6 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-reach/task` | GET | `/biz/member-reach/task` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T13 推送詳情（10 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-reach/task/detail` | GET | `/biz/member-reach/task/detail（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-reach/task/cancel` | POST | `/biz/member-reach/task/cancel（建议）` |  | 会员 | 后端缺 |
| POST | `/biz/member-segments` | POST | `/biz/member-segments` |  | 会员 | 否 |
| POST | `/biz/members/tags/batch` | POST | `/biz/members/tags/batch` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T14 次卡（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/times-card/get` | GET | `/biz/times-card/get` |  | 其他 | 否 |
| GET | `/biz/times-card/list` | GET | `/biz/times-card/list` |  | 其他 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T15 次卡詳情（13 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/times-card/get` | GET | `/biz/times-card/get` |  | 其他 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/times-card/status/update` | POST | `/biz/times-card/status/update` |  | 其他 | 否 |

## T16 新增與修改次卡（14 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/times-card/get` | GET | `/biz/times-card/get` |  | 其他 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/times-card/create` | POST | `/biz/times-card/create` |  | 其他 | 否 |
| POST | `/biz/times-card/update` | POST | `/biz/times-card/update` |  | 其他 | 否 |

## T17 自動發券（10 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/auto-coupon/list` | GET | `/biz/auto-coupon/list` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T18 設定自動發券（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/auto-coupon/list` | GET | `/biz/auto-coupon/list` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/auto-coupon/update` | POST | `/biz/auto-coupon/update` |  | 营销活动 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## U01 員工與權限（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |

## U02 員工詳情（10 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| POST | `/biz/staff/contact` | POST | `/biz/staff/contact` |  | 员工与角色 | 否 |
| POST | `/biz/staff/login` | POST | `/biz/staff/login` |  | 员工与角色 | 否 |
| POST | `/biz/staff/status` | POST | `/biz/staff/status` |  | 员工与角色 | 否 |
| POST | `/biz/staff/store` | POST | `/biz/staff/store` |  | 员工与角色 | 否 |
| POST | `/biz/staff/temp-password` | POST | `/biz/staff/temp-password` |  | 员工与角色 | 否 |

## U03 新增員工（10 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| POST | `/biz/staff` | POST | `/biz/staff` |  | 员工与角色 | 否 |
| POST | `/biz/staff/next-employee-code` | POST | `/biz/staff/next-employee-code` |  | 员工与角色 | 否 |
| POST | `/biz/staff/store` | POST | `/biz/staff/store` |  | 员工与角色 | 否 |

## U04 角色與權限（8 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| POST | `/biz/role` | POST | `/biz/role` |  | 员工与角色 | 否 |
| POST | `/biz/roles` | POST | `/biz/roles` |  | 员工与角色 | 否 |

## U05 角色權限設定（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| POST | `/biz/role` | POST | `/biz/role` |  | 员工与角色 | 否 |
| POST | `/biz/role/delete` | POST | `/biz/role/delete` |  | 员工与角色 | 否 |
| POST | `/biz/roles` | POST | `/biz/roles` |  | 员工与角色 | 否 |

## U06 授權與操作紀錄（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/staff/logs` | GET | `/biz/staff/logs` |  | 员工与角色 | 否 |

## U07 打卡與排班（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## U08 員工申請（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## V01 會員列表（12 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/members/stats` | GET | `/biz/members/stats` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-code/resolve` | POST | `/biz/member-code/resolve` |  | 会员 | 否 |
| POST | `/biz/members/tags/batch` | POST | `/biz/members/tags/batch` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V02 會員詳情（14 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/stored-value/account/get` | GET | `/biz/stored-value/account/get` |  | 储值 | 否 |
| GET | `/biz/stored-value/plan/list` | GET | `/biz/stored-value/plan/list` |  | 储值 | 否 |
| POST | `/biz/coupon/issue` | POST | `/biz/coupon/issue（建议）` |  | 营销活动 | 后端缺 |
| POST | `/biz/member/birthday/update` | POST | `/biz/member/birthday/update` |  | 会员 | 否 |
| POST | `/biz/member/update` | POST | `/biz/member/update（建议）` |  | 会员 | 后端缺 |
| POST | `/biz/members/tags` | POST | `/biz/members/tags` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V03 新增會員（9 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/members` | POST | `/biz/members` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V04 積分明細（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V05 標籤管理（11 个接口，6 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-tag/usage` | GET | `/biz/member-tag/usage（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-tag/merge` | POST | `/biz/member-tag/merge（建议）` |  | 会员 | 后端缺 |
| POST | `/biz/member-tags` | POST | `/biz/member-tags` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/member-tag` | PUT | `/biz/member-tag（建议）` |  | 会员 | 后端缺 |

## V06 會員消費紀錄（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member/order/list` | GET | `/biz/member/order/list` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V07 儲值紀錄（10 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/stored-value/account/get` | GET | `/biz/stored-value/account/get` |  | 储值 | 否 |
| GET | `/biz/stored-value/recharge/get` | GET | `/biz/stored-value/recharge/get` |  | 储值 | 否 |
| GET | `/biz/stored-value/recharge/list` | GET | `/biz/stored-value/recharge/list` |  | 储值 | 否 |
| GET | `/biz/stored-value/record/list` | GET | `/biz/stored-value/record/list` |  | 储值 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V08 等級與積分規則（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V09 儲值加值（13 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/stored-value/account/get` | GET | `/biz/stored-value/account/get` |  | 储值 | 否 |
| GET | `/biz/stored-value/plan/list` | GET | `/biz/stored-value/plan/list` |  | 储值 | 否 |
| GET | `/biz/stored-value/recharge/get` | GET | `/biz/stored-value/recharge/get` |  | 储值 | 否 |
| GET | `/biz/stored-value/recharge/list` | GET | `/biz/stored-value/recharge/list` |  | 储值 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/stored-value/recharge/cancel` | POST | `/biz/stored-value/recharge/cancel` |  | 储值 | 否 |
| POST | `/biz/stored-value/recharge/create` | POST | `/biz/stored-value/recharge/create` |  | 储值 | 否 |
| POST | `/biz/stored-value/recharge/receive` | POST | `/biz/stored-value/recharge/receive` |  | 储值 | 否 |

## V10 人群（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V11 新增人群（9 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-segments` | POST | `/biz/member-segments` |  | 会员 | 否 |
| POST | `/biz/member-segments/preview` | POST | `/biz/member-segments/preview` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V12 人群詳情（12 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-segment` | GET | `/biz/member-segment（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-segment/remove` | POST | `/biz/member-segment/remove（建议）` |  | 会员 | 后端缺 |
| POST | `/biz/member-segments` | POST | `/biz/member-segments` |  | 会员 | 否 |
| POST | `/biz/members/tags/batch` | POST | `/biz/members/tags/batch` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V13 會員設定（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-settings` | GET | `/biz/member-settings` |  | 会员 | 否 |
| GET | `/biz/members/stats` | GET | `/biz/members/stats` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-settings/update` | POST | `/biz/member-settings/update` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V14 會員等級規則（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-grade/get` | GET | `/biz/member-grade/get` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/member-grade/publish` | POST | `/biz/member-grade/publish` |  | 会员 | 否 |
| POST | `/biz/member-grade/stop` | POST | `/biz/member-grade/stop` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V15 儲值方案（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/stored-value/plan/list` | GET | `/biz/stored-value/plan/list` |  | 储值 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/stored-value/plan/create` | POST | `/biz/stored-value/plan/create` |  | 储值 | 否 |
| POST | `/biz/stored-value/plan/status/update` | POST | `/biz/stored-value/plan/status/update` |  | 储值 | 否 |

## V16 儲值單（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/stored-value/recharge/get` | GET | `/biz/stored-value/recharge/get` |  | 储值 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/stored-value/recharge/reverse` | POST | `/biz/stored-value/recharge/reverse` |  | 储值 | 否 |

## V17 會員的次卡（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member/coupon/list` | GET | `/biz/member/coupon/list` |  | 营销活动 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## W00 商品（33 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/invoice-applications` | GET | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | GET | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/message` | GET | `/biz/message` |  | 消息通知 | 否 |
| GET | `/biz/message/unread-count` | GET | `/biz/message/unread-count` |  | 消息通知 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## W01 商品管理（15 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/sale-restriction/list` | GET | `/biz/sale-restriction/list` |  | 其他 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/goods/store-price` | POST | `/biz/goods/store-price（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/submit` | POST | `/biz/goods/submit（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/toggle` | POST | `/biz/goods/toggle（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## W02 編輯商品（25 个接口，9 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/detail` | GET | `/biz/goods/detail（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/goods/draft` | GET | `/biz/goods/draft（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/goods/skus/pricing-policy` | GET | `/biz/goods/skus/pricing-policy（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/sale-restriction/list` | GET | `/biz/sale-restriction/list` |  | 其他 | 否 |
| GET | `/biz/spu-std` | GET | `/biz/spu-std` |  | 规格与类目 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/goods/save` | POST | `/biz/goods/save` |  | 商品 | 否 |
| POST | `/biz/goods/store-price` | POST | `/biz/goods/store-price（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/submit` | POST | `/biz/goods/submit（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/toggle` | POST | `/biz/goods/toggle（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/sale-restriction/limit/cancel` | POST | `/biz/sale-restriction/limit/cancel` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/limit/update` | POST | `/biz/sale-restriction/limit/update` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/pause/cancel` | POST | `/biz/sale-restriction/pause/cancel` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/pause/update` | POST | `/biz/sale-restriction/pause/update` |  | 其他 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/goods/skus/pricing-policy` | PUT | `/biz/goods/skus/pricing-policy（建议）` |  | 商品 | 后端缺 |

## W03 新增商品（25 个接口，9 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/detail` | GET | `/biz/goods/detail（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/goods/draft` | GET | `/biz/goods/draft（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/goods/skus/pricing-policy` | GET | `/biz/goods/skus/pricing-policy（建议）` |  | 商品 | 后端缺 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/sale-restriction/list` | GET | `/biz/sale-restriction/list` |  | 其他 | 否 |
| GET | `/biz/spu-std` | GET | `/biz/spu-std` |  | 规格与类目 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/goods/save` | POST | `/biz/goods/save` |  | 商品 | 否 |
| POST | `/biz/goods/store-price` | POST | `/biz/goods/store-price（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/submit` | POST | `/biz/goods/submit（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/toggle` | POST | `/biz/goods/toggle（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/sale-restriction/limit/cancel` | POST | `/biz/sale-restriction/limit/cancel` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/limit/update` | POST | `/biz/sale-restriction/limit/update` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/pause/cancel` | POST | `/biz/sale-restriction/pause/cancel` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/pause/update` | POST | `/biz/sale-restriction/pause/update` |  | 其他 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/goods/skus/pricing-policy` | PUT | `/biz/goods/skus/pricing-policy（建议）` |  | 商品 | 后端缺 |

## W05 價籤列印（11 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## W06 商品分類（13 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/category/tree` | GET | `/biz/category/tree` |  | 规格与类目 | 否 |
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/store/categories` | POST | `/biz/store/categories` |  | 规格与类目 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## W07 規格管理（15 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| POST | `/biz/my-spec-dim/archive` | POST | `/biz/my-spec-dim/archive（建议）` |  | 规格与类目 | 后端缺 |
| POST | `/biz/my-spec-dim/rename` | POST | `/biz/my-spec-dim/rename（建议）` |  | 规格与类目 | 后端缺 |
| POST | `/biz/spec-dims` | POST | `/biz/spec-dims` |  | 规格与类目 | 否 |
| POST | `/biz/spec-values` | POST | `/biz/spec-values` |  | 规格与类目 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## W09 停售與限量（8 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/sale-restriction/list` | GET | `/biz/sale-restriction/list` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/limit/cancel` | POST | `/biz/sale-restriction/limit/cancel` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/limit/update` | POST | `/biz/sale-restriction/limit/update` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/pause/cancel` | POST | `/biz/sale-restriction/pause/cancel` |  | 其他 | 否 |
| POST | `/biz/sale-restriction/pause/update` | POST | `/biz/sale-restriction/pause/update` |  | 其他 | 否 |

## WalletQrRoute （路由，未標頁面編號）（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Y01 門店管理（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## Y02 門店詳情（9 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/feature-matrix` | GET | `/biz/business-type/feature-matrix（建议）` |  | 其他 | 后端缺 |
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entity/relink-check` | GET | `/biz/store/entity/relink-check` |  | 主体 | 否 |
| GET | `/biz/store/plan-status` | GET | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |

## Y03 新增門店（9 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-types` | GET | `/biz/business-types` |  | 规格与类目 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/merchant/store-opening` | GET | `/biz/merchant/store-opening` |  | 门店 | 否 |
| GET | `/biz/merchant/store-setup` | GET | `/biz/merchant/store-setup` |  | 门店 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/merchant/store-openings` | POST | `/biz/merchant/store-openings` |  | 门店 | 否 |

## Y04 門店進件（24 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/entity/command` | GET | `/biz/entity/command` |  | 主体 | 否 |
| GET | `/biz/entity/create-result` | GET | `/biz/entity/create-result` |  | 主体 | 否 |
| GET | `/biz/entity/onboarding-status` | GET | `/biz/entity/onboarding-status` |  | 主体 | 否 |
| GET | `/biz/entity/profile-draft` | GET | `/biz/entity/profile-draft` |  | 主体 | 否 |
| GET | `/biz/entity/profile-template` | GET | `/biz/entity/profile-template` |  | 主体 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pay/v2/channel-catalog` | GET | `/biz/pay/v2/channel-catalog` |  | 收款支付 | 否 |
| GET | `/biz/pay/v2/onboarding/draft` | GET | `/biz/pay/v2/onboarding/draft（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pay/v2/onboarding/draft/command` | GET | `/biz/pay/v2/onboarding/draft/command（建议）` |  | 收款支付 | 后端缺 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/photos` | GET | `/biz/store/photos` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/entities` | POST | `/biz/entities` |  | 主体 | 否 |
| POST | `/biz/entity/files` | POST | `/biz/entity/files` |  | 主体 | 否 |
| POST | `/biz/entity/profile-draft` | POST | `/biz/entity/profile-draft` |  | 主体 | 否 |
| POST | `/biz/entity/review-submissions` | POST | `/biz/entity/review-submissions` |  | 评价与客服 | 否 |
| POST | `/biz/entity/revisions` | POST | `/biz/entity/revisions` |  | 主体 | 否 |
| POST | `/biz/pay/v2/onboarding/draft` | POST | `/biz/pay/v2/onboarding/draft（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/pay/v2/onboarding/draft/confirm` | POST | `/biz/pay/v2/onboarding/draft/confirm（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store/photos` | POST | `/biz/store/photos` |  | 门店 | 否 |

## Y05 進件進度（9 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entity/onboarding-status` | GET | `/biz/entity/onboarding-status` |  | 主体 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/entity/onboarding-status` | POST | `/biz/entity/onboarding-status` |  | 主体 | 否 |
| POST | `/biz/merchant/payment/refresh` | POST | `/biz/merchant/payment/refresh（建议）` |  | 收款支付 | 后端缺 |

## Y06 收款主體與渠道（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## Y08 開通後設定（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |

## Y09 營業主體（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/entity/profile-draft` | GET | `/biz/entity/profile-draft` |  | 主体 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Y10 主體詳情（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/entity/profile-draft` | GET | `/biz/entity/profile-draft` |  | 主体 | 否 |
| GET | `/biz/entity/profile-template` | GET | `/biz/entity/profile-template` |  | 主体 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Y11 新增主體（13 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/entity/command` | GET | `/biz/entity/command` |  | 主体 | 否 |
| GET | `/biz/entity/create-result` | GET | `/biz/entity/create-result` |  | 主体 | 否 |
| GET | `/biz/entity/profile-draft` | GET | `/biz/entity/profile-draft` |  | 主体 | 否 |
| GET | `/biz/entity/profile-template` | GET | `/biz/entity/profile-template` |  | 主体 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pay/v2/channel-catalog` | GET | `/biz/pay/v2/channel-catalog` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/photos` | GET | `/biz/store/photos` |  | 门店 | 否 |
| POST | `/biz/entities` | POST | `/biz/entities` |  | 主体 | 否 |
| POST | `/biz/entity/files` | POST | `/biz/entity/files` |  | 主体 | 否 |
| POST | `/biz/entity/profile-draft` | POST | `/biz/entity/profile-draft` |  | 主体 | 否 |

## Y12 門店立牌（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/qr-code` | GET | `/biz/payment/qr-code` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| POST | `/biz/payment/qr-code` | POST | `/biz/payment/qr-code` |  | 收款支付 | 否 |
| PUT | `/biz/payment/qr-code/disabled` | PUT | `/biz/payment/qr-code/disabled` |  | 收款支付 | 否 |

## Y13 收款方式（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/store-method` | GET | `/biz/payment/store-method` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| PUT | `/biz/payment/store-method` | PUT | `/biz/payment/store-method` |  | 收款支付 | 否 |

## Y14 門店設定（12 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/ticket/list` | GET | `/biz/print/ticket/list` |  | 打印与设备 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store` | GET | `/biz/store` |  | 门店 | 否 |
| GET | `/biz/store/list` | GET | `/biz/store/list` |  | 门店 | 否 |
| GET | `/biz/store/settings` | GET | `/biz/store/settings` |  | 门店 | 否 |
| POST | `/biz/print/ticket/print` | POST | `/biz/print/ticket/print` |  | 打印与设备 | 否 |
| POST | `/biz/print/ticket/reprint` | POST | `/biz/print/ticket/reprint` |  | 打印与设备 | 否 |
| POST | `/biz/store/rename` | POST | `/biz/store/rename` |  | 门店 | 否 |
| POST | `/biz/store/settings/public-phone` | POST | `/biz/store/settings/public-phone` |  | 门店 | 否 |
| POST | `/biz/store/slug` | POST | `/biz/store/slug` |  | 门店 | 否 |

## Z01 連鎖總覽（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Z02 門店概況（23 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/devices/current/store` | POST | `/biz/devices/current/store` |  | 门店 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## Z03 總部下發（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Z04 下發詳情（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Z05 門店分組（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Z06 直營與加盟（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Z07 品牌會員（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Z09 下發進度（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Z11 加盟店詳情（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |

## Z13 區域與總部角色（3 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
