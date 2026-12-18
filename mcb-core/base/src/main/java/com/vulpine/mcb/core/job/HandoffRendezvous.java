package com.vulpine.mcb.core.job;

import com.vulpine.mcb.core.world.Cell;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/** The record a {@code give} stop and a {@code take} stop meet through ({@link Rendezvous}). */
public final class HandoffRendezvous implements Rendezvous {
    /** The 2nd suck-back ends the hand-off. */
    public static final int MAX_SUCKBACKS = 2;
    public static final String SUCKED_BACK = "sucked_back";

    private final String id;
    private final String giver;
    private final String receiver;
    private final Meet meet;
    private final Map<Side, Leg> legs = new EnumMap<>(Side.class);
    private final Map<Side, Cell> places = new EnumMap<>(Side.class);
    private Map<String, Integer> items = Map.of();
    private Cell point;
    private Cell landed;
    private Handoffs.Reservation reservation;
    private int suckbacks;
    private boolean ended;
    private String reason = "";

    public HandoffRendezvous(String id, String giver, String receiver, Meet meet) {
        this.id = Objects.requireNonNull(id, "id");
        this.giver = Objects.requireNonNull(giver, "giver");
        this.receiver = Objects.requireNonNull(receiver, "receiver");
        this.meet = Objects.requireNonNull(meet, "meet");
        legs.put(Side.GIVER, Leg.WAITING);
        legs.put(Side.RECEIVER, Leg.WAITING);
    }

    /**
     * Who walks to whom, as a player would: food always comes to the giver (a body that has stopped for it anyway);
     * materials go to a body at work, unless the receiver has nothing to do and the giver is busy, then it walks over.
     */
    public static Meet meetFor(String kind, boolean giverIdle, boolean receiverIdle) {
        if (kind.equals("food")) return Meet.AT_GIVER;
        return receiverIdle && !giverIdle ? Meet.AT_GIVER : Meet.AT_RECEIVER;
    }

    @Override public String id() { return id; }
    @Override public String giver() { return giver; }
    @Override public String receiver() { return receiver; }
    @Override public Map<String, Integer> items() { return items; }
    @Override public Meet meet() { return meet; }
    @Override public Cell point() { return point; }
    @Override public Leg leg(Side side) { return legs.get(side); }
    @Override public int suckbacks() { return suckbacks; }
    @Override public Cell landed() { return landed; }
    @Override public boolean ended() { return ended; }
    @Override public String reason() { return reason; }
    @Override public Cell place(Side side) { return places.get(side); }

    @Override
    public void offer(Map<String, Integer> offered) {
        items = Map.copyOf(offered);
    }

    @Override
    public void place(Side side, Cell cell) {
        places.put(side, cell);
    }

    @Override
    public void advance(Side side, Leg leg) {
        if (!ended) legs.put(side, leg);
    }

    @Override
    public void meetAt(Cell cell) {
        point = cell;
    }

    @Override
    public void suckedBack(Cell cell) {
        if (ended) return;
        landed = cell;
        if (++suckbacks >= MAX_SUCKBACKS) {
            end(SUCKED_BACK);
            return;
        }
        legs.put(Side.GIVER, Leg.REPOSITION);
        legs.put(Side.RECEIVER, Leg.REPOSITION);
    }

    /** What the giver reserved for the receiver at its throw, until the hand-off ends; null before and after. */
    public Handoffs.Reservation reservation() { return reservation; }

    public void reservation(Handoffs.Reservation held) {
        reservation = held;
    }

    /** Where the last throw landed. */
    public void landed(Cell cell) {
        landed = cell;
    }

    @Override
    public void end(String why) {
        if (ended) return;
        ended = true;
        reason = Objects.requireNonNull(why, "why");
    }
}
