package com.vulpine.mcb.body;

/** What the request tests share: a malformed field is refused by name. */
final class BadRequest {
    private BadRequest() {}

    static void expect(Runnable call, String field) {
        try { call.run(); }
        catch (IllegalArgumentException e) {
            if (!("bad_request: " + field).equals(e.getMessage())) throw new AssertionError("expected bad " + field + ", got " + e.getMessage());
            return;
        }
        throw new AssertionError("accepted a bad " + field);
    }
}
