#!/usr/bin/env bash
# usage: gr.sh <project> <task...>
cd /Users/marc/repos/mcb-wt/abilities
jdk=$(ls -d runtime/toolchains/jdk/*/ | head -n1)
if [ -d "${jdk}Contents/Home" ]; then jdk="${jdk}Contents/Home"; fi
export JAVA_HOME="$(cd "$jdk" && pwd)"
export GRADLE_USER_HOME="$PWD/runtime/gradle-cache"
p=$1; shift
sh "$p/gradlew" -p "$p" "$@"
