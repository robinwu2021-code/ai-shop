package ai.neargo.shop.beauty.dto;

import ai.neargo.shop.common.BizException;
import ai.neargo.shop.common.ErrorCode;

import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.std.StdDeserializer;

/** 件数只收 JSON 整数，不做字符串、小数的隐式转换；不影响其它接口的数字口径。 */
public final class CountDeserializer extends StdDeserializer<Integer> {
    public CountDeserializer() {
        super(Integer.class);
    }

    @Override
    public Integer deserialize(JsonParser parser, DeserializationContext context) {
        if (parser.currentToken() != JsonToken.VALUE_NUMBER_INT) {
            throw BizException.of(ErrorCode.BAD_REQUEST);
        }
        return parser.getIntValue();
    }
}
