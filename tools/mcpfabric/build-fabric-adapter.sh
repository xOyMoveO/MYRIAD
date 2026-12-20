#!/usr/bin/env bash
set -euo pipefail
bridge="${1:?Usage: build-fabric-adapter.sh /path/to/mcpfabric-0.10.0+26.3.jar}"
bridge="$(cd "$(dirname "$bridge")" && pwd)/$(basename "$bridge")"
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
exec bash ./gradlew --no-daemon --offline --console=plain "-PmyriadBridgeJar=$bridge" myriadAdapter
