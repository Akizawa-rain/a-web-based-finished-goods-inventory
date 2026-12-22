#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
. ./.local/environment.sh
exec java -jar backend/target/inventory-0.1.0.jar
