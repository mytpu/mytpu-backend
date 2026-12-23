#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
  java_bin="$JAVA_HOME/bin/java"
else
  java_bin="java"
fi
major="$("$java_bin" -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -n1)"
if [ "$major" != "25" ]; then
  echo "verify: нужен JDK 25 (сейчас ${major:-нет java}); задайте JAVA_HOME и PATH" >&2
  exit 1
fi

mvn="${MVN:-mvn}"
"$mvn" -q -DskipTests install
"$mvn" -q -pl services/gateway test
