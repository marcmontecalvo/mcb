package com.vulpine.mcb.core.supply;

import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Body.ContainerOp;
import com.vulpine.mcb.core.job.Task;
import com.vulpine.mcb.core.world.Cell;
import java.util.Map;
import java.util.Set;

/**
 * Walks one body to a container (clearing lid blockers or grabbing footholds if unreachable) and reads its
 * contents into the {@link SupplyLedger}. Distinguishes a broken chest ({@link #unreachable()} false) and a chest
 * blocked behind another job's cells ({@link #othersCells()}) from a genuinely unreachable chest.
 */
public final class Peek implements Task {
    private final ContainerRun run;
    private final Cell cell;

    private Status status = Status.RUNNING;
    private String reason = "";
    private boolean unreachable;
    private Set<Cell> othersCells = Set.of();
    private boolean started;

    Peek(SupplyLedger ledger, Body body, Cell cell) {
        this.run = new ContainerRun(ledger, body);
        this.cell = cell;
    }

    public Cell cell() {
        return cell;
    }

    /** True only when the chest could not be reached or opened for reasons of its own (not gone, not another job's cells). */
    public boolean unreachable() {
        return unreachable;
    }

    /** When failed behind another job's cells: the owned cells blocking the path or lid. */
    public Set<Cell> othersCells() {
        return othersCells;
    }

    @Override
    public Status tick(long tick) {
        while (status == Status.RUNNING) {
            if (!started) {
                started = true;
                run.start(cell, ContainerOp.PEEK, Map.of());
            }
            ContainerRun.Result r = run.tick(tick);
            if (r == null) return status;
            switch (r.kind()) {
                case OK, EMPTY -> finish(Status.DONE, r.kind() == ContainerRun.Kind.EMPTY ? r.reason() : "", false, Set.of());
                case GONE -> finish(Status.FAILED, "not_a_container", false, Set.of());
                case STALE -> { }
                case BLOCKED -> {
                    if (Action.OTHERS_CELLS.equals(r.reason()) || !run.othersCells().isEmpty()) {
                        finish(Status.FAILED, Action.OTHERS_CELLS, false, run.othersCells());
                    } else {
                        finish(Status.FAILED, r.reason(), true, Set.of());
                    }
                }
            }
        }
        return status;
    }

    @Override
    public String reason() {
        return reason;
    }

    @Override
    public void cancel() {
        if (status != Status.RUNNING) return;
        run.cancel();
        finish(Status.FAILED, "cancelled", false, Set.of());
    }

    private void finish(Status to, String why, boolean noWay, Set<Cell> others) {
        status = to;
        reason = why;
        unreachable = noWay;
        othersCells = Set.copyOf(others);
    }
}
