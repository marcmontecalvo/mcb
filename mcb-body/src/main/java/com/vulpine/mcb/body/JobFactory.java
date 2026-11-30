package com.vulpine.mcb.body;

import com.vulpine.mcb.core.job.Job;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldView;

import java.util.Map;

/**
 * Makes the job of one kind from a {@code job_start} request. A kind is plugged in with one line in
 * {@link JobKinds#defaults}; the bridge never switches on kinds. Only mcb-core types cross this port, so a factory can
 * live beside its job in mcb-core once the port moves to {@code base} (requested).
 */
@FunctionalInterface
interface JobFactory {
    /**
     * @throws IllegalArgumentException {@code "bad_request: <why>"} for a payload this kind cannot run
     */
    Job create(Request request);

    /** {@code payload} is the request's JSON as plain Java (maps, lists, strings, numbers as Double, booleans). */
    record Request(String jobId, String kind, Map<String, Object> payload, Context context) {}

    /** What the server gives a job besides its bodies. */
    interface Context {
        /** The live world of the job's dimension. */
        WorldView world();

        /** Reports every block change in {@code box}, within one tick, until the job ends. */
        void watch(Box box, WorldChanges changes);
    }
}
