package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.build.rules.CellData;
import com.vulpine.mcb.core.item.SignText;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.FilteredText;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.phys.BlockHitResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * write op: one side of a sign gets its words, dye and ink, as a player does it from in front of that side: opens the
 * sign, types, then uses the dye and the ink sac on it. Wax goes on last, when the other side is right too, since a
 * waxed sign takes nothing more. The reply always says what is on the sign now; without a text the op only reads it.
 */
final class BodySign {
    private BodySign() {}

    static Map<String, Object> run(ServerPlayer player, JsonObject request) {
        BlockPos pos = BodyBuild.pos(request);
        if (!(player.level().getBlockEntity(pos) instanceof SignBlockEntity sign)) throw new BodyActions.Fail("not_a_sign");
        BodyBuild.checkArenaUse(player, pos);
        BodyBuild.checkPermission(player, pos);
        StrikeSlot.unholdScaffold(player);
        var hit = BodyBuild.nearestHit(player, pos); // out_of_reach / no_line_of_sight
        if (request.has("text")) {
            String why = write(player, pos, sign, request.get("front").getAsBoolean(), CellData.sign(request.getAsJsonObject("text")), hit);
            if (why != null) throw new BodyFill.Partly(why, Map.of("sign", row(says(sign))));
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("pos", List.of(pos.getX(), pos.getY(), pos.getZ()));
        out.put("sign", row(says(sign)));
        return out;
    }

    /** What stopped it short, or null when all this visit can do is done. */
    private static String write(ServerPlayer player, BlockPos pos, SignBlockEntity sign, boolean front, SignText text, BlockHitResult hit) {
        boolean sneaking = player.isShiftKeyDown();
        player.setShiftKeyDown(false); // sneaking, an item in the hand passes the sign by
        try {
            if (!text.has(front, says(sign))) {
                if (sign.isWaxed()) return "waxed";
                var slot = front ? SignTextSlot.FRONT : SignTextSlot.BACK;
                if (sign.getSlotPlayerIsFacing(player) != slot) return "wrong_side";
                var wanted = text.side(front);
                if (!lines(sign.getText(slot)).equals(wanted.lines())) {
                    player.level().getBlockState(pos).useWithoutItem(player.level(), player, hit);
                    if (!player.getUUID().equals(sign.getPlayerWhoMayEdit())) return "cannot_edit"; // somebody else is at it
                    sign.updateSignText(player, slot, wanted.lines().stream().map(FilteredText::passThrough).toList());
                }
                if (!sign.getText(slot).getColor().getName().equals(wanted.color())) use(player, "minecraft:" + wanted.color() + "_dye", hit);
                if (sign.getText(slot).hasGlowingText() != wanted.glow()) use(player, wanted.glow() ? "minecraft:glow_ink_sac" : "minecraft:ink_sac", hit);
                if (!text.has(front, says(sign))) return "sign_refused";
            }
            if (text.waxed() && !sign.isWaxed() && text.has(!front, says(sign))) {
                use(player, "minecraft:honeycomb", hit);
                if (!sign.isWaxed()) return "sign_refused";
            }
            return null;
        } catch (BodyActions.Fail fail) {
            return fail.getMessage();
        } finally { player.setShiftKeyDown(sneaking); }
    }

    private static void use(ServerPlayer player, String item, BlockHitResult hit) {
        BodyFill.hand(player, item, 0); // missing_item
        BodyFill.click(player, hit);
    }

    /** Placing a sign opens it for whoever placed it, and nobody else may write while it is open. */
    static void close(ServerPlayer player, BlockPos pos) {
        if (player.level().getBlockEntity(pos) instanceof SignBlockEntity sign && player.getUUID().equals(sign.getPlayerWhoMayEdit()))
            sign.setAllowedPlayerEditor(null);
    }

    static SignText says(SignBlockEntity sign) {
        return new SignText(side(sign.getText(SignTextSlot.FRONT)), side(sign.getText(SignTextSlot.BACK)), sign.isWaxed());
    }

    private static List<String> lines(net.minecraft.world.level.block.entity.SignText text) {
        return text.getMessages(false).stream().map(Component::getString).toList();
    }

    /** A side nobody has written, dyed or inked is null. */
    private static SignText.Side side(net.minecraft.world.level.block.entity.SignText text) {
        var side = new SignText.Side(lines(text), text.getColor().getName(), text.hasGlowingText());
        return side.equals(new SignText.Side(List.of(), "black", false)) ? null : side;
    }

    /** As {@link CellData#sign} reads it. */
    static Map<String, Object> row(SignText text) {
        var out = new LinkedHashMap<String, Object>();
        for (boolean front : new boolean[] {true, false}) {
            var side = text.side(front);
            if (side != null) out.put(front ? "front" : "back", Map.of("lines", side.lines(), "color", side.color(), "glow", side.glow()));
        }
        out.put("waxed", text.waxed());
        return out;
    }
}
