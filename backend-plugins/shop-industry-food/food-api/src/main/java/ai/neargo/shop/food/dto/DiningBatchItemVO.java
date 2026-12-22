package ai.neargo.shop.food.dto;

import java.math.BigDecimal;

/** 批次里的一道菜，取下单时冻结的名称与份数；之后改名、退菜都不影响它。 */
public record DiningBatchItemVO(String title, BigDecimal quantity) {
}
