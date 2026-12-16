package ai.neargo.commerce.starter.http;

import org.springframework.web.bind.annotation.*;

/** Operator maintenance of business types, business ends and industry plans. */
@RestController
public final class CommerceCatalogHttpController extends MallHttpSupport {
    public CommerceCatalogHttpController(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall) {
        super(context, envelope, mall);
    }

    @GetMapping("/ops/business-types")
    public Object types() {
        return operator("commerce:catalog:read", null);
    }

    @PostMapping("/ops/business-types")
    public Object createType(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:edit", body);
    }

    @PutMapping("/ops/business-types/{typeCode}")
    public Object updateType(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:edit", body);
    }

    @GetMapping("/ops/business-ends")
    public Object ends() {
        return operator("commerce:catalog:read", null);
    }

    @GetMapping("/ops/business-ends/deployment-options")
    public Object deploymentOptions() {
        return operator("commerce:catalog:read", null);
    }

    @PostMapping("/ops/business-ends")
    public Object end(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:edit", body);
    }

    @GetMapping("/ops/industry-plans")
    public Object plans() {
        return operator("commerce:catalog:read", null);
    }

    @PostMapping("/ops/industry-plans/{planNo}/versions")
    public Object plan(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:edit", body);
    }

    @PostMapping("/ops/business-types/{typeCode}/plan-publications")
    public Object publish(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:publish", body);
    }

    @PostMapping("/ops/industry-plans/{planNo}/off-sale")
    public Object stopPlan(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:publish", body);
    }
}
