package ai.neargo.shop.arch;

import ai.neargo.inventory.client.InventoryClient;
import ai.neargo.inventory.client.InventoryReservationClient;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

/**
 * 商城只经库存服务、调用收进 shop 端封装层（TDD-进销存独立服务与多业态 §2.36 AC-36.6）。
 *
 * <ol>
 *   <li>商城不再依赖进销存的实现：{@code inventory-domain / svc / guard} 一个类都不许引用 ——
 *       那是内嵌形态的根，回来了就等于内嵌又回来了；</li>
 *   <li>SDK 客户端只许由封装层持有：{@code shop.inventory.integration}（{@code InventoryGateway}）、
 *       组装根 {@code invbridge}、以及实现商城 SPI 的适配器（{@code shop.inventory.port}、{@code shop.inventory.service.impl}）。
 *       控制器与其余业务代码一律经 {@code InventoryGateway}，不自己拿客户端、不自己翻错误。</li>
 * </ol>
 */
class InventoryIntegrationBoundaryTest {

    private static JavaClasses classes;

    @BeforeAll
    static void load() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("ai.neargo.shop");
    }

    @AfterAll
    static void release() {
        classes = null;
    }

    @Test
    @DisplayName("★★★ 商城不引用进销存实现（domain / svc / guard）—— 只认 inventory-api 与 inventory-client")
    void shopNeverTouchesInventoryImplementation() {
        noClasses().that().resideInAPackage("ai.neargo.shop..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "ai.neargo.inventory.domain..", "ai.neargo.inventory.svc..", "ai.neargo.inventory.guard..")
                .because("内嵌形态已退役：商城只经库存服务（§2.36）")
                .check(classes);
    }

    @Test
    @DisplayName("★★ 库存 SDK 客户端只由封装层与 SPI 适配器持有 —— 控制器一律经 InventoryGateway")
    void onlyIntegrationLayerHoldsTheClient() {
        noFields().that().haveRawType(InventoryClient.class).or().haveRawType(InventoryReservationClient.class)
                .should().beDeclaredInClassesThat().resideOutsideOfPackages(
                        "ai.neargo.shop.inventory.integration..",
                        "ai.neargo.shop.invbridge..",
                        "ai.neargo.shop.inventory.port..",
                        "ai.neargo.shop.inventory.service.impl..")
                .because("调用收进 shop 端封装层（§2.36）：拿客户端、定账本与操作人、翻错误都在 InventoryGateway")
                .check(classes);
    }

    @Test
    @DisplayName("★★ 控制器不直接依赖库存 SDK 客户端类型 —— 经 InventoryGateway 的回调拿到")
    void controllersGoThroughGateway() {
        noClasses().that().haveSimpleNameEndingWith("Controller")
                .should().dependOnClassesThat().belongToAnyOf(InventoryReservationClient.class)
                .because("控制器的调用统一经 InventoryGateway（§2.36）")
                .check(classes);
    }
}
