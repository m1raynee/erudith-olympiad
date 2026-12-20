#!/bin/sh
set -eu
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd "$SCRIPT_DIR"
JAVA="$SCRIPT_DIR/runtime/bin/java"
if [ -f "$JAVA" ] && [ ! -x "$JAVA" ]; then
    chmod +x "$JAVA"
fi
if [ ! -x "$JAVA" ]; then
    if ! command -v java >/dev/null 2>&1; then
        echo "Не найдена приложенная JRE или команда java в PATH." >&2
        exit 1
    fi
    JAVA=java
fi
exec "$JAVA" -jar app/erudith-test.jar
