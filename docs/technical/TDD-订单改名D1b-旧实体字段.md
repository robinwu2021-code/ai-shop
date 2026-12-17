# TDD · 订单改名 D1b：旧实体字段名（2026-12-15）

> 状态：**已实现，已合入 main**（分支 `claude/order-d1b-java-names`，基于 `v2` `884bb7cfb`）。上一段：`TDD-订单改名D1a-表与列.md`。

## 1. 范围（用户 2026-12-15 定：收窄）

D1a 改了库里的表名、列名，旧实体 Java 字段名没动，靠 `@TableField` 和 `SELECT *` 的旧列名别名对上。D1b 只把**进程内**的名字对齐：

| 改 | 不改 |
|---|---|
| 五个旧实体的字段：`OrdSubOrder`、`OrdItem`、`OrdAfterSale` 的 `subOrderNo` → `storeOrderNo`、`orderNo` → `payGroupNo`；`OrdOrder.orderNo` → `payGroupNo`；`OrdAfterSaleItem.subOrderNo` → `storeOrderNo` | 类名（生成实体里已有同名的 `OrdStoreOrder`、`OrdPayGroup`，旧类合并进生成实体是 C4 的事） |
| 用到这些字段的 getter、setter、方法引用（只改接收者是这五个类的调用） | 接口的请求、返回类和事件（JSON 字段名保留到所有端切换，§7.6 第 3 条） |
| 去掉 D1a 加的 `@TableField("…")` 和 `SELECT *, store_order_no AS sub_order_no …` 别名 | `shop-base` 的端口和事件（与 near-pay 共用的发布件）、`Remote*Port` 等跨服务传输的记录类 |
| | 取值 `SUB_ORDER` → `STORE_ORDER`：跟契约一起放到所有端切换之后（D7） |

## 2. 做法

1. 五个实体改字段名。字段上加 `@JsonProperty("subOrderNo")`／`@JsonProperty("orderNo")`：这些实体有的被序列化进快照或接口，JSON 名保持不变，旧快照照样能读。
2. 编译报错逐行改：只改报错位置（按列号）上的那一个调用，同一行里别的类的 `getSubOrderNo()` 不动。
3. 去掉 `@TableField("store_order_no")` 等：字段名和列名按驼峰对上，MyBatis 的自动映射和 MyBatis-Plus 的条件都直接认。
4. 去掉七个 `SELECT *` 查询上的旧列名别名。

## 3. 核对

- 本机全量测试与同一基线（v2）比，失败的测试类相同。
- 不改库，不需要发布脚本；与 D1a 的脚本 39 没有先后要求以外的新约束。

## 4. 实施记录（2026-12-15）

- 五个实体改字段，加 `@JsonProperty` 保留 JSON 名；按编译报错逐处改调用（getter 697 处、setter 163 处、方法引用 327 处，共 195 个文件）。只改接收者是这五个类的位置，同一行里别的类的同名方法不动；`backend-plugins` 没有用到这五个类。
- 去掉 `@TableField("store_order_no")` 等和五个 Mapper 上的 `SELECT *` 旧列名别名；`RefundSourceOrderItemStorageTest` 里为别名补的列也去掉。
- 查过不经编译器的引用：MyBatis `#{…}` 没有以这五个类为参数对象的；`BeanUtils.copyProperties` 只有一处，两边是同一个类。
- 本机全量测试：7487 个用例，失败 54、出错 411，失败的用例与 v2（`5843dc7a9` 基线）逐个相同。
