package ai.neargo.shop.trade.api.biz;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/**
 * 金额（最小货币单位）只收 JSON 整数：字符串数字、小数、null 一律拒绝。
 *
 * <p>没送这个字段不归这里判：必送的字段标 {@code @JsonProperty(required = true)}，不送时由 Jackson 拒绝；
 * 没标的就是可以不送，读成空（柜台试算不送单价 = 门店现价）。
 */
final class MinorAmountDeserializer extends StdDeserializer<Long> {
    MinorAmountDeserializer() {
        super(Long.class);
    }

    @Override
    public Long deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            throw invalid();
        }
        return parser.getLongValue();
    }

    @Override
    public Long getNullValue(DeserializationContext context) {
        throw invalid();
    }

    /** 默认实现会转去 {@link #getNullValue}，把「没送」当成「送了 null」拒绝掉。 */
    @Override
    public Object getAbsentValue(DeserializationContext context) {
        return null;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid minor amount");
    }
}
