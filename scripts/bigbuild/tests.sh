#!/bin/zsh
# tests of the units named (default building), five at a time; prints failures
. __S__/env.sh; cd __W__
T=(); for u in ${@:-building}; do T+=(":${u}:test"); done
g -I $S/par.gradle $T --continue > $S/bt2.log 2>&1; /usr/bin/grep -aE "FAILED$|tests completed|^BUILD|error:" $S/bt2.log | sort -u | head -60
