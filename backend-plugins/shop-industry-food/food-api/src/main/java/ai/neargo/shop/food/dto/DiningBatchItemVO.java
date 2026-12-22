package ai.neargo.shop.food.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.util.List;

/**
 * 批次里的一道菜，取下单时冻结的名称与份数；之后改名、退菜都不影响它。
 *
 * <p>{@code foodLineNo} 起的五样只有看单个批次时才有（申请退菜要用菜品行号），名称与取值同
 * {@link CheckLinesVO.CheckLineVO}；顾客端只给 {@code foodLineNo} 与 {@code kitchenStatus}。
 * 列表，以及还没受理成菜品行的批次都没有。
 *
 * @param sourceLineRef 申请退菜用的行标记，只有凭登录身份看自己的先付单才有
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DiningBatchItemVO(String title, BigDecimal quantity, String foodLineNo, String goodsNo, String skuNo,
        List<String> options, String kitchenStatus, String sourceLineRef) {
    public DiningBatchItemVO(String title, BigDecimal quantity) {
        this(title, quantity, null, null, null, null, null, null);
    }

    public DiningBatchItemVO(String title, BigDecimal quantity, String foodLineNo, String goodsNo, String skuNo,
            List<String> options, String kitchenStatus) {
        this(title, quantity, foodLineNo, goodsNo, skuNo, options, kitchenStatus, null);
    }
}
