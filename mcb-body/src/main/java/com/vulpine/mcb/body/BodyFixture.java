package com.vulpine.mcb.body;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.ItemKey;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.decoration.painting.Painting;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecartContainer;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * furnish op: an item frame, painting, armor stand or minecart goes up where it is asked for, when it is not there yet,
 * and gets what belongs in it or on it, as a player does it: the item is used on the block behind, the next one on the
 * frame, stand or cart itself. What cannot go in does not keep the rest from it: the reply always says what is there now.
 * Which picture a painting shows is the game's choice among those that fit; a creative body hangs the very one, if it fits.
 */
final class BodyFixture {
    /** How far a survival player reaches what is no block. */
    private static final double REACH = 3;
    private static final int TURNS = 8;
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private BodyFixture() {}

    static Map<String, Object> run(ServerPlayer player, JsonObject request) {
        Fixture want = read(request.getAsJsonObject("fixture"));
        Cell c = want.cell();
        BlockPos pos = new BlockPos(c.x(), c.y(), c.z());
        BodyBuild.checkArenaUse(player, pos);
        BodyBuild.checkPermission(player, pos);
        StrikeSlot.unholdScaffold(player);
        boolean sneaking = player.isShiftKeyDown();
        player.setShiftKeyDown(false); // sneaking, a cart does not open
        try {
            Entity there = find(player.level(), want);
            List<BlockPos> opened = there == null ? open(player, want, pos) : List.of();
            try {
                var hit = hit(player, want, pos); // out_of_reach / no_line_of_sight
                if (there == null && player.isCreative() && want.variant() != null) there = putUp(player, want, exact(want), hit);
                if (there == null) there = putUp(player, want, want.type(), hit);
            } finally { opened.forEach(lid -> turn(player, lid)); }
            String why = there == null ? "no_room" : dress(player, there, want);
            var now = there == null || !there.isAlive() ? null : row(seen(there, c, true));
            if (why != null) throw now == null ? new BodyActions.Fail(why) : new BodyFill.Partly(why, Map.of("fixture", now));
            var out = new LinkedHashMap<String, Object>();
            out.put("pos", List.of(c.x(), c.y(), c.z()));
            out.put("fixture", now);
            return out;
        } finally { player.setShiftKeyDown(sneaking); }
    }

    // ---- putting it up

    /** How far an armor stand keeps from the sides of its cell. */
    private static final double BESIDE_STAND = 0.25;

    /** The point to click: on the side of the block behind the cell it is put up in, close enough to reach the thing too. */
    private static BlockHitResult hit(ServerPlayer player, Fixture want, BlockPos pos) {
        Cell at = want.mount(opensToFloor(player, pos, player.level().getBlockState(pos)));
        Direction side = Direction.byName(want.side());
        BlockPos behind = new BlockPos(at.x(), at.y(), at.z()).relative(side.getOpposite());
        if (player.level().getBlockState(behind).isAir()) throw new BodyActions.Fail("no_support_face");
        int[] stats = new int[2];
        var eye = player.getEyePosition();
        var hits = BodyBuild.hits(player, behind, List.of(side), true, stats);
        var near = hits.stream().filter(h -> h.getLocation().distanceTo(eye) <= REACH)
                .min(java.util.Comparator.comparingDouble(h -> h.getLocation().distanceToSqr(eye)));
        return near.orElseThrow(() -> new BodyActions.Fail(hits.isEmpty() && stats[0] > 0 ? "no_line_of_sight" : "out_of_reach"));
    }

    /**
     * The trapdoors a stand would come to stand on, or has no room for under them, are opened by hand for as long as it takes: shut again, they lie
     * across it, as they do in the drawing. On a shut one it stood a block too high and was not found where it belongs (live tower, January 1).
     */
    private static List<BlockPos> open(ServerPlayer player, Fixture want, BlockPos pos) {
        if (!want.type().equals(Fixture.STAND)) return List.of();
        var opened = new ArrayList<BlockPos>();
        // over a plate at the foot of its cell it is put down a cell higher, and falls onto that
        boolean plate = !opensToFloor(player, pos, player.level().getBlockState(pos));
        for (BlockPos lid : plate ? List.of(pos.above(2), pos.above(), pos) : List.of(pos.above(), pos)) {
            var state = player.level().getBlockState(lid);
            boolean shut = state.getBlock() instanceof TrapDoorBlock && !state.getValue(TrapDoorBlock.OPEN);
            // one at the foot of its own cell it stands on
            if (shut && (!lid.equals(pos) || state.getValue(TrapDoorBlock.HALF) == Half.TOP) && turn(player, lid)) opened.add(lid);
        }
        return opened;
    }

    /** A click on the trapdoor, from where the player is; false when it does not get to it or that one opens to no hand. */
    private static boolean turn(ServerPlayer player, BlockPos lid) {
        var was = player.level().getBlockState(lid);
        var eye = player.getEyePosition();
        var hit = BodyBuild.hits(player, lid, List.of(Direction.values()), true, new int[2]).stream()
                .min(java.util.Comparator.comparingDouble(h -> h.getLocation().distanceToSqr(eye))).orElse(null);
        if (hit == null) return false;
        var at = hit.getLocation();
        BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
        player.gameMode.useItemOn(player, player.level(), player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND, hit);
        return player.level().getBlockState(lid) != was;
    }

    /** As ReachWorld.opensToFloor has it. */
    static boolean opensToFloor(ServerPlayer player, BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        return state.getShape(player.level(), pos).toAabbs().stream()
                .allMatch(b -> b.maxX <= BESIDE_STAND || b.minX >= 1 - BESIDE_STAND || b.maxZ <= BESIDE_STAND || b.minZ >= 1 - BESIDE_STAND);
    }

    /** The thing just put up; null when the game refused it: no room, or somebody stands in the way. */
    private static Entity putUp(ServerPlayer player, Fixture want, String item, BlockHitResult hit) {
        try {
            BodyFill.hand(player, item, 0); // missing_item
        } catch (IllegalArgumentException unknown) { return null; } // a picture this game does not have
        var eye = player.getEyePosition();
        var at = hit.getLocation();
        // a stand looks back at whoever puts it down
        float yaw = want.type().equals(Fixture.STAND) ? want.yaw() - 180f
                : (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z));
        BodyBuild.aim(player, yaw, PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
        player.setShiftKeyDown(true); // else the barrel or the chest it goes on opens
        try {
            player.gameMode.useItemOn(player, player.level(), player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND, hit);
        } finally { player.setShiftKeyDown(false); }
        return find(player.level(), want);
    }

    /** The creative menu has a painting of every picture; one that has no room here is not put up. */
    private static String exact(Fixture want) {
        var data = new JsonObject();
        data.addProperty("minecraft:painting/variant", want.variant());
        return want.type() + data;
    }

    // ---- what goes in it or on it

    /** The first reason something is still lacking, or null. */
    private static String dress(ServerPlayer player, Entity there, Fixture want) {
        String why = null;
        try {
            if (there instanceof ItemFrame frame && want.item() != null) why = frame(player, frame, want);
            if (there instanceof ArmorStand stand) why = armor(player, stand, want);
            if (there instanceof AbstractMinecartContainer cart && !want.slots().isEmpty()) why = load(player, cart, want);
        } catch (BodyActions.Fail fail) { return fail.getMessage(); }
        return why;
    }

    private static String frame(ServerPlayer player, ItemFrame frame, Fixture want) {
        if (!serves(player, frame.getItem(), want.item())) {
            if (!frame.getItem().isEmpty()) player.attack(frame); // out comes what does not belong there
            if (!frame.getItem().isEmpty()) return "slot_taken";
            BodyFill.hand(player, want.item(), 0);
            use(player, frame);
            if (!serves(player, frame.getItem(), want.item())) return "slot_refused";
        }
        for (int i = 0; i < TURNS && frame.getRotation() != want.turns(); i++) use(player, frame);
        return frame.getRotation() == want.turns() ? null : "no_effect";
    }

    private static String armor(ServerPlayer player, ArmorStand stand, Fixture want) {
        String why = null;
        for (var slot : ARMOR) {
            String key = want.worn().get(slot.getName());
            if (key == null || serves(player, stand.getItemBySlot(slot), key)) continue;
            String no = null;
            try {
                BodyFill.hand(player, key, 0);
                use(player, stand);
                if (!serves(player, stand.getItemBySlot(slot), key)) no = "slot_refused";
            } catch (BodyActions.Fail fail) { no = fail.getMessage(); }
            if (why == null) why = no;
        }
        return why;
    }

    private static String load(ServerPlayer player, AbstractMinecartContainer cart, Fixture want) {
        use(player, cart);
        var menu = player.containerMenu;
        if (menu == player.inventoryMenu) return "cannot_open";
        try {
            String why = null;
            for (var s : want.slots()) {
                int at = -1;
                for (int i = 0; i < menu.slots.size() && at < 0; i++) {
                    if (menu.getSlot(i).container == cart && menu.getSlot(i).getContainerSlot() == s.slot()) at = i;
                }
                String no = at < 0 ? "not_a_container" : BodyFill.fill(player, menu, at, s);
                if (why == null) why = no;
            }
            return why;
        } finally { player.closeContainer(); }
    }

    private static void use(ServerPlayer player, Entity entity) {
        var eye = player.getEyePosition();
        var box = entity.getBoundingBox();
        if (box.distanceToSqr(eye) > REACH * REACH) throw new BodyActions.Fail("out_of_reach");
        var at = box.getCenter();
        BodyBuild.aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
        player.interactOn(entity, InteractionHand.MAIN_HAND, at.subtract(entity.position()));
    }

    private static boolean serves(ServerPlayer player, net.minecraft.world.item.ItemStack stack, String key) {
        return !stack.isEmpty() && ItemKey.serves(ItemKeys.key(stack, player.registryAccess()), key);
    }

    // ---- what is there

    private static Entity find(ServerLevel level, Fixture want) {
        for (Entity e : in(level, want.cell())) {
            if (type(e).equals(want.type()) && (want.facing() == null || ((HangingEntity) e).getDirection().getSerializedName().equals(want.facing()))) return e;
        }
        return null;
    }

    /** What hangs, stands or rides in the cell, a cart without its load. Null when the cell is not loaded. */
    static List<Fixture> in(ServerLevel level, Cell c, boolean loaded) {
        return loaded ? in(level, c).stream().map(e -> seen(e, c, false)).toList() : null;
    }

    private static List<Entity> in(ServerLevel level, Cell c) {
        var cell = new AABB(c.x(), c.y(), c.z(), c.x() + 1, c.y() + 1, c.z() + 1);
        return level.getEntitiesOfClass(Entity.class, cell.expandTowards(0, 1, 0), e -> e.isAlive() && isIn(e, c, cell));
    }

    private static boolean isIn(Entity e, Cell c, AABB cell) {
        if (e instanceof Painting) return e.getBoundingBox().deflate(0.02).intersects(cell); // every cell it covers
        if (e instanceof ItemFrame frame) return frame.getPos().equals(new BlockPos(c.x(), c.y(), c.z()));
        if (!(e instanceof ArmorStand) && !(e instanceof AbstractMinecart)) return false;
        var feet = e.blockPosition();
        // one just put down on a slab or a plate is still on its way there
        boolean falling = e instanceof ArmorStand && !e.onGround();
        return feet.getX() == c.x() && feet.getZ() == c.z() && (feet.getY() == c.y() || falling && feet.getY() == c.y() + 1);
    }

    private static String type(Entity e) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
    }

    private static Fixture seen(Entity e, Cell c, boolean inside) {
        String facing = e instanceof HangingEntity hanging ? hanging.getDirection().getSerializedName() : null, item = null, variant = null;
        int turns = 0, yaw = 0;
        Map<String, String> worn = new TreeMap<>();
        List<SlotItem> slots = new ArrayList<>();
        var names = e.registryAccess();
        if (e instanceof ItemFrame frame && !frame.getItem().isEmpty()) {
            item = ItemKeys.key(frame.getItem(), names);
            turns = frame.getRotation();
        }
        if (e instanceof Painting painting) variant = painting.getVariant().unwrapKey().map(k -> k.identifier().toString()).orElse("");
        if (e instanceof ArmorStand stand) {
            yaw = Math.round(stand.getYRot() / 45f) * 45;
            for (var slot : ARMOR) if (!stand.getItemBySlot(slot).isEmpty()) worn.put(slot.getName(), ItemKeys.key(stand.getItemBySlot(slot), names));
        }
        if (inside && e instanceof AbstractMinecartContainer cart) {
            for (int i = 0; i < cart.getContainerSize(); i++) {
                var s = cart.getItem(i);
                if (!s.isEmpty()) slots.add(new SlotItem(i, ItemKeys.key(s, names), s.getCount()));
            }
        }
        return new Fixture(type(e), c, facing, item, turns, variant, yaw, worn, slots);
    }

    // ---- as a request and a reply carry it

    static Map<String, Object> row(Fixture f) {
        var out = new LinkedHashMap<String, Object>();
        out.put("type", f.type());
        out.put("cell", List.of(f.cell().x(), f.cell().y(), f.cell().z()));
        if (f.facing() != null) out.put("facing", f.facing());
        if (f.item() != null) out.put("item", f.item());
        if (f.turns() != 0) out.put("turns", f.turns());
        if (f.variant() != null) out.put("variant", f.variant());
        if (f.type().equals(Fixture.STAND)) out.put("yaw", f.yaw());
        if (!f.worn().isEmpty()) out.put("worn", f.worn());
        if (!f.slots().isEmpty()) out.put("slots", f.slots().stream().map(s -> Map.of("slot", s.slot(), "item", s.key(), "count", s.count())).toList());
        return out;
    }

    static Fixture read(JsonObject row) {
        JsonArray at = row.getAsJsonArray("cell");
        Map<String, String> worn = new TreeMap<>();
        if (row.has("worn")) row.getAsJsonObject("worn").entrySet().forEach(e -> worn.put(e.getKey(), e.getValue().getAsString()));
        return new Fixture(row.get("type").getAsString(), new Cell(at.get(0).getAsInt(), at.get(1).getAsInt(), at.get(2).getAsInt()),
                text(row, "facing"), text(row, "item"), row.has("turns") ? row.get("turns").getAsInt() : 0, text(row, "variant"),
                row.has("yaw") ? row.get("yaw").getAsInt() : 0, worn, BodyFill.slots(row));
    }

    private static String text(JsonObject row, String name) {
        return row.has(name) ? row.get(name).getAsString() : null;
    }
}
