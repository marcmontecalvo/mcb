package com.vulpine.mcb.core.gather;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * The pieces of a raw want that bodies hold: the one place that says who works what, and tells the log. A raw want
 * is the whole team's: each body is given a piece as it comes free, from a deposit nobody works, from the blocks
 * anywhere, or the search for more, and the want stops when the team holds the count.
 */
final class WorkPool {
    /**
     * A deposit's side, blocks dug anywhere, the search for a deposit, or part of what another body's crafts take: the
     * last is for a body there is nothing else for.
     */
    enum Kind { DEPOSIT, BULK, FIND, HELP }

    /** What a body works: the want, the kind, and the deposit (none for the others). */
    record Piece(String want, Kind kind, String deposit) {}

    private final GatherJob job;
    private final Map<String, Piece> held = new HashMap<>();
    /** The bodies that said there was nothing to take, until they are given a piece. */
    private final Set<String> idle = new HashSet<>();
    private final Set<String> finished = new HashSet<>();

    /** How much of its item each helper has still to bring. */
    private final Map<String, Integer> quotas = new HashMap<>();

    WorkPool(GatherJob job) { this.job = job; }

    /** The body is to bring this much of the item for the others. */
    void help(String body, String item, int count) {
        quotas.put(body, count);
        given(body, new Piece(item, Kind.HELP, null), count);
    }

    /** What this body is asked to gather for others; empty for one with work of its own. */
    Map<String, Integer> quotaOf(String body) { return helps(body) ? Map.of(held.get(body).want(), quotas.get(body)) : Map.of(); }

    boolean helps(String body) { return quotas.containsKey(body); }

    /** How much of the item helpers have still to bring. */
    int outstanding(String item) {
        return quotas.entrySet().stream().filter(q -> held.get(q.getKey()).want().equals(item)).mapToInt(Map.Entry::getValue).sum();
    }

    void helped(String body, Map<String, Integer> sent) {
        if (helps(body)) quotas.merge(body, sent.getOrDefault(held.get(body).want(), 0), (left, n) -> Math.max(0, left - n));
    }

    /** Whether the body has said that there is nothing for it to take. */
    boolean idles(String body) { return idle.contains(body); }

    /** The body's help is done, or no longer asked for. */
    void endHelp(String body) {
        if (quotas.remove(body) != null) held.remove(body);
    }

    void endHelp() { java.util.Set.copyOf(quotas.keySet()).forEach(this::endHelp); }

    /** The body takes the piece, told once while it is the same. */
    void given(String body, Piece piece, int count) {
        idle.remove(body);
        if (piece.equals(held.put(body, piece))) return;
        var data = new LinkedHashMap<String, Object>();
        data.put("body", body);
        data.put("want", piece.want());
        data.put("kind", piece.kind().name().toLowerCase(java.util.Locale.ROOT));
        data.put("count", count);
        data.put("deposit", piece.deposit());
        job.context.hub().emit(job.id(), "job_piece", data);
    }

    /**
     * What the body's plan is sized to for the want of which the team is short of {@code shortage}: a deposit's side
     * is its expected yield, blocks anywhere are an equal part of the shortage among the bodies on them (every body
     * of the job, until it has a piece), and the search is what no known deposit covers.
     */
    int size(String body, String want, int shortage) {
        var piece = held.get(body);
        var deposit = seat(body, want);
        if (deposit != null) {
            int side = (int) Math.ceil(deposit.remaining() / deposit.seats().size());
            return finishing(body, want) ? side : Math.min(shortage, side);
        }
        long bulk = held.entrySet().stream().filter(e -> !e.getKey().equals(body) && e.getValue().want().equals(want)
            && e.getValue().kind() == Kind.BULK).count();
        boolean bodyBulk = piece != null && piece.want().equals(want) && piece.kind() != Kind.DEPOSIT;
        long sharing = bodyBulk ? bulk + 1 : Math.max(1, job.bodies());
        return (int) Math.ceil(shortage / (double) Math.max(1, sharing));
    }

    /** The deposit the body works as its piece of the want, if it is seated there still. */
    private Deposit seat(String body, String want) {
        var piece = held.get(body);
        if (piece == null || !piece.want().equals(want) || piece.kind() != Kind.DEPOSIT) return null;
        return job.deposits.deposits().stream().filter(d -> d.id().equals(piece.deposit()) && d.seats().containsKey(body))
            .findFirst().orElse(null);
    }

    /**
     * The body has begun the deposit it works for the want and the request has deposits finished: its piece is the
     * rest of its side, whatever the team is short of (none, once the count is held). A body that has not broken a
     * block of it yet is not finishing anything.
     */
    boolean finishing(String body, String want) {
        var deposit = job.request.finishDeposits() ? seat(body, want) : null;
        return deposit != null && deposit.started(body);
    }

    /** The body is finishing the deposit of whatever want its piece is of. */
    boolean finishing(String body) {
        var piece = held.get(body);
        return piece != null && finishing(body, piece.want());
    }

    /** The body's piece is done with; a search stays until the body is given another, and help until it is brought. */
    void release(String body) {
        var piece = held.get(body);
        if (piece != null && piece.kind() != Kind.FIND && piece.kind() != Kind.HELP) held.remove(body);
    }

    void left(String body) {
        quotas.remove(body);
        held.remove(body);
        idle.remove(body);
    }

    /**
     * The body found nothing to take. While another body holds a piece it says so, once until it is given one: the
     * log's standstill check excuses its standing on this word.
     */
    void idle(String body) {
        if (held.keySet().stream().noneMatch(other -> !other.equals(body))) return;
        shareDone(body);
    }

    /**
     * The body is done with all it was given while the job goes on, so another is still at work (a tree it began
     * comes down whole, say): it says so once until it is given work again.
     */
    void done(String body) { shareDone(body); }

    /** The body was given work again: the next time it stands idle is said anew. */
    void working(String body) { idle.remove(body); }

    private void shareDone(String body) {
        if (idle.add(body)) job.context.hub().emit(job.id(), "job_wait", Map.of("body", body, "reason", GatherJob.SHARE_DONE));
    }

    /** Says of each deposit once that nothing of it is left. */
    void deposits() {
        for (var deposit : job.deposits.deposits()) {
            if (deposit.broken() > 0 && deposit.finished() && finished.add(deposit.id())) {
                job.context.hub().emit(job.id(), "job_deposit_done", Map.of("deposit", deposit.id()));
            }
        }
    }
}
