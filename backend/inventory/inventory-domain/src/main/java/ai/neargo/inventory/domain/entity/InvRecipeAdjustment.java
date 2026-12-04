package ai.neargo.inventory.domain.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** 配方选配增减：只写一次（草稿替换定义时整组删了重建） */
@Getter
@Setter
@TableName("inv_recipe_adjustment")
public class InvRecipeAdjustment extends InvEntity {

    private String ownerId;
    private String recipeNo;
    private String optionItemNo;
    private String targetLineNo;
    /** {@code SET} / {@code ADD} / {@code REMOVE} */
    private String action;
    private BigDecimal qty;
    private String unit;
    private Integer sortNo;
    private String optionIdentityHash;
}
