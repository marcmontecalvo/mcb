package com.vulpine.mcb.core.job;

/**
 * Makes the job of one kind from a request. A kind is plugged in with one
 * {@link JobHub#register} call; nothing switches on kinds.
 */
@FunctionalInterface
public interface JobFactory {
    /**
     * The job, not yet started, with the request's id.
     *
     * @throws IllegalArgumentException {@code bad_request: <field>} for a payload this kind cannot run
     */
    Job create(JobRequest request, JobContext context);
}
