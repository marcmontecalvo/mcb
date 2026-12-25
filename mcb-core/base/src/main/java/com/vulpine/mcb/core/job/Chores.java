package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.body.Body;
import java.util.Map;
import java.util.Optional;

/** The small jobs that a body with nothing else to do takes on by itself, such as emptying a farm. The guard runs them. */
public interface Chores {
    /** What is due near the body, begun; empty when there is nothing. */
    Optional<Chore> due(Body body, long tick);

    /** One of them, done by one body. */
    interface Chore {
        /** What it is, for whoever watches: plain data. */
        Map<String, Object> about();

        /** One tick; false once it is over. */
        boolean tick(long tick);

        /** Something else needs the body: its hands and feet are let go. */
        void cancel(String why);

        /** How it ended, in words; empty when there was nothing to do after all. */
        String outcome();
    }
}
