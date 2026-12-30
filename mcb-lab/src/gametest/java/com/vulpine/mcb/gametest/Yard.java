package com.vulpine.mcb.gametest;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import com.vulpine.mcb.core.build.rules.Template;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.GamePack;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.redstone.purpose.Proof;
import com.vulpine.mcb.core.world.BlockState;
import com.vulpine.mcb.core.world.Cell;
import com.vulpine.mcb.core.world.Drop;
import com.vulpine.mcb.core.world.DropView;
import com.vulpine.mcb.core.world.Entity;
import com.vulpine.mcb.core.world.EntityView;
import com.vulpine.mcb.core.world.WorldView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;

/** The piece of world one GameTest has, seen as mcb-core sees a world. Cells count from the corner of the test's structure. */
final class Yard implements WorldView, DropView {
    private final GameTestHelper game;
    /** Who stands near a spawner; null while nobody was asked to. */
    private ServerPlayer near;
    /** Who walks or rides there. */
    final EntityView riders = new EntityView() {
        @Override
        public List<Entity> near(double x, double y, double z, double radius) {
            List<Entity> out = new ArrayList<>();
            for (LivingEntity e : game.getLevel().getEntitiesOfClass(LivingEntity.class, AABB.ofSize(game.absoluteVec(new net.minecraft.world.phys.Vec3(x, y, z)), 2 * radius, 2 * radius, 2 * radius), LivingEntity::isAlive)) {
                var at = game.relativeVec(e.position());
                out.add(new Entity(e.getStringUUID(), type(e), at.x, at.y, at.z, e.getBbWidth(), e.getBbHeight(), null, e instanceof Player, false, e.isBaby() ? Set.of(Entity.BABY) : Set.of()));
            }
            return out;
        }

        @Override
        public List<Fixture> fixtures(Cell c) {
            return carts(c).stream().map(cart -> new Fixture(type(cart), c, null, null, 0, null, 0, Map.of(), List.of())).toList();
        }
    };

    Yard(GameTestHelper game) {
        this.game = game;
    }

    static BlockPos pos(Cell c) {
        return new BlockPos(c.x(), c.y(), c.z());
    }

    @Override
    public String state(Cell c) {
        var state = game.getBlockState(pos(c));
        String properties = state.getProperties().stream().map(p -> p.getName() + "=" + value(state, p)).sorted().collect(Collectors.joining(","));
        String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
        return BlockState.canonical(properties.isEmpty() ? name : name + "[" + properties + "]");
    }

    private static <T extends Comparable<T>> String value(net.minecraft.world.level.block.state.BlockState state, Property<T> property) {
        return property.getName(state.getValue(property));
    }

    @Override
    public List<Drop> near(double x, double y, double z, double radius) {
        var middle = game.absoluteVec(new net.minecraft.world.phys.Vec3(x, y, z));
        List<Drop> out = new ArrayList<>();
        for (ItemEntity item : game.getLevel().getEntitiesOfClass(ItemEntity.class, AABB.ofSize(middle, 2 * radius, 2 * radius, 2 * radius))) {
            var at = game.relativeVec(item.position());
            if (item.position().distanceTo(middle) <= radius) {
                out.add(new Drop(item.getStringUUID(), BuiltInRegistries.ITEM.getKey(item.getItem().getItem()).toString(), item.getItem().getCount(), at.x, at.y, at.z));
            }
        }
        return out;
    }

    /** Puts one block down as a player's click does: it takes its shape from what is round it, and they hear of it. */
    void put(Cell c, String state) {
        try {
            var parsed = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, state, false).blockState();
            // the halves of a door go down in one click: the first must not look for the second yet
            boolean half = parsed.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF);
            // and those of a bed too, but a bed that hears of no other half yet would be gone
            if (parsed.hasProperty(BlockStateProperties.BED_PART)) {
                game.getLevel().setBlock(game.absolutePos(pos(c)), parsed, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                return;
            }
            game.setBlock(pos(c), half ? parsed : Block.updateFromNeighbourShapes(parsed, game.getLevel(), game.absolutePos(pos(c))));
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalArgumentException(state, e);
        }
    }

    /** What stands in a box round the test, for the message of a test that fails: one row of blocks a line, air left out. */
    String drawn(Cell low, Cell high) {
        StringBuilder out = new StringBuilder();
        for (int y = high.y(); y >= low.y(); y--) for (int z = low.z(); z <= high.z(); z++) for (int x = low.x(); x <= high.x(); x++) {
            String state = state(new Cell(x, y, z));
            if (!BlockState.isAir(state)) out.append('\n').append(x).append(',').append(y).append(',').append(z).append(' ').append(state);
        }
        return out.toString();
    }

    private static String type(net.minecraft.world.entity.Entity e) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).toString();
    }

    List<AbstractMinecart> carts(Cell c) {
        BlockPos at = game.absolutePos(pos(c));
        return game.getLevel().getEntitiesOfClass(AbstractMinecart.class, new AABB(at).inflate(.5), cart -> cart.isAlive() && cart.blockPosition().equals(at));
    }

    /** The cart on that rail; one of {@code type} is put there when there is none. */
    private AbstractMinecart cart(Cell c, String type) {
        if (!carts(c).isEmpty()) return carts(c).getFirst();
        if (type.isEmpty()) throw new IllegalStateException("no cart at " + c.text());
        var cart = (AbstractMinecart) BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse(type)).create(game.getLevel(), EntitySpawnReason.SPAWN_ITEM_USE);
        var at = game.absoluteVec(new net.minecraft.world.phys.Vec3(c.x() + .5, c.y() + .0625, c.z() + .5));
        cart.setPos(at.x, at.y, at.z);
        game.getLevel().addFreshEntity(cart);
        return cart;
    }

    /** Builds a template from the bottom up, what stands or hangs on another block after the rest of its layer or of the one over it, and fills what holds something. */
    void build(Template template) {
        Map<Cell, String> cells = template.cells();
        var facts = GamePack.vanilla().blocks();
        List<Cell> order = new ArrayList<>(template.blocks());
        order.sort(Comparator.comparingInt((Cell c) -> cells.get(c).contains("face=ceiling") ? c.y() + 1 : c.y()).thenComparing(c -> facts.of(BlockState.name(cells.get(c))).needsSupport() != null));
        // dust and repeaters go down without power, as from a hand: what is next to them hears it when it comes
        for (Cell c : order) put(c, cells.get(c).startsWith("minecraft:redstone_wire") ? cells.get(c).replaceFirst("power=\\d+", "power=0") : cells.get(c).startsWith("minecraft:repeater") ? cells.get(c).replace("powered=true", "powered=false") : cells.get(c));
        template.data().forEach((c, data) -> {
            fill(c, data.slots());
            ride(c, data.fixtures());
            data.animals().forEach(animal -> hatch(animal.type(), c));
            if (data.spawns() != null) ((SpawnerBlockEntity) game.getLevel().getBlockEntity(game.absolutePos(pos(c)))).setEntityId(BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse(data.spawns())), game.getLevel().getRandom());
        });
    }

    /** As from an egg used on the floor of that cell. It stays: another yard may have a player in it, from whom this one is so far that the game takes a zombie away. */
    private void hatch(String type, Cell c) {
        var hatched = BuiltInRegistries.ENTITY_TYPE.getValue(Identifier.parse(type)).spawn(game.getLevel(), game.absolutePos(pos(c)), EntitySpawnReason.SPAWN_ITEM_USE);
        if (hatched instanceof net.minecraft.world.entity.Mob mob) mob.setPersistenceRequired();
    }

    /** Fills the pockets of everybody of that type who lives here, as they are once a player has thrown them enough of it. */
    void pockets(String type, String item) {
        int filled = 0;
        for (var e : game.getLevel().getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class, game.getBounds())) {
            if (!type(e).equals(type)) continue;
            var pockets = e.getInventory();
            for (int i = 0; i < pockets.getContainerSize(); i++) pockets.setItem(i, new net.minecraft.world.item.ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(item)), 64));
            filled++;
        }
        if (filled == 0) throw new IllegalStateException("no " + type + " lives here");
    }

    /** Whoever stood near a spawner goes home. */
    void leave() {
        if (near != null) game.getLevel().getServer().getPlayerList().remove(near);
        near = null;
    }

    private void ride(Cell c, List<Fixture> fixtures) {
        for (Fixture f : fixtures) if (f.cart()) cart(c, f.type());
    }

    /**
     * Puts down everything at once and just as it is drawn, as if it had stood there all along: nothing hears of its neighbours, so that a machine that
     * was caught in the middle of something stands as it did. It stands on stone.
     */
    void paste(Template template) {
        Map<Cell, String> cells = template.cells();
        var bounds = template.bounds();
        for (int x = bounds.min().x(); x <= bounds.max().x(); x++) for (int z = bounds.min().z(); z <= bounds.max().z(); z++) put(new Cell(x, bounds.min().y() - 1, z), "minecraft:smooth_stone");
        try {
            for (Cell c : template.blocks()) {
                var state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, cells.get(c), false).blockState();
                game.getLevel().setBlock(game.absolutePos(pos(c)), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_ON_PLACE);
                // a rail with a cart on it looks again and again whether it is still there, and what is in it
                if (state.is(net.minecraft.world.level.block.Blocks.DETECTOR_RAIL)) game.getLevel().scheduleTick(game.absolutePos(pos(c)), state.getBlock(), 20);
            }
        } catch (com.mojang.brigadier.exceptions.CommandSyntaxException e) {
            throw new IllegalArgumentException(e);
        }
        template.data().forEach((c, data) -> {
            if (game.getLevel().getBlockEntity(game.absolutePos(pos(c))) instanceof Container) fill(c, data.slots());
            ride(c, data.fixtures());
        });
    }

    /** What grows gets one of its rare ticks. */
    void grow(java.util.Collection<Cell> cells) {
        for (Cell c : cells) for (int up = 0; up < 3; up++) {
            String is = state(c.offset(0, up, 0));
            if (up == 0 && !is.contains("sugar_cane") && !is.contains("kelp")) break;
            if (is.contains("sugar_cane") || is.contains("kelp")) game.randomTick(pos(c.offset(0, up, 0)));
        }
    }

    boolean holds(Cell c) {
        return game.getLevel().getBlockEntity(game.absolutePos(pos(c))) instanceof Container;
    }

    /** Does what somebody who tries a machine is asked to, and gives what is in the block after it. */
    List<SlotItem> act(Proof.Turn turn) {
        Cell c = turn.cell();
        switch (turn.act()) {
            case USE -> {
                game.useBlock(pos(c));
                return List.of();
            }
            case THROW -> {
                var at = game.absoluteVec(new net.minecraft.world.phys.Vec3(c.x() + .5, c.y() + .5, c.z() + .5));
                turn.items().forEach((item, n) -> game.getLevel().addFreshEntity(new ItemEntity(game.getLevel(), at.x, at.y, at.z, stack(item, n), 0, 0, 0)));
                return List.of();
            }
            case HATCH -> {
                turn.items().keySet().forEach(item -> hatch(item.replace("_spawn_egg", ""), c.offset(0, 1, 0)));
                return List.of();
            }
            case STAND -> {
                if (near == null) near = game.makeMockServerPlayerInLevel();
                var at = game.absoluteVec(new net.minecraft.world.phys.Vec3(c.x() + .5, c.y() + 8, c.z() + .5));
                near.snapTo(at.x, at.y, at.z);
                return List.of();
            }
            case PUT -> {
                Map<String, Integer> items = new TreeMap<>(turn.items());
                Container into;
                if (state(c).contains("rail")) {
                    String type = items.keySet().stream().filter(item -> item.endsWith("minecart")).findFirst().orElse("");
                    items.remove(type);
                    into = (Container) cart(c, type);
                } else into = container(c);
                items.forEach((item, n) -> put(into, item, n));
                if (state(c).contains("rail")) return List.of();
            }
            case TAKE -> turn.items().forEach((item, n) -> {
                int left = n;
                for (ItemStack stack : container(c)) {
                    if (left == 0 || stack.isEmpty() || !key(stack).equals(item)) continue;
                    int some = Math.min(left, stack.getCount());
                    stack.shrink(some);
                    left -= some;
                }
                container(c).setChanged();
            });
            case LOOK -> { }
        }
        List<SlotItem> out = new ArrayList<>();
        Container box = state(c).contains("rail") ? (Container) cart(c, "") : container(c);
        for (int i = 0; i < box.getContainerSize(); i++) {
            ItemStack stack = box.getItem(i);
            if (!stack.isEmpty()) out.add(new SlotItem(i, key(stack), stack.getCount()));
        }
        return out;
    }

    /** A chest with a solid block on it, or a cat, opens for nobody. */
    boolean shut(Cell c) {
        return state(c).startsWith("minecraft:chest") && ChestBlock.isChestBlockedAt(game.getLevel(), game.absolutePos(pos(c)));
    }

    /** What is to be put in finds as many free slots as it takes. */
    boolean room(Proof.Turn turn) {
        if (state(turn.cell()).contains("rail")) return true;
        Container into = container(turn.cell());
        int free = 0, need = 0;
        for (int i = 0; i < into.getContainerSize(); i++) if (into.getItem(i).isEmpty()) free++;
        for (var item : turn.items().entrySet()) need += Math.ceilDiv(item.getValue(), stack(item.getKey(), 1).getMaxStackSize());
        return need <= free;
    }

    /** Into free slots, no more in one than it takes. */
    private void put(Container into, String item, int count) {
        int left = count;
        for (int slot = 0; left > 0; slot++) {
            ItemStack some = stack(item, 1);
            if (!into.getItem(slot).isEmpty() || !into.canPlaceItem(slot, some)) continue;
            some.setCount(Math.min(left, into.getMaxStackSize(some)));
            left -= some.getCount();
            into.setItem(slot, some);
        }
        into.setChanged();
    }

    private ItemStack stack(String key, int count) {
        int brace = key.indexOf('{');
        ItemStack out = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(brace < 0 ? key : key.substring(0, brace))), count);
        if (brace < 0) return out;
        var nbt = JsonOps.INSTANCE.convertTo(NbtOps.INSTANCE, JsonParser.parseString(key.substring(brace)));
        out.applyComponents(DataComponentPatch.CODEC.parse(game.getLevel().registryAccess().createSerializationContext(NbtOps.INSTANCE), nbt).getOrThrow());
        return out;
    }

    /** The stack's name with what is special about it, as the bodies of mcb-body name it. */
    private String key(ItemStack stack) {
        String id = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
        var patch = stack.getComponentsPatch();
        if (patch.isEmpty()) return id;
        return id + sorted(DataComponentPatch.CODEC.encodeStart(game.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE), patch).getOrThrow());
    }

    private static JsonElement sorted(JsonElement e) {
        if (e.isJsonArray()) {
            JsonArray out = new JsonArray();
            e.getAsJsonArray().forEach(one -> out.add(sorted(one)));
            return out;
        }
        if (!e.isJsonObject()) return e;
        JsonObject out = new JsonObject();
        for (String name : new TreeSet<>(e.getAsJsonObject().keySet())) out.add(name, sorted(e.getAsJsonObject().get(name)));
        return out;
    }

    /** Both halves of a double chest. */
    private Container container(Cell c) {
        BlockPos at = game.absolutePos(pos(c));
        var state = game.getLevel().getBlockState(at);
        if (state.getBlock() instanceof ChestBlock chest) return ChestBlock.getContainer(chest, state, game.getLevel(), at, true);
        return (Container) game.getLevel().getBlockEntity(at);
    }

    void fill(Cell c, List<SlotItem> slots) {
        for (SlotItem slot : slots) {
            String key = slot.key().contains("{") ? slot.key().substring(0, slot.key().indexOf('{')) : slot.key();
            ((Container) game.getLevel().getBlockEntity(game.absolutePos(pos(c)))).setItem(slot.slot(), new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(key)), slot.count()));
        }
    }

    /** What is in it, by item. */
    Map<String, Integer> inside(Cell c) {
        Map<String, Integer> out = new TreeMap<>();
        for (ItemStack stack : container(c)) {
            if (!stack.isEmpty()) out.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
        }
        return out;
    }
}
