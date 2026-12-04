package ai.neargo.inventory.domain.policy;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/** 执行留存守卫的字节码边界（原在 shop-app，商城不再依赖进销存实现后搬回本模块，TDD-进销存独立服务与多业态 §2.36）。 */
class ExecutionStockRetentionGuardArchitectureTest {
    @Test
    void guardCannotCallSourceOwnersOrCreateAServiceCycle() {
        var classes = new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests())
                // 守卫随进销存独立（ADR-046）搬进领域层；规则不变：不调来源方、服务、端口，不形成服务环
                .importPackages("ai.neargo.inventory.domain.policy");
        noClasses().that().haveSimpleName("ExecutionStockRetentionGuard").should().dependOnClassesThat()
                .resideInAnyPackage("..trade..", "..spi.trade..", "..invbridge..", "..inventory.service..",
                        "..inventory.domain.service..", "..inventory.port..", "ai.neargo.shop..").check(classes);
    }

}
