#!/bin/sh
set -eu
cd "$(dirname "$0")"
exec ./runtime/bin/java -jar ./app/erudith-organizer.jar
