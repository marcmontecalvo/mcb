#!/bin/bash
# rate.sh [seconds]: ticks and blocks a second of the live build
cd /d/mcb-wt/big-builds
g(){ bash ../bb-scratch/live.sh live-3f7a64 | command grep -o "'elapsed_ticks': [0-9]*, 'done': [0-9]*" | command grep -o "[0-9]*" | tr '\n' ' '; }
a=($(g)); t0=$(date +%s.%N); sleep ${1:-40}; b=($(g)); t1=$(date +%s.%N)
python -c "d=$t1-$t0; print('%.1f ticks/s, %.0f blocks/min, %.0f blocks per 1000 ticks'%((${b[0]}-${a[0]})/d,(${b[1]}-${a[1]})/d*60,(${b[1]}-${a[1]})*1000/max(1,${b[0]}-${a[0]})))"
