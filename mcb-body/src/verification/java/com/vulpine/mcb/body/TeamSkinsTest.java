package com.vulpine.mcb.body;

import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import com.google.common.collect.ImmutableMultimap;
import com.vulpine.mcb.arena.TeamSkins;
import com.vulpine.mcb.core.arena.plan.PlanLimits;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashSet;
import java.util.UUID;

/** The skins of the eight teams: signed, and put on a profile without touching who it is. */
public final class TeamSkinsTest {
    public static void main(String[] args) {
        var looks = new HashSet<Property>();
        for (String team : PlanLimits.TEAM_NAMES) {
            Property skin = TeamSkins.of(team);
            check(skin != null && skin.hasSignature(), team + " has a signed skin: the client shows no other");
            String said = new String(Base64.getDecoder().decode(skin.value()), StandardCharsets.UTF_8);
            check(said.contains("http://textures.minecraft.net/texture/"), team + " is on the host the client allows");
            check(!said.contains("slim"), team + " is drawn for wide arms");
            check(looks.add(skin), team + " looks like no other team");
        }
        check(TeamSkins.of("alpha") == null, "a team without a skin has none");

        var id = UUID.randomUUID();
        var own = new Property("textures", "own", "signed");
        var other = new Property("other", "kept");
        var before = new GameProfile(id, "MCBot", new PropertyMap(ImmutableMultimap.of("textures", own, "other", other)));
        GameProfile after = TeamSkins.dressed(before, "red");
        check(after.id().equals(id) && after.name().equals("MCBot"), "still the same player");
        check(after.properties().get("textures").size() == 1
            && after.properties().get("textures").contains(TeamSkins.of("red")), "the team's skin takes the place of its own");
        check(after.properties().get("other").contains(other), "the rest of the profile stays");
        check(before.properties().get("textures").contains(own), "the old profile is as it was, to be put back");
        check(TeamSkins.dressed(before, "alpha") == before, "no skin, no change");
        System.out.println("TeamSkinsTest ok");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}