package ai.neargo.inventory.domain.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 配方的一版（TDD-进销存独立服务与多业态 §2.34）：草稿可改，发布后不可改；同门店 + SKU + 变体按版本号递增，
 * 新版发布时上一版截止于新版起点。
 */
@Getter
@Setter
@TableName("inv_recipe")
public class InvRecipe extends InvMutableEntity {

    private String ownerId;
    private String recipeNo;
    private String storeNo;
    private String skuNo;
    private String recipeCode;
    private BigDecimal yieldQty;
    private String yieldUnit;
    /** 草稿为空 */
    private Integer versionNo;
    /** {@code DRAFT} / {@code ACTIVE} */
    private String status;
    /** UTC */
    private LocalDateTime effectiveFrom;
    /** UTC，不含；空 = 一直有效 */
    private LocalDateTime effectiveTo;
    private String definitionHash;
    private Long stdCostMinor;
    private String currency;
}
