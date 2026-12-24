#!/usr/bin/env bash
# Run from a single-module Fabric project root.
set -euo pipefail

for file in gradlew src/main/resources/fabric.mod.json; do
    [[ -f "$file" ]] || { echo "Missing $file" >&2; exit 1; }
done

if [[ -f gradlew.bat && "$OSTYPE" == msys* ]]; then
    ./gradlew.bat build --console=plain
else
    bash ./gradlew build --console=plain
fi

shopt -s nullglob
jars=()
for jar in build/libs/*.jar; do
    case "$jar" in
        *-sources.jar|*-dev.jar|*-javadoc.jar) continue ;;
    esac
    jars+=("$jar")
done
if (( ! ${#jars[@]} )); then
    echo "No distribution jar in build/libs" >&2
    exit 1
fi
printf '[PASS] %s\n' "${jars[@]}"
