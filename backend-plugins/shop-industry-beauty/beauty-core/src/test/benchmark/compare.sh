#!/usr/bin/env bash
# 在 beauty-core 目录执行。先用 Maven 跑 BeautyBatchReadIT，沿用同一 JDK 和本机一次性 MySQL 测试凭据。
# bash src/test/benchmark/compare.sh 'jdbc:mysql://127.0.0.1:3309/mysql?useSSL=false&connectionTimeZone=UTC' 201 paired
# paired 同库交替，mixed 每四对变更一次来源，direct 各自调用旧接口，original 在旧表上只测旧查询。
# paired 和 direct 可传第四个参数作为并发数，每线程执行指定次数，四轮轮换先后顺序。
# 第五参 board / prior 分别单测看板对拆分前 / 上轮，101 对或每线程 61 次预热，并发六轮。
set -euo pipefail
baseline=${5:-all}
case "$baseline" in board|prior|all) ;; *) exit 2 ;; esac
url=${1:?需要本机 MySQL 测试管理连接}
[[ $url == jdbc:mysql://127.0.0.1:*/mysql\?* ]] || exit 2
mode=${3:-paired}
case "$mode" in paired|original|direct|mixed) ;; *) exit 2 ;; esac
bench=$(mktemp -d "$PWD/target/beauty-read.XXXXXX")
trap 'rm -rf "$bench"' EXIT
classpath=$(python3 - <<'PY'
import glob, xml.etree.ElementTree as xml
report = glob.glob("target/surefire-reports/TEST-*BeautyBatchReadIT.xml")[0]
print(xml.parse(report).find(".//property[@name='java.class.path']").attrib["value"])
PY
)
base=f155bd55ab:backend-plugins/shop-industry-beauty/beauty-core/src
for mapper in mapper/BeautyMappers booking/mapper/BookingMappers; do
    name=${mapper##*/}
    git show "$base/main/java/ai/neargo/shop/beauty/$mapper.java" |
        sed "s/$name/Baseline$name/g" > "$bench/Baseline$name.java"
done
if [[ $baseline != all && $mode != paired && $mode != mixed ]]; then exit 2; fi
git show "6b6c1392fb:${base#*:}/main/java/ai/neargo/shop/beauty/booking/mapper/BookingMappers.java" |
    sed 's/BookingMappers/PreviousBookingMappers/g' > "$bench/PreviousBookingMappers.java"
if [[ $mode == original ]]; then
    mkdir -p "$bench/db/n_industry"
    git show "$base/main/java/ai/neargo/shop/beauty/config/BeautyIndustrySchemaCheck.java" > "$bench/BeautyIndustrySchemaCheck.java"
    git show "$base/test/resources/db/n_industry/V1__industry_design.sql" > "$bench/db/n_industry/V1__industry_design.sql"
fi
sed -e 's/@OLD_BOOKING@/BaselineBookingMappers/g' -e 's/@PRIOR_BOOKING@/PreviousBookingMappers/g' \
    -e 's/@OLD_BEAUTY@/BaselineBeautyMappers/g' src/test/benchmark/ReadBaseline.java.in > "$bench/ReadBaseline.java"
"$JAVA_HOME/bin/javac" -J-Xmx256m -parameters -proc:none -cp "$classpath" -d "$bench" \
    "$bench"/*.java
"$JAVA_HOME/bin/java" -Xmx512m -cp "$bench:$classpath" -Dbeauty.read.baseline="$baseline" -Dbeauty.read.workers="${4:-1}" -Dbeauty.test.admin-url="$url" \
    ai.neargo.shop.beauty.scenario.ReadBaseline "${2:-201}" "$mode"
