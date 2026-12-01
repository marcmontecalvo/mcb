package com.vulpine.mcb.core.crew;

import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobRequest;

/**
 * Which crew's stock a job reads and writes: the server answers with the stock of its first body's crew in the job's
 * world, so every job of a crew sees the same containers and reservations. A job factory asks once, when it makes the job.
 */
@FunctionalInterface
public interface CrewStocks {
    CrewStock of(JobRequest job, JobContext context);

    /** Every job a stock of its own: a host with no crews (the tests), where nothing is shared between jobs. */
    static CrewStocks own() {
        return (job, context) -> new CrewStock(context.world());
    }
}
