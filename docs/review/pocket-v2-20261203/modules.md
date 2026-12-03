# 业务模块与代码审查范围

按产品职责组织，同一功能可以经过多个模块。入口记录数保留同路径的不同实现、别名和不同服务，不能当作独立功能数。[各入口与表的逐行对照](module-api-db.tsv)按相同分组。

| 业务模块 | 入口记录 | 职责与核查结果 | 抽查代码 |
|---|---:|---|---|
| 餐饮 | 633 | 桌台、菜单、厨房与沽清。沽清写入校验门店、操作模式及幂等键；Pocket 正式包的餐饮主仓储仍受限，见功能对照。 | [BizSalesRestrictionController#manage](../../../backend-plugins/shop-industry-food/food-web/src/main/java/ai/neargo/shop/food/api/biz/BizSalesRestrictionController.java#L56) |
| 美业 | 111 | 预约、到店与服务执行。旧预约详情转入同一新处理器，按预约号及门店头读取；端上不同功能的接入程度另列。 | [BizAppointmentController#legacyGetAppointment](../../../backend-plugins/shop-industry-beauty/beauty-web/src/main/java/ai/neargo/shop/beauty/api/biz/BizAppointmentController.java#L149) |
| 零售 | 13 | 零售行业插件承接渠道下单、取消和目录来源。柜台业务同时使用商品、订单、库存、收款和发票模块。 | [InternalRetailChannelOrderController#prepare](../../../backend-plugins/shop-retail-commerce/src/main/java/ai/neargo/shop/retail/commerce/api/internal/InternalRetailChannelOrderController.java#L38) |
| 渠道对接 | 97 | 渠道门店及订单策略。样本在传给服务前检查允许的查询参数并解析门店范围。 | [BizChannelOrderPolicyController#list](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizChannelOrderPolicyController.java#L52) |
| 登录与身分 | 47 | 登录、切换身份及 POS PIN。改 PIN 取门店和当前操作人，登记设置或更换的结果；离线 PIN 另依赖已下载的本机资料。 | [BizPosStaffPinController#save](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizPosStaffPinController.java#L73) |
| 储值 | 231 | 品牌和门店储值方案、发行及钱包。品牌活动写入携带管理范围、币种及幂等键；服务端活动接口不能作为离线可扣款的依据。 | [BizBrandStoredValueActivityController#create](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizBrandStoredValueActivityController.java#L36) |
| 权益与卡 | 153 | 发卡、用卡及卡操作。按操作所属门店检查权限；待授权、待提交或到期的查询返回对应状态。 | [BizEntitlementUseController#query](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizEntitlementUseController.java#L110) |
| 积分 | 76 | 门店签约、积分规则及清结算。签约验证店主和条款版本；离线积分入账已被明确移出本期。 | [BizStorePointsAgreementController#sign](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/pay/BizStorePointsAgreementController.java#L52) |
| 发票 | 116 | 开立、传输及折让。离线补开传递载具的层级不一致，见 R4。 | [BizInvoiceController#issue](../../../backend/invoice/invoice-domain/src/main/java/ai/neargo/shop/invoice/api/biz/BizInvoiceController.java#L64) |
| 结算与财务 | 44 | 结算和收款账户。商户侧列表按当前主体查账户；返回账户还需分别判断审核状态。 | [BizPayoutAccountController#mine](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/api/biz/BizPayoutAccountController.java#L41) |
| 售后退款 | 68 | 现金退还及订单售后。Pocket 和 v2 对退款成功的回包不同，详见 R3。 | [BizOfflineRecordController#refundCash](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/api/biz/BizOfflineRecordController.java#L125) |
| 收款支付 | 215 | 线上支付、现金与其他方式登记。单据补传的写请求与超时回查都不兼容，详见 R2。 | [BizOfflineReceiptController#confirm](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/api/biz/BizOfflineReceiptController.java#L51) |
| 履约与物流 | 64 | 自提点、核销、运单。自提订单列表把提货点及状态交给服务查询；B 端的履约影响查询仍在契约基线内。 | [BizPickupController#orders](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizPickupController.java#L197) |
| 订单 | 138 | 门店订单和离线导入。线上详情按当前作用域取单；离线取得服务端单号的步骤缺失，见 R1。 | [BizStoreOrderController#get](../../../backend/shop-core/src/main/java/ai/neargo/shop/trade/api/biz/BizStoreOrderController.java#L83) |
| 预约与排班 | 61 | 人员、资源、预约与班表。人员列表先核门店，再以主体、门店、当前用户和分页条件查询。 | [BizPersonnelController#listPersonnel](../../../backend/shop-merchant/src/main/java/ai/neargo/shop/merchant/api/biz/BizPersonnelController.java#L56) |
| 库存 | 254 | 库存余额、单据与扣减。门店商品库存维护与库存账是两条入口；离线扣减使用服务端当前时间，见 R6。 | [BizGoodsShelfController#storeStock](../../../backend/shop-core/src/main/java/ai/neargo/shop/product/api/biz/BizGoodsShelfController.java#L102) |
| 规格与类目 | 81 | 分类树、规格及属性。分类树由商品查询控制器交给类目服务，端上商品选类依赖返回的树结构。 | [BizGoodsQueryController#categoryTree](../../../backend/shop-core/src/main/java/ai/neargo/shop/product/api/biz/BizGoodsQueryController.java#L51) |
| 商品 | 137 | 商品、SKU 与门店货架。商户详情以主体、商品号及当前门店取数。 | [BizGoodsQueryController#detail](../../../backend/shop-core/src/main/java/ai/neargo/shop/product/api/biz/BizGoodsQueryController.java#L89) |
| 营销活动 | 115 | 活动、券和客群。旧活动保存入口在常驻降价且启用相应开关时要求风险确认；版本化活动也登记了同路径，两者分别匹配 model!=unified 与 model=unified。 | [BizActivityController#save](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizActivityController.java#L75) |
| 会员 | 70 | 会员录入、查找、分群和触达。离线重号决策和客户端编号未进入现有录入请求，见 R5。 | [BizMemberController#enroll](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizMemberController.java#L153) |
| 打印与设备 | 104 | 设备、任务和重印。云端重印要求幂等键并以商户身份执行；Pocket 本机小票另走设备能力。 | [BizPrintJobCommandController#reprint](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizPrintJobCommandController.java#L47) |
| 消息通知 | 51 | 通知、已读及消息跳转。商家端读取员工消息，并按授权筛选支付消息和售后跳转。 | [BizMessageController#messages](../../../backend/shop-core/src/main/java/ai/neargo/shop/message/api/biz/BizMessageController.java#L79) |
| 评价与客服 | 34 | 评价、申诉和问题反馈。商户提交反馈时核对关联门店是否属于当前用户。 | [BizFeedbackController#submit](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizFeedbackController.java#L53) |
| 内容与媒体 | 36 | 上传、媒体资产及内容。上传按业务类型选处理器，收款凭证使用专门上传者。 | [BizUploadController#upload](../../../backend/shop-channel/src/main/java/ai/neargo/shop/channel/media/api/BizUploadController.java#L90) |
| 连锁与品牌 | 43 | 品牌、门店组及总部下发。下发创建带连锁/门店上下文和幂等键；Pocket 正式包主仓储接线见功能对照。 | [BizChainDispatchController#create](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizChainDispatchController.java#L59) |
| 套餐与计划 | 19 | 门店订阅、购买和到期状态。查询要求门店一致，将 FREE 映射到 BASE，产品四档仍须逐功能核对。 | [BizFoundationController#planStatus](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizFoundationController.java#L280) |
| 员工与角色 | 55 | 店员、角色及权限点。旧版角色修改按主体和角色代码保存权限集合；离线班次依赖设备缓存。 | [BizStaffController#legacyUpdateRole](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStaffController.java#L278) |
| 主体 | 61 | 经营主体、证照及进件。当前用户主体列表逐项补支付就绪状态，主体存在和可收款是两个验收条件。 | [BizEntityController#myEntities](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizEntityController.java#L160) |
| 风控 | 11 | 黑名单和申诉。C 端申诉取当前登录人的用户号及原因，属于服务端/小程序能力。 | [MpRiskController#appeal](../../../backend/shop-core/src/main/java/ai/neargo/shop/risk/api/mp/MpRiskController.java#L38) |
| 门店 | 186 | 门店开设、设置及离线快照。快照校验门店、分页大小，末页发同步令牌；四个路径共用处理器。 | [BizStoreSyncController#snapshot](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizStoreSyncController.java#L62) |
| 报表 | 15 | 经营指标和跨店对比。跨店比较限制统计窗口并按可见门店查询，离线日结另受订单补传制约。 | [BizCrossStoreController#compare](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizCrossStoreController.java#L118) |
| AI | 3 | 内部指标查询和会话。指标查询检查内部调用身份并解析主体、门店和账号上下文。 | [AiDataEndpoint#metricsQuery](../../../backend/shop-app/src/main/java/ai/neargo/shop/portal/internal/AiDataEndpoint.java#L146) |
| 系统 | 39 | 版本、配置和后台任务。版本接口接受平台、构建号及语言，返回 no-store 缓存策略。 | [AppVersionController#version](../../../backend/shop-core/src/main/java/ai/neargo/shop/platform/api/common/AppVersionController.java#L39) |
| 其他 | 5 | 尚未细分的管理或设备入口。解绑当前设备由会话和设备头定位，并校验门店。 | [BizDeviceController#unbind](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/portal/biz/BizDeviceController.java#L73) |
| 运行环境与模拟服务 | 84 | Actuator、静态资源、部署代理、模拟服务单列。它们不代表 Pocket 的业务承诺。 | [Actuator](../../../backend-plugins/shop-industry-beauty/beauty-server/src/main/resources/application.yml#L25) |

沿用仓库 API 生成器的路径分组，并按实现校正零售内部服务、角色权限点、离线库存、行业套餐和主体送审。横跨多域的端点按一个主模块计数；源码组件列保留实际实现位置。触达表在最终审查提交重新执行仓库 gen-api-db-map.py 的方法级静态追踪，只在方法、路径和处理器三者相符时关联。空值包括远程调用、端口待展开和纯计算；逐表证据见数据库清单。每模块抽查一处代表性入口；离线交易另核至请求对象、服务和客户端调度。
