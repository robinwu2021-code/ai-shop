/**
 * 退役表的旧实体与 Mapper：{@code prd_store_stock_sync}、{@code prd_stock_sync_log}、{@code prd_stock_restore}、
 * {@code prd_execution_retention}。这几张表不在门店交易库设计（05-n_trade）里，随 C4 下线整包删除，
 * 只允许原有的退役链路引用。
 */
package ai.neargo.shop.product.legacy;
