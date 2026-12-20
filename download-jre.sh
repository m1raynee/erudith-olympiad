#!/usr/bin/env bash
set -eu

ROOT="$(cd "$(dirname "$0")" && pwd)"
BUILD_DIR="$ROOT/build"
JRE_DIR="$BUILD_DIR/jre"

if ! command -v curl >/dev/null 2>&1 && ! command -v wget >/dev/null 2>&1; then
    echo "Не найден curl или wget для загрузки JRE." >&2
    exit 1
fi
if [ "$#" -eq 0 ]; then
    echo "Использование: $0 windows-x64|windows-x86|linux-x64|linux-arm32|linux-aarch64 [платформа ...]" >&2
    exit 1
fi

mkdir -p "$JRE_DIR"
TMP_DIR="$(mktemp -d "$BUILD_DIR/jre-download.XXXXXX")"
cleanup() {
    rm -rf -- "$TMP_DIR"
}
trap cleanup EXIT

for platform in "$@"; do
    case "$platform" in
        windows-x64) os=windows; arch=x64; archive=zip ;;
        windows-x86) os=windows; arch=x32; archive=zip ;;
        linux-x64) os=linux; arch=x64; archive=tar.gz ;;
        linux-arm32) os=linux; arch=arm; archive=tar.gz ;;
        linux-aarch64) os=linux; arch=aarch64; archive=tar.gz ;;
        *)
            echo "Неподдерживаемая платформа: $platform" >&2
            echo "Доступно: windows-x64, windows-x86, linux-x64, linux-arm32, linux-aarch64." >&2
            exit 1
            ;;
    esac

    destination="$JRE_DIR/$platform"
    if [ "$os" = windows ] && [ -s "$destination/bin/java.exe" ]; then
        printf 'JRE уже подготовлена: %s\n' "$destination"
        continue
    elif [ "$os" != windows ] && [ -s "$destination/bin/java" ]; then
        printf 'JRE уже подготовлена: %s\n' "$destination"
        continue
    fi

    archive_path="$TMP_DIR/$platform.$archive"
    extract_dir="$TMP_DIR/$platform-extracted"
    runtime_stage="$TMP_DIR/$platform-runtime"
    mkdir -p "$extract_dir"
    url="https://api.adoptium.net/v3/binary/latest/8/ga/$os/$arch/jre/hotspot/normal/eclipse?project=jdk"

    printf 'Загрузка JRE 8 для %s...\n' "$platform"
    if command -v curl >/dev/null 2>&1; then
        curl --fail --location --silent --show-error "$url" --output "$archive_path"
    else
        wget "$url" --output-document="$archive_path"
    fi

    if [ "$archive" = zip ]; then
        command -v jar >/dev/null 2>&1 || {
            echo "Не найден jar из комплекта JDK для распаковки Windows JRE." >&2
            exit 1
        }
        (cd "$extract_dir" && jar xf "$archive_path")
    else
        tar -xzf "$archive_path" -C "$extract_dir" \
            --exclude='*/man/ja' \
            --exclude='*/lib/*/server/libjsig.so'
    fi

    if [ "$os" = windows ]; then
        java_path="$(find "$extract_dir" -type f -path '*/bin/java.exe' -print -quit)"
    else
        java_path="$(find "$extract_dir" -type f -path '*/bin/java' -print -quit)"
    fi
    if [ -z "$java_path" ]; then
        echo "В загруженном архиве не найдена исполняемая JRE для $platform." >&2
        exit 1
    fi

    runtime_root="${java_path%/bin/java}"
    if [ "$os" = windows ]; then
        runtime_root="${java_path%/bin/java.exe}"
    fi
    mkdir -p "$runtime_stage"
    cp -R "$runtime_root/." "$runtime_stage/"
    if [ "$os" != windows ]; then
        chmod +x "$runtime_stage/bin/java"
    fi

    rm -rf -- "$destination"
    mv "$runtime_stage" "$destination"
    printf 'JRE сохранена: %s\n' "$destination"
done
