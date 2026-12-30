package com.vulpine.mcb.core.nav;

import java.util.ArrayList;
import java.util.List;

/** A motor that records every order (refused ones too) and cancel; the test decides what it reports back. */
final class ScriptedMotor implements MotorPort {
    final List<Object> orders = new ArrayList<>();
    final List<String> cancels = new ArrayList<>();
    /** Entities hit, in order. */
    final List<String> strikes = new ArrayList<>();
    /** What every hit returns ("" = it landed). */
    String strikeResult = "";
    MotorStatus status = MotorStatus.IDLE;
    /** What the next start returns ("" = accepted); it is cleared after one use. */
    String refusal = "";
    /** The refusal is kept: every later start is refused too. */
    boolean always;

    private String take(Object order) {
        String r = refusal;
        if (!always) refusal = "";
        orders.add(order);
        return r;
    }

    @Override public String startRoute(RouteOrder order) { return take(order); }

    @Override public String startStep(StepOrder order) { return take(order); }

    @Override public String startLeap(LeapOrder order) { return take(order); }

    @Override public String startFlight(FlightOrder order) { return take(order); }

    @Override public String startTide(TideOrder order) { return take(order); }

    @Override public String strike(String uuid) {
        strikes.add(uuid);
        return strikeResult;
    }

    @Override public void cancel(String reason) { cancels.add(reason); }

    @Override public MotorStatus status() { return status; }
}
