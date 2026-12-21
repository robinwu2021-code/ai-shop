package ai.neargo.shop.food.arch;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** 守卫测试共用：餐饮插件各模块的主代码文件。测试从 food-core 目录跑，兄弟模块在上一层。 */
final class FoodSources {
    /** food-api 只有契约与 DTO，不碰表，不扫。 */
    private static final List<String> MODULES =
            List.of("food-core", "food-channel", "food-commerce", "food-web", "food-server");

    private FoodSources() {
    }

    static List<Path> mainJavaFiles() throws IOException {
        var files = new ArrayList<Path>();
        for (String module : MODULES) {
            Path root = Path.of("..", module, "src/main/java");
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(path -> path.toString().endsWith(".java")).sorted().forEach(files::add);
            }
        }
        return files;
    }
}
