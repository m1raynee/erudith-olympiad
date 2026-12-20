#!/bin/sh
set -eu
cd "$(dirname "$0")"
if ! command -v java >/dev/null 2>&1; then
    echo "Java не найдена. Установите JRE и проверьте PATH." >&2
    exit 1
fi
exec java -jar app/erudith-test.jar
