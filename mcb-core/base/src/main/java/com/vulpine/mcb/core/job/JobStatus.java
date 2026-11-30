package com.vulpine.mcb.core.job;

public enum JobStatus {
    RUNNING, DONE, FAILED, CANCELLED;

    public boolean terminal() {
        return this != RUNNING;
    }
}
