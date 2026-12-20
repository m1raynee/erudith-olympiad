#!/usr/bin/env bash
set -eu

ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$ROOT"

command -v javac >/dev/null 2>&1 || {
    echo "Не найден javac. Установите JDK 8 или новее." >&2
    exit 1
}
command -v jar >/dev/null 2>&1 || {
    echo "Не найден jar из комплекта JDK." >&2
    exit 1
}

for file in \
    resources/class \
    resources/department \
    resources/questions.pack \
    resources/school \
    docs/INSTALL-AND-RUN-TEST.md \
    packaging/run.bat \
    packaging/run.vbs \
    packaging/run.sh; do
    if [ ! -s "$ROOT/$file" ]; then
        echo "Не найден обязательный файл: $file" >&2
        exit 1
    fi
done

sh "$ROOT/build.sh"

TEST_JAR="$ROOT/build/erudith-test.jar"
if [ ! -s "$TEST_JAR" ]; then
    echo "Сборка не создала $TEST_JAR" >&2
    exit 1
fi

bash "$ROOT/download-jre.sh" windows-x64 windows-x86 linux-x64 linux-arm32 linux-aarch64

OUTPUT_DIR="$ROOT/dist"
mkdir -p "$OUTPUT_DIR"
STAGING="$(mktemp -d "$ROOT/build/package.XXXXXX")"
cleanup() {
    rm -rf -- "$STAGING"
}
trap cleanup EXIT

for platform in windows-x64 windows-x86 linux-x64 linux-arm32 linux-aarch64; do
    package_name="erudith-test-$platform"
    package_dir="$STAGING/$package_name"
    mkdir -p "$package_dir/app" "$package_dir/resources"

    cp "$TEST_JAR" "$package_dir/app/erudith-test.jar"
    cp -R "$ROOT/build/jre/$platform" "$package_dir/runtime"
    cp "$ROOT/resources/class" \
        "$ROOT/resources/department" \
        "$ROOT/resources/questions.pack" \
        "$ROOT/resources/school" \
        "$package_dir/resources/"
    cp "$ROOT/packaging/run.bat" "$package_dir/run.bat"
    cp "$ROOT/packaging/run.vbs" "$package_dir/run.vbs"
    cp "$ROOT/packaging/run.sh" "$package_dir/run.sh"
    cp "$ROOT/docs/INSTALL-AND-RUN-TEST.md" "$package_dir/README.md"

    archive_tmp="$STAGING/$package_name.zip"
    archive="$OUTPUT_DIR/$package_name.zip"
    (cd "$STAGING" && jar cf "$archive_tmp" "$package_name")
    mv -f "$archive_tmp" "$archive"
    printf 'Создан архив: %s\n' "$archive"
done
