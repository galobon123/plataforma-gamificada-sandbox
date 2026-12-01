#!/usr/bin/env bash
# Wrapper de compatibilidad hacia atrás que delega en verify-runner-bundles.sh.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
exec "$SCRIPT_DIR/verify-runner-bundles.sh" "$@"
