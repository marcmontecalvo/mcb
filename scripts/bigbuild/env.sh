export S=__S__
export MCLAB_SHARED_RUNTIME=__R__/runtime
export JAVA_HOME=$(find $MCLAB_SHARED_RUNTIME/toolchains/jdk -maxdepth 5 -type d -name Home | head -1)
export GRADLE_USER_HOME=$MCLAB_SHARED_RUNTIME/gradle-cache
g() { sh mcb-core/gradlew -p mcb-core "$@"; }
