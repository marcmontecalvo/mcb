package com.vulpine.mcb.core.arena.kit;

/** One reason a kit or give list is refused: a short code (the give-list codes) and a human message. */
public record Issue(String code, String message) {}
