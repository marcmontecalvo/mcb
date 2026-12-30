export S=/d/mcb-wt/bb-scratch W=/d/mcb-wt/big-builds
export MCLAB_SHARED_RUNTIME='D:\mcb\runtime' JAVA_HOME='D:\mcb\runtime\toolchains\jdk\jdk-25.0.4.1+1' GRADLE_USER_HOME='D:\mcb\runtime\gradle-cache'
g() { (cd $W && sh mcb-core/gradlew -p mcb-core "$@"); }
