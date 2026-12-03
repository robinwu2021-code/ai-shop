# pocket 页面 → 后端接口

> 由 `backend/scripts/gen-api-catalog.py` 生成，不要手改。页面与调用来自 pocket 仓库 `android/app/src/debug/assets/api-catalog.json`（静态调用关系推得，是上界）。规则见 [README](README.md)。

「要改」：是 = 新路径与 pocket 现调用不同，pocket 要换；是·后端已上线 = 后端已接新路径（旧路径留作别名），pocket 可以换了；否 = 不变；后端缺 = pocket 在调、后端没有。

## B01 預約（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |

## B02 服務中（11 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/business-types/:typeCode/plans` | `/biz/business-type/plans` | typeCode | 规格与类目 | 是·后端已上线 |
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |

## B03 服務單詳情（11 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/business-types/:typeCode/plans` | `/biz/business-type/plans` | typeCode | 规格与类目 | 是·后端已上线 |
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |

## B04 簽到（12 个接口，7 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |
| POST | `/biz/x/beauty/appointments/:no/:action` | `/biz/x/beauty/appointment（建议）` | no、action | 美业 | 后端缺 |
| POST | `/biz/x/beauty/appointments/:no/changes` | `/biz/x/beauty/appointment/changes（建议）` | no | 美业 | 后端缺 |
| POST | `/biz/x/beauty/appointments/:no/changes/previews` | `/biz/x/beauty/appointment/changes/previews（建议）` | no | 美业 | 后端缺 |
| POST | `/biz/x/beauty/appointments/:no/work-orders` | `/biz/x/beauty/appointment/work-orders（建议）` | no | 美业 | 后端缺 |
| POST | `/biz/x/beauty/arrivals` | `/biz/x/beauty/arrivals` |  | 美业 | 否 |

## B05 結帳（14 个接口，8 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |
| GET | `/biz/x/beauty/work-orders/:no` | `/biz/x/beauty/work-order（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/work-orders/:no/bill` | `/biz/x/beauty/work-order/bill（建议）` | no | 美业 | 后端缺 |
| POST | `/biz/checkout/:op/offline-receipts` | `/biz/checkout/offline-receipts` | operationNo | 收款支付 | 是·后端已上线 |
| POST | `/biz/x/beauty/work-orders/:no/service-submissions` | `/biz/x/beauty/work-order/service-submissions（建议）` | no | 美业 | 后端缺 |

## B10 美業門店（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |
| GET | `/biz/x/beauty/store-policies` | `/biz/x/beauty/store-policies` |  | 美业 | 否 |

## B13 服務項目（6 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |

## B14 編輯服務項目（6 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |

## B15 技師與房間（9 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |
| POST | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| POST | `/biz/personnel/:no/status-changes` | `/biz/personnel/status-changes` | personnelNo | 预约与排班 | 是·后端已上线 |
| POST | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |

## B16 停約（6 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |

## B17 排班（3 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/schedules` | `/biz/schedules` |  | 预约与排班 | 否 |
| POST | `/biz/schedule-rules` | `/biz/schedule-rules` |  | 预约与排班 | 否 |

## B18 業績與提成（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/reports/scheduling` | `/biz/x/beauty/reports/scheduling` |  | 美业 | 否 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |

## B21 顧客檔案（1 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |

## B22 線上預約設定（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |
| GET | `/biz/x/beauty/store-policies` | `/biz/x/beauty/store-policies` |  | 美业 | 否 |
| POST | `/biz/x/beauty/store-policies/versions` | `/biz/x/beauty/store-policies/versions` |  | 美业 | 否 |

## B23 技師的今天（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |

## B24 現場開單（16 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members` | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |
| POST | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| POST | `/biz/x/beauty/appointments/:no/changes` | `/biz/x/beauty/appointment/changes（建议）` | no | 美业 | 后端缺 |
| POST | `/biz/x/beauty/appointments/:no/changes/previews` | `/biz/x/beauty/appointment/changes/previews（建议）` | no | 美业 | 后端缺 |
| POST | `/biz/x/beauty/appointments/:no/work-orders` | `/biz/x/beauty/appointment/work-orders（建议）` | no | 美业 | 后端缺 |
| POST | `/biz/x/beauty/appointments/previews` | `/biz/x/beauty/appointments/previews` |  | 美业 | 否 |
| POST | `/biz/x/beauty/arrivals` | `/biz/x/beauty/arrivals` |  | 美业 | 否 |
| POST | `/biz/x/beauty/availability/queries` | `/biz/x/beauty/availability/queries` |  | 美业 | 否 |
| POST | `/biz/x/beauty/guest-registrations` | `/biz/x/beauty/guest-registrations` |  | 美业 | 否 |
| POST | `/biz/x/beauty/walk-ins` | `/biz/x/beauty/walk-ins` |  | 美业 | 否 |

## C02 整單優惠（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## C03 會員識別（4 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members` | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## C07 查價與庫存（21 个接口，14 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## E02 點鈔對帳（2 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |

## E04 刷卡批次（2 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |

## E05 日結（2 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |

## F01 點餐（17 个接口，17 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/policy` | `/biz/x/food/store/policy` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/x/food/reservations/:reservationNo:arrive` | `/biz/x/food/reservation/arrive` | reservationNo | 餐饮 | 是 |
| POST | `/biz/x/food/reservations/:reservationNo:arrive` | `/biz/x/food/reservation/cancel` | reservationNo | 餐饮 | 是 |
| POST | `/biz/x/food/reservations/:reservationNo:arrive` | `/biz/x/food/reservation/change` | reservationNo | 餐饮 | 是 |
| POST | `/biz/x/food/reservations/:reservationNo:no-show` | `/biz/x/food/reservation/no-show` | reservationNo | 餐饮 | 是 |
| POST | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |

## F02 桌台點餐（16 个接口，16 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/x/food/checks/:checkNo:clear` | `/biz/x/food/check/clear` | checkNo | 餐饮 | 是 |
| POST | `/biz/x/food/checks/:checkNo:clear` | `/biz/x/food/check/transfer` | checkNo | 餐饮 | 是 |
| POST | `/biz/x/food/checks/:checkNo:transfer` | `/biz/x/food/check/clear` | checkNo | 餐饮 | 是 |
| POST | `/biz/x/food/checks/:checkNo:transfer` | `/biz/x/food/check/transfer` | checkNo | 餐饮 | 是 |
| PUT | `/biz/x/food/checks/:checkNo/seats` | `/biz/x/food/check/seats` | checkNo | 餐饮 | 是 |

## F04 點菜（11 个接口，11 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## F07 外送單（11 个接口，11 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## F10 餐飲門店（11 个接口，11 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## F11 菜單（11 个接口，11 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## F12 編輯菜品（12 个接口，12 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |

## F13 沽清（12 个接口，12 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |

## F14 桌台設定（12 个接口，12 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |

## F15 出品看板（11 个接口，11 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## F16 外送平台（11 个接口，11 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## F17 預訂（15 个接口，15 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/x/food/reservations/:reservationNo:arrive` | `/biz/x/food/reservation/arrive` | reservationNo | 餐饮 | 是 |
| POST | `/biz/x/food/reservations/:reservationNo:arrive` | `/biz/x/food/reservation/cancel` | reservationNo | 餐饮 | 是 |
| POST | `/biz/x/food/reservations/:reservationNo:arrive` | `/biz/x/food/reservation/change` | reservationNo | 餐饮 | 是 |
| POST | `/biz/x/food/reservations/:reservationNo:no-show` | `/biz/x/food/reservation/no-show` | reservationNo | 餐饮 | 是 |

## F18 新增預訂（12 个接口，12 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |

## F19 分開付（11 个接口，11 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## H00a 啟動與版本檢查（5 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/features` | `/biz/store/features` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| GET | `/common/app/version` | `/common/app/version` |  | 系统 | 否 |

## H01 員工登入（1 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/store/staff-roster` | `/biz/store/staff-roster` |  | 员工与角色 | 否 |

## H01b 輸入員工編號（1 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/store/staff-roster` | `/biz/store/staff-roster` |  | 员工与角色 | 否 |

## H01c 帳號登入（4 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| POST | `/biz/auth/email-otp/send` | `/biz/auth/email-otp/send` |  | 登录与身分 | 否 |
| POST | `/biz/auth/identities` | `/biz/auth/identities` |  | 登录与身分 | 否 |
| POST | `/biz/auth/identities/enter` | `/biz/auth/identities/enter` |  | 登录与身分 | 否 |
| POST | `/biz/auth/otp/send` | `/biz/auth/otp/send` |  | 登录与身分 | 否 |

## H01e 忘記密碼（3 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| POST | `/biz/auth/email-otp/send` | `/biz/auth/email-otp/send` |  | 登录与身分 | 否 |
| POST | `/biz/auth/identities` | `/biz/auth/identities` |  | 登录与身分 | 否 |
| POST | `/biz/auth/otp/send` | `/biz/auth/otp/send` |  | 登录与身分 | 否 |

## H01f 選擇門店（14 个接口，9 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/entities` | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/entities/:entity/commands/:request` | `/biz/entity/command` | entity、request | 主体 | 是·后端已上线 |
| GET | `/biz/entities/:entity/profile-draft` | `/biz/entity/profile-draft` | entity | 主体 | 是·后端已上线 |
| GET | `/biz/entities/:entity/profile-template` | `/biz/entity/profile-template` | entity | 主体 | 是·后端已上线 |
| GET | `/biz/entities/create-results/:requestNo` | `/biz/entity/create-result` | requestNo | 主体 | 是·后端已上线 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/merchant/store-creation-context` | `/biz/merchant/store-creation-context` |  | 门店 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/features` | `/biz/store/features` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/entities` | `/biz/entities` |  | 主体 | 否 |
| POST | `/biz/entities/:entity/files` | `/biz/entity/files` | entity | 主体 | 是·后端已上线 |
| POST | `/biz/entities/:entity/profile-draft` | `/biz/entity/profile-draft` | entity | 主体 | 是·后端已上线 |
| POST | `/biz/entities/:entity/review-submissions` | `/biz/entity/review-submissions` | entity | 评价与客服 | 是·后端已上线 |

## H01g 滑塊驗證（2 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| POST | `/biz/auth/captcha/challenge` | `/biz/auth/captcha/challenge` |  | 登录与身分 | 否 |
| POST | `/biz/auth/captcha/verify` | `/biz/auth/captcha/verify` |  | 登录与身分 | 否 |

## H01i 員工設定密碼（3 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| POST | `/biz/auth/email-otp/send` | `/biz/auth/email-otp/send` |  | 登录与身分 | 否 |
| POST | `/biz/auth/identities` | `/biz/auth/identities` |  | 登录与身分 | 否 |
| POST | `/biz/auth/otp/send` | `/biz/auth/otp/send` |  | 登录与身分 | 否 |

## H02 輸入 PIN（5 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/features` | `/biz/store/features` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/auth/pos-pin/verify` | `/biz/auth/pos-pin/verify` |  | 登录与身分 | 否 |

## H02b 忘記 PIN（4 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/auth/pos-pin/recovery/methods` | `/biz/auth/pos-pin/recovery/methods` |  | 登录与身分 | 否 |
| POST | `/biz/auth/pos-pin/recovery/challenges` | `/biz/auth/pos-pin/recovery/challenges` |  | 登录与身分 | 否 |
| POST | `/biz/auth/pos-pin/recovery/challenges/:id/verify` | `/biz/auth/pos-pin/recovery/challenge/verify` | challengeId | 登录与身分 | 是·后端已上线 |
| PUT | `/biz/auth/pos-pin/recovery` | `/biz/auth/pos-pin/recovery` |  | 登录与身分 | 否 |

## H02d 設定新 PIN（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/features` | `/biz/store/features` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |

## H03 開班（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/features` | `/biz/store/features` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |

## H04 門店（23 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/business-types/:typeCode/feature-matrix` | `/biz/business-type/feature-matrix` | typeCode | 规格与类目 | 是·后端已上线 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/invoice-applications` | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/message` | `/biz/message` |  | 消息通知 | 否 |
| GET | `/biz/message/unread-count` | `/biz/message/unread-count` |  | 消息通知 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/store/plan-status` | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/store/staff-roster` | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/subscription` | `/biz/store/subscription` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## H04p 純收款門店（23 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/business-types/:typeCode/feature-matrix` | `/biz/business-type/feature-matrix` | typeCode | 规格与类目 | 是·后端已上线 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/invoice-applications` | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/message` | `/biz/message` |  | 消息通知 | 否 |
| GET | `/biz/message/unread-count` | `/biz/message/unread-count` |  | 消息通知 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/store/plan-status` | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/store/staff-roster` | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/subscription` | `/biz/store/subscription` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## H05 收銀・掃碼（23 个接口，14 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## H05b 收銀・輸入金額（23 个接口，14 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/personnel` | `/biz/personnel` |  | 预约与排班 | 否 |
| GET | `/biz/resources` | `/biz/resources` |  | 预约与排班 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/x/beauty/appointments` | `/biz/x/beauty/appointments` |  | 美业 | 否 |
| GET | `/biz/x/beauty/appointments/:no` | `/biz/x/beauty/appointment（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/service-definitions` | `/biz/x/beauty/service-definitions` |  | 美业 | 否 |
| GET | `/biz/x/beauty/services/:sku` | `/biz/x/beauty/service（建议）` | sku | 美业 | 后端缺 |
| GET | `/biz/x/food/checks/:checkNo` | `/biz/x/food/check` | checkNo | 餐饮 | 是 |
| GET | `/biz/x/food/reservations/:reservationNo` | `/biz/x/food/reservation` | reservationNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/catalog` | `/biz/x/food/store/catalog` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/checks` | `/biz/x/food/store/checks` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/reservations` | `/biz/x/food/store/reservations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/stations` | `/biz/x/food/store/stations` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/table-areas` | `/biz/x/food/store/table-areas` | storeNo | 餐饮 | 是 |
| GET | `/biz/x/food/stores/:storeNo/tables` | `/biz/x/food/store/tables` | storeNo | 餐饮 | 是 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## H08b 顯示收款碼（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/order/:no/full` | `/biz/order/full` | subOrderNo | 订单 | 是·后端已上线 |
| GET | `/biz/payment/collect-status` | `/biz/payment/collect-status` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| GET | `/biz/store-orders/:no` | `/biz/store-order` | orderNo | 订单 | 是·后端已上线 |
| POST | `/biz/payment/collection` | `/biz/payment/collection` |  | 收款支付 | 否 |
| POST | `/biz/store-orders` | `/biz/store-orders` |  | 订单 | 否 |

## H08c 付款連結（2 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| POST | `/biz/payment/collection` | `/biz/payment/collection` |  | 收款支付 | 否 |
| POST | `/biz/store-orders` | `/biz/store-orders` |  | 订单 | 否 |

## H09 現金（13 个接口，7 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/order/:no/full` | `/biz/order/full` | subOrderNo | 订单 | 是·后端已上线 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/store-orders/:no` | `/biz/store-order` | orderNo | 订单 | 是·后端已上线 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/goods/:no/store-stock` | `/biz/goods/store-stock` | goodsNo | 库存 | 是·后端已上线 |
| POST | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/store-orders` | `/biz/store-orders` |  | 订单 | 否 |
| POST | `/biz/store/:storeNo/offline-sale` | `/biz/store/offline-sale` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## H10 收款結果（18 个接口，7 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoice-applications` | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/invoices/:no` | `/biz/invoice` | invoiceNo | 发票 | 是·后端已上线 |
| GET | `/biz/x/beauty/work-orders/:no` | `/biz/x/beauty/work-order（建议）` | no | 美业 | 后端缺 |
| GET | `/biz/x/beauty/work-orders/:no/bill` | `/biz/x/beauty/work-order/bill（建议）` | no | 美业 | 后端缺 |
| POST | `/biz/checkout/:op/offline-receipts` | `/biz/checkout/offline-receipts` | operationNo | 收款支付 | 是·后端已上线 |
| POST | `/biz/invoice-applications` | `/biz/invoice-applications` |  | 发票 | 否 |
| POST | `/biz/invoice-applications/:no/issuances` | `/biz/invoice-application/issuances` | applicationNo | 发票 | 是·后端已上线 |
| POST | `/biz/invoices` | `/biz/invoices` |  | 发票 | 否 |
| POST | `/biz/invoices/:no/provider-checks` | `/biz/invoice/provider-checks` | invoiceNo | 发票 | 是·后端已上线 |
| POST | `/biz/print/requests` | `/biz/print/requests` |  | 打印与设备 | 否 |
| POST | `/biz/x/beauty/work-orders/:no/service-submissions` | `/biz/x/beauty/work-order/service-submissions（建议）` | no | 美业 | 后端缺 |

## H11 訂單列表（5 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/order/:no/full` | `/biz/order/full` | subOrderNo | 订单 | 是·后端已上线 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| GET | `/biz/store-orders/:no` | `/biz/store-order` | orderNo | 订单 | 是·后端已上线 |
| POST | `/biz/payment/links/:no/void` | `/biz/payment/link/void` | payOrderNo | 收款支付 | 是·后端已上线 |

## H12 訂單詳情（5 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/order/:no/full` | `/biz/order/full` | subOrderNo | 订单 | 是·后端已上线 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| GET | `/biz/store-orders/:no` | `/biz/store-order` | orderNo | 订单 | 是·后端已上线 |
| POST | `/biz/payment/links/:no/void` | `/biz/payment/link/void` | payOrderNo | 收款支付 | 是·后端已上线 |

## H12b 查詢交易狀態（3 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| POST | `/biz/payment/orders/:no/query` | `/biz/payment/order/query` | payOrderNo | 收款支付 | 是·后端已上线 |

## H13 退單・選商品（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| POST | `/biz/payment/offline-records/:no/refund` | `/biz/payment/offline-record/refund` | recordNo | 售后退款 | 是·后端已上线 |
| POST | `/biz/payment/refund` | `/biz/payment/refund` |  | 售后退款 | 否 |

## H14 退款確認（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| POST | `/biz/payment/offline-records/:no/refund` | `/biz/payment/offline-record/refund` | recordNo | 售后退款 | 是·后端已上线 |
| POST | `/biz/payment/refund` | `/biz/payment/refund` |  | 售后退款 | 否 |

## H15 店長授權（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| POST | `/biz/payment/offline-records/:no/refund` | `/biz/payment/offline-record/refund` | recordNo | 售后退款 | 是·后端已上线 |
| POST | `/biz/payment/refund` | `/biz/payment/refund` |  | 售后退款 | 否 |

## H16 退款結果（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| POST | `/biz/payment/offline-records/:no/refund` | `/biz/payment/offline-record/refund` | recordNo | 售后退款 | 是·后端已上线 |
| POST | `/biz/payment/refund` | `/biz/payment/refund` |  | 售后退款 | 否 |

## I01 發票設定（8 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | `/biz/invoices` |  | 发票 | 否 |
| PUT | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |

## I02 發票紀錄（2 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoices` | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/invoices/upload-backlog` | `/biz/invoices/upload-backlog` |  | 发票 | 否 |

## I03 發票詳情（11 个接口，10 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoices/:invoiceNo/deliveries` | `/biz/invoice/deliveries` | invoiceNo | 发票 | 是·后端已上线 |
| GET | `/biz/invoices/:invoiceNo/timeline` | `/biz/invoice/timeline` | invoiceNo | 发票 | 是·后端已上线 |
| GET | `/biz/invoices/:no/documents` | `/biz/invoice/documents` | invoiceNo | 发票 | 是·后端已上线 |
| GET | `/biz/print/invoices/:ref/proof-history` | `/biz/print/invoice/proof-history` | invoiceNo | 发票 | 是·后端已上线 |
| POST | `/biz/invoices/:invoiceNo/deliveries` | `/biz/invoice/deliveries` | invoiceNo | 发票 | 是·后端已上线 |
| POST | `/biz/invoices/:invoiceNo/deliveries/:deliveryNo/resends` | `/biz/invoice/delivery/resends` | invoiceNo、deliveryNo | 发票 | 是·后端已上线 |
| POST | `/biz/invoices/:no/documents` | `/biz/invoice/documents` | invoiceNo | 发票 | 是·后端已上线 |
| POST | `/biz/print/exports/:no/download-grants` | `/biz/print/export/download-grants` | exportNo | 打印与设备 | 是·后端已上线 |
| POST | `/biz/print/jobs/:no/reprints` | `/biz/print/job/reprints` | jobNo | 打印与设备 | 是·后端已上线 |
| POST | `/biz/print/requests` | `/biz/print/requests` |  | 打印与设备 | 否 |
| POST | `/biz/print/requests/:no/generation-retries` | `/biz/print/request/generation-retries` | requestNo | 打印与设备 | 是·后端已上线 |

## I04 字軌管理（9 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/provider-tracks` | `/biz/invoice-setup/provider-tracks` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/provider-ranges` | `/biz/invoice-setup/provider-ranges` |  | 发票 | 否 |
| POST | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |

## I05 發票廠商（9 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/invoices/upload-backlog` | `/biz/invoices/upload-backlog` |  | 发票 | 否 |
| POST | `/biz/invoice-channel-applications` | `/biz/invoice-channel-applications` |  | 发票 | 否 |

## I06 發票申請（1 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoice-applications` | `/biz/invoice-applications` |  | 发票 | 否 |

## I07 發票申請詳情（7 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoice-applications/:no` | `/biz/invoice-application` | applicationNo | 发票 | 是·后端已上线 |
| GET | `/biz/invoice-applications/:no/events` | `/biz/invoice-application/events` | applicationNo | 发票 | 是·后端已上线 |
| GET | `/biz/invoice-applications/:no/revisions` | `/biz/invoice-application/revisions` | applicationNo | 发票 | 是·后端已上线 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| POST | `/biz/invoice-applications` | `/biz/invoice-applications` |  | 发票 | 否 |
| POST | `/biz/invoice-applications/:no/issuances` | `/biz/invoice-application/issuances` | applicationNo | 发票 | 是·后端已上线 |
| POST | `/biz/invoice-applications/:no/revisions` | `/biz/invoice-application/revisions` | applicationNo | 发票 | 是·后端已上线 |

## I08 發票通道（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-applications` | `/biz/invoice-channel-applications` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-applications/:no` | `/biz/invoice-channel-application` | applicationNo | 发票 | 是·后端已上线 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| POST | `/biz/invoice-channel-applications` | `/biz/invoice-channel-applications` |  | 发票 | 否 |
| POST | `/biz/invoice-channel-applications/:no/revisions` | `/biz/invoice-channel-application/revisions` | applicationNo | 发票 | 是·后端已上线 |

## J01 庫存（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/inventory/safety-stock` | `/biz/inventory/safety-stock` |  | 库存 | 否 |

## J02 庫存調整（7 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/inventory/adjust` | `/biz/inventory/adjust` |  | 库存 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## J03 進貨收貨（27 个接口，15 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/counts/:no` | `/biz/inventory/count` | countNo | 库存 | 是·后端已上线 |
| GET | `/biz/inventory/documents` | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfers/:no` | `/biz/inventory/transfer` | transferNo | 库存 | 是·后端已上线 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/inventory/counts` | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/post` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/void` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds` | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/post` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/void` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds` | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/post` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/void` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers` | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/receive` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/ship` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/void` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/inventory/counts/:no/lines` | `/biz/inventory/count/lines` | countNo | 库存 | 是·后端已上线 |

## J04 收貨（27 个接口，15 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/counts/:no` | `/biz/inventory/count` | countNo | 库存 | 是·后端已上线 |
| GET | `/biz/inventory/documents` | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfers/:no` | `/biz/inventory/transfer` | transferNo | 库存 | 是·后端已上线 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/inventory/counts` | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/post` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/void` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds` | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/post` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/void` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds` | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/post` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/void` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers` | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/receive` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/ship` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/void` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/inventory/counts/:no/lines` | `/biz/inventory/count/lines` | countNo | 库存 | 是·后端已上线 |

## J05 盤點單（27 个接口，15 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/counts/:no` | `/biz/inventory/count` | countNo | 库存 | 是·后端已上线 |
| GET | `/biz/inventory/documents` | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfers/:no` | `/biz/inventory/transfer` | transferNo | 库存 | 是·后端已上线 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/inventory/counts` | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/post` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/void` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds` | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/post` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/void` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds` | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/post` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/void` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers` | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/receive` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/ship` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/void` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/inventory/counts/:no/lines` | `/biz/inventory/count/lines` | countNo | 库存 | 是·后端已上线 |

## J06 效期管理（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## J07 調撥（27 个接口，15 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/counts/:no` | `/biz/inventory/count` | countNo | 库存 | 是·后端已上线 |
| GET | `/biz/inventory/documents` | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfers/:no` | `/biz/inventory/transfer` | transferNo | 库存 | 是·后端已上线 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/inventory/counts` | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/post` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/void` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds` | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/post` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/void` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds` | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/post` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/void` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers` | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/receive` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/ship` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/void` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/inventory/counts/:no/lines` | `/biz/inventory/count/lines` | countNo | 库存 | 是·后端已上线 |

## J08 調撥單（27 个接口，15 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/counts/:no` | `/biz/inventory/count` | countNo | 库存 | 是·后端已上线 |
| GET | `/biz/inventory/documents` | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfers/:no` | `/biz/inventory/transfer` | transferNo | 库存 | 是·后端已上线 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/inventory/counts` | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/post` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/void` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds` | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/post` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/void` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds` | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/post` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/void` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers` | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/receive` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/ship` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/void` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/inventory/counts/:no/lines` | `/biz/inventory/count/lines` | countNo | 库存 | 是·后端已上线 |

## J09 退貨給供應商（27 个接口，15 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/inventory/counts/:no` | `/biz/inventory/count` | countNo | 库存 | 是·后端已上线 |
| GET | `/biz/inventory/documents` | `/biz/inventory/documents` |  | 库存 | 否 |
| GET | `/biz/inventory/ledger` | `/biz/inventory/ledger` |  | 库存 | 否 |
| GET | `/biz/inventory/locations` | `/biz/inventory/locations` |  | 库存 | 否 |
| GET | `/biz/inventory/pickable` | `/biz/inventory/pickable` |  | 库存 | 否 |
| GET | `/biz/inventory/suppliers` | `/biz/inventory/suppliers` |  | 库存 | 否 |
| GET | `/biz/inventory/transfers/:no` | `/biz/inventory/transfer` | transferNo | 库存 | 是·后端已上线 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/inventory/counts` | `/biz/inventory/counts` |  | 库存 | 否 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/post` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/counts/:no/:command` | `/biz/inventory/count/void` | countNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds` | `/biz/inventory/inbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/post` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/inbounds/:no/:command` | `/biz/inventory/inbound/void` | inboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds` | `/biz/inventory/outbounds` |  | 库存 | 否 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/post` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/outbounds/:no/:command` | `/biz/inventory/outbound/void` | outboundNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers` | `/biz/inventory/transfers` |  | 库存 | 否 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/receive` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/ship` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/inventory/transfers/:no/:command` | `/biz/inventory/transfer/void` | transferNo | 库存 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/inventory/counts/:no/lines` | `/biz/inventory/count/lines` | countNo | 库存 | 是·后端已上线 |

## J10 庫存同步設定（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## J11 同步紀錄與對帳（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## J12 庫存報表（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/inventory/report/monthly` | `/biz/inventory/report/monthly` |  | 库存 | 否 |
| GET | `/biz/inventory/report/ranking` | `/biz/inventory/report/ranking` |  | 库存 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## J13 申請調貨（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## L01 方案（8 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/business-types/:typeCode/feature-matrix` | `/biz/business-type/feature-matrix` | typeCode | 规格与类目 | 是·后端已上线 |
| GET | `/biz/business-types/:typeCode/plans` | `/biz/business-type/plans` | typeCode | 规格与类目 | 是·后端已上线 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/store/plan-status` | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/subscription` | `/biz/store/subscription` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |

## L02 比較方案（5 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/business-types/:typeCode/feature-matrix` | `/biz/business-type/feature-matrix` | typeCode | 规格与类目 | 是·后端已上线 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/subscription` | `/biz/store/subscription` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |

## L03 平台商城（3 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/:storeNo/subscription` | `/biz/store/subscription` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |

## L05 確認訂單（4 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:store/mall/orders/:order` | `/biz/store/mall/order` | storeNo、orderNo | 订单 | 是·后端已上线 |
| POST | `/biz/stores/:store/mall/offline/orders/:order/instructions` | `/biz/store/mall/offline/order/instructions` | storeNo、orderNo | 订单 | 是·后端已上线 |
| POST | `/biz/stores/:store/mall/offline/quotes` | `/biz/store/mall/offline/quotes` | storeNo | 订单 | 是·后端已上线 |
| POST | `/biz/stores/:store/mall/orders` | `/biz/store/mall/orders` | storeNo | 订单 | 是·后端已上线 |

## M03 通知（3 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/message` | `/biz/message` |  | 消息通知 | 否 |
| POST | `/biz/message/:no/read` | `/biz/message/read` | messageNo | 消息通知 | 是·后端已上线 |
| POST | `/biz/message/read-all` | `/biz/message/read-all` |  | 消息通知 | 否 |

## M08 離線資料（10 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/store/snapshots/beauty-products` | `/biz/store/snapshots/beauty-products` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/beauty-services` | `/biz/store/snapshots/beauty-services` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/dine-menu` | `/biz/store/snapshots/dine-menu` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/members` | `/biz/store/snapshots/members` |  | 会员 | 否 |

## M12 員工 PIN（3 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/auth/pos-pin` | `/biz/auth/pos-pin` |  | 登录与身分 | 否 |
| PUT | `/biz/auth/pos-pin` | `/biz/auth/pos-pin` |  | 登录与身分 | 否 |
| PUT | `/biz/auth/pos-pin/policy` | `/biz/auth/pos-pin/policy` |  | 登录与身分 | 否 |

## O01 無單據退貨（9 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## O03 退款單（3 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |

## O04 換貨（8 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## OpeningPlanRoute （路由，未標頁面編號）（2 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/business-types/:typeCode/plans` | `/biz/business-type/plans` | typeCode | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |

## P01 退款狀態查詢（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders/:no` | `/biz/payment/order` | payOrderNo | 收款支付 | 是·后端已上线 |
| POST | `/biz/payment/offline-records/:no/refund` | `/biz/payment/offline-record/refund` | recordNo | 售后退款 | 是·后端已上线 |
| POST | `/biz/payment/refund` | `/biz/payment/refund` |  | 售后退款 | 否 |

## P05 補開票資料（3 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/order/:no/full` | `/biz/order/full` | subOrderNo | 订单 | 是·后端已上线 |
| GET | `/biz/store-orders/:no` | `/biz/store-order` | orderNo | 订单 | 是·后端已上线 |
| PUT | `/biz/store-orders/:no/invoice-data` | `/biz/store-order/invoice-data` | orderNo | 发票 | 是·后端已上线 |

## Q01 營業報表（8 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## Q02 商品排行（8 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## Q03 退款與折扣（8 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## Q05 收款報表（8 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## S01 自動鎖屏（1 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| POST | `/biz/auth/pos-pin/verify` | `/biz/auth/pos-pin/verify` |  | 登录与身分 | 否 |

## SYS-BOOT 啟動：版本檢查與連線探測（1 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/common/app/version` | `/common/app/version` |  | 系统 | 否 |

## SYS-OTHER 未歸屬（沒有頁面或系統資源追到）（13 个接口，7 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoices/:no/print-facts` | `/biz/invoice/print-facts` | invoiceNo | 发票 | 是·后端已上线 |
| GET | `/biz/payment/orders/summary` | `/biz/payment/orders/summary` |  | 收款支付 | 否 |
| GET | `/biz/print/exports` | `/biz/print/exports` |  | 打印与设备 | 否 |
| GET | `/biz/print/exports/:no` | `/biz/print/export` | exportNo | 打印与设备 | 是·后端已上线 |
| GET | `/biz/print/simulations` | `/biz/print/simulations` |  | 打印与设备 | 否 |
| POST | `/biz/invoice-setup/provider-verification` | `/biz/invoice-setup/provider-verification` |  | 发票 | 否 |
| POST | `/biz/invoices/:no/allowances` | `/biz/invoice/allowances` | invoiceNo | 发票 | 是·后端已上线 |
| POST | `/biz/invoices/:no/retransmissions` | `/biz/invoice/retransmissions` | invoiceNo | 发票 | 是·后端已上线 |
| POST | `/biz/invoices/:no/revocation` | `/biz/invoice/revocation` | invoiceNo | 发票 | 是·后端已上线 |
| POST | `/biz/invoices/:no/void` | `/biz/invoice/void` | invoiceNo | 发票 | 是·后端已上线 |
| POST | `/biz/print/simulations` | `/biz/print/simulations` |  | 打印与设备 | 否 |
| POST | `/biz/store-orders/:no/cancel` | `/biz/store-order/cancel` | orderNo | 订单 | 是·后端已上线 |
| PUT | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |

## SYS-ROSTER 員工清單與 PIN 資料刷新（1 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/store/staff-roster` | `/biz/store/staff-roster` |  | 员工与角色 | 否 |

## SYS-SESSION 登入後的門店上下文與行業端頭（3 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## SYS-SNAPSHOT 離線快照下載（商品、會員、訂單、美業）（10 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/store/snapshots/beauty-products` | `/biz/store/snapshots/beauty-products` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/beauty-services` | `/biz/store/snapshots/beauty-services` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/dine-menu` | `/biz/store/snapshots/dine-menu` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/members` | `/biz/store/snapshots/members` |  | 会员 | 否 |

## SYS-SYNC 背景補傳（離線單據、補開發票、沽清）（18 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/store/snapshots/beauty-products` | `/biz/store/snapshots/beauty-products` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/beauty-services` | `/biz/store/snapshots/beauty-services` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/dine-menu` | `/biz/store/snapshots/dine-menu` |  | 门店 | 否 |
| GET | `/biz/store/snapshots/members` | `/biz/store/snapshots/members` |  | 会员 | 否 |
| POST | `/biz/invoices` | `/biz/invoices` |  | 发票 | 否 |
| POST | `/biz/members` | `/biz/members` |  | 会员 | 否 |
| POST | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| POST | `/biz/payment/offline-records/:recordNo/refund` | `/biz/payment/offline-record/refund` | recordNo | 售后退款 | 是·后端已上线 |
| POST | `/biz/store-orders/offline-import` | `/biz/store-orders/offline-import（建议）` |  | 订单 | 后端缺 |
| POST | `/biz/store/:storeNo/offline-sale` | `/biz/store/offline-sale` | storeNo | 门店 | 是·后端已上线 |
| POST | `/biz/x/food/stores/:storeNo/sales-restrictions` | `/biz/x/food/store/sales-restrictions` | storeNo | 餐饮 | 是 |

## T01 活動與優惠券（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/member-reach/plan` | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## T02 活動詳情（10 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/coupons/:no/issue` | `/biz/coupon/issue` | couponNo | 营销活动 | 是·后端已上线 |
| POST | `/biz/member-reach/plan` | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/activities/:no/status` | `/biz/activity/status` | activityNo | 营销活动 | 是·后端已上线 |
| PUT | `/biz/coupons/:no/status` | `/biz/coupon/status` | couponNo | 营销活动 | 是·后端已上线 |

## T03 新增活動（9 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| POST | `/biz/activity-conflicts` | `/biz/activity-conflicts` |  | 营销活动 | 否 |
| POST | `/biz/member-reach/plan` | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## T04 新增優惠券（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| POST | `/biz/member-reach/plan` | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## T05 活動類型與常用活動（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/member-reach/plan` | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## T06 自訂活動類型（7 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/member-reach/plan` | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## T07 推送活動（8 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/member-reach/plan` | `/biz/member-reach/plan` |  | 会员 | 否 |
| POST | `/biz/member-reach/send` | `/biz/member-reach/send` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## T08 券核銷紀錄（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## T09 團購取貨（8 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/pickup/orders` | `/biz/pickup/orders` |  | 履约与物流 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/pickup/verify` | `/biz/pickup/verify` |  | 履约与物流 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## T10 活動成效（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## U01 員工與權限（2 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/roles` | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | `/biz/staff` |  | 员工与角色 | 否 |

## U02 員工詳情（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/staff` | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/store/staff-roster` | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| POST | `/biz/staff/:no/status` | `/biz/staff/status` | mchAccountNo | 员工与角色 | 是·后端已上线 |
| POST | `/biz/staff/:no/store` | `/biz/staff/store` | mchAccountNo | 员工与角色 | 是·后端已上线 |

## U03 新增員工（4 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/staff` | `/biz/staff` |  | 员工与角色 | 否 |
| GET | `/biz/store/staff-roster` | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| POST | `/biz/staff` | `/biz/staff` |  | 员工与角色 | 否 |
| POST | `/biz/staff/:no/store` | `/biz/staff/store` | mchAccountNo | 员工与角色 | 是·后端已上线 |

## U04 角色與權限（4 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/roles` | `/biz/roles` |  | 员工与角色 | 否 |
| GET | `/biz/staff` | `/biz/staff` |  | 员工与角色 | 否 |
| POST | `/biz/role/:code` | `/biz/role` | roleCode | 员工与角色 | 是·后端已上线 |
| POST | `/biz/roles` | `/biz/roles` |  | 员工与角色 | 否 |

## U05 角色權限設定（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/staff` | `/biz/staff` |  | 员工与角色 | 否 |
| POST | `/biz/role/:code` | `/biz/role` | roleCode | 员工与角色 | 是·后端已上线 |
| POST | `/biz/role/:code/delete` | `/biz/role/delete` | roleCode | 员工与角色 | 是·后端已上线 |
| POST | `/biz/roles` | `/biz/roles` |  | 员工与角色 | 否 |

## U06 授權與操作紀錄（1 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/staff/logs` | `/biz/staff/logs` |  | 员工与角色 | 否 |

## V01 會員列表（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/members` | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V02 會員詳情（7 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/coupons/:no/issue` | `/biz/coupon/issue` | couponNo | 营销活动 | 是·后端已上线 |
| POST | `/biz/members/tags` | `/biz/members/tags` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V03 新增會員（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/members` | `/biz/members` |  | 会员 | 否 |
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/members` | `/biz/members` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V04 積分明細（3 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V05 標籤管理（7 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| POST | `/biz/member-tags/:no/merge` | `/biz/member-tag/merge` | tagNo | 会员 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/member-tags/:no` | `/biz/member-tag` | tagNo | 会员 | 是·后端已上线 |

## V06 會員消費紀錄（3 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V07 儲值紀錄（3 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V08 等級與積分規則（3 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V09 儲值加值（3 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/members/:no` | `/biz/member` | memberNo | 会员 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V10 人群（4 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V11 新增人群（6 个接口，2 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| POST | `/biz/member-segments/preview` | `/biz/member-segments/preview` |  | 会员 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## V12 人群詳情（7 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| GET | `/biz/member-segments/:no` | `/biz/member-segment` | segmentNo | 会员 | 是·后端已上线 |
| GET | `/biz/member-tags` | `/biz/member-tags` |  | 会员 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/member-segments` | `/biz/member-segments` |  | 会员 | 否 |
| POST | `/biz/member-segments/:no/remove` | `/biz/member-segment/remove` | segmentNo | 会员 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## W00 商品（24 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/activities` | `/biz/activities` |  | 营销活动 | 否 |
| GET | `/biz/coupons` | `/biz/coupons` |  | 营销活动 | 否 |
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/invoice-applications` | `/biz/invoice-applications` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/invoices` | `/biz/invoices` |  | 发票 | 否 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/message` | `/biz/message` |  | 消息通知 | 否 |
| GET | `/biz/message/unread-count` | `/biz/message/unread-count` |  | 消息通知 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/payment/offline-records` | `/biz/payment/offline-records` |  | 收款支付 | 否 |
| GET | `/biz/payment/orders` | `/biz/payment/orders` |  | 收款支付 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/store/staff-roster` | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/subscription` | `/biz/store/subscription` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## W01 商品管理（8 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/goods/:no/store-price` | `/biz/goods/store-price` | goodsNo | 商品 | 是·后端已上线 |
| POST | `/biz/goods/:no/toggle` | `/biz/goods/toggle` | goodsNo | 商品 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## W02 編輯商品（13 个接口，8 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/:no` | `/biz/goods/detail` | goodsNo | 商品 | 是·后端已上线 |
| GET | `/biz/goods/:no/draft` | `/biz/goods/draft` | goodsNo | 商品 | 是·后端已上线 |
| GET | `/biz/goods/:no/skus/:sku/pricing-policy` | `/biz/goods/skus/pricing-policy` | goodsNo、skuNo | 商品 | 是·后端已上线 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/spu-std` | `/biz/spu-std` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/goods/:no/submit` | `/biz/goods/submit` | goodsNo | 商品 | 是·后端已上线 |
| POST | `/biz/goods/save` | `/biz/goods/save` |  | 商品 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/goods/:no/skus/:sku/pricing-policy` | `/biz/goods/skus/pricing-policy` | goodsNo、skuNo | 商品 | 是·后端已上线 |

## W03 新增商品（13 个接口，8 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/goods/:no` | `/biz/goods/detail` | goodsNo | 商品 | 是·后端已上线 |
| GET | `/biz/goods/:no/draft` | `/biz/goods/draft` | goodsNo | 商品 | 是·后端已上线 |
| GET | `/biz/goods/:no/skus/:sku/pricing-policy` | `/biz/goods/skus/pricing-policy` | goodsNo、skuNo | 商品 | 是·后端已上线 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/spu-std` | `/biz/spu-std` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/goods/:no/submit` | `/biz/goods/submit` | goodsNo | 商品 | 是·后端已上线 |
| POST | `/biz/goods/save` | `/biz/goods/save` |  | 商品 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
| PUT | `/biz/goods/:no/skus/:sku/pricing-policy` | `/biz/goods/skus/pricing-policy` | goodsNo、skuNo | 商品 | 是·后端已上线 |

## W05 價籤列印（6 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## W06 商品分類（8 个接口，4 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/category/tree` | `/biz/category/tree` |  | 规格与类目 | 否 |
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## W07 規格管理（10 个接口，5 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| POST | `/biz/my-spec-dims/:no/archive` | `/biz/my-spec-dim/archive` | dimNo | 规格与类目 | 是·后端已上线 |
| POST | `/biz/my-spec-dims/:no/rename` | `/biz/my-spec-dim/rename` | dimNo | 规格与类目 | 是·后端已上线 |
| POST | `/biz/spec-dims` | `/biz/spec-dims` |  | 规格与类目 | 否 |
| POST | `/biz/spec-values` | `/biz/spec-values` |  | 规格与类目 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |

## Y01 門店管理（2 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |

## Y02 門店詳情（4 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/business-types/:typeCode/feature-matrix` | `/biz/business-type/feature-matrix` | typeCode | 规格与类目 | 是·后端已上线 |
| GET | `/biz/store/plan-status` | `/biz/store/plan-status` |  | 套餐与计划 | 否 |
| GET | `/biz/stores/:storeNo/context` | `/biz/store/context` | storeNo | 门店 | 是·后端已上线 |
| GET | `/biz/stores/:storeNo/subscription` | `/biz/store/subscription` | storeNo | 门店 | 是·后端已上线 |

## Y03 新增門店（6 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/business-types` | `/biz/business-types` |  | 规格与类目 | 否 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/merchant/store-openings/:requestNo` | `/biz/merchant/store-opening` | requestNo | 门店 | 是·后端已上线 |
| GET | `/biz/merchant/store-setup` | `/biz/merchant/store-setup` |  | 门店 | 否 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/merchant/store-openings` | `/biz/merchant/store-openings` |  | 门店 | 否 |

## Y04 門店進件（3 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/entities` | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |

## Y05 進件進度（3 个接口，1 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/merchant/payment/:payChannel/refresh` | `/biz/merchant/payment/refresh` | payChannel | 收款支付 | 是·后端已上线 |

## Y06 收款主體與渠道（3 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/entities` | `/biz/entities` |  | 主体 | 否 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |

## Y08 開通後設定（2 个接口）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |

## Z02 門店概況（15 个接口，3 处要动）

| 方法 | pocket 现调用 | 新路径 | 编号参数 | 模块 | 要改 |
|---|---|---|---|---|---|
| GET | `/biz/goods` | `/biz/goods` |  | 商品 | 否 |
| GET | `/biz/inventory/balances` | `/biz/inventory/balances` |  | 库存 | 否 |
| GET | `/biz/invoice-channel-accounts` | `/biz/invoice-channel-accounts` |  | 发票 | 否 |
| GET | `/biz/invoice-channel-routes` | `/biz/invoice-channel-routes` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/profile` | `/biz/invoice-setup/profile` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/providers` | `/biz/invoice-setup/providers` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/ranges` | `/biz/invoice-setup/ranges` |  | 发票 | 否 |
| GET | `/biz/invoice-setup/store-settings` | `/biz/invoice-setup/store-settings` |  | 发票 | 否 |
| GET | `/biz/merchant/payment` | `/biz/merchant/payment` |  | 收款支付 | 否 |
| GET | `/biz/my-spec-dims` | `/biz/my-spec-dims` |  | 规格与类目 | 否 |
| GET | `/biz/store/:storeNo/categories` | `/biz/store/categories` | storeNo | 规格与类目 | 是·后端已上线 |
| GET | `/biz/store/staff-roster` | `/biz/store/staff-roster` |  | 员工与角色 | 否 |
| GET | `/biz/stores/:storeNo/entitlements` | `/biz/store/entitlements` | storeNo | 权益与卡 | 是·后端已上线 |
| GET | `/biz/stores/mine` | `/biz/stores/mine` |  | 门店 | 否 |
| POST | `/biz/stores/:storeNo/end-sessions` | `/biz/store/end-sessions` | storeNo | 门店 | 是·后端已上线 |
