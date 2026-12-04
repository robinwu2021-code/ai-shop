# Pocket 门店商品只读预览

2026-12-04 · 已实现 · 对应《门店商城双模式》PRD。

## §0 验收范围

在已拆除内嵌支付的 ai-shop 宿主上验证一个配置门店的商品清单。入口是现有的 `GET /biz/stores/{storeNo}/mall/products`。该入口允许查看商品及 SKU 上的 Plan 组件。Pocket 开店方案页使用的 `GET /biz/business-types/{typeCode}/plans` 继续使用经营类型的方案目录。

## §1 调用与授权

网关先要求商户登录。处理器再按当前会话、所选门店和 commerce:mall:browse 授权。只有这两步通过，宿主才签发限定门店与能力的只读请求。

## §2 开发清单

| 工作项 | 类或文件 | 验收依据 |
| --- | --- | --- |
| 注册所选门店的精确 GET 路径 | StorePreviewController.products | 配置门店号通过校验，其他路径保持原处理方式 |
| 查询门店和主体权限 | ShopMallAuthority.buyer、ShopCommerceStoreAdapter.current | 商户会话、经营主体与门店均须有效，拒绝时不发送请求 |
| 签名读取 platstore | PlatstoreMallClient.send | 仅声明 commerce:mall:browse 并签名会话指纹、原始主体类型与编号，浏览器令牌不向后传递 |
| 检查返回作用域、只读状态、透传目录版本 | StorePreviewController.products | 验证服务端返回的租户和门店；发布 SKU 快照原样保留 catalogVersion 可空、canProcure=false |
| 隔离 HTTP 断言 | StorePreviewControllerTest | 核验实际发出请求的签名与声明，跨店响应拒绝，未获授权时不调下游 |

## §3 配置与运行

宿主的 api profile 使用 shop.commerce.preview.enabled、store、base-url、signing-key 四个同前缀属性。签名密钥由测试宿主和对应 platstore 私有预览进程共同持有。端上提供商户会话和当前门店。签名由宿主在完成权限检查后生成。关闭 enabled 后，预览处理器不注册。预览不需要商城交易表、支付账本、门店权益写权限或后台任务。

## §5 回归证据

StorePreviewControllerTest 覆盖两条路径：签名读取时透传公开 SKU 快照并拒绝跨店响应，以及买家未获授权时下游调用次数为零。BizEndpointPermTest 同时核查配置门店路由使用统一买家授权。
