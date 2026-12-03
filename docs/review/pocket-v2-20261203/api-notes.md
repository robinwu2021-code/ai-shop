# v2 API 盘点口径

固定提交 `25876047b66053eb9a664e81e75a0e7a918905ee`。在 19 个 Maven 模块中找到 **3,301 条 Spring 处理器记录**，其中 31 条显式接入支付转发。按 HTTP 方法和路径去重为 **3,289 个入口**。对接 Pocket 时还应检查 **78 个网关别名**。完整证据表含 3,470 行，每条记录附声明所在文件和行号。[api.tsv](api.tsv)

| kind | 条数 | 可据此判断什么 |
|---|---:|---|
| spring-handler | 3,270 | 本仓 Spring 控制器声明了该操作。处理器内部也可能依赖远端服务。 |
| external-relay | 31 | 网关明确声明了该方法和路径，由四个 B 端支付控制器转发到 PAY。memberships 对店主有本地响应分支。 |
| gateway-alias | 78 | 过滤器将新路径重写到 target，78 条都以相同方法匹配到目标 Spring 处理器。12 条库存路径的变量名在别名模板和处理器间不同。 |
| external-proxy | 3 | 网关按开关透传前缀。PAY 接收 `/biz/pay/v2/**` 和由 `/ops/pay-ops/v2/**` 改写的请求，OPSKIT 接收 `/ops/opskit/v1/**`。具体下游操作需要服务自身契约确认。 |
| framework-config / framework-conditional | 12 / 3 | 应用配置显式列出的 Actuator 能力，以及独立 commerce-server 安全配置允许的 3 个探针路径。探针组和管理端点仍取决于运行时配置及框架。 |
| resource | 1 | 默认 `/uploads/**` 的本地公开媒体资源处理器，受存储提供方和拦截器约束。 |
| deployment-proxy / deployment-example | 29 / 4 | 腾讯及 UME 已提交的 Nginx 配置与独立支付部署示例。保留原始匹配式、来源和上游。 |
| mock-http | 39 | 独立 CommerceMockApplication 的 JDK HttpServer 接受的 POST 操作，仅供模拟渠道。 |

## 查询方式

`module` 是实现所在模块或部署配置位置。先按 `method` 和 `path` 查找，再看 `kind`。同名路由可以由不同进程、插件或条件装配分别提供，每一处均保留。继承映射时 `source:line` 指到父类方法注解，`implementation_source` 指到具体控制器。网关别名的 `target` 保留原模板，带校验条件的 Spring 变量保留原文，私有媒体前缀取配置默认值 `/media`。GET 对应的框架隐式 HEAD、自动 OPTIONS 和 CORS 预检没有单独计数。

Pocket 的 `/shop-api/biz/…` 在 UME app166 配置中转为 `/biz/…`。该入口还精确转发 `/shop-api/common/master-data` 和 `/shop-api/common/app/version`。美业试点的 `/shop-api-v2-beauty/` 单独配置。按部署配置、HTTP 方法和目标逐段核对，避免把网关通配规则当作下游操作实现。[UME 商户入口](../../../deploy/ume/nearshop/app166.conf) · [美业入口](../../../deploy/ume/v2-166-release/beauty81/ai-shop-beauty81.locations.conf)

## 来源和覆盖验证

1. 对照仓库已有的 API → DB 端点表，其中 3,296 行、3,288 种方法与路径全部出现在本次 Spring 清单中。本次另补了默认私有媒体 `GET /media/**`，并保留了两处具体控制器继承的两条 Job 处理器映射，共四条继承记录。[已有端点表](../../technical/交易开发清单/60-API到数据库/endpoints.tsv) · [媒体控制器](../../../backend/shop-channel/src/main/java/ai/neargo/shop/channel/media/api/MediaReadController.java)
2. 以 Git 跟踪的 `backend/` 与 `backend-plugins/` 下全部 7,487 个 `src/main/java` 文件独立核对。用 JDK 26 编译器语法树解析类、注解、方法、源位置、导入、常量和父类，解析诊断为零。发现 687 个控制器，全部 3,282 个方法映射注解都能归到具体控制器；展开多路径、常量拼接与继承后得到 3,301 条。方法分布为 POST 2,039、GET 1,132、PUT 120、DELETE 6、PATCH 4。
3. 同时直接调用仓库网关生成器的 `scan()`，返回 2,767 种方法与路径。它适合按端分组，但部分常量和类前缀未还原。以最终清单为准，避免把残缺的 `GET /` 或缺少服务前缀的 `GET /balances` 算成实际端点。[网关生成器](../../../scripts/gen-gateway-api-inventory.py)
4. 逐行展开 B 端已登记别名，按方法和变量位置匹配目标。只采纳实际已装配的别名表。设计稿和现有 API 清单推导的未来 URL 应独立判断。[别名表](../../../backend/shop-gateway/src/main/resources/gateway/biz-noid-aliases.tsv) · [过滤器装配](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/biz/NoIdPathAliasConfiguration.java)

## 运行时边界

- `module` 标识源码归属。shop-app 会装配其他模块；独立 pay、inventory、food、beauty 和 commerce 实例各有依赖和条件。独立 commerce-server 引入 commerce-web；job-worker 明确配置为非 Web 进程。业务路径同时覆盖内部回调、开放平台、设备、终端、独立结账、三端接口与行业插件。出站 `@HttpExchange` 客户端、端侧 API 字典、开发探针和测试夹具不作为入站处理器。[commerce-server 依赖](../../../backend-plugins/shop-commerce-integration/commerce-server/pom.xml) · [job-worker 配置](../../../backend/job/job-worker/src/main/resources/application.yml)
- 此表表示该提交可以追溯的静态契约。实际暴露取决于装配 profile、权限、租户开关、服务位置和部署配置。数据库 MANUAL 路由还受 `shop.gateway.<end>.proxy` 控制，依赖 JAR 的 `gateway/manifest/*.json` 可增加种子。仓库主源码中没有该目录下的 JSON；线上库、运行中的 handler registry、外部 near-pay/OPSKIT/elec 部署及成功响应均未采样。[动态路由来源](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/core/resource/StoredResourceProvider.java) · [种子加载器](../../../backend/shop-gateway/src/main/java/ai/neargo/shop/gateway/core/integration/ManifestSeedLoader.java)
- Nginx 行表示已提交配置中的转发规则，包含服务间转发和仅供 loopback 的内部层。实际可达性还受更精确的 location、allow/deny、主机、端口及 include 约束。部署示例、内网、下游通配、模拟服务及运维端点分别筛选。静态 HTML 页面、纯重定向、拒绝规则、内部命名回退、通用 TLS 安装脚本及框架自行产生的管理根/发现文档不纳入业务端点计数。
