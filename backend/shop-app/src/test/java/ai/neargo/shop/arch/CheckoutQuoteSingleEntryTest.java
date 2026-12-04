package ai.neargo.shop.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import ai.neargo.shop.trade.mapper.CheckoutMappers;
import ai.neargo.shop.trade.service.impl.CheckoutQuoteStore;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * 结账报价只有一个入口（TDD-结账报价收口 AC2）：报价相关的表只经 {@code PriceQuoteService} 读写，
 * 它的实现把结账部分交给 {@link CheckoutQuoteStore}；别的类不得再直接拿结账 Mapper。
 */
class CheckoutQuoteSingleEntryTest {

    private static final JavaClasses MAIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("ai.neargo.shop");

    @Test
    void only_the_quote_store_touches_checkout_quote_mappers() {
        noClasses()
                .that().doNotHaveFullyQualifiedName(CheckoutQuoteStore.class.getName())
                .and().doNotHaveFullyQualifiedName(CheckoutMappers.class.getName())
                .should().dependOnClassesThat().haveFullyQualifiedName(CheckoutMappers.OperationMapper.class.getName())
                .orShould().dependOnClassesThat().haveFullyQualifiedName(CheckoutMappers.QuoteMapper.class.getName())
                .orShould().dependOnClassesThat()
                .haveFullyQualifiedName(CheckoutMappers.ConfirmationMapper.class.getName())
                .orShould().dependOnClassesThat().haveFullyQualifiedName(CheckoutMappers.LineMapper.class.getName())
                .because("报价表只经 PriceQuoteService 读写（TDD-结账报价收口 §2.1）")
                .check(MAIN);
    }
}
