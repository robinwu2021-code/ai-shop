# pocket 页面 → 后端接口

> 由 `backend/scripts/gen-api-catalog.py` 生成，不要手改。页面与调用来自 pocket 仓库 `android/app/src/debug/assets/api-catalog.json`（静态调用关系推得，是上界）。规则见 [README](README.md)。

「要改」：是 = 新路径与 pocket 现调用不同，pocket 要换；是·后端已上线 = 后端已接新路径（旧路径留作别名），pocket 可以换了；否 = 不变；后端缺 = pocket 在调、后端没有。

## AccountEntitiesRoute （路由，未標頁面編號）（14 个接口）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/entities` | POST | `/biz/entities` |  | 主体 | 否 |
| POST | `/biz/entity/files` | POST | `/biz/entity/files` |  | 主体 | 否 |
| POST | `/biz/entity/profile-draft` | POST | `/biz/entity/profile-draft` |  | 主体 | 否 |
| POST | `/biz/entity/review-submissions` | POST | `/biz/entity/review-submissions` |  | 评价与客服 | 否 |

## B01 預約（12 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B02 服務中（16 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/plans` | GET | `/biz/business-type/plans（建议）` |  | 套餐与计划 | 后端缺 |
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B03 服務單詳情（16 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/plans` | GET | `/biz/business-type/plans（建议）` |  | 套餐与计划 | 后端缺 |
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B04 簽到（19 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/cancellations` | POST | `/biz/x/beauty/appointment/cancellations` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/changes` | POST | `/biz/x/beauty/appointment/changes` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/changes/previews` | POST | `/biz/x/beauty/appointment/changes/previews` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/no-shows` | POST | `/biz/x/beauty/appointment/no-shows` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/work-orders` | POST | `/biz/x/beauty/appointment/work-orders` |  | 美业 | 否 |
| POST | `/biz/x/beauty/arrivals` | POST | `/biz/x/beauty/arrivals` |  | 美业 | 否 |
| POST | `/biz/x/beauty/availability/queries` | POST | `/biz/x/beauty/availability/queries` |  | 美业 | 否 |

## B05 結帳（18 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/service-orders/counter-quote/acceptances` | POST | `/biz/service-orders/counter-quote/acceptances（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/service-orders/counter-quote/orders` | POST | `/biz/service-orders/counter-quote/orders（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/x/beauty/work-order/service-submissions` | POST | `/biz/x/beauty/work-order/service-submissions` |  | 美业 | 否 |

## B10 美業門店（12 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/store-policies` | GET | `/biz/x/beauty/store-policies` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B12 代客預約（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B13 服務項目（11 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B14 編輯服務項目（11 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B15 技師（13 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/personnel` | POST | `/biz/personnel` |  | 预约与排班 | 否 |
| POST | `/biz/personnel/status-changes` | POST | `/biz/personnel/status-changes` |  | 预约与排班 | 否 |

## B16 停約（11 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B18 業績與提成（12 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/reports/scheduling` | GET | `/biz/x/beauty/reports/scheduling` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B20 療程卡（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B21 顧客檔案（5 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B22 線上預約設定（13 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/store-policies` | GET | `/biz/x/beauty/store-policies` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/x/beauty/store-policies/versions` | POST | `/biz/x/beauty/store-policies/versions` |  | 美业 | 否 |

## B23 技師的今天（12 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## B24 現場開單（21 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/changes` | POST | `/biz/x/beauty/appointment/changes` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/changes/previews` | POST | `/biz/x/beauty/appointment/changes/previews` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointment/work-orders` | POST | `/biz/x/beauty/appointment/work-orders` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointments` | POST | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointments/previews` | POST | `/biz/x/beauty/appointments/previews` |  | 美业 | 否 |
| POST | `/biz/x/beauty/arrivals` | POST | `/biz/x/beauty/arrivals` |  | 美业 | 否 |
| POST | `/biz/x/beauty/availability/queries` | POST | `/biz/x/beauty/availability/queries` |  | 美业 | 否 |
| POST | `/biz/x/beauty/guest-registrations` | POST | `/biz/x/beauty/guest-registrations` |  | 美业 | 否 |
| POST | `/biz/x/beauty/walk-ins` | POST | `/biz/x/beauty/walk-ins` |  | 美业 | 否 |

## B25 顧客（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## C02 整單優惠（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## C07 查價與庫存（38 个接口，21 处要动）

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
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## CardRefundRoute （路由，未標頁面編號）（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## E02 點鈔對帳（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## E04 刷卡批次（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## E05 日結（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## F01 點餐（29 个接口，25 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/policy` | GET | `/biz/x/food/store/policy` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/reservations/:reservationNo:arrive` | POST | `/biz/x/food/reservation/arrive` | reservationNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/reservations/:reservationNo:no-show` | POST | `/biz/x/food/reservation/no-show` | reservationNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/stores/:storeNo/checks` | POST | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |

## F02 桌台點餐（35 个接口，30 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo` | GET | `/biz/x/food/batch` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store-order/cancel` | POST | `/biz/store-order/cancel（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/batches/:batchNo/business-returns` | POST | `/biz/x/food/batch/business-returns` | batchNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/business-returns/:returnNo:approve` | POST | `/biz/x/food/business-return/approve` | returnNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/checks/:checkNo:clear` | POST | `/biz/x/food/check/clear/update` | checkNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/checks/:checkNo:transfer` | POST | `/biz/x/food/check/transfer/update` | checkNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/checks/checkout` | POST | `/biz/x/food/checks/checkout` |  | 餐饮 | 否 |
| POST | `/biz/x/food/returns/:returnNo/kitchen` | POST | `/biz/x/food/return/kitchen` | returnNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/tasks/:taskNo::verb` | POST | `/biz/x/food/tasks/:taskNo::verb（建议）` |  | 餐饮 | 后端缺 |
| PUT | `/biz/x/food/checks/:checkNo/seats` | POST | `/biz/x/food/check/seats` | checkNo | 餐饮 | 是·后端已上线 |

## F04 點菜（33 个接口，28 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store-order/cancel` | POST | `/biz/store-order/cancel（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/carts/:cartNo:archive` | POST | `/biz/x/food/cart/archive/update` | cartNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/checks/checkout` | POST | `/biz/x/food/checks/checkout` |  | 餐饮 | 否 |
| POST | `/biz/x/food/quotes/:quoteNo:confirm` | POST | `/biz/x/food/quote/confirm` | quoteNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/stores/:storeNo/batches` | POST | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/stores/:storeNo/carts` | POST | `/biz/x/food/store/carts` | storeNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/stores/:storeNo/quotes` | POST | `/biz/x/food/store/quotes` | storeNo | 餐饮 | 是·后端已上线 |
| PUT | `/biz/x/food/carts/:cartNo/lines/:sourceLineRef` | POST | `/biz/x/food/cart/line/update` | cartNo、sourceLineRef | 餐饮 | 是·后端已上线 |

## F07 外送單（30 个接口，26 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/commerce/operations/:operationNo` | GET | `/biz/x/commerce/operation` | operationNo | 渠道对接 | 是·后端已上线 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/commerce/orders/:channelOrderNo:accept` | POST | `/biz/x/commerce/order/accept` | channelOrderNo | 渠道对接 | 是·后端已上线 |
| POST | `/biz/x/commerce/orders/:channelOrderNo:reject` | POST | `/biz/x/commerce/order/reject` | channelOrderNo | 渠道对接 | 是·后端已上线 |
| POST | `/biz/x/food/batches/:batchNo:handover` | POST | `/biz/x/food/batch/handover/update` | batchNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/tasks/:taskNo::verb` | POST | `/biz/x/food/tasks/:taskNo::verb（建议）` |  | 餐饮 | 后端缺 |

## F10 餐飲門店（25 个接口，21 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## F11 菜單（25 个接口，21 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## F12 編輯菜品（26 个接口，22 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/stores/:storeNo/sales-restrictions` | POST | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |

## F13 沽清（26 个接口，22 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/stores/:storeNo/sales-restrictions` | POST | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |

## F14 桌台設定（26 个接口，22 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/stores/:storeNo/tables` | POST | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |

## F15 出品看板（26 个接口，22 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/tasks/:taskNo::verb` | POST | `/biz/x/food/tasks/:taskNo::verb（建议）` |  | 餐饮 | 后端缺 |

## F16 外送平台（25 个接口，21 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## F17 預訂（27 个接口，23 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/reservations/:reservationNo:arrive` | POST | `/biz/x/food/reservation/arrive` | reservationNo | 餐饮 | 是·后端已上线 |
| POST | `/biz/x/food/reservations/:reservationNo:no-show` | POST | `/biz/x/food/reservation/no-show` | reservationNo | 餐饮 | 是·后端已上线 |

## F18 新增預訂（26 个接口，22 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/stores/:storeNo/reservations` | POST | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |

## F19 分開付（26 个接口，21 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/checks/checkout` | POST | `/biz/x/food/checks/checkout` |  | 餐饮 | 否 |

## F20 掃碼點餐（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## H00a 啟動與版本檢查（9 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/features` | GET | `/biz/store/features（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/common/app/version` | GET | `/common/app/version` |  | 系统 | 否 |

## H01 員工登入（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## H01b 輸入員工編號（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## H01c 帳號登入（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/auth/identities` | POST | `/biz/auth/identities` |  | 登录与身分 | 否 |
| POST | `/biz/auth/identities/enter` | POST | `/biz/auth/identities/enter` |  | 登录与身分 | 否 |

## H01e 忘記密碼（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/auth/password/reset` | POST | `/biz/auth/password/reset` |  | 登录与身分 | 否 |
| POST | `/biz/auth/password/reset/otp` | POST | `/biz/auth/password/reset/otp` |  | 登录与身分 | 否 |

## H01f 選擇門店（8 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/features` | GET | `/biz/store/features（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## H01g 滑塊驗證（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/auth/captcha/challenge` | POST | `/biz/auth/captcha/challenge` |  | 登录与身分 | 否 |
| POST | `/biz/auth/captcha/verify` | POST | `/biz/auth/captcha/verify` |  | 登录与身分 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |

## H02 輸入 PIN（9 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/features` | GET | `/biz/store/features（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/auth/pos-pin/verify` | POST | `/biz/auth/pos-pin/verify` |  | 登录与身分 | 否 |

## H02c 驗證身分（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## H02d 設定新 PIN（9 个接口，1 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## H03 開班（8 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/features` | GET | `/biz/store/features（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## H04 門店（29 个接口，4 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## H04p 純收款門店（29 个接口，4 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## H05 收銀・掃碼（47 个接口，22 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/holds` | GET | `/biz/register/holds` |  | 其他 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/register/hold-claims` | POST | `/biz/register/hold-claims` |  | 其他 | 否 |
| POST | `/biz/register/hold-payments` | POST | `/biz/register/hold-payments` |  | 其他 | 否 |
| POST | `/biz/register/hold-releases` | POST | `/biz/register/hold-releases` |  | 其他 | 否 |
| POST | `/biz/register/holds` | POST | `/biz/register/holds` |  | 其他 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## H05b 收銀・快速收款（47 个接口，22 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/personnel` | GET | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/holds` | GET | `/biz/register/holds` |  | 其他 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/appointment` | GET | `/biz/x/beauty/appointment` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments` | GET | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service` | GET | `/biz/x/beauty/service` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | GET | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/bill` | GET | `/biz/x/beauty/work-order/bill` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| GET | `/biz/x/food/batches/:batchNo/custody-receipts` | GET | `/biz/x/food/batch/custody-receipts` | batchNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | GET | `/biz/x/food/check` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo/lines` | GET | `/biz/x/food/check/lines` | checkNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/reservations/:reservationNo` | GET | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/batches` | GET | `/biz/x/food/store/batches` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | GET | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/checks` | GET | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/kitchen/tasks` | GET | `/biz/x/food/store/kitchen/tasks` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | GET | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | GET | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/stations` | GET | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | GET | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `/biz/x/food/stores/:storeNo/tables` | GET | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是·后端已上线 |
| GET | `:c/orders/:channelOrderNo/lines` | GET | `/:c/order/lines（建议）` | channelOrderNo | 订单 | 后端缺 |
| GET | `:c/providers` | GET | `/:c/providers（建议）` |  | 其他 | 后端缺 |
| GET | `:c/providers/:providerNo/profiles` | GET | `/:c/provider/profiles（建议）` | providerNo | 其他 | 后端缺 |
| GET | `:c/stores/:storeNo/connections` | GET | `/:c/store/connections（建议）` | storeNo | 门店 | 后端缺 |
| GET | `:c/stores/:storeNo/orders` | GET | `/:c/store/orders（建议）` | storeNo | 订单 | 后端缺 |
| GET | `:c/stores/:storeNo/resource-mappings` | GET | `/:c/store/resource-mappings（建议）` | storeNo | 门店 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/register/hold-claims` | POST | `/biz/register/hold-claims` |  | 其他 | 否 |
| POST | `/biz/register/hold-payments` | POST | `/biz/register/hold-payments` |  | 其他 | 否 |
| POST | `/biz/register/hold-releases` | POST | `/biz/register/hold-releases` |  | 其他 | 否 |
| POST | `/biz/register/holds` | POST | `/biz/register/holds` |  | 其他 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## H06 選付款方式（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## H07 刷卡（17 个接口，5 处要动）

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
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/invoice/documents` | POST | `/biz/invoice/documents（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/print/export/download-grants` | POST | `/biz/print/export/download-grants（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## H08b 顯示收款碼（18 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/collect-status` | GET | `/biz/payment/collect-status` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/payment/collection` | POST | `/biz/payment/collection` |  | 收款支付 | 否 |
| POST | `/biz/payment/link/void` | POST | `/biz/payment/link/void（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store-orders/collections` | POST | `/biz/store-orders/collections` |  | 订单 | 否 |
| POST | `/biz/x/beauty/work-order/step-completions` | POST | `/biz/x/beauty/work-order/step-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-completions` | POST | `/biz/x/beauty/work-order/task-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-pauses` | POST | `/biz/x/beauty/work-order/task-pauses` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-starts` | POST | `/biz/x/beauty/work-order/task-starts` |  | 美业 | 否 |

## H08c 付款連結（9 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/payment/collection` | POST | `/biz/payment/collection` |  | 收款支付 | 否 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store-orders/collections` | POST | `/biz/store-orders/collections` |  | 订单 | 否 |

## H09 現金（16 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/payment/offline-records` | POST | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders` | POST | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## H10 收款結果（25 个接口，8 处要动）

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
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order` | GET | `/biz/x/beauty/work-order` |  | 美业 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/invoice-application/issuances` | POST | `/biz/invoice-application/issuances（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-applications` | POST | `/biz/invoice-applications` |  | 发票 | 否 |
| POST | `/biz/invoice/documents` | POST | `/biz/invoice/documents（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/provider-checks` | POST | `/biz/invoice/provider-checks（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoices` | POST | `/biz/invoices` |  | 发票 | 否 |
| POST | `/biz/print/export/download-grants` | POST | `/biz/print/export/download-grants（建议）` |  | 打印与设备 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/x/beauty/work-order/service-submissions` | POST | `/biz/x/beauty/work-order/service-submissions` |  | 美业 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## H11 訂單列表（22 个接口，9 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice` | GET | `/biz/invoice（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/summary` | GET | `/biz/order/summary` |  | 订单 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/stores/:store/mall/orders` | GET | `/biz/store/mall/orders` | storeNo | 订单 | 是·后端已上线 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/collection` | POST | `/biz/payment/collection` |  | 收款支付 | 否 |
| POST | `/biz/payment/link/void` | POST | `/biz/payment/link/void（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-payment/list` | POST | `/biz/store-order/terminal-payment/list（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## H12 訂單詳情（15 个接口，7 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice` | GET | `/biz/invoice（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/link/reissue` | POST | `/biz/payment/link/reissue（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/link/void` | POST | `/biz/payment/link/void（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-payment/list` | POST | `/biz/store-order/terminal-payment/list（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-orders/collections` | POST | `/biz/store-orders/collections` |  | 订单 | 否 |
| POST | `/biz/store-orders/refunds/get` | POST | `/biz/store-orders/refunds/get` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H12b 查詢交易狀態（9 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/order/query` | POST | `/biz/payment/order/query（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H13 退單・選商品（12 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/get` | POST | `/biz/store-orders/refunds/get` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H14 退款確認（12 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/get` | POST | `/biz/store-orders/refunds/get` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H15 店長授權（12 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/get` | POST | `/biz/store-orders/refunds/get` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## H16 退款結果（12 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/get` | POST | `/biz/store-orders/refunds/get` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## I01 發票設定（22 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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

## I02 發票紀錄（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoices` | GET | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/invoices/upload-backlog` | GET | `/biz/invoices/upload-backlog` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## I03 發票詳情（10 个接口，6 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice/documents` | GET | `/biz/invoice/documents（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/invoice/timeline` | GET | `/biz/invoice/timeline（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/print/export` | GET | `/biz/print/export（建议）` |  | 打印与设备 | 后端缺 |
| GET | `/biz/print/invoice/proof-history` | GET | `/biz/print/invoice/proof-history（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/invoice/documents` | POST | `/biz/invoice/documents（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/print/export/download-grants` | POST | `/biz/print/export/download-grants（建议）` |  | 打印与设备 | 后端缺 |

## I04 字軌管理（14 个接口）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/invoice-setup/provider-ranges` | POST | `/biz/invoice-setup/provider-ranges` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/ranges` | POST | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## I05 廠商帳號（17 个接口，1 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/invoice-channel-accounts/:no/verification` | POST | `/biz/invoice-channel-account/verification` | accountNo | 发票 | 是·后端已上线 |
| POST | `/biz/invoice-channel-routes/activations` | POST | `/biz/invoice-channel-routes/activations` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/provider-verification` | POST | `/biz/invoice-setup/provider-verification` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/profile` | PUT | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## I06 發票申請（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-applications` | GET | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/holds` | GET | `/biz/register/holds` |  | 其他 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## I07 發票申請詳情（12 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-application` | GET | `/biz/invoice-application（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/invoice-application/events` | GET | `/biz/invoice-application/events（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/invoice-application/revisions` | GET | `/biz/invoice-application/revisions（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/holds` | GET | `/biz/register/holds` |  | 其他 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/invoice-application/issuances` | POST | `/biz/invoice-application/issuances（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-application/revisions` | POST | `/biz/invoice-application/revisions（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-applications` | POST | `/biz/invoice-applications` |  | 发票 | 否 |

## I09 新增廠商帳號（20 个接口，1 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/invoice-channel-account/credentials` | POST | `/biz/invoice-channel-account/credentials（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice-channel-accounts` | POST | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| POST | `/biz/invoice-channel-requests` | POST | `/biz/invoice-channel-requests` |  | 发票 | 否 |
| POST | `/biz/invoice-channel-routes/activations` | POST | `/biz/invoice-channel-routes/activations` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/provider-ranges` | POST | `/biz/invoice-setup/provider-ranges` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/ranges` | POST | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/profile` | PUT | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## J01 庫存（13 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/inventory/safety-stock` | PUT | `/biz/inventory/safety-stock` |  | 库存 | 否 |

## J02 庫存調整（13 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/inventory/adjust` | POST | `/biz/inventory/adjust` |  | 库存 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J03 進貨收貨（40 个接口，14 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/work-order/step-completions` | POST | `/biz/x/beauty/work-order/step-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-completions` | POST | `/biz/x/beauty/work-order/task-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-pauses` | POST | `/biz/x/beauty/work-order/task-pauses` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-starts` | POST | `/biz/x/beauty/work-order/task-starts` |  | 美业 | 否 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J04 收貨（40 个接口，14 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/work-order/step-completions` | POST | `/biz/x/beauty/work-order/step-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-completions` | POST | `/biz/x/beauty/work-order/task-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-pauses` | POST | `/biz/x/beauty/work-order/task-pauses` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-starts` | POST | `/biz/x/beauty/work-order/task-starts` |  | 美业 | 否 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J05 盤點單（40 个接口，14 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/work-order/step-completions` | POST | `/biz/x/beauty/work-order/step-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-completions` | POST | `/biz/x/beauty/work-order/task-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-pauses` | POST | `/biz/x/beauty/work-order/task-pauses` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-starts` | POST | `/biz/x/beauty/work-order/task-starts` |  | 美业 | 否 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J06 效期管理（12 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J07 調撥（40 个接口，14 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/work-order/step-completions` | POST | `/biz/x/beauty/work-order/step-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-completions` | POST | `/biz/x/beauty/work-order/task-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-pauses` | POST | `/biz/x/beauty/work-order/task-pauses` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-starts` | POST | `/biz/x/beauty/work-order/task-starts` |  | 美业 | 否 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J08 調撥單（40 个接口，14 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/work-order/step-completions` | POST | `/biz/x/beauty/work-order/step-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-completions` | POST | `/biz/x/beauty/work-order/task-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-pauses` | POST | `/biz/x/beauty/work-order/task-pauses` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-starts` | POST | `/biz/x/beauty/work-order/task-starts` |  | 美业 | 否 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J09 退貨給供應商（40 个接口，14 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/beauty/work-order/step-completions` | POST | `/biz/x/beauty/work-order/step-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-completions` | POST | `/biz/x/beauty/work-order/task-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-pauses` | POST | `/biz/x/beauty/work-order/task-pauses` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-starts` | POST | `/biz/x/beauty/work-order/task-starts` |  | 美业 | 否 |
| PUT | `/biz/inventory/count/lines` | PUT | `/biz/inventory/count/lines（建议）` |  | 库存 | 后端缺 |

## J10 庫存同步設定（12 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J11 同步紀錄與對帳（12 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J12 庫存報表（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/inventory/report/monthly` | GET | `/biz/inventory/report/monthly` |  | 库存 | 否 |
| GET | `/biz/inventory/report/ranking` | GET | `/biz/inventory/report/ranking` |  | 库存 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## J13 申請調貨（12 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## L01 方案（12 个接口，4 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## L02 比較方案（9 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## L03 平台商城（9 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/:store/mall/products` | GET | `/biz/store/mall/products` | storeNo | 商品 | 是·后端已上线 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## L04 商品詳情（8 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/:store/mall/products` | GET | `/biz/store/mall/products` | storeNo | 商品 | 是·后端已上线 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## L05 確認訂單（13 个接口，9 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/mall/order` | GET | `/biz/store/mall/order（建议）` |  | 订单 | 后端缺 |
| GET | `/biz/stores/:store/mall/orders` | GET | `/biz/store/mall/orders` | storeNo | 订单 | 是·后端已上线 |
| GET | `/biz/stores/:store/mall/products` | GET | `/biz/store/mall/products` | storeNo | 商品 | 是·后端已上线 |
| GET | `/biz/stores/:store/subscription` | GET | `/biz/store/subscription` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/mall/offline/order/instructions` | POST | `/biz/store/mall/offline/order/instructions（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/mall/offline/quotes` | POST | `/biz/store/mall/offline/quotes（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/mall/orders` | POST | `/biz/store/mall/orders（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/stores/:store/mall/offline/upgrade-quotes` | POST | `/biz/store/mall/offline/upgrade-quotes` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/stores/:store/mall/quotes` | POST | `/biz/store/mall/quotes` | storeNo | 订单 | 是·后端已上线 |

## L06 採購訂單（8 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/:store/mall/orders` | GET | `/biz/store/mall/orders` | storeNo | 订单 | 是·后端已上线 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## L07 採購訂單詳情（17 个接口，9 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/feature-matrix` | GET | `/biz/business-type/feature-matrix（建议）` |  | 其他 | 后端缺 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/plan-status` | GET | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/store/subscription` | GET | `/biz/store/subscription（建议）` |  | 门店 | 后端缺 |
| GET | `/biz/stores/:store/mall/:prefix/claims` | GET | `/biz/store/mall/claims（建议）` | store、prefix | 门店 | 后端缺 |
| GET | `/biz/stores/:store/mall/:prefix/instructions` | GET | `/biz/store/mall/instructions（建议）` | store、prefix | 门店 | 后端缺 |
| GET | `/biz/stores/:store/mall/orders/:no` | GET | `/biz/store/mall/order` | storeNo、orderNo | 订单 | 是·后端已上线 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/stores/:store/mall/:prefix/claims` | POST | `/biz/store/mall/claims（建议）` | store、prefix | 门店 | 后端缺 |
| POST | `/biz/stores/:store/mall/:prefix/evidence` | POST | `/biz/store/mall/evidence（建议）` | store、prefix | 门店 | 后端缺 |
| POST | `/biz/stores/:store/mall/:prefix/evidence/content` | POST | `/biz/store/mall/evidence/content（建议）` | store、prefix | 内容与媒体 | 后端缺 |
| POST | `/biz/stores/:store/mall/:prefix/instructions` | POST | `/biz/store/mall/instructions（建议）` | store、prefix | 门店 | 后端缺 |

## L08 用量（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## L09 平台點數（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## M03 通知（7 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/message` | GET | `/biz/message` |  | 消息通知 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/message/read` | POST | `/biz/message/read（建议）` |  | 消息通知 | 后端缺 |
| POST | `/biz/message/read-all` | POST | `/biz/message/read-all` |  | 消息通知 | 否 |

## M04 裝置管理（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## M08 離線資料（14 个接口）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## M12 員工 PIN（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/auth/pos-pin` | GET | `/biz/auth/pos-pin` |  | 登录与身分 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| PUT | `/biz/auth/pos-pin` | PUT | `/biz/auth/pos-pin` |  | 登录与身分 | 否 |
| PUT | `/biz/auth/pos-pin/policy` | PUT | `/biz/auth/pos-pin/policy` |  | 登录与身分 | 否 |

## M14 我的（14 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/delivery-completions` | POST | `/biz/order/delivery-completions` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/arrived` | POST | `/biz/pickup/arrived` |  | 履约与物流 | 否 |
| POST | `/biz/pickup/verify` | POST | `/biz/pickup/verify` |  | 履约与物流 | 否 |
| POST | `/biz/review/replies` | POST | `/biz/review/replies` |  | 评价与客服 | 否 |
| POST | `/biz/staff/password-target` | POST | `/biz/staff/password-target` |  | 员工与角色 | 否 |
| POST | `/biz/staff/temp-password` | POST | `/biz/staff/temp-password` |  | 员工与角色 | 否 |
| POST | `/biz/x/beauty/work-order/step-completions` | POST | `/biz/x/beauty/work-order/step-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-completions` | POST | `/biz/x/beauty/work-order/task-completions` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-pauses` | POST | `/biz/x/beauty/work-order/task-pauses` |  | 美业 | 否 |
| POST | `/biz/x/beauty/work-order/task-starts` | POST | `/biz/x/beauty/work-order/task-starts` |  | 美业 | 否 |

## O01 無單據退貨（18 个接口，4 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## O03 退款單（10 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | GET | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## O04 換貨（16 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/goods` | GET | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/inv-mode` | GET | `/biz/goods/inv-mode` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | GET | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | GET | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/register/products` | GET | `/biz/register/products` |  | 商品 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## O06 線上訂單（9 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order` | GET | `/biz/order` |  | 订单 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/order/summary` | GET | `/biz/order/summary` |  | 订单 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## O07 線上訂單詳情（11 个接口，6 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/:no/delivered` | POST | `/biz/order/delivered` | subOrderNo | 订单 | 是·后端已上线 |
| POST | `/biz/order/:no/prepare` | POST | `/biz/order/prepare` | subOrderNo | 订单 | 是·后端已上线 |
| POST | `/biz/order/:no/ship` | POST | `/biz/order/ship` | subOrderNo | 订单 | 是·后端已上线 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/pickup/verify` | POST | `/biz/pickup/verify` |  | 履约与物流 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## OpeningPlanRoute （路由，未標頁面編號）（6 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/business-type/plans` | GET | `/biz/business-type/plans（建议）` |  | 套餐与计划 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## P01 退款狀態查詢（10 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/offline-records` | GET | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/order/full` | POST | `/biz/order/full（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/payment/offline-record/refund` | POST | `/biz/payment/offline-record/refund（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/payment/order/get` | POST | `/biz/payment/order/get（建议）` |  | 收款支付 | 后端缺 |
| POST | `/biz/payment/refund` | POST | `/biz/payment/refund` |  | 售后退款 | 否 |
| POST | `/biz/store-orders/refunds/preview` | POST | `/biz/store-orders/refunds/preview` |  | 售后退款 | 否 |

## P02 分次付款（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## P05 補開票資料（6 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store-order/get` | POST | `/biz/store-order/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/invoice-data/update` | POST | `/biz/store-order/invoice-data/update（建议）` |  | 发票 | 后端缺 |

## P3TerminalRoute （路由，未標頁面編號）（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Q01 營業報表（15 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## Q03 退款與折扣（15 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## Q05 收款報表（15 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## R01 註冊（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/auth/email-otp/send` | POST | `/biz/auth/email-otp/send` |  | 登录与身分 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |
| POST | `/biz/auth/otp/send` | POST | `/biz/auth/otp/send` |  | 登录与身分 | 否 |

## R02 輸入驗證碼（9 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/auth/password` | GET | `/biz/auth/password` |  | 登录与身分 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/auth/email-otp/send` | POST | `/biz/auth/email-otp/send` |  | 登录与身分 | 否 |
| POST | `/biz/auth/login` | POST | `/biz/auth/login` |  | 登录与身分 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |
| POST | `/biz/auth/otp/send` | POST | `/biz/auth/otp/send` |  | 登录与身分 | 否 |

## R03 設定密碼（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |
| POST | `/biz/auth/password` | POST | `/biz/auth/password` |  | 登录与身分 | 否 |

## R04 註冊成功（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/auth/logout` | POST | `/biz/auth/logout` |  | 登录与身分 | 否 |

## S02 店長授權（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/auth/manager-grants` | POST | `/biz/auth/manager-grants` |  | 登录与身分 | 否 |

## SYS-BOOT 啟動：版本檢查與連線探測（1 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/common/app/version` | GET | `/common/app/version` |  | 系统 | 否 |

## SYS-OTHER 未歸屬（沒有頁面或系統資源追到）（32 个接口，14 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/auth/pos-pin/recovery/methods` | GET | `/biz/auth/pos-pin/recovery/methods` |  | 登录与身分 | 否 |
| GET | `/biz/context` | GET | `/biz/context` |  | 登录与身分 | 否 |
| GET | `/biz/invoice-setup/store-items` | GET | `/biz/invoice-setup/store-items` |  | 发票 | 否 |
| GET | `/biz/invoice/print-facts` | GET | `/biz/invoice/print-facts（建议）` |  | 发票 | 后端缺 |
| GET | `/biz/order/money-summary` | GET | `/biz/order/money-summary` |  | 订单 | 否 |
| GET | `/biz/payment/orders/summary` | GET | `/biz/payment/orders/summary` |  | 收款支付 | 否 |
| GET | `/biz/print/exports` | GET | `/biz/print/exports` |  | 打印与设备 | 否 |
| GET | `/biz/print/simulations` | GET | `/biz/print/simulations` |  | 打印与设备 | 否 |
| GET | `/biz/role-template/diff` | GET | `/biz/role-template/diff` |  | 员工与角色 | 否 |
| GET | `/biz/role-templates` | GET | `/biz/role-templates` |  | 员工与角色 | 否 |
| POST | `/biz/auth/manager-grants/offline` | POST | `/biz/auth/manager-grants/offline` |  | 登录与身分 | 否 |
| POST | `/biz/auth/pos-pin/recovery/challenge/verify` | POST | `/biz/auth/pos-pin/recovery/challenge/verify（建议）` |  | 登录与身分 | 后端缺 |
| POST | `/biz/auth/pos-pin/recovery/challenges` | POST | `/biz/auth/pos-pin/recovery/challenges` |  | 登录与身分 | 否 |
| POST | `/biz/invoice-setup/store-items` | POST | `/biz/invoice-setup/store-items` |  | 发票 | 否 |
| POST | `/biz/invoice/allowance/cancel` | POST | `/biz/invoice/allowance/cancel（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/allowances` | POST | `/biz/invoice/allowances（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/retransmissions` | POST | `/biz/invoice/retransmissions（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/revocation` | POST | `/biz/invoice/revocation（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoice/void` | POST | `/biz/invoice/void（建议）` |  | 发票 | 后端缺 |
| POST | `/biz/invoices/:no/reissue` | POST | `/biz/invoice/reissue` | invoiceNo | 发票 | 是·后端已上线 |
| POST | `/biz/payment/terminal-profile` | POST | `/biz/payment/terminal-profile` |  | 收款支付 | 否 |
| POST | `/biz/print/simulations` | POST | `/biz/print/simulations` |  | 打印与设备 | 否 |
| POST | `/biz/role-template/adopt` | POST | `/biz/role-template/adopt` |  | 员工与角色 | 否 |
| POST | `/biz/role-template/apply` | POST | `/biz/role-template/apply` |  | 员工与角色 | 否 |
| POST | `/biz/store-order/terminal-payment/cancel` | POST | `/biz/store-order/terminal-payment/cancel（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-payment/create` | POST | `/biz/store-order/terminal-payment/create（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-payment/get` | POST | `/biz/store-order/terminal-payment/get（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-payment/return` | POST | `/biz/store-order/terminal-payment/return（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store-order/terminal-refund/create` | POST | `/biz/store-order/terminal-refund/create（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/store-order/terminal-refund/get` | POST | `/biz/store-order/terminal-refund/get（建议）` |  | 售后退款 | 后端缺 |
| POST | `/biz/store/entity` | POST | `/biz/store/entity` |  | 主体 | 否 |
| PUT | `/biz/auth/pos-pin/recovery` | PUT | `/biz/auth/pos-pin/recovery` |  | 登录与身分 | 否 |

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

## SYS-ROSTER 員工清單與 PIN 資料刷新（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## SYS-SESSION 登入後的門店上下文與行業端頭（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## SYS-SNAPSHOT 離線快照下載（商品、會員、訂單、美業）（14 个接口）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## SYS-SYNC 背景補傳（離線單據、補開發票、沽清）（24 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | GET | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | GET | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | GET | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | GET | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | GET | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | GET | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/shift-cash` | GET | `/biz/payment/shift-cash` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/snapshots/beauty-products` | GET | `/biz/store/snapshots/beauty-products` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/beauty-services` | GET | `/biz/store/snapshots/beauty-services` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/dine-menu` | GET | `/biz/store/snapshots/dine-menu` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/members` | GET | `/biz/store/snapshots/members` |  | 会员 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/invoices` | POST | `/biz/invoices` |  | 发票 | 否 |
| POST | `/biz/members` | POST | `/biz/members` |  | 会员 | 否 |
| POST | `/biz/number/segment/allocate` | POST | `/biz/number/segment/allocate` |  | 其他 | 否 |
| POST | `/biz/payment/offline-records` | POST | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/store-orders/offline-import` | POST | `/biz/store-orders/offline-import` |  | 订单 | 否 |
| POST | `/biz/store-orders/refunds` | POST | `/biz/store-orders/refunds` |  | 售后退款 | 否 |
| POST | `/biz/store/offline-sale` | POST | `/biz/store/offline-sale（建议）` |  | 门店 | 后端缺 |
| POST | `/biz/x/food/stores/:storeNo/sales-restrictions` | POST | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是·后端已上线 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## T01 活動與優惠券（11 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/coupon/issue` | POST | `/biz/coupon/issue（建议）` |  | 营销活动 | 后端缺 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/activity/status` | PUT | `/biz/activity/status（建议）` |  | 营销活动 | 后端缺 |
| PUT | `/biz/coupon/status` | PUT | `/biz/coupon/status（建议）` |  | 营销活动 | 后端缺 |

## T03 新增活動（13 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/activities` | POST | `/biz/activities` |  | 营销活动 | 否 |
| POST | `/biz/activity-conflicts` | POST | `/biz/activity-conflicts` |  | 营销活动 | 否 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T04 新增優惠券（12 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/coupons` | POST | `/biz/coupons` |  | 营销活动 | 否 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T05 活動類型與常用活動（11 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T06 自訂活動類型（11 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/member-reach/plan` | POST | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/member-reach/send` | POST | `/biz/member-reach/send` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T08 券核銷紀錄（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T09 團購取貨（14 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/pickup/verify` | POST | `/biz/pickup/verify` |  | 履约与物流 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## T10 活動成效（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/activities` | GET | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## U01 員工與權限（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## U02 員工詳情（11 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/staff/contact` | POST | `/biz/staff/contact` |  | 员工与角色 | 否 |
| POST | `/biz/staff/login` | POST | `/biz/staff/login` |  | 员工与角色 | 否 |
| POST | `/biz/staff/status` | POST | `/biz/staff/status` |  | 员工与角色 | 否 |
| POST | `/biz/staff/store` | POST | `/biz/staff/store` |  | 员工与角色 | 否 |
| POST | `/biz/staff/temp-password` | POST | `/biz/staff/temp-password` |  | 员工与角色 | 否 |

## U03 新增員工（11 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/store/staff-roster` | GET | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/staff` | POST | `/biz/staff` |  | 员工与角色 | 否 |
| POST | `/biz/staff/next-employee-code` | POST | `/biz/staff/next-employee-code` |  | 员工与角色 | 否 |
| POST | `/biz/staff/store` | POST | `/biz/staff/store` |  | 员工与角色 | 否 |

## U04 角色與權限（9 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/role-perms` | GET | `/biz/role-perms` |  | 员工与角色 | 否 |
| GET | `/biz/roles` | GET | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/role` | POST | `/biz/role` |  | 员工与角色 | 否 |
| POST | `/biz/roles` | POST | `/biz/roles` |  | 员工与角色 | 否 |

## U05 角色權限設定（8 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/staff` | GET | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/role` | POST | `/biz/role` |  | 员工与角色 | 否 |
| POST | `/biz/role/delete` | POST | `/biz/role/delete` |  | 员工与角色 | 否 |
| POST | `/biz/roles` | POST | `/biz/roles` |  | 员工与角色 | 否 |

## U06 授權與操作紀錄（5 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/staff/logs` | GET | `/biz/staff/logs` |  | 员工与角色 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## U07 打卡與排班（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## U08 員工申請（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## V01 會員列表（10 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V02 會員詳情（11 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/coupons` | GET | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/coupon/issue` | POST | `/biz/coupon/issue（建议）` |  | 营销活动 | 后端缺 |
| POST | `/biz/members/tags` | POST | `/biz/members/tags` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V03 新增會員（10 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/members` | GET | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/members` | POST | `/biz/members` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V04 積分明細（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V05 標籤管理（11 个接口，5 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/member-tag/merge` | POST | `/biz/member-tag/merge（建议）` |  | 会员 | 后端缺 |
| POST | `/biz/member-tags` | POST | `/biz/member-tags` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/member-tag` | PUT | `/biz/member-tag（建议）` |  | 会员 | 后端缺 |

## V06 會員消費紀錄（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V07 儲值紀錄（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V08 等級與積分規則（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V09 儲值加值（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member` | GET | `/biz/member（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V10 人群（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V11 新增人群（10 个接口，2 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/member-segments` | POST | `/biz/member-segments` |  | 会员 | 否 |
| POST | `/biz/member-segments/preview` | POST | `/biz/member-segments/preview` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## V12 人群詳情（11 个接口，4 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/member-segment` | GET | `/biz/member-segment（建议）` |  | 会员 | 后端缺 |
| GET | `/biz/member-segments` | GET | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | GET | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/member-segment/remove` | POST | `/biz/member-segment/remove（建议）` |  | 会员 | 后端缺 |
| POST | `/biz/member-segments` | POST | `/biz/member-segments` |  | 会员 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## W00 商品（32 个接口，3 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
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
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/goods/store-price` | POST | `/biz/goods/store-price（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/submit` | POST | `/biz/goods/submit（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/goods/toggle` | POST | `/biz/goods/toggle（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## W02 編輯商品（19 个接口，7 处要动）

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
| GET | `/biz/spu-std` | GET | `/biz/spu-std` |  | 规格与类目 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/goods/save` | POST | `/biz/goods/save` |  | 商品 | 否 |
| POST | `/biz/goods/submit` | POST | `/biz/goods/submit（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/goods/skus/pricing-policy` | PUT | `/biz/goods/skus/pricing-policy（建议）` |  | 商品 | 后端缺 |

## W03 新增商品（19 个接口，7 处要动）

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
| GET | `/biz/spu-std` | GET | `/biz/spu-std` |  | 规格与类目 | 否 |
| GET | `/biz/store/categories` | GET | `/biz/store/categories` |  | 规格与类目 | 否 |
| GET | `/biz/store/entitlements` | GET | `/biz/store/entitlements（建议）` |  | 权益与卡 | 后端缺 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/goods/save` | POST | `/biz/goods/save` |  | 商品 | 否 |
| POST | `/biz/goods/submit` | POST | `/biz/goods/submit（建议）` |  | 商品 | 后端缺 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/goods/skus/pricing-policy` | PUT | `/biz/goods/skus/pricing-policy（建议）` |  | 商品 | 后端缺 |

## W05 價籤列印（12 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## W06 商品分類（14 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/categories` | POST | `/biz/store/categories` |  | 规格与类目 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## W07 規格管理（16 个接口，4 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/my-spec-dim/archive` | POST | `/biz/my-spec-dim/archive（建议）` |  | 规格与类目 | 后端缺 |
| POST | `/biz/my-spec-dim/rename` | POST | `/biz/my-spec-dim/rename（建议）` |  | 规格与类目 | 后端缺 |
| POST | `/biz/spec-dims` | POST | `/biz/spec-dims` |  | 规格与类目 | 否 |
| POST | `/biz/spec-values` | POST | `/biz/spec-values` |  | 规格与类目 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |

## WalletQrRoute （路由，未標頁面編號）（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Y01 門店管理（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Y02 門店詳情（10 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Y03 新增門店（10 个接口）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/merchant/store-openings` | POST | `/biz/merchant/store-openings` |  | 门店 | 否 |

## Y04 門店進件（25 个接口，4 处要动）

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
| GET | `/biz/pay/v2/onboardings/:no/draft` | GET | `/biz/pay/v2/onboarding/draft` | onboardingNo | 收款支付 | 是·后端已上线 |
| GET | `/biz/pay/v2/onboardings/:no/draft/commands/:request` | GET | `/biz/pay/v2/onboarding/draft/command` | onboardingNo、requestNo | 收款支付 | 是·后端已上线 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/store/photos` | GET | `/biz/store/photos` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/entities` | POST | `/biz/entities` |  | 主体 | 否 |
| POST | `/biz/entity/files` | POST | `/biz/entity/files` |  | 主体 | 否 |
| POST | `/biz/entity/profile-draft` | POST | `/biz/entity/profile-draft` |  | 主体 | 否 |
| POST | `/biz/entity/review-submissions` | POST | `/biz/entity/review-submissions` |  | 评价与客服 | 否 |
| POST | `/biz/entity/revisions` | POST | `/biz/entity/revisions` |  | 主体 | 否 |
| POST | `/biz/pay/v2/onboardings/:no/draft/confirm` | POST | `/biz/pay/v2/onboarding/draft/confirm` | onboardingNo | 收款支付 | 是·后端已上线 |
| POST | `/biz/store/photos` | POST | `/biz/store/photos` |  | 门店 | 否 |
| PUT | `/biz/pay/v2/onboardings/:no/draft` | POST | `/biz/pay/v2/onboarding/draft` | onboardingNo | 收款支付 | 是·后端已上线 |

## Y05 進件進度（10 个接口，1 处要动）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entity/onboarding-status` | GET | `/biz/entity/onboarding-status` |  | 主体 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/entity/onboarding-status` | POST | `/biz/entity/onboarding-status` |  | 主体 | 否 |
| POST | `/biz/merchant/payment/refresh` | POST | `/biz/merchant/payment/refresh（建议）` |  | 收款支付 | 后端缺 |

## Y06 收款主體與渠道（8 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Y08 開通後設定（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | GET | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store/context` | GET | `/biz/store/context` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | GET | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Y09 營業主體（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/entity/profile-draft` | GET | `/biz/entity/profile-draft` |  | 主体 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Y10 主體詳情（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/entities` | GET | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/entity/profile-draft` | GET | `/biz/entity/profile-draft` |  | 主体 | 否 |
| GET | `/biz/entity/profile-template` | GET | `/biz/entity/profile-template` |  | 主体 | 否 |
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Y11 新增主體（14 个接口）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/entities` | POST | `/biz/entities` |  | 主体 | 否 |
| POST | `/biz/entity/files` | POST | `/biz/entity/files` |  | 主体 | 否 |
| POST | `/biz/entity/profile-draft` | POST | `/biz/entity/profile-draft` |  | 主体 | 否 |

## Y12 門店立牌（7 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/qr-code` | GET | `/biz/payment/qr-code` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/payment/qr-code` | POST | `/biz/payment/qr-code` |  | 收款支付 | 否 |
| PUT | `/biz/payment/qr-code/disabled` | PUT | `/biz/payment/qr-code/disabled` |  | 收款支付 | 否 |

## Y13 收款方式（6 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/payment/store-method` | GET | `/biz/payment/store-method` |  | 收款支付 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| PUT | `/biz/payment/store-method` | PUT | `/biz/payment/store-method` |  | 收款支付 | 否 |

## Y14 門店設定（8 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/store` | GET | `/biz/store` |  | 门店 | 否 |
| GET | `/biz/store/list` | GET | `/biz/store/list` |  | 门店 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/store/rename` | POST | `/biz/store/rename` |  | 门店 | 否 |
| POST | `/biz/store/slug` | POST | `/biz/store/slug` |  | 门店 | 否 |

## Z01 連鎖總覽（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Z02 門店概況（24 个接口，2 处要动）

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
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
| POST | `/biz/devices/current/store` | POST | `/biz/devices/current/store` |  | 门店 | 否 |
| POST | `/biz/store/end-sessions` | POST | `/biz/store/end-sessions（建议）` |  | 门店 | 后端缺 |
| PUT | `/biz/invoice-setup/store-settings` | PUT | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## Z03 總部下發（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Z04 下發詳情（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Z05 門店分組（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Z06 直營與加盟（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Z07 品牌會員（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Z09 下發進度（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Z11 加盟店詳情（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |

## Z13 區域與總部角色（4 个接口）

| 方法 | pocket 现调用 | 新方法 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|---|
| GET | `/biz/order/delivery-tasks` | GET | `/biz/order/delivery-tasks` |  | 履约与物流 | 否 |
| GET | `/biz/pickup/picking` | GET | `/biz/pickup/picking` |  | 履约与物流 | 否 |
| GET | `/biz/review` | GET | `/biz/review` |  | 评价与客服 | 否 |
| GET | `/biz/x/beauty/work-order/my-tasks` | GET | `/biz/x/beauty/work-order/my-tasks` |  | 美业 | 否 |
