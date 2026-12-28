package ai.neargo.shop.commerce.scenario;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import javax.xml.xpath.XPathFactory;
import org.xml.sax.InputSource;

class CommerceArchitectureTest {
    private Path root() {
        var directory = Path.of("").toAbsolutePath();
        while (directory != null && !Files.exists(directory.resolve("backend/pom.xml")))
            directory = directory.getParent();
        if (directory == null) throw new IllegalStateException("Missing reactor root");
        return directory;
    }

    @Test
    void coreAndWebHaveNoIndustryImplementationOrEachOtherDependencies() throws Exception {
        var modules = root().resolve("backend-modules/shop-commerce-integration");
        String core = Files.readString(modules.resolve("commerce-core/pom.xml"));
        assertThat(core)
                .doesNotContain(
                        "<artifactId>commerce-channel</artifactId>",
                        "<artifactId>commerce-web</artifactId>",
                        "<artifactId>food-core</artifactId>",
                        "<artifactId>shop-core</artifactId>");
        String web = Files.readString(modules.resolve("commerce-web/pom.xml"));
        assertThat(web)
                .doesNotContain(
                        "<artifactId>commerce-core</artifactId>",
                        "<artifactId>commerce-channel</artifactId>",
                        "<artifactId>shop-store-mybatis</artifactId>");
        for (String module :
                List.of("commerce-core", "commerce-web", "commerce-channel", "commerce-server")) {
            assertThat(Files.readString(modules.resolve(module + "/pom.xml")))
                    .doesNotContain("<version>3.", "<version>4.", "<version>5.");
        }
    }

    @Test
    void hostExcludesModulePackagesAndDefaultBuildOmitsCommerceIntegration() throws Exception {
        String app =
                Files.readString(
                        root().resolve(
                                        "backend/shop-app/src/main/java/ai/neargo/shop/ShopApplication.java"));
        var filter = Pattern.compile("FilterType\\.REGEX,\\s*pattern\\s*=\\s*\"([^\"]+)\"").matcher(app);
        assertThat(filter.find()).as("ShopApplication excludes business modules").isTrue();
        String excluded = filter.group(1).translateEscapes();
        assertThat("ai.neargo.shop.commerce.config.CommerceAutoConfiguration").matches(excluded);
        assertThat("ai.neargo.shop.food.config.FoodAutoConfiguration").matches(excluded);
        // ai.neargo.commerce is the shared starter. Only the shop integration is optional.
        try (var pom = Files.newInputStream(root().resolve("backend/shop-app/pom.xml"))) {
            var xpath = XPathFactory.newInstance().newXPath();
            String modules = "/project/dependencies/dependency[groupId='ai.neargo.shop'"
                    + " and starts-with(artifactId, 'commerce-')]";
            assertThat(xpath.evaluate("count(" + modules + ")", new InputSource(pom))).isEqualTo("0");
        }
    }
}
