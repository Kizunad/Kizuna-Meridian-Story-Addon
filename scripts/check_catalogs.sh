#!/bin/bash
# 离线检查功法清单能不能被框架加载，几秒出结果，不起服务器。提交 GameTest 或整仓之前先跑。
# 用法：scripts/check_catalogs.sh [Technique 树]
#   不给参数：用 kz 的 JAR 仓里最新的 Technique；给了：用那棵树编过的 build/classes（改了框架时用）。
# 查得出：承接时刻、书卷引用、槽位标签、持物和拳掌规则、数值范围。查不出：物品、战利品、交易、语言键，那些归 GameTest。
set -e
cd "$(dirname "$0")/.."
CACHE="${KIZUNA_JARS:-$HOME/.cache/kizuna/jars}"
GRADLE="${GRADLE_USER_HOME:-$HOME/.gradle}/caches"
JAVA="${JAVA25_HOME:-$HOME/.sdkman/candidates/java/25.0.4-tem}/bin"
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
jars() { ls "$(ls -td "$CACHE/$1"/*/ | head -1)"*.jar | tr '\n' ':'; }
library() { ls "$GRADLE/modules-2/files-2.1/$1"/*/*/*.jar 2>/dev/null | grep -v -e sources -e javadoc | sort -V | tail -1; }
if [ -n "$1" ]; then TECHNIQUE="$(ls -d "$1"/{server,shared}/build/classes/java/main | tr '\n' ':')"; else TECHNIQUE="$(jars technique)"; fi
CP="$TECHNIQUE$(jars human)$(jars framework)$(library com.google.protobuf/protobuf-java):$(library org.tomlj/tomlj):$(library org.antlr/antlr4-runtime):$(library org.slf4j/slf4j-api)"
unzip -qo "$(echo "$CP" | tr ':' '\n' | grep -m1 'human-addon-shared')" data/human/technique_template_groups.txtpb -d "$OUT"
"$JAVA/javac" -proc:none -encoding UTF-8 -cp "$CP" -d "$OUT" scripts/catalog_check/CatalogCheck.java
RES=fabric/src/main/resources
mapfile -t CATALOGS < <(python3 -c "import json;print(*json.load(open('$RES/fabric.mod.json'))['custom']['meridian_technique:catalogs'],sep='\n')" | sed "s#^#$RES/#")
"$JAVA/java" -Xmx700m -cp "$OUT:$CP" CatalogCheck "$OUT/data/human/technique_template_groups.txtpb" "${CATALOGS[@]}"
