package com.vulpine.mcb.core.companion;

import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.job.JobPayload;
import com.vulpine.mcb.core.job.Ward;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Players;
import com.vulpine.mcb.core.world.Players.Player;
import com.vulpine.mcb.core.world.WorldView;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * The player a job walks to and what its bodies know of them: somebody is seen within {@link #SIGHT} blocks of one of
 * the job's bodies and in its dimension, else the place they were last seen at (first of all the asker's hint) is all
 * there is.
 */
final class Target {
    /** How far a body is aware of people, in blocks. */
    static final double SIGHT = 64;
    /** Off the ground this long is flying or falling, not jumping: the place under the player counts from then on. */
    private static final long JUMP_TICKS = 20;
    /** How far under a flyer there is ground to look for. */
    private static final int MAX_FALL = 384;

    private final Players players;
    private final Function<String, WorldView> worlds;
    private final String asked;
    private String name;
    private Cell cell;
    private double x, y, z;
    private boolean seen, online;
    private String elsewhere;
    private long seenTick, supportedTick = Long.MIN_VALUE / 2;
    /** The dimension {@link #cell} is in. */
    private String dimension;
    /** Nobody has seen them there: a body came into their dimension and this is where it did. */
    private boolean guessed;

    /** {@code hint} is where the player says they are; null when nobody said (in {@code dimension} while they are offline). {@code worlds}: a dimension's blocks. */
    Target(String name, Cell hint, Players players, String dimension, Function<String, WorldView> worlds) {
        this.players = players;
        this.worlds = worlds;
        this.dimension = dimension;
        this.asked = name;
        this.name = name;
        if (hint == null) return;
        cell = hint;
        x = hint.x() + 0.5;
        y = hint.y();
        z = hint.z() + 0.5;
        // Who asks from another dimension says where they are in that one.
        if (players != null) players.find(name).ifPresent(there -> this.dimension = there.dimension());
    }

    /** Where they are, or were seen last, if that is in this dimension; else null. */
    Cell in(String dimension) {
        return this.dimension.equals(dimension) ? cell : null;
    }

    /** A place to stay at: known, always in sight and never elsewhere. */
    static Target post(Cell cell, String dimension, String name) {
        Target post = new Target(name, cell, null, dimension, null);
        post.seen = true;
        post.online = true;
        return post;
    }

    static Target read(Map<String, Object> payload, String name, Players players, String dimension, Gates gates) {
        Object hint = payload.get("hint");
        return new Target(name, hint == null ? null : JobPayload.cell(hint, "hint"), players, dimension, id -> gates.sides().apply(id).world());
    }

    /** Looks for the player with the eyes of these bodies. */
    void look(long tick, Collection<Body> bodies) {
        if (players == null) return;  // a post
        Optional<Player> found = players.find(asked);
        online = found.isPresent();
        seen = false;
        Player there = null;
        for (Body body : bodies) {
            Player self = players.body(body.id()).orElse(null);
            if (self == null) continue;
            if (!online || !found.get().dimension().equals(self.dimension())) continue;
            if (there == null) there = self;
            seen |= found.get().distanceTo(self.x(), self.y(), self.z()) <= SIGHT;
        }
        elsewhere = online && there == null ? found.get().dimension() : null;
        if (seen) see(found.get(), tick);
        else if (there != null && cell != null && !there.dimension().equals(dimension)) guess(there);
    }

    /** They are somewhere in this dimension, where a body has just come in. */
    private void guess(Player there) {
        dimension = there.dimension();
        cell = there.cell();
        x = there.x();
        y = there.y();
        z = there.z();
        guessed = true;
    }

    private void see(Player player, long tick) {
        guessed = false;
        name = player.name();
        x = player.x();
        y = player.y();
        z = player.z();
        seenTick = tick;
        if (!player.dimension().equals(dimension)) cell = null;
        dimension = player.dimension();
        if (supported(player)) {
            supportedTick = tick;
            cell = player.cell();
        } else if (cell == null || tick - supportedTick >= JUMP_TICKS) {
            cell = ground(player.cell());
        }
    }

    /** Standing, swimming or climbing: the place is one to go to. In the air it is only passed through. */
    private boolean supported(Player player) {
        if (player.onGround()) return true;
        String state = worlds.apply(dimension).state(player.cell());
        return state != null && !BlockState.isAir(state);
    }

    /** The first cell down from here with something under it; the cell itself when there is nothing. */
    private Cell ground(Cell from) {
        WorldView world = worlds.apply(dimension);
        for (int down = 1; down <= MAX_FALL; down++) {
            String state = world.state(from.offset(0, -down, 0));
            if (state == null) return from;
            if (!BlockState.isAir(state)) return from.offset(0, 1 - down, 0);
        }
        return from;
    }

    /** As the game spells it, once seen. */
    String name() { return name; }

    /** Seen at some time, or told where to look. */
    boolean known() { return cell != null; }

    /** Where to go. */
    Cell cell() { return cell; }

    /** The dimension that is in. */
    String dimension() { return dimension; }

    /** The dimension to go to: the one they are in while online, else where they were last seen. */
    String whereabouts() {
        return online && players != null ? players.find(asked).map(Player::dimension).orElse(dimension) : dimension;
    }

    /** They were never seen where {@link #cell} is: it is only where a body came into their dimension. */
    boolean guessed() { return guessed; }

    boolean seen() { return seen; }

    boolean online() { return online; }

    /** The dimension the player is in when none of the bodies is there; else null. */
    String elsewhere() { return elsewhere; }

    long seenTick() { return seenTick; }

    /** Where it is, or was seen last, for the guard. */
    Ward ward() { return new Ward(x, y, z, name); }

    /** From the body's feet to where the player is, or was seen last. */
    double gap(Pose pose) {
        return new Player(name, "", x, y, z, true).distanceTo(pose.x(), pose.y(), pose.z());
    }
}
