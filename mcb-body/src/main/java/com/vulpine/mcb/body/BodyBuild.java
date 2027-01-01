package com.vulpine.mcb.body;

import com.vulpine.mcb.core.item.BoxSlots;
import com.vulpine.mcb.core.tend.Tend;
import com.vulpine.mcb.core.world.Cell;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Placing and using blocks the way a player does: aim, then a real use through the player's game mode
 * (the path a use packet takes). place_block first simulates the block's own getStateForPlacement
 * (Baritone's method) to pick the face, hit point and facing that give the requested state.
 */
final class BodyBuild {
    private BodyBuild() {}

    private static final List<Direction> PLACE_ORDER = List.of(Direction.DOWN, Direction.NORTH, Direction.EAST,
            Direction.SOUTH, Direction.WEST, Direction.UP);

    // ---- place_block
    /** B7: placing is done while sneaking, so a use never opens the neighbour (table, chest, door). */
    static Map<String, Object> place(ServerPlayer player, JsonObject request) {
        boolean sneaking = player.isShiftKeyDown();
        player.setShiftKeyDown(true);
        try { return placeSneaking(player, request); }
        finally { player.setShiftKeyDown(sneaking); }
    }

    /** A5: the packet path's checks (spawn protection, mayInteract, build limits) before acting on a block. */
    static void checkPermission(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        if (pos.getY() > level.getMaxY() || pos.getY() < level.getMinY()) throw new BodyActions.Fail("protected");
        if (level.getServer().isUnderSpawnProtection(level, pos, player) || !level.mayInteract(player, pos))
            throw new BodyActions.Fail("protected");
    }

    /** A registered arena refuses every block change inside it, the body's included: place and break fail with arena_protected. */
    static void checkArena(ServerPlayer player, BlockPos pos) {
        if (com.vulpine.mcb.arena.ArenaGuard.protectedCell(player.level(), pos)) throw new BodyActions.Fail("arena_protected");
    }

    /** A held bucket, flint and steel, bone meal or block item may not be used on or beside an arena either. */
    static void checkArenaUse(ServerPlayer player, BlockPos pos) {
        var stack = player.getItemInHand(InteractionHand.MAIN_HAND);
        if (com.vulpine.mcb.arena.ArenaGuard.restricted(stack)
                && com.vulpine.mcb.arena.ArenaGuard.nearArena(player.level(), pos, com.vulpine.mcb.arena.ArenaGuard.reach(stack)))
            throw new BodyActions.Fail("arena_protected");
    }

    private static Map<String, Object> placeSneaking(ServerPlayer player, JsonObject request) {
        BlockPos pos = pos(request);
        checkArena(player, pos);
        PlacementLogic.ParsedState target;
        try { target = PlacementLogic.parse(request.get("state").getAsString()); }
        catch (IllegalArgumentException e) { throw new BodyActions.Fail("invalid_state"); }
        Identifier blockId = Identifier.tryParse(target.block());
        if (blockId == null || !BuiltInRegistries.BLOCK.containsKey(blockId)) throw new BodyActions.Fail("invalid_state");
        var block = BuiltInRegistries.BLOCK.getValue(blockId);
        // The block's own item (wall_torch -> torch), unless the request names one.
        String item = request.has("item") ? request.get("item").getAsString()
                : BuiltInRegistries.ITEM.getKey(block.asItem()).toString();
        var level = player.level();
        var other = BoxSlots.partnerCell(new Cell(pos.getX(), pos.getY(), pos.getZ()), PlacementLogic.render(target));
        if (other.isPresent())
            target = PlacementLogic.now(target, render(level.getBlockState(new BlockPos(other.get().x(), other.get().y(), other.get().z()))));
        // A double slab is two uses: a slab, then a second one clicked onto its open half (the slab's
        // own canBeReplaced). Only neighbours were ever clicked, so all three double slabs of run
        // 20261118T070135016043Z were state_unreachable.
        boolean doubleSlab = block instanceof SlabBlock && "double".equals(target.properties().get("type"));
        if (doubleSlab && !level.getBlockState(pos).is(block)) placeHalfSlab(player, request, target);
        if (!doubleSlab && !level.getBlockState(pos).canBeReplaced()) throw new BodyActions.Fail("occupied");
        // Grass, flowers, snow layers: replaceable, but their outline stops the eye rays to the
        // faces behind them, so nothing reads as visible (live run 20261102T215645669803Z: every
        // floor cell on grass). A player punches them out first; they break at once.
        var occupant = level.getBlockState(pos);
        if (!occupant.isAir() && occupant.getFluidState().isEmpty()
                && occupant.getDestroySpeed(level, pos) == 0) {
            checkPermission(player, pos);
            player.gameMode.destroyBlock(pos);
        }
        selectItem(player, item); // missing_item / unknown_item before any rotation changes
        var stack = player.getItemInHand(InteractionHand.MAIN_HAND);
        if (!(stack.getItem() instanceof BlockItem blockItem)) throw new BodyActions.Fail("not_placeable");

        float yaw0 = player.getYRot(), pitch0 = player.getXRot();
        boolean anySolid = false;
        int[] stats = new int[2];
        BlockHitResult chosen = null;
        float chosenYaw = 0, chosenPitch = 0;
        boolean chosenSneak = true;
        // A click on the side of a column of scaffolding goes to the top of the column only when not sneaking
        // (ScaffoldingBlockItem.updatePlacementContext).
        boolean[] sneaks = PlacementLogic.sneaks(target);
        Vec3 eye = player.getEyePosition();
        // Blocks to click and the faces to click them on: each neighbour of the cell, on the face toward it.
        var sources = new ArrayList<Source>();
        if (doubleSlab) {
            var half = level.getBlockState(pos);
            if (!half.hasProperty(SlabBlock.TYPE) || half.getValue(SlabBlock.TYPE) == SlabType.DOUBLE)
                throw new BodyActions.Fail("occupied");
            sources.add(new Source(pos, List.of(half.getValue(SlabBlock.TYPE) == SlabType.BOTTOM ? Direction.UP : Direction.DOWN)));
        }
        for (Direction d : doubleSlab ? List.<Direction>of() : PLACE_ORDER) {
            BlockPos neighbour = pos.relative(d);
            var nstate = level.getBlockState(neighbour);
            // Scaffolding has no collision from the side (it is walked through) yet is clicked
            // like any block; ScaffoldingBlockItem then picks the cell (the top of a column). Kelp, cane and
            // hanging vines have none either, and go on by a click on the piece that is there.
            if (nstate.canBeReplaced()
                    || (!clickable(level, neighbour, nstate) && !nstate.is(Blocks.SCAFFOLDING)
                        && !Tend.column(PlacementLogic.render(target), render(nstate)))) continue;
            sources.add(new Source(neighbour, List.of(d.getOpposite())));
        }
        // A click on a block that can be replaced goes into its own cell (BlockPlaceContext), whatever face is
        // clicked: a layer of snow hides the floor under it from every eye, and is itself what a player clicks.
        // Not one of the item's own kind: the item grows that one instead.
        var there = level.getBlockState(pos);
        if (!doubleSlab && !there.is(block) && !there.getShape(level, pos, CollisionContext.of(player)).isEmpty())
            sources.add(new Source(pos, List.of(Direction.values())));
        if (blockItem.getBlock() == Blocks.SCAFFOLDING) {
            // A column of scaffolding is extended by clicking its side (not sneaking): the top face
            // is above the eye of a body standing beside a tall column.
            for (BlockPos c = pos.below(); level.getBlockState(c).is(Blocks.SCAFFOLDING); c = c.below())
                sources.add(new Source(c, List.of(Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST)));
            // A bridge: a body on top of a tower sees only the top face of the block under it, not the
            // side toward the cell. The top of a run of scaffolding beside the cell, clicked not sneaking
            // with the heading toward the cell, puts the block past the run (house-large run
            // 20261120T141244368734Z put up a second tower for want of one block off the first).
            for (Direction d : Direction.Plane.HORIZONTAL) {
                int run = PlacementLogic.scaffoldRun(k -> level.getBlockState(pos.relative(d, k)).is(Blocks.SCAFFOLDING));
                for (int k = 1; k <= run; k++) sources.add(new Source(pos.relative(d, k), List.of(Direction.UP)));
                // From the middle of a tower a body clicks, sneaking, on the block round its own head, and the item goes past the run.
                for (int k = 2; k <= run; k++) sources.add(new Source(pos.relative(d, k), List.of(d.getOpposite())));
            }
        }
        anySolid = !sources.isEmpty();
        // Why each clickable neighbour was rejected, reported when nothing works (state_unreachable).
        var diagnosis = new ArrayList<Map<String, Object>>();
        search:
        for (Source source : sources) {
            int[] own = new int[2];
            var found = hits(player, source.block(), source.faces(), true, own);
            stats[0] += own[0]; stats[1] += own[1];
            var why = new LinkedHashMap<String, Object>();
            why.put("block", List.of(source.block().getX(), source.block().getY(), source.block().getZ()));
            why.put("state", render(level.getBlockState(source.block())));
            why.put("faces", source.faces().stream().map(Direction::getSerializedName).toList());
            why.put("points_in_reach", own[0]);
            why.put("points_visible", own[1]);
            int[] rejected = new int[3]; // cannot_place, no_state, wrong_state
            var wrong = new java.util.TreeSet<String>();
            diagnosis.add(why);
            boolean opens = answers(level, source.block());
            for (BlockHitResult hit : found) {
                Vec3 at = hit.getLocation();
                float pitch = PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z);
                for (float yaw : PlacementLogic.yaws(target)) {
                    aim(player, yaw, pitch);
                    for (boolean sneak : sneaks) {
                        if (!sneak && opens) continue;
                        player.setShiftKeyDown(sneak);
                        var context = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, stack, hit);
                        if (!context.canPlace()) { rejected[0]++; continue; }
                        BlockState candidate = placementState(blockItem, context, pos);
                        if (candidate == null) { rejected[1]++; continue; }
                        if (PlacementLogic.matches(target, PlacementLogic.parse(render(candidate)))) {
                            chosen = hit; chosenYaw = yaw; chosenPitch = pitch; chosenSneak = sneak;
                            break search;
                        }
                        rejected[2]++;
                        if (wrong.size() < 4) wrong.add(render(candidate));
                    }
                }
            }
            why.put("cannot_place", rejected[0]);  // the item refuses the context (cell occupied)
            why.put("no_state", rejected[1]);      // obstructed (an entity, the body), cannot survive, or moved
            why.put("wrong_state", rejected[2]);   // placeable, but not in the requested orientation
            why.put("wrong_states", List.copyOf(wrong));
        }
        player.setShiftKeyDown(chosenSneak);
        if (chosen == null) {
            aim(player, yaw0, pitch0);
            if (!anySolid) throw new BodyActions.Fail("no_support_face");
            if (stats[0] == 0) throw new BodyActions.Fail("out_of_reach");
            if (diagnosis.stream().anyMatch(why -> !Integer.valueOf(0).equals(why.get("no_state"))) && occupied(level, pos))
                throw new BodyActions.Fail("entity_in_way");
            var eyeAt = List.of(eye.x, eye.y, eye.z);
            throw new Unplaceable(Map.of("eye", eyeAt, "body", List.of(player.getX(), player.getY(), player.getZ()),
                    "sources", diagnosis));
        }
        aim(player, chosenYaw, chosenPitch);
        checkPermission(player, chosen.getBlockPos());
        player.gameMode.useItemOn(player, level, player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND, chosen);
        if (player.containerMenu != player.inventoryMenu) player.closeContainer();
        BodySign.close(player, pos);
        String placed = render(level.getBlockState(pos));
        if (!PlacementLogic.stands(target, PlacementLogic.parse(placed))) {
            // The failure event carries the state found in the world.
            throw new PlacedWrong(placed);
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("pos", List.of(pos.getX(), pos.getY(), pos.getZ()));
        out.put("placed", placed);
        out.put("collision_boxes", PolicySensor.collisionBoxes(level, pos));
        out.put("face", chosen.getDirection().getSerializedName());
        out.put("hit", vec(chosen.getLocation()));
        out.put("yaw", chosenYaw);
        out.put("pitch", chosenPitch);
        return out;
    }

    /** A bucket or a block can be used against it: it is in the way, or a sign or redstone dust, which is clicked though nothing bumps into it. */
    static boolean clickable(net.minecraft.world.level.Level level, BlockPos at, BlockState state) {
        return !state.canBeReplaced() && (!state.getCollisionShape(level, at).isEmpty()
                || com.vulpine.mcb.core.reach.ClickRules.ghostHolds(render(state)));
    }

    /** Without the sneak key a click opens it, throws it or eats of it, and nothing is placed. */
    private static boolean answers(net.minecraft.world.level.Level level, BlockPos at) {
        // An ender chest, and a chest under a whole block, have no menu to give and take the click all the same.
        var state = level.getBlockState(at);
        return state.getMenuProvider(level, at) != null || com.vulpine.mcb.core.reach.ClickRules.answers(render(state));
    }

    private record Source(BlockPos block, List<Direction> faces) {}

    /** Somebody or something that no block goes into is in the cell now; it may be gone the next moment. */
    private static boolean occupied(net.minecraft.world.level.Level level, BlockPos pos) {
        return level.getEntities((net.minecraft.world.entity.Entity) null, new net.minecraft.world.phys.AABB(pos))
                .stream().anyMatch(e -> e.blocksBuilding && !e.isRemoved());
    }

    /** The first half of a double slab: bottom if it can go in, else top. */
    private static void placeHalfSlab(ServerPlayer player, JsonObject request, PlacementLogic.ParsedState target) {
        BodyActions.Fail first = null;
        for (String type : List.of("bottom", "top")) {
            var props = new TreeMap<>(target.properties());
            props.put("type", type);
            var half = request.deepCopy();
            var text = new StringBuilder(target.block()).append('[');
            props.forEach((k, v) -> text.append(text.charAt(text.length() - 1) == '[' ? "" : ",").append(k).append('=').append(v));
            half.addProperty("state", text.append(']').toString());
            try { placeSneaking(player, half); return; }
            catch (BodyActions.Fail e) { if (first == null) first = e; }
        }
        throw first;
    }

    private static final java.lang.reflect.Method PLACEMENT_STATE = placementStateMethod();

    private static java.lang.reflect.Method placementStateMethod() {
        try {
            var method = BlockItem.class.getDeclaredMethod("getPlacementState", BlockPlaceContext.class);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /**
     * What the item itself would place for this context: the same call BlockItem.place makes, so standing
     * and wall variants (torches), survival and obstruction checks are the game's own.
     */
    private static BlockState placementState(BlockItem item, BlockPlaceContext context, BlockPos expected) {
        var updated = item.updatePlacementContext(context);
        // Scaffolding may move the placement along a column; only the requested cell counts.
        if (updated == null || !updated.getClickedPos().equals(expected)) return null;
        try {
            return (BlockState) PLACEMENT_STATE.invoke(item, updated);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("placement_state_unavailable", e);
        }
    }

    /** state_unreachable with the search's account of every clickable neighbour. */
    static final class Unplaceable extends BodyActions.Fail {
        final Map<String, Object> diagnosis;
        Unplaceable(Map<String, Object> diagnosis) { super("state_unreachable"); this.diagnosis = diagnosis; }
    }

    /** no_line_of_sight with the block in the way. */
    static final class Occluded extends BodyActions.Fail {
        final BlockPos blocker;
        final String state;
        Occluded(BlockPos blocker, String state) { super("no_line_of_sight"); this.blocker = blocker; this.state = state; }
    }

    /** placed_wrong carries the state the world ended up with. */
    static final class PlacedWrong extends RuntimeException {
        final String placed;
        PlacedWrong(String placed) { super("placed_wrong"); this.placed = placed; }
    }

    // ---- use_block
    static Map<String, Object> use(ServerPlayer player, JsonObject request) {
        BlockPos pos = pos(request);
        var level = player.level();
        var before = level.getBlockState(pos);
        if (request.has("item") && BodyBucket.handles(before, request.get("item").getAsString()))
            return BodyBucket.use(player, pos, request.get("item").getAsString());
        if (before.isAir() && request.has("item") && Tend.FLINT.equals(request.get("item").getAsString())) return strike(player, pos);
        if (before.isAir()) throw new BodyActions.Fail("nothing_to_use");
        if (request.has("item")) selectItem(player, request.get("item").getAsString());
        else StrikeSlot.unholdScaffold(player);
        var hit = nearestHit(player, pos, before.is(Blocks.SNOW) ? List.of(Direction.UP) : List.of(Direction.values()));
        Vec3 eye = player.getEyePosition(), at = hit.getLocation();
        float yaw0 = player.getYRot(), pitch0 = player.getXRot();
        aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
        checkArenaUse(player, pos);
        checkPermission(player, pos);
        var result =player.gameMode.useItemOn(player, level, player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND, hit);
        if (player.containerMenu != player.inventoryMenu) player.closeContainer();
        if (!result.consumesAction()) { aim(player, yaw0, pitch0); throw new BodyActions.Fail("no_effect"); }
        var out = new LinkedHashMap<String, Object>();
        out.put("pos", List.of(pos.getX(), pos.getY(), pos.getZ()));
        out.put("before", render(before));
        out.put("after", render(level.getBlockState(pos)));
        out.put("collision_boxes", PolicySensor.collisionBoxes(level, pos));
        return out;
    }

    /** Flint and steel on what stands beside an open cell, so that the fire, and the portal it makes, is in the cell. */
    private static Map<String, Object> strike(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        selectItem(player, Tend.FLINT);
        checkArenaUse(player, pos);
        checkPermission(player, pos);
        Vec3 eye = player.getEyePosition();
        int[] stats = new int[2];
        boolean any = false;
        for (Direction d : PLACE_ORDER) {
            BlockPos n = pos.relative(d);
            var state = level.getBlockState(n);
            if (state.canBeReplaced() || state.getCollisionShape(level, n).isEmpty()) continue;
            any = true;
            for (var hit : hits(player, n, List.of(d.getOpposite()), true, stats)) {
                Vec3 at = hit.getLocation();
                aim(player, (float) Math.toDegrees(Math.atan2(-(at.x - eye.x), at.z - eye.z)),
                        PlacementLogic.pitchTo(at.x - eye.x, at.y - eye.y, at.z - eye.z));
                // Sneaking, so that a chest or a door beside the cell is not opened instead.
                boolean sneaking = player.isShiftKeyDown();
                player.setShiftKeyDown(true);
                try {
                    player.gameMode.useItemOn(player, level, player.getItemInHand(InteractionHand.MAIN_HAND), InteractionHand.MAIN_HAND, hit);
                } finally {
                    player.setShiftKeyDown(sneaking);
                }
                var after = level.getBlockState(pos);
                if (after.isAir()) throw new BodyActions.Fail("no_effect");
                var out = new LinkedHashMap<String, Object>();
                out.put("pos", List.of(pos.getX(), pos.getY(), pos.getZ()));
                out.put("before", "minecraft:air");
                out.put("after", render(after));
                out.put("collision_boxes", PolicySensor.collisionBoxes(level, pos));
                return out;
            }
        }
        throw new BodyActions.Fail(!any ? "no_support_face" : stats[0] == 0 ? "out_of_reach" : "no_line_of_sight");
    }

    // ---- shared helpers
    /** The closest visible, reachable point on the block (any face), as the real ray result. */
    static BlockHitResult nearestHit(ServerPlayer player, BlockPos pos) {
        return nearestHit(player, pos, List.of(Direction.values()));
    }

    private static BlockHitResult nearestHit(ServerPlayer player, BlockPos pos, List<Direction> faces) {
        int[] stats = new int[2];
        var all = hits(player, pos, faces, faces.size() == 1, stats);
        if (all.isEmpty()) {
            if (stats[0] == 0) throw new BodyActions.Fail("out_of_reach");
            // What the eye-to-centre ray meets first: vines, leaves and grass have an outline and
            // occlude a trunk (run 20261110T003408754165Z: all 24 refused tree breaks). The caller
            // may break it and try again instead of guessing.
            var eye0 = player.getEyePosition();
            var first = player.level().clip(new ClipContext(eye0, Vec3.atCenterOf(pos), ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (first.getType() == HitResult.Type.BLOCK && !first.getBlockPos().equals(pos))
                throw new Occluded(first.getBlockPos(), render(player.level().getBlockState(first.getBlockPos())));
            throw new BodyActions.Fail("no_line_of_sight");
        }
        Vec3 eye = player.getEyePosition();
        return all.stream().min(Comparator.comparingDouble(h -> h.getLocation().distanceToSqr(eye))).orElseThrow();
    }

    /**
     * Real ray hits on the given faces of a block: points on the face (centre and quarter points) within
     * reach whose eye ray first meets that block. stats[0] counts points in reach, stats[1] visible ones.
     */
    static List<BlockHitResult> hits(ServerPlayer player, BlockPos block, List<Direction> faces, boolean exactFace, int[] stats) {
        var level = player.level();
        Vec3 eye = player.getEyePosition();
        double reach = player.blockInteractionRange();
        var out = new ArrayList<BlockHitResult>();
        var shape = level.getBlockState(block).getShape(level, block, CollisionContext.of(player));
        double[][] offsets = PlacementLogic.offsets(net.minecraft.world.level.block.Block.isShapeFullBlock(shape));
        for (Direction face : faces) {
            // The face of the block's own outline, not of a full cube: a chest top is at 0.875, so
            // points on the cube plane lay in the air above it and no ray ever met the chest (run
            // 20261116T220215760808Z: 19 points in reach, 0 visible). Full cubes are unchanged.
            Direction.Axis axis = face.getAxis();
            double plane = shape.isEmpty() ? 0.5
                    : PlacementLogic.facePlane(face.getAxisDirection() == Direction.AxisDirection.POSITIVE,
                        shape.min(axis), shape.max(axis));
            for (double[] offset : offsets) {
                double[] v = PlacementLogic.facePoint(face.getSerializedName(), offset[0], offset[1]);
                v[axis.ordinal()] = plane;
                Vec3 point = Vec3.atCenterOf(block).add(v[0], v[1], v[2]);
                if (eye.distanceTo(point) > reach) continue;
                stats[0]++;
                Vec3 beyond = point.add(point.subtract(eye).normalize().scale(0.05));
                var hit = level.clip(new ClipContext(eye, beyond, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
                if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(block)) continue;
                // a click from inside of a block of scaffolding counts as one on the side behind the player, and goes out in front
                if (exactFace && hit.getDirection() != (hit.isInside() ? face.getOpposite() : face)) continue;
                if (eye.distanceTo(hit.getLocation()) > reach) continue;
                stats[1]++;
                out.add(hit);
            }
        }
        return out;
    }

    static void aim(ServerPlayer player, float yaw, float pitch) {
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.setYHeadRot(yaw);
    }

    /** Hold the item (moving it into the hotbar like equip does). */
    static void selectItem(ServerPlayer player, String item) {
        var json = new JsonObject();
        json.addProperty("item", item);
        BodyActions.equip(player, json);
    }

    /**
     * Hold the stack in inventory slot {@code slot} (0-35): where it is on the hotbar, else swapped up into the
     * first empty hotbar slot as selectItem does. For items that share an id and differ by contents (potions).
     */
    static void selectSlot(ServerPlayer player, int slot) {
        var inventory = player.getInventory();
        var wanted = inventory.getItem(slot);
        if (wanted.isEmpty()) throw new BodyActions.Fail("missing_item");
        int hotbar = BodyActions.toHotbar(player, slot, -1);
        if (inventory.getItem(hotbar) != wanted && !ItemStack.matches(inventory.getItem(hotbar), wanted))
            throw new BodyActions.Fail("swap_failed");
        inventory.setSelectedSlot(hotbar);
    }

    static String render(BlockState state) {
        var props = new TreeMap<String, String>();
        for (Property<?> property : state.getProperties()) props.put(property.getName(), valueName(state, property));
        return PlacementLogic.render(new PlacementLogic.ParsedState(
                BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), props));
    }

    private static <T extends Comparable<T>> String valueName(BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    static BlockPos pos(JsonObject request) {
        var a = request.getAsJsonArray("pos");
        if (a == null || a.size() != 3) throw new BodyActions.Fail("invalid_pos");
        return new BlockPos(a.get(0).getAsInt(), a.get(1).getAsInt(), a.get(2).getAsInt());
    }

    static List<Double> vec(Vec3 v) { return List.of(v.x, v.y, v.z); }
}
