#!/usr/bin/env bash
# Portable counterpart of build-mod.ps1 (macOS/Linux): builds and checks mcb-core, mcb-body, mcb-lab.
# Usage: scripts/build-mod.sh [--update-locks]
set -euo pipefail
cd "$(dirname "$0")/.."
# A linked worktree has no runtime/ of its own: the main checkout holds the JDK, the gradle cache and the Carpet jar.
shared="${MCLAB_SHARED_RUNTIME:-$PWD/runtime}"
if [ -z "${MCLAB_SHARED_RUNTIME:-}" ] && [ -f .git ]; then
  shared="$(dirname "$(git rev-parse --path-format=absolute --git-common-dir)")/runtime"
fi
export MCLAB_SHARED_RUNTIME="$shared"
jdk=$(ls -d "$shared"/toolchains/jdk/*/ 2>/dev/null | head -n1 || true)
[ -n "$jdk" ] || { echo "Run setup first (uv run --locked mclab bootstrap)" >&2; exit 1; }
if [ -d "${jdk}Contents/Home" ]; then jdk="${jdk}Contents/Home"; fi
export JAVA_HOME="$(cd "$jdk" && pwd)"
export GRADLE_USER_HOME="$shared/gradle-cache"
for project in mcb-core mcb-body mcb-lab; do
  if [ "${1:-}" = "--update-locks" ]; then
    sh "$project/gradlew" -p "$project" build --write-locks --write-verification-metadata sha256
  else
    sh "$project/gradlew" -p "$project" build
  fi
  # Gradle leaves a jar alone when only file times changed (a checkout), and mod-install compares times.
  if [ -d "$project/build/libs" ]; then touch "$project"/build/libs/*.jar; fi
done
