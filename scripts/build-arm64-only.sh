#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$repo_root"

./scripts/gradle.sh :app:externalNativeBuildLatestRelease -Pabi=arm64 --stacktrace
