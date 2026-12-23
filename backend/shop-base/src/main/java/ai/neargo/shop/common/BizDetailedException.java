package ai.neargo.shop.common;

import java.util.Map;

/**
 * A business error whose envelope {@code data} carries machine-readable details (for example the
 * rejected field key and reason). Details must never contain submitted values.
 */
public class BizDetailedException extends BizException {
    private final transient Map<String, Object> details;

    /** @param args 文案里的 {0}、{1} */
    public BizDetailedException(ErrorCode code, Map<String, Object> details, Object... args) {
        super(code, args);
        this.details = Map.copyOf(details);
    }

    public Map<String, Object> details() {
        return details;
    }
}
