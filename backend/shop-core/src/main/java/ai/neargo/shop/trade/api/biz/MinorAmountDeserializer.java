package ai.neargo.shop.trade.api.biz;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/** 金额（最小货币单位）只收 JSON 整数：字符串数字、小数、null 一律拒绝。 */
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

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid minor amount");
    }
}
