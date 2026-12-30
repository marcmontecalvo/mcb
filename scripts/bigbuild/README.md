# Tools of the big survival builds, as they were used on the Mac

Work in progress: they live on this branch only, and are not meant for main as they are (no lint, zsh, fixed job names).

`__S__` stands for a scratch folder, `__W__` for the worktree, `__R__` for the main checkout. `bench.sh` also needs `__S__/cp.txt`:
two lines, `CP=` with the test classpath of `:building` and `SP=` with one JVM option. On another machine the gradle task `carriedIn`
does the same without it. The simulator itself is `CarriedInBench` in the building tests.

- Simulator: `bench.sh <name> <plan> <crew> <ticks>`, options in `BENCH_OPTS` (`-Dbench.save`, `-Dbench.from`, `-Dbench.left`,
  `-Dbench.trace=b0,b1`, `-Dbench.ask=<tick>,<body>`, `-Dbench.look=x,y,z;...`). `tr.py` sums up what each bot did, `kinds.py` what is
  left, `hot.sh` where the main thread spends its time, `prof.sh` where the reads go.
- Live: `server.sh`, `redeploy.sh` (new mods into the server, the build goes on), `again.sh`, `snap.py` (state of the job), `dump.py` and
  `cmp.py` (the world against the drawing), `tosim.py` (the live world as a start for the simulator).
