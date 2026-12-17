package ai.neargo.commerce.starter.http;

import org.springframework.web.bind.annotation.*;

/** Operator maintenance of mall categories, products and SKU versions. */
@RestController
public final class CommerceMallProductHttpController extends MallHttpSupport {
    public CommerceMallProductHttpController(MallHttpContextPort context, MallHttpEnvelopePort envelope, MallHttpDispatchPort mall) {
        super(context, envelope, mall);
    }

    @GetMapping("/ops/biz-mall/catalog")
    public Object overview() {
        return operator("commerce:catalog:read", null);
    }

    @GetMapping("/ops/biz-mall/categories")
    public Object categories() {
        return operator("commerce:catalog:read", null);
    }

    @PostMapping("/ops/biz-mall/categories")
    public Object createCategory(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:edit", body);
    }

    @PutMapping("/ops/biz-mall/categories/{categoryCode}")
    public Object category(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:edit", body);
    }

    @GetMapping("/ops/biz-mall/products")
    public Object products() {
        return operator("commerce:catalog:read", null);
    }

    @PostMapping("/ops/biz-mall/products")
    public Object createProduct(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:edit", body);
    }

    @PutMapping("/ops/biz-mall/products/{productNo}")
    public Object product(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:edit", body);
    }

    @PostMapping("/ops/biz-mall/products/{productNo}/skus")
    public Object sku(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:edit", body);
    }

    @GetMapping("/ops/biz-mall/sku-versions/{versionNo}")
    public Object skuVersion() {
        return operator("commerce:catalog:read", null);
    }

    @PostMapping("/ops/biz-mall/sku-versions/{versionNo}/publish")
    public Object publishSku(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:publish", body);
    }

    @PostMapping("/ops/biz-mall/skus/{skuNo}/off-sale")
    public Object stopSku(@RequestBody(required = false) byte[] body) {
        return operator("commerce:catalog:publish", body);
    }
}
