package com.vulpine.mcb.core.arena.series;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** An attack job's published snapshot as a match reads it. */
class FieldJobTest {
    private static Field.Job of(String text) { return Field.Job.of(SeriesSpecTest.json(text)); }

    @Test
    void aQueuedJobHasNotStarted() {
        assertNull(of("{'status':'QUEUED'}"));
    }

    @Test
    void aRunningJobTellsItsTalliesAndNotItsStage() {
        var job = of("{'status':'RUNNING','state':{'stage':'fight','detail':'x','kills':2}}");
        assertFalse(job.over());
        assertEquals(SeriesSpecTest.json("{'kills':2}"), job.result());
    }

    @Test
    void anEndedJobSaysHow() {
        assertEquals(Field.Job.SUCCEEDED, of("{'status':'DONE','state':{}}").state());
        var stopped = of("{'status':'CANCELLED'}");
        assertEquals(Field.Job.CANCELLED, stopped.state());
        assertEquals("stopped", stopped.error());
        assertTrue(stopped.over());
    }

    @Test
    void aFailedJobSaysWhy() {
        assertEquals("died", of("{'status':'FAILED','state':{'reason':'no_bodies'}}").error());
        assertEquals("no way in", of("{'status':'FAILED','state':{'reason':'blocked','detail':'no way in'}}").error());
        assertEquals("blocked", of("{'status':'FAILED','state':{'reason':'blocked'}}").error());
        assertEquals("failed", of("{'status':'FAILED','state':{}}").error());
        assertEquals(Field.Job.FAILED, of("{}").state());
    }
}
