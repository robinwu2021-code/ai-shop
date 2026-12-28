# 后端业务模块

这里存放可随宿主按需打包的业务模块。默认零售构建不引入这些工程。选入模块后，Spring Boot 在启动时自动装配包内构件。变更业务范围需要重新打包部署。

| 业务 | 工程 | 宿主 Maven profile |
|---|---|---|
| 餐饮 | [shop-industry-food](shop-industry-food/README.md) | `food-embedded` 或 `food-standalone` |
| 美业 | [shop-industry-beauty](shop-industry-beauty/README.md) | `beauty-embedded` 或 `beauty-standalone` |
| 第三方销售渠道 | [shop-commerce-integration](shop-commerce-integration/README.md) | `commerce-embedded` |
| 零售渠道桥接 | [shop-retail-commerce](shop-retail-commerce/README.md) | 与 `commerce-embedded` 一起选择 `retail-commerce-embedded` |
| 餐饮渠道桥接 | [food-commerce](shop-industry-food/food-commerce/README.md) | `food-commerce-embedded` 需要 `commerce-embedded` 及餐饮入口（内嵌或独立） |

第三方销售渠道负责外卖等渠道的接单、履约和售后。默认构建排除渠道及桥接，单独打包餐饮或美业也不会引入它们。渠道和桥接随包自动装配。门店授权、平台凭据及专项功能仍须满足各自条件。门店采购商城由 [backend/commerce](../backend/commerce/pom.xml) 提供，独立于上述构建选项。

从仓库根目录使用 JDK 21 构建。例如，同时提供餐饮和美业的本地实现。

```bash
mvn -f backend/pom.xml -pl shop-app -am package -DskipTests -Pfood-embedded,beauty-embedded
```

餐饮、美业各选一种部署方式。`embedded` 把实现打入宿主，`standalone` 让宿主调用已部署的独立服务。服务地址、签名、数据源和迁移按各模块要求配置。

## 构建矩阵

在仓库根目录运行 `python3 scripts/check-business-modules.py`。本地依赖齐全时可加 `--offline` 让 Maven 离线执行。需要 Python 3.9+、JDK 21、Maven 和项目私有依赖。优先使用 `MYSQL9_HOME/bin/mysqld`、Homebrew 或 PATH 中的 MySQL 9。未安装本地 MySQL 9 时需 Docker 和 `mysql:9.7.2` 镜像。

| 检查 | 验收条件 |
|---|---|
| 零售 | 隔离副本中没有 `backend-modules/` 也能打包。采购商城保留，三个可选业务、桥接和范围凭证均不随包发布 |
| 内嵌 | 分别构建餐饮、美业、二者组合、渠道基础、零售接渠道、餐饮接渠道和全部模块 |
| 独立入口 | 餐饮与美业同时独立、独立餐饮接入渠道并带两项桥接。宿主不能携带本地写入实现 |
| 非法组合 | 拼错 profile、两种桥接分别缺渠道、餐饮桥接缺餐饮、餐饮或美业同时选两种形态，均须命中指定 Maven 规则 |
| 数据库 | 全量包在两个临时 MySQL 9 库执行真实平台 V1 基线，再分别从空业务库和已有三份 V1 历史升级。用生产校验器复核结构、版本及校验值 |

每轮删除上一轮宿主包和测试报告。逐包按 Maven 坐标区分采购商城与销售渠道，同步核对嵌套 JAR、迁移原文、入口、Mapper、数据源、权限、任务与事件消费者。专项测试仍由 `scripts/check-head-compiles.sh` 单独执行和计数。临时数据库仅绑定本机随机端口，结束后销毁。

[构建与升级](../backend/README.md#可选业务模块) · [装配机制](../docs/technical/design/TDD-业务模块-机制与装配.md) · [餐饮与美业验证](../docs/technical/TDD-餐饮与美业按需打包.md) · [销售渠道验证](../docs/technical/TDD-业务模块构建与数据库守卫修复.md#销售渠道按需装配)

## 交付流程

构建脚本和部署脚本共用 `BUILD_PROFILES`。只向构建进程传入该变量，运行中的应用无需配置。默认零售包省略该变量。

```bash
# 本地打包并校验。去掉 --offline 可下载缺失依赖。
BUILD_PROFILES=food-embedded,commerce-embedded,food-commerce-embedded \
  python3 scripts/check-business-modules.py --package --offline

# 核验现有包。用对应版本源码核对迁移与包内清单。
python3 scripts/check-business-modules.py --jar "$JAR" --source "$SOURCE"

# 检查本地单行环境文件。第二条命令只创建权限为 0600 的新副本。
python3 scripts/clean-module-env.py "$LOCAL_ENV"
python3 scripts/clean-module-env.py "$LOCAL_ENV" --output "$NEW_ENV"
```

成品须同时满足 `META-INF/build-info.properties` 中的 `build.modules.*`、嵌套构件及迁移清单。指定 `BUILD_PROFILES` 核验时还要与期望组合一致。启动日志和接口中的 `businessModules` 取自实际装配类。餐饮和美业独立部署时，宿主仍提供入口。

| 部署项 | 要求 |
|---|---|
| 数据迁移 | `shop.food.migration.mode` 和 `shop.beauty.migration.mode` 默认 `validate`，`shop.commerce.migration` 默认 `VALIDATE`。升级时由单个执行者迁移，完成后恢复校验 |
| 独立服务 | 为所选服务配置 `shop.services.targets.FOOD` 或 `shop.services.targets.BEAUTY`，核对内部身份和签名密钥 |
| 销售渠道 | `SHOP_TRADE_CHANNEL_ENABLED` 仅控制新外部应收准入，默认关闭。保留平台凭据、回调验签和门店授权 |
| 历史环境 | 仅移除废弃的业务总开关、部署形态及网关覆盖项。保留原文件供旧版本回滚，脚本不连接服务器 |

发布前执行测试闸门。以下命令会连接目标主机。预演也会加锁和临时上传，生产使用时须明确目标。预构建包须带完整提交号。回滚选择同一服务的上一份成品，远端需要 `unzip`。切换前核对数据库向后兼容性，回滚应用不会回退数据库。

```bash
DRY=1 HOST="$TARGET" REF="$SHA" PREBUILT_JAR="$JAR" scripts/deploy-backend.sh shop-app
HOST="$TARGET" REF="$SHA" PREBUILT_JAR="$JAR" scripts/deploy-backend.sh shop-app
HOST="$TARGET" scripts/deploy-backend.sh --rollback shop-app
```

## 前端准入

| 客户端 | 数据来源 | 行为 |
|---|---|---|
| b-app | `/biz/context` | 切店时清空旧范围，按交付范围、门店授权与角色裁剪权限、入口和跳转 |
| c-app | `/mp/config/bootstrap` | 只读取餐饮和美业，检查消息及直接跳转 |
| ops-web | 运营登录和当前身份 | 同步裁剪菜单、权限和历史链接。采购商城不依赖销售渠道 |
| Pocket | `/biz/stores/{storeNo}/features` | 一次获取模块与功能矩阵，检查首页和目标页。餐饮平台需要 `food`、 `sales-channel` 和 `food-commerce` |

旧响应缺字段、未知代码或缺少依赖时不开放对应入口。先升级服务端，再发布客户端。客户端只负责展示和导航，后端仍对每个请求独立鉴权。
