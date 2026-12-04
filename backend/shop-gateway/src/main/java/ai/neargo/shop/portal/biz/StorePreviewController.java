package ai.neargo.shop.portal.biz;

import ai.neargo.shop.commercebridge.StorePreviewReader;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("api")
@ConditionalOnProperty(name = "shop.commerce.preview.enabled", havingValue = "true")
public final class StorePreviewController {
    private final StorePreviewReader preview;

    public StorePreviewController(StorePreviewReader preview) {
        this.preview = preview;
    }

    @GetMapping("/biz/stores/${shop.commerce.preview.store}/mall/products")
    public ResponseEntity<?> products() {
        return preview.products();
    }
}
