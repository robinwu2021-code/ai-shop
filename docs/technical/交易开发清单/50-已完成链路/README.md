# 50 已完成链路 · S1 商品（API → 数据库）

> 生成：`python3 backend/scripts/gen-done-chains.py`（直接解析源码；实测 SQL 来自 `GoodsReadIndustryFlowTest` 写出的 `shop-app/target/goods-read-sql.tsv`，跑过测试再生成会刷新）。
> 明细：[chains.tsv](chains.tsv)（一端点一行，完整调用链）· [实测SQL.tsv](实测SQL.tsv)（三行业每次请求的 SQL 条数与各表条数）。
> 上一层：[重构方案 §8](../40-重构方案.md) · 下一层：[理想表清单](../30-清理/理想表清单.md)。

## 1 统计

- 已迁端点 **31** 个（商家端 24、运营端 6、C 端 1）；Pocket 在用 12 个（全是零售页面）。
- 碰到的交易库表 **11** 张：`prd_catalog_item`, `prd_category`, `prd_goods`, `prd_goods_revision`, `prd_service_definition`, `prd_sku`, `prd_spec_dim`, `prd_spec_usage`, `prd_spec_value`, `prd_standard_goods`, `prd_store_sku`。
- 每次请求的 SQL 含鉴权与门店上下文的固定开销（`mch_account`、`mch_entity`、`mch_store`、`cmt_pickup_point` 约 6 条），商品相关只占其余部分；列表一页 2 件与 5 件条数相同（测试断言）。
- 条数随缓存冷热有 ±1 浮动（类目类型等进程内缓存是否已热），比较时看同一轮的数。

## 2 端点一览

| 端点 | Controller | Pocket 页面 | 交易库表 | 其他模块端口 | 实测 SQL |
|---|---|---|---|---|---|
| `GET /biz/category/tree` | BizGoodsController#categoryTree | 零售 W06 分类 | prd_category | — | 零售:7 |
| `GET /biz/cross-store/compare` | BizCrossStoreController#compare | — | prd_store_sku | — | — |
| `GET /biz/goods` | BizGoodsController#list | — | prd_catalog_item, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_store_sku | CampaignPort.catalogFlashPrices, MerchantQueryPort.find, ObjectProvider.getIfAvailable | 美业:20；零售:19（2 件）；零售:19（5 件）；餐饮:19 |
| `POST /biz/goods/describe` | BizGoodsController#describe | — | prd_category | — | — |
| `POST /biz/goods/recognize` | BizGoodsController#recognize | — | prd_category | — | — |
| `POST /biz/goods/zip-plan` | BizGoodsController#zipPlan | — | prd_category | — | — |
| `GET /biz/goods/{goodsNo}` | BizGoodsController#detail | 零售 W02 编辑商品 | prd_catalog_item, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_store_sku | CampaignPort.flashPrices, MerchantQueryPort.find | 美业:18；零售:17；餐饮:17 |
| `GET /biz/goods/{goodsNo}/draft` | BizGoodsController#draft | 零售 W02 编辑商品 | prd_goods, prd_goods_revision | — | 零售:8 |
| `GET /biz/goods/{goodsNo}/pay-mode` | BizGoodsController#payMode | — | prd_goods | — | — |
| `PUT /biz/goods/{goodsNo}/pay-mode` | BizGoodsController#setPayMode | — | prd_goods | StoreOwnershipWritePort.lockAndCheck, StoreOwnershipWritePort.lockEntityAndCheck | — |
| `POST /biz/goods/{goodsNo}/presale` | BizGoodsController#presale | — | prd_catalog_item, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_store_sku | CampaignPort.flashPrices, MerchantQueryPort.find, StoreOwnershipWritePort.lockAndCheck, StoreOwnershipWritePort.lockEntityAndCheck | — |
| `POST /biz/goods/{goodsNo}/stock` | BizGoodsController#stock | — | prd_catalog_item, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_store_sku | CampaignPort.flashPrices, MerchantQueryPort.find, ObjectProvider.getIfAvailable, StoreOwnershipWritePort.lockAndCheck, StoreOwnershipWritePort.lockEntityAndCheck | — |
| `POST /biz/goods/{goodsNo}/store-price` | BizGoodsController#storePrice | 零售 W01 商品管理 | prd_catalog_item, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_store_sku | CampaignPort.flashPrices, MerchantQueryPort.find, StoreOwnershipWritePort.lockAndCheck, StoreOwnershipWritePort.lockEntityAndCheck | — |
| `POST /biz/goods/{goodsNo}/store-stock` | BizGoodsController#storeStock | 零售 H05 收银选商品 | prd_catalog_item, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_store_sku | CampaignPort.flashPrices, MerchantQueryPort.find, ObjectProvider.getIfAvailable, StoreOwnershipWritePort.lockAndCheck, StoreOwnershipWritePort.lockEntityAndCheck | — |
| `POST /biz/goods/{goodsNo}/toggle` | BizGoodsController#toggle | 零售 W01 商品管理 | prd_catalog_item, prd_category, prd_goods, prd_goods_revision, prd_service_definition, prd_sku, prd_spec_dim, prd_spec_usage, prd_spec_value, prd_store_sku | AdmissionPort.requireListingAllowed, CampaignPort.flashPrices, MerchantQueryPort.activeStoreNos, MerchantQueryPort.authorizedCategoryCodes, MerchantQueryPort.find, MerchantQueryPort.hasExpiredQualification, MerchantQueryPort.storeNames, MerchantQueryPort.storeNos, PlatformSwitchPort.bool, StoreCategoryPort.categoryNosOf, StoreOwnershipWritePort.lockAndCheck, StoreOwnershipWritePort.lockEntityAndCheck | — |
| `GET /biz/my-spec-dims` | BizGoodsController#myDims | 零售 W07 规格 | prd_goods, prd_spec_dim, prd_spec_value | — | 零售:7 |
| `POST /biz/my-spec-dims/{dimNo}/archive` | BizGoodsController#archiveMyDim | 零售 W07 规格 | prd_goods, prd_spec_dim | — | — |
| `POST /biz/my-spec-dims/{dimNo}/rename` | BizGoodsController#renameMyDim | 零售 W07 规格 | prd_spec_dim | — | — |
| `GET /biz/qualifications` | BizMerchantController#qualifications | — | prd_category | — | — |
| `POST /biz/spec-dims` | BizGoodsController#addSpecDim | 零售 W07 规格 | prd_spec_dim, prd_spec_value | — | — |
| `GET /biz/spec-templates` | BizGoodsController#specTemplates | — | prd_category, prd_spec_dim, prd_spec_usage, prd_spec_value | — | — |
| `POST /biz/spec-templates` | BizGoodsController#saveSpecTemplate | — | prd_spec_dim, prd_spec_usage, prd_spec_value | — | — |
| `POST /biz/spec-values` | BizGoodsController#addSpecValue | 零售 W07 规格 | prd_spec_dim, prd_spec_value | — | — |
| `GET /biz/spu-std` | BizGoodsController#spuStd | 零售 W03 新增商品 | prd_category, prd_goods, prd_standard_goods | — | 零售:7 |
| `GET /mp/category/tree` | MpCatalogController#categoryTree | — | prd_category | — | — |
| `GET /ops/category-pay-modes` | OpsCategoryPolicyController#categoryPayModes | — | prd_category | — | — |
| `GET /ops/spu-std` | OpsSpuStdController#list | — | prd_category, prd_goods, prd_standard_goods | — | — |
| `POST /ops/spu-std` | OpsSpuStdController#save | — | prd_category, prd_goods, prd_standard_goods | — | — |
| `POST /ops/spu-std/bulk-status` | OpsSpuStdController#bulkStatus | — | prd_standard_goods | — | — |
| `POST /ops/spu-std/{stdNo}/archive` | OpsSpuStdController#archive | — | prd_category, prd_goods, prd_standard_goods | — | — |
| `POST /ops/spu-std/{stdNo}/unarchive` | OpsSpuStdController#unarchive | — | prd_category, prd_goods, prd_standard_goods | — | — |

## 3 调用链

### `GET /biz/category/tree`

- BizGoodsController#categoryTree
  - CategoryTreeServiceImpl#tree
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getParentNo
  - PrdCategory#getCategoryNo
  - PrdCategory#getLevel
  - PrdCategory#getName
  - PrdCategory#getIcon
  - PrdCategory#getSort
  - PrdCategory#getTemplate
  - PrdCategory#getRequiredCode
  - PrdCategory#getQualificationRequired

### `GET /biz/cross-store/compare`

- BizCrossStoreController#compare
  - MerchantShelfQueryServiceImpl#outOfStockCountByStore
  - StoreSkuMapper.selectList → prd_store_sku

### `GET /biz/goods`

- BizGoodsController#list
  - MerchantGoodsListServiceImpl#list
  - MerchantGoodsFilters#storeScopedSale
  - PrdCatalogItem#getStoreNo
  - CatalogItemMapper.selectList → prd_catalog_item
  - PrdCatalogItem#getEnabled
  - MerchantGoodsFilters#status
  - MerchantGoodsFilters#excludeOffSaleHere
  - MerchantGoodsFilters#outOfStockGoodsNos
  - GoodsSkuStock#homeSkusOfEntity
  - SkuMapper.selectList → prd_sku
  - GoodsMapper.selectList → prd_goods
  - GoodsSkuStock#defaultAvailable
  - PrdGoods#getGoodsNo
  - StoreSkuMapper.selectList → prd_store_sku
  - PrdStoreSku#getSellableQty
  - PrdStoreSku#getLockedQty
  - GoodsMapper.selectPage → prd_goods
  - GoodsSkuStock#allMarketSkus
  - GoodsSkuStock#homeOnly
  - GoodsDetailAssembler#base
  - PrdGoods#getEntityNo
  - PrdGoods#getTitle
  - PrdGoods#getSubtitle
  - PrdGoods#getCover
  - PrdGoods#getImages
  - PrdGoods#getDetail
  - PrdGoods#getDetailImages
  - PrdGoods#getType
  - PrdGoods#getCategoryNo
  - PrdGoods#getRating
  - PrdGoods#getRatingCount
  - PrdGoods#getFulfillments
  - PrdGoods#getSpecGroups
  - PrdSku#getSkuNo
  - PrdGoods#getSales
  - PrdGoods#getCutoffAt
  - PrdGoods#getArrivalDesc
  - PrdGoods#getWeighed
  - PrdGoods#getOrigin
  - PrdGoods#getDurationMin
  - PrdGoods#getStoreName
  - PrdGoods#getLimitPerUser
  - PrdGoods#getOnSale
  - PrdGoods#getParams
  - PrdGoods#getSaleMode
  - PrdGoods#getRestrictedRegions
  - PrdSku#getOptionValues
  - PrdSku#getSpec
  - PrdSku#getOriginPrice
  - PrdSku#getNominalGram
  - PrdSku#getSaleUnit
  - PrdSku#getPrice
  - PrdGoods#getGroupPriceMinor
  - PrdGoods#getGroupMinCount
  - GoodsDetailAssembler#brief
  - MerchantGoodsView#ofAll
  - GoodsSkuStock#storePrices
  - GoodsSkuStock#perStoreRows
  - GoodsRevisionMapper.selectList → prd_goods_revision
  - ServiceDefinitionMapper.selectList → prd_service_definition
  - Overlay#storeRows
  - GoodsVO#goodsNo
  - GoodsVO#title
  - GoodsVO#subtitle
  - GoodsVO#cover
  - GoodsVO#images
  - GoodsVO#detail
  - GoodsVO#detailImages
  - GoodsVO#type
  - GoodsVO#categoryNo
  - GoodsVO#merchant
  - GoodsVO#rating
  - GoodsVO#ratingCount
  - GoodsVO#price
  - GoodsVO#originPrice
  - GoodsVO#fulfillments
  - GoodsVO#specGroups
  - Overlay#marketSkus
  - GoodsVO#skus
  - GoodsVO#sales
  - GoodsVO#cutoffAt
  - GoodsVO#arrivalDesc
  - GoodsVO#weighed
  - GoodsVO#origin
  - GoodsVO#durationMin
  - GoodsVO#storeName
  - GoodsVO#limitPerUser
  - GoodsVO#onSale
  - GoodsDetailAssembler#stringMap
  - PrdGoods#getTitleI18n
  - PrdGoods#getSubtitleI18n
  - PrdGoods#getStdNo
  - PrdGoods#getAuditReason
  - GoodsDetailAssembler#params
  - Overlay#drafted
  - GoodsVO#saleMode
  - GoodsVO#restrictedRegions
  - PrdGoods#getFreightTemplateNo
  - Overlay#definitionOwned
  - Overlay#perStore
  - Overlay#storePrices
  - PrdGoods#getAuditStatus

### `POST /biz/goods/describe`

- BizGoodsController#describe
  - CategoryTreeServiceImpl#tree
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getParentNo
  - PrdCategory#getCategoryNo
  - PrdCategory#getLevel
  - PrdCategory#getName
  - PrdCategory#getIcon
  - PrdCategory#getSort
  - PrdCategory#getTemplate
  - PrdCategory#getRequiredCode
  - PrdCategory#getQualificationRequired

### `POST /biz/goods/recognize`

- BizGoodsController#recognize
  - CategoryTreeServiceImpl#tree
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getParentNo
  - PrdCategory#getCategoryNo
  - PrdCategory#getLevel
  - PrdCategory#getName
  - PrdCategory#getIcon
  - PrdCategory#getSort
  - PrdCategory#getTemplate
  - PrdCategory#getRequiredCode
  - PrdCategory#getQualificationRequired

### `POST /biz/goods/zip-plan`

- BizGoodsController#zipPlan
  - CategoryTreeServiceImpl#tree
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getParentNo
  - PrdCategory#getCategoryNo
  - PrdCategory#getLevel
  - PrdCategory#getName
  - PrdCategory#getIcon
  - PrdCategory#getSort
  - PrdCategory#getTemplate
  - PrdCategory#getRequiredCode
  - PrdCategory#getQualificationRequired

### `GET /biz/goods/{goodsNo}`

- BizGoodsController#detail
  - MerchantGoodsQueryServiceImpl#detail
  - GoodsSkuStock#allMarketSkus
  - SkuMapper.selectList → prd_sku
  - GoodsSkuStock#homeOnly
  - GoodsDetailAssembler#base
  - PrdGoods#getEntityNo
  - PrdGoods#getGoodsNo
  - PrdGoods#getTitle
  - PrdGoods#getSubtitle
  - PrdGoods#getCover
  - PrdGoods#getImages
  - PrdGoods#getDetail
  - PrdGoods#getDetailImages
  - PrdGoods#getType
  - PrdGoods#getCategoryNo
  - PrdGoods#getRating
  - PrdGoods#getRatingCount
  - PrdGoods#getFulfillments
  - PrdGoods#getSpecGroups
  - PrdSku#getSkuNo
  - PrdGoods#getSales
  - PrdGoods#getCutoffAt
  - PrdGoods#getArrivalDesc
  - PrdGoods#getWeighed
  - PrdGoods#getOrigin
  - PrdGoods#getDurationMin
  - PrdGoods#getStoreName
  - PrdGoods#getLimitPerUser
  - PrdGoods#getOnSale
  - PrdGoods#getParams
  - PrdGoods#getSaleMode
  - PrdGoods#getRestrictedRegions
  - PrdSku#getOptionValues
  - PrdSku#getSpec
  - PrdSku#getOriginPrice
  - PrdSku#getNominalGram
  - PrdSku#getSaleUnit
  - PrdSku#getPrice
  - PrdGoods#getGroupPriceMinor
  - PrdGoods#getGroupMinCount
  - GoodsSkuStock#defaultAvailable
  - StoreSkuMapper.selectList → prd_store_sku
  - PrdStoreSku#getSellableQty
  - PrdStoreSku#getLockedQty
  - MerchantGoodsView#of
  - GoodsSkuStock#storePrices
  - GoodsSkuStock#perStoreRows
  - CatalogItemMapper.selectList → prd_catalog_item
  - GoodsRevisionMapper.selectList → prd_goods_revision
  - ServiceDefinitionMapper.selectList → prd_service_definition
  - Overlay#storeRows
  - GoodsVO#goodsNo
  - GoodsVO#title
  - GoodsVO#subtitle
  - GoodsVO#cover
  - GoodsVO#images
  - GoodsVO#detail
  - GoodsVO#detailImages
  - GoodsVO#type
  - GoodsVO#categoryNo
  - GoodsVO#merchant
  - GoodsVO#rating
  - GoodsVO#ratingCount
  - GoodsVO#price
  - GoodsVO#originPrice
  - GoodsVO#fulfillments
  - GoodsVO#specGroups
  - Overlay#marketSkus
  - GoodsVO#skus
  - GoodsVO#sales
  - GoodsVO#cutoffAt
  - GoodsVO#arrivalDesc
  - GoodsVO#weighed
  - GoodsVO#origin
  - GoodsVO#durationMin
  - GoodsVO#storeName
  - GoodsVO#limitPerUser
  - GoodsVO#onSale
  - GoodsDetailAssembler#stringMap
  - PrdGoods#getTitleI18n
  - PrdGoods#getSubtitleI18n
  - PrdGoods#getStdNo
  - PrdGoods#getAuditReason
  - GoodsDetailAssembler#params
  - Overlay#drafted
  - GoodsVO#saleMode
  - GoodsVO#restrictedRegions
  - PrdGoods#getFreightTemplateNo
  - Overlay#definitionOwned
  - Overlay#perStore
  - Overlay#storePrices
  - PrdGoods#getAuditStatus
  - GoodsMapper.selectOne → prd_goods

### `GET /biz/goods/{goodsNo}/draft`

- BizGoodsController#draft
  - MerchantGoodsQueryServiceImpl#draft
  - MerchantGoodsView#draft
  - GoodsRevisionMapper.selectOne → prd_goods_revision
  - GoodsMapper.selectOne → prd_goods

### `GET /biz/goods/{goodsNo}/pay-mode`

- BizGoodsController#payMode
  - MerchantGoodsSettingsServiceImpl#payModes
  - GoodsDetailAssembler#strings
  - GoodsWriteSupport#mine
  - GoodsMapper.selectOne → prd_goods

### `PUT /biz/goods/{goodsNo}/pay-mode`

- BizGoodsController#setPayMode
  - MerchantGoodsSettingsServiceImpl#setPayModes
  - GoodsWriteSupport#lockOwnership
  - GoodsWriteSupport#mine
  - GoodsMapper.selectOne → prd_goods
  - GoodsMapper.update → prd_goods

### `POST /biz/goods/{goodsNo}/presale`

- BizGoodsController#presale
  - MerchantGoodsSettingsServiceImpl#savePresaleCutoff
  - GoodsWriteSupport#lockOwnership
  - GoodsWriteSupport#mine
  - GoodsMapper.selectOne → prd_goods
  - GoodsWriteSupport#update
  - PrdGoods#getEntityNo
  - PrdGoods#getStoreNo
  - GoodsMapper.updateById → prd_goods
  - MerchantGoodsQueryServiceImpl#detail
  - GoodsSkuStock#allMarketSkus
  - SkuMapper.selectList → prd_sku
  - GoodsSkuStock#homeOnly
  - GoodsDetailAssembler#base
  - PrdGoods#getGoodsNo
  - PrdGoods#getTitle
  - PrdGoods#getSubtitle
  - PrdGoods#getCover
  - PrdGoods#getImages
  - PrdGoods#getDetail
  - PrdGoods#getDetailImages
  - PrdGoods#getType
  - PrdGoods#getCategoryNo
  - PrdGoods#getRating
  - PrdGoods#getRatingCount
  - PrdGoods#getFulfillments
  - PrdGoods#getSpecGroups
  - PrdSku#getSkuNo
  - PrdGoods#getSales
  - PrdGoods#getCutoffAt
  - PrdGoods#getArrivalDesc
  - PrdGoods#getWeighed
  - PrdGoods#getOrigin
  - PrdGoods#getDurationMin
  - PrdGoods#getStoreName
  - PrdGoods#getLimitPerUser
  - PrdGoods#getOnSale
  - PrdGoods#getParams
  - PrdGoods#getSaleMode
  - PrdGoods#getRestrictedRegions
  - PrdSku#getOptionValues
  - PrdSku#getSpec
  - PrdSku#getOriginPrice
  - PrdSku#getNominalGram
  - PrdSku#getSaleUnit
  - PrdSku#getPrice
  - PrdGoods#getGroupPriceMinor
  - PrdGoods#getGroupMinCount
  - GoodsSkuStock#defaultAvailable
  - StoreSkuMapper.selectList → prd_store_sku
  - PrdStoreSku#getSellableQty
  - PrdStoreSku#getLockedQty
  - MerchantGoodsView#of
  - GoodsSkuStock#storePrices
  - GoodsSkuStock#perStoreRows
  - CatalogItemMapper.selectList → prd_catalog_item
  - GoodsRevisionMapper.selectList → prd_goods_revision
  - ServiceDefinitionMapper.selectList → prd_service_definition
  - Overlay#storeRows
  - GoodsVO#goodsNo
  - GoodsVO#title
  - GoodsVO#subtitle
  - GoodsVO#cover
  - GoodsVO#images
  - GoodsVO#detail
  - GoodsVO#detailImages
  - GoodsVO#type
  - GoodsVO#categoryNo
  - GoodsVO#merchant
  - GoodsVO#rating
  - GoodsVO#ratingCount
  - GoodsVO#price
  - GoodsVO#originPrice
  - GoodsVO#fulfillments
  - GoodsVO#specGroups
  - Overlay#marketSkus
  - GoodsVO#skus
  - GoodsVO#sales
  - GoodsVO#cutoffAt
  - GoodsVO#arrivalDesc
  - GoodsVO#weighed
  - GoodsVO#origin
  - GoodsVO#durationMin
  - GoodsVO#storeName
  - GoodsVO#limitPerUser
  - GoodsVO#onSale
  - GoodsDetailAssembler#stringMap
  - PrdGoods#getTitleI18n
  - PrdGoods#getSubtitleI18n
  - PrdGoods#getStdNo
  - PrdGoods#getAuditReason
  - GoodsDetailAssembler#params
  - Overlay#drafted
  - GoodsVO#saleMode
  - GoodsVO#restrictedRegions
  - PrdGoods#getFreightTemplateNo
  - Overlay#definitionOwned
  - Overlay#perStore
  - Overlay#storePrices
  - PrdGoods#getAuditStatus

### `POST /biz/goods/{goodsNo}/stock`

- BizGoodsController#stock
  - MerchantGoodsStoreServiceImpl#saveStock
  - GoodsWriteSupport#lockOwnership
  - GoodsWriteSupport#mine
  - GoodsMapper.selectOne → prd_goods
  - MerchantGoodsQueryServiceImpl#detail
  - GoodsSkuStock#allMarketSkus
  - SkuMapper.selectList → prd_sku
  - GoodsSkuStock#homeOnly
  - GoodsDetailAssembler#base
  - PrdGoods#getEntityNo
  - PrdGoods#getGoodsNo
  - PrdGoods#getTitle
  - PrdGoods#getSubtitle
  - PrdGoods#getCover
  - PrdGoods#getImages
  - PrdGoods#getDetail
  - PrdGoods#getDetailImages
  - PrdGoods#getType
  - PrdGoods#getCategoryNo
  - PrdGoods#getRating
  - PrdGoods#getRatingCount
  - PrdGoods#getFulfillments
  - PrdGoods#getSpecGroups
  - PrdSku#getSkuNo
  - PrdGoods#getSales
  - PrdGoods#getCutoffAt
  - PrdGoods#getArrivalDesc
  - PrdGoods#getWeighed
  - PrdGoods#getOrigin
  - PrdGoods#getDurationMin
  - PrdGoods#getStoreName
  - PrdGoods#getLimitPerUser
  - PrdGoods#getOnSale
  - PrdGoods#getParams
  - PrdGoods#getSaleMode
  - PrdGoods#getRestrictedRegions
  - PrdSku#getOptionValues
  - PrdSku#getSpec
  - PrdSku#getOriginPrice
  - PrdSku#getNominalGram
  - PrdSku#getSaleUnit
  - PrdSku#getPrice
  - PrdGoods#getGroupPriceMinor
  - PrdGoods#getGroupMinCount
  - GoodsSkuStock#defaultAvailable
  - StoreSkuMapper.selectList → prd_store_sku
  - PrdStoreSku#getSellableQty
  - PrdStoreSku#getLockedQty
  - MerchantGoodsView#of
  - GoodsSkuStock#storePrices
  - GoodsSkuStock#perStoreRows
  - CatalogItemMapper.selectList → prd_catalog_item
  - GoodsRevisionMapper.selectList → prd_goods_revision
  - ServiceDefinitionMapper.selectList → prd_service_definition
  - Overlay#storeRows
  - GoodsVO#goodsNo
  - GoodsVO#title
  - GoodsVO#subtitle
  - GoodsVO#cover
  - GoodsVO#images
  - GoodsVO#detail
  - GoodsVO#detailImages
  - GoodsVO#type
  - GoodsVO#categoryNo
  - GoodsVO#merchant
  - GoodsVO#rating
  - GoodsVO#ratingCount
  - GoodsVO#price
  - GoodsVO#originPrice
  - GoodsVO#fulfillments
  - GoodsVO#specGroups
  - Overlay#marketSkus
  - GoodsVO#skus
  - GoodsVO#sales
  - GoodsVO#cutoffAt
  - GoodsVO#arrivalDesc
  - GoodsVO#weighed
  - GoodsVO#origin
  - GoodsVO#durationMin
  - GoodsVO#storeName
  - GoodsVO#limitPerUser
  - GoodsVO#onSale
  - GoodsDetailAssembler#stringMap
  - PrdGoods#getTitleI18n
  - PrdGoods#getSubtitleI18n
  - PrdGoods#getStdNo
  - PrdGoods#getAuditReason
  - GoodsDetailAssembler#params
  - Overlay#drafted
  - GoodsVO#saleMode
  - GoodsVO#restrictedRegions
  - PrdGoods#getFreightTemplateNo
  - Overlay#definitionOwned
  - Overlay#perStore
  - Overlay#storePrices
  - PrdGoods#getAuditStatus
  - StoreSkuWrites#storeManaged
  - StoreSkuMapper.selectCount → prd_store_sku
  - StockPortImpl#setOnHand
  - StoreSkuMapper.lockSkuStoresCurrent → prd_store_sku
  - StoreSkuMapper.setStock → prd_store_sku
  - SkuMapper.lockSkuCurrent → prd_sku
  - StoreSkuMapper.startStoreStock → prd_store_sku
  - SkuMapper.setStock → prd_sku
  - SkuMapper.selectOne → prd_sku
  - StoreSkuWrites#startStoreStock
  - StoreSkuMapper.update → prd_store_sku
  - PrdStoreSku#setEntityNo
  - PrdStoreSku#setStoreNo
  - PrdStoreSku#setSkuNo
  - PrdStoreSku#setMarket
  - PrdStoreSku#setSellableQty
  - PrdStoreSku#setLockedQty
  - StoreSkuMapper.selectOne → prd_store_sku
  - StoreSkuMapper.insert → prd_store_sku
  - StoreSkuSqlMapper#restoreCancelledPrice
  - GoodsSkuStock#homeMarket
  - SkuMapper.selectCount → prd_sku

### `POST /biz/goods/{goodsNo}/store-price`

- BizGoodsController#storePrice
  - MerchantGoodsStoreServiceImpl#saveStorePrice
  - GoodsWriteSupport#lockOwnership
  - GoodsWriteSupport#mine
  - GoodsMapper.selectOne → prd_goods
  - StoreSkuWrites#find
  - StoreSkuMapper.selectOne → prd_store_sku
  - GoodsSkuStock#homeMarket
  - StoreSkuWrites#setPrice
  - StoreSkuMapper.update → prd_store_sku
  - MerchantGoodsQueryServiceImpl#detail
  - GoodsSkuStock#allMarketSkus
  - SkuMapper.selectList → prd_sku
  - GoodsSkuStock#homeOnly
  - GoodsDetailAssembler#base
  - PrdGoods#getEntityNo
  - PrdGoods#getGoodsNo
  - PrdGoods#getTitle
  - PrdGoods#getSubtitle
  - PrdGoods#getCover
  - PrdGoods#getImages
  - PrdGoods#getDetail
  - PrdGoods#getDetailImages
  - PrdGoods#getType
  - PrdGoods#getCategoryNo
  - PrdGoods#getRating
  - PrdGoods#getRatingCount
  - PrdGoods#getFulfillments
  - PrdGoods#getSpecGroups
  - PrdSku#getSkuNo
  - PrdGoods#getSales
  - PrdGoods#getCutoffAt
  - PrdGoods#getArrivalDesc
  - PrdGoods#getWeighed
  - PrdGoods#getOrigin
  - PrdGoods#getDurationMin
  - PrdGoods#getStoreName
  - PrdGoods#getLimitPerUser
  - PrdGoods#getOnSale
  - PrdGoods#getParams
  - PrdGoods#getSaleMode
  - PrdGoods#getRestrictedRegions
  - PrdSku#getOptionValues
  - PrdSku#getSpec
  - PrdSku#getOriginPrice
  - PrdSku#getNominalGram
  - PrdSku#getSaleUnit
  - PrdSku#getPrice
  - PrdGoods#getGroupPriceMinor
  - PrdGoods#getGroupMinCount
  - GoodsSkuStock#defaultAvailable
  - StoreSkuMapper.selectList → prd_store_sku
  - PrdStoreSku#getSellableQty
  - PrdStoreSku#getLockedQty
  - MerchantGoodsView#of
  - GoodsSkuStock#storePrices
  - GoodsSkuStock#perStoreRows
  - CatalogItemMapper.selectList → prd_catalog_item
  - GoodsRevisionMapper.selectList → prd_goods_revision
  - ServiceDefinitionMapper.selectList → prd_service_definition
  - Overlay#storeRows
  - GoodsVO#goodsNo
  - GoodsVO#title
  - GoodsVO#subtitle
  - GoodsVO#cover
  - GoodsVO#images
  - GoodsVO#detail
  - GoodsVO#detailImages
  - GoodsVO#type
  - GoodsVO#categoryNo
  - GoodsVO#merchant
  - GoodsVO#rating
  - GoodsVO#ratingCount
  - GoodsVO#price
  - GoodsVO#originPrice
  - GoodsVO#fulfillments
  - GoodsVO#specGroups
  - Overlay#marketSkus
  - GoodsVO#skus
  - GoodsVO#sales
  - GoodsVO#cutoffAt
  - GoodsVO#arrivalDesc
  - GoodsVO#weighed
  - GoodsVO#origin
  - GoodsVO#durationMin
  - GoodsVO#storeName
  - GoodsVO#limitPerUser
  - GoodsVO#onSale
  - GoodsDetailAssembler#stringMap
  - PrdGoods#getTitleI18n
  - PrdGoods#getSubtitleI18n
  - PrdGoods#getStdNo
  - PrdGoods#getAuditReason
  - GoodsDetailAssembler#params
  - Overlay#drafted
  - GoodsVO#saleMode
  - GoodsVO#restrictedRegions
  - PrdGoods#getFreightTemplateNo
  - Overlay#definitionOwned
  - Overlay#perStore
  - Overlay#storePrices
  - PrdGoods#getAuditStatus
  - StoreSkuWrites#insertReviving
  - StoreSkuMapper.insert → prd_store_sku
  - StoreSkuSqlMapper#restoreCancelledPrice
  - SkuMapper.selectCount → prd_sku

### `POST /biz/goods/{goodsNo}/store-stock`

- BizGoodsController#storeStock
  - MerchantGoodsStoreServiceImpl#saveStoreStock
  - GoodsWriteSupport#lockOwnership
  - GoodsWriteSupport#mine
  - GoodsMapper.selectOne → prd_goods
  - StoreSkuWrites#startStoreStock
  - StoreSkuMapper.update → prd_store_sku
  - PrdStoreSku#setEntityNo
  - PrdStoreSku#setStoreNo
  - PrdStoreSku#setSkuNo
  - PrdStoreSku#setMarket
  - PrdStoreSku#setSellableQty
  - PrdStoreSku#setLockedQty
  - StoreSkuMapper.selectOne → prd_store_sku
  - StoreSkuMapper.insert → prd_store_sku
  - StoreSkuSqlMapper#restoreCancelledPrice
  - GoodsSkuStock#homeMarket
  - StockPortImpl#setOnHand
  - StoreSkuMapper.lockSkuStoresCurrent → prd_store_sku
  - StoreSkuMapper.setStock → prd_store_sku
  - SkuMapper.lockSkuCurrent → prd_sku
  - StoreSkuMapper.startStoreStock → prd_store_sku
  - SkuMapper.setStock → prd_sku
  - StoreSkuMapper.selectCount → prd_store_sku
  - SkuMapper.selectOne → prd_sku
  - MerchantGoodsQueryServiceImpl#detail
  - GoodsSkuStock#allMarketSkus
  - SkuMapper.selectList → prd_sku
  - GoodsSkuStock#homeOnly
  - GoodsDetailAssembler#base
  - PrdGoods#getEntityNo
  - PrdGoods#getGoodsNo
  - PrdGoods#getTitle
  - PrdGoods#getSubtitle
  - PrdGoods#getCover
  - PrdGoods#getImages
  - PrdGoods#getDetail
  - PrdGoods#getDetailImages
  - PrdGoods#getType
  - PrdGoods#getCategoryNo
  - PrdGoods#getRating
  - PrdGoods#getRatingCount
  - PrdGoods#getFulfillments
  - PrdGoods#getSpecGroups
  - PrdSku#getSkuNo
  - PrdGoods#getSales
  - PrdGoods#getCutoffAt
  - PrdGoods#getArrivalDesc
  - PrdGoods#getWeighed
  - PrdGoods#getOrigin
  - PrdGoods#getDurationMin
  - PrdGoods#getStoreName
  - PrdGoods#getLimitPerUser
  - PrdGoods#getOnSale
  - PrdGoods#getParams
  - PrdGoods#getSaleMode
  - PrdGoods#getRestrictedRegions
  - PrdSku#getOptionValues
  - PrdSku#getSpec
  - PrdSku#getOriginPrice
  - PrdSku#getNominalGram
  - PrdSku#getSaleUnit
  - PrdSku#getPrice
  - PrdGoods#getGroupPriceMinor
  - PrdGoods#getGroupMinCount
  - GoodsSkuStock#defaultAvailable
  - StoreSkuMapper.selectList → prd_store_sku
  - PrdStoreSku#getSellableQty
  - PrdStoreSku#getLockedQty
  - MerchantGoodsView#of
  - GoodsSkuStock#storePrices
  - GoodsSkuStock#perStoreRows
  - CatalogItemMapper.selectList → prd_catalog_item
  - GoodsRevisionMapper.selectList → prd_goods_revision
  - ServiceDefinitionMapper.selectList → prd_service_definition
  - Overlay#storeRows
  - GoodsVO#goodsNo
  - GoodsVO#title
  - GoodsVO#subtitle
  - GoodsVO#cover
  - GoodsVO#images
  - GoodsVO#detail
  - GoodsVO#detailImages
  - GoodsVO#type
  - GoodsVO#categoryNo
  - GoodsVO#merchant
  - GoodsVO#rating
  - GoodsVO#ratingCount
  - GoodsVO#price
  - GoodsVO#originPrice
  - GoodsVO#fulfillments
  - GoodsVO#specGroups
  - Overlay#marketSkus
  - GoodsVO#skus
  - GoodsVO#sales
  - GoodsVO#cutoffAt
  - GoodsVO#arrivalDesc
  - GoodsVO#weighed
  - GoodsVO#origin
  - GoodsVO#durationMin
  - GoodsVO#storeName
  - GoodsVO#limitPerUser
  - GoodsVO#onSale
  - GoodsDetailAssembler#stringMap
  - PrdGoods#getTitleI18n
  - PrdGoods#getSubtitleI18n
  - PrdGoods#getStdNo
  - PrdGoods#getAuditReason
  - GoodsDetailAssembler#params
  - Overlay#drafted
  - GoodsVO#saleMode
  - GoodsVO#restrictedRegions
  - PrdGoods#getFreightTemplateNo
  - Overlay#definitionOwned
  - Overlay#perStore
  - Overlay#storePrices
  - PrdGoods#getAuditStatus
  - SkuMapper.selectCount → prd_sku

### `POST /biz/goods/{goodsNo}/toggle`

- BizGoodsController#toggle
  - MerchantGoodsToggleServiceImpl#toggle
  - GoodsWriteSupport#lockOwnership
  - GoodsWriteSupport#mine
  - GoodsMapper.selectOne → prd_goods
  - ListingGate#requireListable
  - CategoryServiceImpl#requiredCodeOf
  - CategoryMapper.selectOne → prd_category
  - PrdCategory#getRequiredCode
  - CategoryServiceImpl#isActive
  - PrdCategory#getStatus
  - CategoryTreeServiceImpl#tree
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getParentNo
  - PrdCategory#getCategoryNo
  - PrdCategory#getLevel
  - PrdCategory#getName
  - PrdCategory#getIcon
  - PrdCategory#getSort
  - PrdCategory#getTemplate
  - PrdCategory#getQualificationRequired
  - SpecBaker#bakeForPublish
  - PrdGoods#getSpecGroups
  - PrdGoods#getEntityNo
  - PrdGoods#getCategoryNo
  - PrdGoods#getGoodsNo
  - BakedSpecs#unresolved
  - BakedSpecs#changed
  - PrdGoods#setSpecGroups
  - BakedSpecs#specGroupsJson
  - SkuMapper.selectList → prd_sku
  - SpecLibraryServiceImpl#templatesForCategory
  - PrdSpecUsage#getDimNo
  - PrdSpecUsage#getUsageType
  - PrdSpecDim#getUsageType
  - PrdSpecDim#getDimNo
  - CategoryServiceImpl#categoryTypeOf
  - PrdSpecDim#getName
  - PrdSpecUsage#getIsPrimary
  - PrdSpecDim#getValueType
  - SpecDimMapper.selectOne → prd_spec_dim
  - PrdSpecDim#getScope
  - SplitSpecTemplateReads#bindings
  - SpecUsageMapper.selectList → prd_spec_usage
  - PrdSpecUsage#getSort
  - SpecDimMapper.selectList → prd_spec_dim
  - SplitSpecTemplateReads#subset
  - PrdSpecValue#getSort
  - SplitSpecTemplateReads#overrides
  - PrdSpecValue#getCode
  - PrdSpecValue#getLabel
  - PrdSpecValue#getScope
  - PrdSpecValue#getValueNo
  - SpecValueMapper.selectList → prd_spec_value
  - SpecLibraryServiceImpl#dimUsable
  - SpecDimMapper.selectCount → prd_spec_dim
  - SpecLibraryServiceImpl#valuesOfDim
  - SpecLibraryServiceImpl#resolveValueNos
  - SplitSpecTemplateReads#labels
  - PrdSpecValue#getAliases
  - PrdSku#getOptionValues
  - BakedSpecs#relabelByGroup
  - BakedSpecs#valueNoByGroup
  - PrdSku#getOptionValueNos
  - SkuMapper.update → prd_sku
  - PrdSku#getId
  - PrdSku#getVersion
  - StoreShelfRows#perStore
  - CatalogItemMapper.selectList → prd_catalog_item
  - StoreShelfRows#setOnSale
  - PrdGoods#getOnSale
  - ListingGate#sellsHere
  - CatalogItemMapper.insert → prd_catalog_item
  - CatalogItemMapper.updateById → prd_catalog_item
  - CatalogItemMapper.selectOne → prd_catalog_item
  - StoreShelfRows#rows
  - GoodsWriteSupport#update
  - PrdGoods#getStoreNo
  - GoodsMapper.updateById → prd_goods
  - OnSaleEffects#apply
  - StoreShelfRows#seedIfMissing
  - PrdGoods#getNewNotifiedAt
  - PrdGoods#getAuditStatus
  - PrdGoods#setNewNotifiedAt
  - PrdGoods#getTitle
  - PrdGoods#getSubtitle
  - MerchantGoodsQueryServiceImpl#detail
  - GoodsSkuStock#allMarketSkus
  - GoodsSkuStock#homeOnly
  - GoodsDetailAssembler#base
  - PrdGoods#getCover
  - PrdGoods#getImages
  - PrdGoods#getDetail
  - PrdGoods#getDetailImages
  - PrdGoods#getType
  - PrdGoods#getRating
  - PrdGoods#getRatingCount
  - PrdGoods#getFulfillments
  - PrdSku#getSkuNo
  - PrdGoods#getSales
  - PrdGoods#getCutoffAt
  - PrdGoods#getArrivalDesc
  - PrdGoods#getWeighed
  - PrdGoods#getOrigin
  - PrdGoods#getDurationMin
  - PrdGoods#getStoreName
  - PrdGoods#getLimitPerUser
  - PrdGoods#getParams
  - PrdGoods#getSaleMode
  - PrdGoods#getRestrictedRegions
  - PrdSku#getSpec
  - PrdSku#getOriginPrice
  - PrdSku#getNominalGram
  - PrdSku#getSaleUnit
  - PrdSku#getPrice
  - PrdGoods#getGroupPriceMinor
  - PrdGoods#getGroupMinCount
  - GoodsSkuStock#defaultAvailable
  - StoreSkuMapper.selectList → prd_store_sku
  - PrdStoreSku#getSellableQty
  - PrdStoreSku#getLockedQty
  - MerchantGoodsView#of
  - GoodsSkuStock#storePrices
  - GoodsSkuStock#perStoreRows
  - GoodsRevisionMapper.selectList → prd_goods_revision
  - ServiceDefinitionMapper.selectList → prd_service_definition
  - Overlay#storeRows
  - GoodsVO#goodsNo
  - GoodsVO#title
  - GoodsVO#subtitle
  - GoodsVO#cover
  - GoodsVO#images
  - GoodsVO#detail
  - GoodsVO#detailImages
  - GoodsVO#type
  - GoodsVO#categoryNo
  - GoodsVO#merchant
  - GoodsVO#rating
  - GoodsVO#ratingCount
  - GoodsVO#price
  - GoodsVO#originPrice
  - GoodsVO#fulfillments
  - GoodsVO#specGroups
  - Overlay#marketSkus
  - GoodsVO#skus
  - GoodsVO#sales
  - GoodsVO#cutoffAt
  - GoodsVO#arrivalDesc
  - GoodsVO#weighed
  - GoodsVO#origin
  - GoodsVO#durationMin
  - GoodsVO#storeName
  - GoodsVO#limitPerUser
  - GoodsVO#onSale
  - GoodsDetailAssembler#stringMap
  - PrdGoods#getTitleI18n
  - PrdGoods#getSubtitleI18n
  - PrdGoods#getStdNo
  - PrdGoods#getAuditReason
  - GoodsDetailAssembler#params
  - Overlay#drafted
  - GoodsVO#saleMode
  - GoodsVO#restrictedRegions
  - PrdGoods#getFreightTemplateNo
  - Overlay#definitionOwned
  - Overlay#perStore
  - Overlay#storePrices

### `GET /biz/my-spec-dims`

- BizGoodsController#myDims
  - MerchantSpecDimServiceImpl#myDims
  - SpecDimMapper.selectList → prd_spec_dim
  - MerchantSpecReader#usageByDimName
  - GoodsMapper.selectList → prd_goods
  - MerchantSpecReader#valuesOf
  - SpecValueMapper.selectList → prd_spec_value
  - SpecValueMapper.getOrDefault → prd_spec_value

### `POST /biz/my-spec-dims/{dimNo}/archive`

- BizGoodsController#archiveMyDim
  - MerchantSpecDimServiceImpl#archive
  - MerchantSpecReader#requireMine
  - SpecDimMapper.selectOne → prd_spec_dim
  - MerchantSpecReader#requireDimNotInUse
  - GoodsMapper.selectCount → prd_goods
  - SpecDimMapper.updateById → prd_spec_dim

### `POST /biz/my-spec-dims/{dimNo}/rename`

- BizGoodsController#renameMyDim
  - MerchantSpecDimServiceImpl#rename
  - MerchantSpecReader#requireMine
  - SpecDimMapper.selectOne → prd_spec_dim
  - MerchantSpecReader#activeByName
  - SpecDimMapper.updateById → prd_spec_dim

### `GET /biz/qualifications`

- BizMerchantController#qualifications
  - CategoryTreeServiceImpl#tree
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getParentNo
  - PrdCategory#getCategoryNo
  - PrdCategory#getLevel
  - PrdCategory#getName
  - PrdCategory#getIcon
  - PrdCategory#getSort
  - PrdCategory#getTemplate
  - PrdCategory#getRequiredCode
  - PrdCategory#getQualificationRequired

### `POST /biz/spec-dims`

- BizGoodsController#addSpecDim
  - MerchantSpecDimServiceImpl#add
  - SpecDimMapper.selectCount → prd_spec_dim
  - MerchantSpecReader#activeByName
  - SpecDimMapper.selectOne → prd_spec_dim
  - SpecDimMapper.insert → prd_spec_dim
  - MerchantSpecReader#valuesOf
  - SpecValueMapper.selectList → prd_spec_value
  - SpecValueMapper.insert → prd_spec_value

### `GET /biz/spec-templates`

- BizGoodsController#specTemplates
  - MerchantSpecTemplateServiceImpl#specTemplates
  - SpecTemplateBook#recommended
  - SplitSpecTemplateReads#recommendations
  - SpecUsageMapper.selectList → prd_spec_usage
  - PrdSpecUsage#dimLevel
  - PrdSpecUsage#getDimNo
  - PrdSpecDim#getDimNo
  - PrdSpecUsage#getScopeRef
  - PrdSpecUsage#getSort
  - PrdSpecUsage#getValueNo
  - PrdSpecDim#getValueType
  - SpecDimMapper.selectList → prd_spec_dim
  - SpecValueMapper.selectList → prd_spec_value
  - PrdSpecValue#getStatus
  - PrdSpecValue#getCode
  - PrdSpecUsage#getLabelOverride
  - PrdSpecValue#getLabel
  - PrdSpecDim#getName
  - SpecLibraryServiceImpl#templatesForCategory
  - PrdSpecUsage#getUsageType
  - PrdSpecDim#getUsageType
  - CategoryServiceImpl#categoryTypeOf
  - CategoryMapper.selectOne → prd_category
  - PrdCategory#getTemplate
  - PrdSpecUsage#getIsPrimary
  - SpecDimMapper.selectOne → prd_spec_dim
  - PrdSpecDim#getScope
  - SplitSpecTemplateReads#bindings
  - SplitSpecTemplateReads#subset
  - PrdSpecValue#getSort
  - SplitSpecTemplateReads#overrides
  - PrdSpecValue#getScope
  - PrdSpecValue#getValueNo
  - SpecTemplateBook#favorites
  - SplitSpecTemplateReads#favorites
  - SpecLibraryServiceImpl#valuesOfDim

### `POST /biz/spec-templates`

- BizGoodsController#saveSpecTemplate
  - MerchantSpecTemplateServiceImpl#saveSpecTemplate
  - SpecTemplateBook#saveFavorite
  - MerchantSpecDimServiceImpl#add
  - SpecDimMapper.selectCount → prd_spec_dim
  - MerchantSpecReader#activeByName
  - SpecDimMapper.selectOne → prd_spec_dim
  - SpecDimMapper.insert → prd_spec_dim
  - MerchantSpecReader#valuesOf
  - SpecValueMapper.selectList → prd_spec_value
  - SpecValueMapper.insert → prd_spec_value
  - SpecUsageMapper.selectOne → prd_spec_usage
  - SpecUsageMapper.insert → prd_spec_usage
  - SpecUsageMapper.updateById → prd_spec_usage
  - PrdSpecDim#getDimNo
  - PrdSpecDim#getName
  - SpecLibraryServiceImpl#valuesOfDim
  - PrdSpecValue#getCode
  - PrdSpecValue#getLabel
  - PrdSpecValue#getScope
  - PrdSpecValue#getValueNo
  - PrdSpecDim#getValueType
  - SpecDimMapper.selectList → prd_spec_dim

### `POST /biz/spec-values`

- BizGoodsController#addSpecValue
  - MerchantSpecValueServiceImpl#add
  - SpecDimMapper.selectOne → prd_spec_dim
  - PrdSpecDim#getScope
  - PrdSpecDim#getEntityNo
  - MerchantSpecReader#valuesOf
  - SpecValueMapper.selectList → prd_spec_value
  - PrdSpecValue#getScope
  - PrdSpecDim#getCode
  - PrdSpecDim#getUnit
  - SpecValueMapper.insert → prd_spec_value
  - PrdSpecDim#getValueType
  - PrdSpecValue#getLabel
  - PrdSpecValue#getAliases
  - PrdSpecValue#getNumericValue

### `GET /biz/spu-std`

- BizGoodsController#spuStd
  - StandardGoodsServiceImpl#search
  - StandardGoodsAssembler#vos
  - CategoryServiceImpl#list
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getCategoryNo
  - GoodsMapper.selectList → prd_goods
  - PrdCategory#getName
  - PrdCategory#getParentNo
  - PrdCategory#getLevel
  - PrdCategory#getTemplate
  - PrdCategory#getQualificationRequired
  - PrdCategory#getRequiredCode
  - PrdCategory#getNameEn
  - PrdCategory#getSort
  - PrdCategory#getStatus
  - PrdCategory#getUpdatedAt
  - PrdStandardGoods#getStdNo
  - PrdStandardGoods#getCategoryNo
  - PrdStandardGoods#getTitle
  - PrdStandardGoods#getTitleI18n
  - PrdStandardGoods#getSubtitle
  - PrdStandardGoods#getCover
  - PrdStandardGoods#getImages
  - PrdStandardGoods#getSpecGroups
  - PrdStandardGoods#getKeywords
  - PrdStandardGoods#getStatus
  - PrdStandardGoods#getRefCount
  - PrdStandardGoods#getBarcode
  - PrdStandardGoods#getSource
  - StandardGoodsMapper.selectList → prd_standard_goods

### `GET /mp/category/tree`

- MpCatalogController#categoryTree
  - CategoryTreeServiceImpl#tree
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getParentNo
  - PrdCategory#getCategoryNo
  - PrdCategory#getLevel
  - PrdCategory#getName
  - PrdCategory#getIcon
  - PrdCategory#getSort
  - PrdCategory#getTemplate
  - PrdCategory#getRequiredCode
  - PrdCategory#getQualificationRequired

### `GET /ops/category-pay-modes`

- OpsCategoryPolicyController#categoryPayModes
  - CategoryTreeServiceImpl#tree
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getParentNo
  - PrdCategory#getCategoryNo
  - PrdCategory#getLevel
  - PrdCategory#getName
  - PrdCategory#getIcon
  - PrdCategory#getSort
  - PrdCategory#getTemplate
  - PrdCategory#getRequiredCode
  - PrdCategory#getQualificationRequired

### `GET /ops/spu-std`

- OpsSpuStdController#list
  - StandardGoodsServiceImpl#list
  - StandardGoodsMapper.selectPage → prd_standard_goods
  - StandardGoodsAssembler#vos
  - CategoryServiceImpl#list
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getCategoryNo
  - GoodsMapper.selectList → prd_goods
  - PrdCategory#getName
  - PrdCategory#getParentNo
  - PrdCategory#getLevel
  - PrdCategory#getTemplate
  - PrdCategory#getQualificationRequired
  - PrdCategory#getRequiredCode
  - PrdCategory#getNameEn
  - PrdCategory#getSort
  - PrdCategory#getStatus
  - PrdCategory#getUpdatedAt
  - PrdStandardGoods#getStdNo
  - PrdStandardGoods#getCategoryNo
  - PrdStandardGoods#getTitle
  - PrdStandardGoods#getTitleI18n
  - PrdStandardGoods#getSubtitle
  - PrdStandardGoods#getCover
  - PrdStandardGoods#getImages
  - PrdStandardGoods#getSpecGroups
  - PrdStandardGoods#getKeywords
  - PrdStandardGoods#getStatus
  - PrdStandardGoods#getRefCount
  - PrdStandardGoods#getBarcode
  - PrdStandardGoods#getSource

### `POST /ops/spu-std`

- OpsSpuStdController#save
  - StandardGoodsAdminServiceImpl#save
  - SaveCommand#title
  - SaveCommand#categoryNo
  - CategoryServiceImpl#categoryTypeOf
  - CategoryMapper.selectOne → prd_category
  - PrdCategory#getTemplate
  - SaveCommand#specGroups
  - SaveCommand#stdNo
  - PrdStandardGoods#setCategoryNo
  - PrdStandardGoods#setTitle
  - PrdStandardGoods#setTitleI18n
  - StandardGoodsAssembler#map
  - SaveCommand#titleI18n
  - PrdStandardGoods#setSubtitle
  - SaveCommand#subtitle
  - PrdStandardGoods#setCover
  - SaveCommand#cover
  - PrdStandardGoods#setImages
  - StandardGoodsAssembler#write
  - SaveCommand#images
  - PrdStandardGoods#setSpecGroups
  - StandardGoodsAssembler#specGroups
  - PrdStandardGoods#setKeywords
  - SaveCommand#keywords
  - StandardGoodsMapper.insert → prd_standard_goods
  - StandardGoodsMapper.updateById → prd_standard_goods
  - StandardGoodsAssembler#vos
  - CategoryServiceImpl#list
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getCategoryNo
  - GoodsMapper.selectList → prd_goods
  - PrdCategory#getName
  - PrdCategory#getParentNo
  - PrdCategory#getLevel
  - PrdCategory#getQualificationRequired
  - PrdCategory#getRequiredCode
  - PrdCategory#getNameEn
  - PrdCategory#getSort
  - PrdCategory#getStatus
  - PrdCategory#getUpdatedAt
  - PrdStandardGoods#getStdNo
  - PrdStandardGoods#getCategoryNo
  - PrdStandardGoods#getTitle
  - PrdStandardGoods#getTitleI18n
  - PrdStandardGoods#getSubtitle
  - PrdStandardGoods#getCover
  - PrdStandardGoods#getImages
  - PrdStandardGoods#getSpecGroups
  - PrdStandardGoods#getKeywords
  - PrdStandardGoods#getStatus
  - PrdStandardGoods#getRefCount
  - PrdStandardGoods#getBarcode
  - PrdStandardGoods#getSource
  - PrdStandardGoods#setStdNo
  - PrdStandardGoods#setStatus
  - PrdStandardGoods#setRefCount
  - StandardGoodsMapper.selectOne → prd_standard_goods

### `POST /ops/spu-std/bulk-status`

- OpsSpuStdController#bulkStatus
  - StandardGoodsAdminServiceImpl#bulkStatus
  - StandardGoodsMapper.selectList → prd_standard_goods
  - StandardGoodsMapper.updateById → prd_standard_goods

### `POST /ops/spu-std/{stdNo}/archive`

- OpsSpuStdController#archive
  - StandardGoodsAdminServiceImpl#archive
  - PrdStandardGoods#setStatus
  - StandardGoodsMapper.updateById → prd_standard_goods
  - StandardGoodsAssembler#vos
  - CategoryServiceImpl#list
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getCategoryNo
  - GoodsMapper.selectList → prd_goods
  - PrdCategory#getName
  - PrdCategory#getParentNo
  - PrdCategory#getLevel
  - PrdCategory#getTemplate
  - PrdCategory#getQualificationRequired
  - PrdCategory#getRequiredCode
  - PrdCategory#getNameEn
  - PrdCategory#getSort
  - PrdCategory#getStatus
  - PrdCategory#getUpdatedAt
  - PrdStandardGoods#getStdNo
  - PrdStandardGoods#getCategoryNo
  - PrdStandardGoods#getTitle
  - PrdStandardGoods#getTitleI18n
  - PrdStandardGoods#getSubtitle
  - PrdStandardGoods#getCover
  - PrdStandardGoods#getImages
  - PrdStandardGoods#getSpecGroups
  - PrdStandardGoods#getKeywords
  - PrdStandardGoods#getStatus
  - PrdStandardGoods#getRefCount
  - PrdStandardGoods#getBarcode
  - PrdStandardGoods#getSource
  - StandardGoodsMapper.selectOne → prd_standard_goods

### `POST /ops/spu-std/{stdNo}/unarchive`

- OpsSpuStdController#unarchive
  - StandardGoodsAdminServiceImpl#unarchive
  - PrdStandardGoods#setStatus
  - StandardGoodsMapper.updateById → prd_standard_goods
  - StandardGoodsAssembler#vos
  - CategoryServiceImpl#list
  - CategoryMapper.selectList → prd_category
  - PrdCategory#getCategoryNo
  - GoodsMapper.selectList → prd_goods
  - PrdCategory#getName
  - PrdCategory#getParentNo
  - PrdCategory#getLevel
  - PrdCategory#getTemplate
  - PrdCategory#getQualificationRequired
  - PrdCategory#getRequiredCode
  - PrdCategory#getNameEn
  - PrdCategory#getSort
  - PrdCategory#getStatus
  - PrdCategory#getUpdatedAt
  - PrdStandardGoods#getStdNo
  - PrdStandardGoods#getCategoryNo
  - PrdStandardGoods#getTitle
  - PrdStandardGoods#getTitleI18n
  - PrdStandardGoods#getSubtitle
  - PrdStandardGoods#getCover
  - PrdStandardGoods#getImages
  - PrdStandardGoods#getSpecGroups
  - PrdStandardGoods#getKeywords
  - PrdStandardGoods#getStatus
  - PrdStandardGoods#getRefCount
  - PrdStandardGoods#getBarcode
  - PrdStandardGoods#getSource
  - StandardGoodsMapper.selectOne → prd_standard_goods

