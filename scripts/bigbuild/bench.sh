#!/bin/zsh
# bench.sh <name> <plan> <crew> <ticks> [box]: runs a snapshot of the compiled classes, so that later builds do not touch it
. __S__/env.sh
W=__W__
D=$S/snap-$1; rm -rf $D; mkdir -p $D
CP=$(grep '^CP=' $S/cp.txt | cut -c4-)
[ -z "$(find $W/mcb-core -name "*.java" -path "*src/main*" -newer $W/mcb-core/building/build/libs/building-0.1.0.jar | head -1)" ] || [ -n "$STALE_OK" ] || echo "NOTE sources newer than the jar"
OUT=""; n=0
for p in ${(s.:.)CP}; do
  case $p in $W/*) [ -e $p ] && { n=$((n+1)); cp -R $p $D/$n-$(basename $p); OUT=$OUT:$D/$n-$(basename $p); } ;; *) OUT=$OUT:$p ;; esac
done
SP=(${(f)"$(grep '^SP=' $S/cp.txt | cut -c4-)"})
exec $JAVA_HOME/bin/java -Xmx3g $SP $=BENCH_OPTS -cp ${OUT#:} com.vulpine.mcb.core.build.CarriedInBench $2 $3 $4 "$5" > $S/$1.log 2>&1
