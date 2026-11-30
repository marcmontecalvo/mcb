package com.vulpine.mcb.core.nav;

/**
 * An entity near the body: feet position and box size. bodyId is the bot id when it is one of
 * our bodies (else null); player is true for people; named for a name-tagged mob.
 */
public record Entity(String uuid, String type, double x, double y, double z, double width, double height,
                     String bodyId, boolean player, boolean named) {
}
