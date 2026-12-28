#!/usr/bin/env bash
# 在 beauty-core 下执行。先跑 BeautyBookingIT，再用相同 JDK 和本机临时 MySQL。
set -euo pipefail
url=${1:?需要本机临时 MySQL}
[[ $url == jdbc:mysql://127.0.0.1:*/mysql\?* ]] || exit 2
# hot 对照 77f1b2b250 的同资源争抢、技能和混合流量。control 对照同一版本的独立房间，paired 逐动作交替。
case ${4:-19} in 19|20|hot|control|paired|paired-end) ;; *) exit 2 ;; esac
# 默认保持同池对照。第六参显式指定旧版与新版的最大连接数。
# 附加关段事务对照依赖 V20 的段归属字段。
if [[ ${4:-19} == paired-end && ${5:-} != e203514fa4 ]]; then exit 2; fi
pools=${6:-8:8}
case "$pools" in 4:4|4:8|8:8) ;; *) exit 2 ;; esac
# 第七参控制候选版。beauty81 保留 7c55b537eb 的客户端缓存，beauty81-server 另启用服务端预编译。
server=false
case ${7:-plain} in
    plain) cache=false ;;
    beauty81) cache=true ;;
    beauty81-server) cache=true; server=true ;;
    *) exit 2 ;;
esac
bench=$(mktemp -d "$PWD/target/booking-write.XXXXXX")
trap 'rm -rf "$bench"' EXIT
cp=$(python3 - <<'PY'
import glob, xml.etree.ElementTree as xml
report = glob.glob("target/surefire-reports/TEST-*BeautyBookingIT.xml")[0]
print(xml.parse(report).find(".//property[@name='java.class.path']").attrib["value"])
PY
)
pkg=ai/neargo/shop/beauty/booking
revision=6b6c1392fb
if [[ ${4:-19} == hot || ${4:-19} == control || ${4:-19} == paired ]]; then revision=77f1b2b250; fi
# 第五参数只接受已核对的历史版本，默认仍使用原对照组。
old_cache=false
old_server=false
case ${5:-} in
    "") ;;
    e203514fa4|b6b280afbe) revision=$5; old_cache=true; old_server=true ;;
    7c55b537eb) revision=$5; old_cache=true ;;
    56b71eda41|7443f3a15c) revision=$5 ;;
    *) exit 2 ;;
esac
base=$revision:backend-plugins/shop-industry-beauty/beauty-core/src/main/java/$pkg
prior() {
    sed -e 's/BookingMappers/PriorBookingMappers/g' \
        -e 's/BeautyBookingServiceImpl/PriorBeautyBookingServiceImpl/g' \
        -e 's/UnitUsageRow/PriorUnitUsageRow/g' \
        -e 's/CapacityProjection/PriorCapacityProjection/g' \
        -e 's/BookingWriteComparison.pool(raw, false)/BookingWriteComparison.pool(raw, true)/g' \
        -e 's/BeautyBookingIT/PriorBeautyBookingIT/g'
}
# 容量投影按构造参数顺序映射，旧 SQL 必须配套旧行类型。
git show "$base/mapper/UnitUsageRow.java" | prior > "$bench/PriorUnitUsageRow.java"
git show "$base/policy/CapacityProjection.java" | prior > "$bench/PriorCapacityProjection.java"
git show "$base/mapper/BookingMappers.java" | prior > "$bench/PriorBookingMappers.java"
git show "$base/service/impl/BeautyBookingServiceImpl.java" | prior > "$bench/PriorBeautyBookingServiceImpl.java"
# 两版共用当前测试夹具。仅在临时目录将测试成员改为包内可见，关闭计数插件，接入各自的连接池。
sed -e 's/private //g' -e 's/configuration.addInterceptor(trace);/if (Boolean.getBoolean("beauty.hot")) configuration.addInterceptor(new BookingContention.RootTimer());/' \
    -e 's/var source = new MysqlDataSource();/var raw = new MysqlDataSource();/' \
    -e 's/source\.set/raw.set/g' \
    -e 's/sql = new JdbcTemplate(source);/var source = BookingWriteComparison.pool(raw, false); sql = new JdbcTemplate(source);/' \
    "src/test/java/$pkg/BeautyBookingIT.java" > "$bench/BeautyBookingIT.java"
prior < "$bench/BeautyBookingIT.java" > "$bench/PriorBeautyBookingIT.java"
sed 's/@OLD_FIXTURE@/PriorBeautyBookingIT/g' src/test/benchmark/WriteBaseline.java.in > "$bench/WriteBaseline.java"
"$JAVA_HOME/bin/javac" -J-Xmx256m -proc:none -parameters -cp "$cp" -d "$bench" \
    "$bench"/*.java "src/test/java/$pkg/BookingContention.java" "src/test/java/$pkg/BookingWriteComparison.java"
hot=false
if [[ ${4:-19} == hot ]]; then hot=true; fi
"$JAVA_HOME/bin/java" -Xmx512m "-Dbeauty.hot=$hot" -cp "$bench:$cp" "-Dbeauty.pool.old=${pools%:*}" "-Dbeauty.pool.new=${pools#*:}" \
    "-Dbeauty.jdbc.old-server=$old_server" "-Dbeauty.jdbc.server=$server" \
    "-Dbeauty.jdbc.old-cache=$old_cache" "-Dbeauty.jdbc.cache=$cache" "-Dbeauty.test.admin-url=$url" \
    ai.neargo.shop.beauty.booking.WriteBaseline "${2:-8}" "${3:-35}" "${4:-19}"
