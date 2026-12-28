#!/bin/sh
# ai-shop v2 美业测试实例（192.168.3.81:18190）。2026-11-29 用户：「打一个包含美业的包（不包含餐饮）部署到 81」。
# 与 .80 的 ai-shop-v2 同库并存：不登记 Nacos（网关不会把流量分过来）、关投递泵（不重发共用库里的待投事件）、
# 只跑 api,ops（不开定时任务）。主库、平台与公共句柄都连 n_base（2026-12-02 起），另把行业句柄绑 n_industry、会员营销句柄绑 n_member。配置从 .80 原样复制，差异全部写在下面的命令行参数里。
# 用法：run.sh <start|stop|restart|logs|status>
set -eu
B=/data0/app/ai-shop-v2-beauty; NAME=ai-shop-v2-beauty; A="${1:-status}"
RELEASE=$(cat "$B/release-ref" 2>/dev/null || echo 116f9611e-paydict-beauty)
JAR=$B/releases/shop-app-v2-$RELEASE.jar
# near-pay 地址（TDD-主应用对接near-pay-v2 S4）：缺省仍是 .80 的 near-pay；切 near-pay-test 时在 $B/conf/pay-target
# 写一行 http://192.168.3.166:18083 再 restart（前提：166 放行 81、登记 ai-shop 调用方、两边 internal-token 同一把）。
# 写 pay-target 时同步看 D5：用户令牌转发器要走同一地址，需清空 env 里的 NEARPAY_BIZ_ORIGIN 并打开
# NEARPAY_FORWARDERS_ALLOW_PRIVATE_HTTP，否则这两个转发入口回 502。撤回 = 删掉 pay-target 再 restart。
PAY_TARGET=$(cat "$B/conf/pay-target" 2>/dev/null || echo http://192.168.3.80:18093)
DB='jdbc:mysql://192.168.3.61:3307'; Q='?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC'
# 行业库独立调节。默认保持 4 条连接，扩容前先核算所有实例的连接预算。
case "${BEAUTY_INDUSTRY_MAX_POOL_SIZE:-4}" in
  4|8) ;;
  *) echo 'BEAUTY_INDUSTRY_MAX_POOL_SIZE must be 4 or 8' >&2; exit 2 ;;
esac
ds() { echo "--shop.datasources.$1.url=$DB/$2$Q${4:-} --shop.datasources.$1.username=shop80_retail_45f2 --shop.datasources.$1.password=\${SPRING_DATASOURCE_PASSWORD} --shop.datasources.$1.driver-class-name=com.mysql.cj.jdbc.Driver --shop.datasources.$1.max-pool-size=${3:-4} --shop.datasources.$1.min-idle=0"; }
# 只在行业库物理连接内复用预编译语句。数据库预编译配额不足时设为 false。
case "${BEAUTY_INDUSTRY_SERVER_PREPARED:-true}" in
  true|false) ;;
  *) echo 'BEAUTY_INDUSTRY_SERVER_PREPARED must be true or false' >&2; exit 2 ;;
esac
ARGS="--shop.booking.rsv-canonical.enabled=true --shop.beauty.booking.canonical-marketing=true --shop.booking.rsv-create.enabled=true --shop.booking.rsv-read.platform-schema=n_base --shop.booking.rsv-read.trade-schema=n_trade_full --shop.datasources.trade61.url=$DB/n_trade_full$Q --server.address=192.168.3.81 --server.port=18190 \
 --shop.services.targets.pay=$PAY_TARGET --shop.nearpay.store-sync.enabled=true --shop.pay.acquiring.mode=v2 --shop.nacos.register.enabled=false --shop.outbox.pump.enabled=false --shop.invoice.delivery.local-worker=false --shop.invoice.stub.enabled=true \
 --shop.obs.controller-timing=true --shop.master-data.common-dictionary-enabled=true --shop.beauty.enabled=true --shop.beauty.deployment=embedded --shop.food.enabled=false \
 $(ds industry81 n_industry "${BEAUTY_INDUSTRY_MAX_POOL_SIZE:-4}" "&useLocalSessionState=true&cachePrepStmts=true&prepStmtCacheSqlLimit=2048&useServerPrepStmts=${BEAUTY_INDUSTRY_SERVER_PREPARED:-true}") $(ds member81 n_member) \
 --shop.modules.industry.datasource=industry81 \
 --shop.modules.member-marketing.datasource=member81 --shop.modules.risk.datasource=service61 --shop.modules.logistics.datasource=service61 --shop.risk.banned-word-table=risk_banned_word --shop.inventory.enabled=false --inventory.enabled=false --shop.inventory.stock-authority=PLATFORM \
 --shop.capabilities.onboarding-v2=true --shop.capabilities.plan-confirmation=true --commerce.mall.enabled=true --commerce.mall.http.enabled=true --commerce.mall.http.buyer.enabled=true --commerce.mall.http.operator.enabled=true --commerce.mall.payment.enabled=true --commerce.mall.offline.enabled=true --commerce.mall.refund.enabled=true --commerce.catalog.enabled=true --commerce.mall.payment.mode=ZERO_ONLY --commerce.mall.payment.routes=INTERNAL:ZERO"
case "$A" in
  start|restart) docker rm -f $NAME >/dev/null 2>&1 || true
    docker run -d --name $NAME --network host --restart unless-stopped --memory 1400m --user 65534:65534 \
      --label "ai-shop.release=v2-$RELEASE" \
      -e SHOP_OUTBOX_LEGACY_SCAN=false -e SHOP_OUTBOX_PLATFORM_MODE=unified -e SHOP_OUTBOX_PUMP=false \
      --env SHOP_POS_FEATURE_CATALOG_DATABASE_ENABLED=true --env SHOP_POS_FEATURE_CATALOG_ENFORCE_SERVICE_ENTITLEMENTS=true \
      --env-file $B/conf/ai-shop-all-v2.env --env-file $B/conf/goods-editor-qa.env --env-file $B/conf/retail-v2-notification.env --env-file $B/conf/inventory-svc-client.env \
      -e SPRING_CONFIG_ADDITIONAL_LOCATION=file:/app/ops-entity.properties,file:/app/payment-sse.private.properties \
      -v $B/conf/ops-entity.properties:/app/ops-entity.properties:ro \
      -v $B/conf/payment-sse.private.properties:/app/payment-sse.private.properties:ro \
      -v $B/conf/ai-shop-api-mitake.json:/run/secrets/mitake.json:ro \
      -v $JAR:/app/shop-app.jar:ro -v $B/storage:/data/storage \
      eclipse-temurin:21-jre-alpine java -Xms128m -Xmx896m -Duser.timezone=UTC -jar /app/shop-app.jar $ARGS >/dev/null
    echo "$NAME 启动中" ;;
  stop) docker rm -f $NAME >/dev/null 2>&1 || true; echo "$NAME 已停止" ;;
  logs) docker logs --tail "${2:-80}" $NAME ;;
  status) docker ps --filter name=$NAME --format "{{.Names}} {{.Status}}" ;;
esac
