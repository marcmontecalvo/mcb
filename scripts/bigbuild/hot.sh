#!/bin/zsh
# hot.sh <pattern> <samples>: sample the main thread of a running bench
. __S__/env.sh; rm -f $S/st.txt
p=$(pgrep -f "$1" | tail -1)
for i in $(seq 1 $2); do $JAVA_HOME/bin/jstack $p 2>/dev/null | awk '/^"main"/{f=1} f&&/^$/{exit} f' >> $S/st.txt; echo "=====" >> $S/st.txt; sleep 0.4; done
python3 $S/hot.py
