package ai.neargo.inventory.domain.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;

/** 配方行：只写一次（草稿替换定义时整组删了重建） */
@Getter
@Setter
@TableName("inv_recipe_line")
public class InvRecipeLine extends InvEntity {

    private String ownerId;
    private String recipeNo;
    private String lineNo;
    /** 服务物料号 */
    private String itemRef;
    private BigDecimal qty;
    private String unit;
    private String conversionRef;
    private BigDecimal lossRate;
    private String materialDefinitionHash;
    private Integer sortNo;
}
