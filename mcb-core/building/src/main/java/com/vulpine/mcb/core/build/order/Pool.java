package com.vulpine.mcb.core.build.order;

import com.vulpine.mcb.core.build.BuildTask;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * The ready work of a job at one board version, as plain values workers claim from.
 *
 * @param tasks            in base rank order: breaks, then uses or places, then a scaffold when nothing else is ready
 * @param needs            what the job must fetch before the pool can grow: the shortfall when nothing can be
 *                         placed, a missing Use tool, or one dirt for a fill or scaffold
 * @param needScaffoldItem the need is a scaffold item: take standing scaffolds back before fetching dirt
 */
public record Pool(long version, List<BuildTask> tasks, LinkedHashMap<String, Integer> needs, boolean needScaffoldItem) {
    public Pool {
        tasks = List.copyOf(tasks);
        needs = new LinkedHashMap<>(needs);
    }

    @Override
    public LinkedHashMap<String, Integer> needs() {
        return new LinkedHashMap<>(needs);
    }
}
