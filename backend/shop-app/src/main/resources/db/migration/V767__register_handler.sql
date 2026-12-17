UPDATE sys_api_resource
SET handler='ai.neargo.shop.product.api.biz.BizRegisterController#registerProducts'
WHERE end_code='biz' AND method='GET' AND pattern='/biz/register/products'
  AND handler='ai.neargo.shop.product.api.biz.BizGoodsQueryController#registerProducts';
