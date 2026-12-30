package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.job.JobContext;
import com.vulpine.mcb.core.job.JobHub;
import com.vulpine.mcb.core.world.Box;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldChanges;
import com.vulpine.mcb.core.world.WorldFeed;
import com.vulpine.mcb.core.world.WorldScan;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.List;

/** What the hub gives a job, in another dimension than the job was started in. Whoever made it closes it. */
final class Abroad implements JobContext, AutoCloseable {
    private final JobContext home;
    private final WorldFeed feed;
    private final List<WorldFeed.Watch> watches = new ArrayList<>();

    Abroad(JobContext home, WorldFeed feed) {
        this.home = home;
        this.feed = feed;
    }

    @Override public String dimension() { return feed.dimension(); }
    @Override public WorldView world() { return feed.world(); }
    @Override public EntityView entities() { return feed.entities(); }
    @Override public DropView drops() { return feed.drops(); }
    @Override public WorldScan scan() { return feed.scan(); }
    @Override public void watch(Box box, WorldChanges changes) { watches.add(feed.watch(box, changes)); }
    @Override public void hold(Box box) { watches.add(feed.hold(box)); }
    @Override public JobHub hub() { return home.hub(); }

    @Override
    public void close() {
        watches.forEach(WorldFeed.Watch::close);
        watches.clear();
    }
}
