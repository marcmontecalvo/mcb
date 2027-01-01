package com.vulpine.mcb.body;

import com.google.gson.JsonObject;
import com.vulpine.mcb.core.body.Action;
import com.vulpine.mcb.core.body.ActionHandle;
import com.vulpine.mcb.core.body.Body;
import com.vulpine.mcb.core.body.EscapeOrder;
import com.vulpine.mcb.core.body.FightOrder;
import com.vulpine.mcb.core.body.FurnaceOrder;
import com.vulpine.mcb.core.body.Goal;
import com.vulpine.mcb.core.body.Inventory;
import com.vulpine.mcb.core.body.Pose;
import com.vulpine.mcb.core.body.ThrowAt;
import com.vulpine.mcb.core.body.Vitals;
import com.vulpine.mcb.core.body.WalkRules;
import com.vulpine.mcb.core.item.Animal;
import com.vulpine.mcb.core.item.Fixture;
import com.vulpine.mcb.core.item.SignText;
import com.vulpine.mcb.core.item.SlotItem;
import com.vulpine.mcb.core.world.Cell;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * mcb-core's {@link Body} over one live Carpet body. Every action is the bridge op of the same name ({@link OpRequest}),
 * run through {@link BodyRuntime#jobOp} (the very code an admin request runs), and its {@link Action} settles from that
 * op's own reply ({@link OpOutcome}). Walking is the body's navigator ({@link Walks}). Holds no decisions. Server thread
 * only.
 */
final class LiveBody implements Body {
    /** The player's main inventory: hotbar 0-8 and storage 9-35 (armour and offhand are not building stock). */
    private static final int MAIN_SLOTS = 36;

    private final BodyRuntime runtime;
    private final Walks walks;
    private Action running;
    private boolean walking;
    /** The block the running op works on (its request's pos or table); null for a walk or no action. */
    private Cell workCell;
    private Pose lastPose = new Pose(0, 0, 0, 0, 0, false);
    private Vitals lastVitals = Vitals.FULL;
    /** What the bag held when it was last described, the off hand last, and the description. */
    private final ItemStack[] bagStacks = new ItemStack[MAIN_SLOTS + 1];
    private Inventory bag;

    LiveBody(BodyRuntime runtime, Walks walks) {
        this.runtime = runtime;
        this.walks = walks;
    }

    @Override public String id() { return runtime.bodyId(); }

    /** Where the player stands; a body whose player is gone keeps its last pose (its actions fail body_not_ready). */
    @Override
    public Pose pose() {
        var p = runtime.player();
        if (p != null) lastPose = new Pose(p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot(), p.onGround());
        return lastPose;
    }

    @Override
    public boolean inWater() {
        var p = runtime.player();
        return p != null && p.isInWater();
    }

    @Override
    public boolean wet() {
        var p = runtime.player();
        return p != null && p.isInWaterOrRain();
    }

    @Override
    public boolean aloft() { return runtime.aloft(); }

    @Override
    public boolean winged() {
        var p = runtime.player();
        return p != null && (DiveTask.wornElytra(p) != null || BodyEntity.carried(p, DiveTask.ELYTRA) != null);
    }

    @Override
    public int fallProtection() {
        var p = runtime.player();
        return p != null && p.level() instanceof ServerLevel level
                ? (int) EnchantmentHelper.getDamageProtection(level, p, level.damageSources().fall()) : 0;
    }

    @Override
    public com.vulpine.mcb.core.world.Armor armor() {
        var p = runtime.player();
        if (p == null || !(p.level() instanceof ServerLevel level)) return com.vulpine.mcb.core.world.Armor.NONE;
        return new com.vulpine.mcb.core.world.Armor(p.getArmorValue(),
                p.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS),
                EnchantmentHelper.getDamageProtection(level, p, level.damageSources().generic()));
    }

    /** As {@link #pose}: a body whose player is gone keeps what it last had. */
    @Override
    public Vitals vitals() {
        var p = runtime.player();
        if (p != null) lastVitals = vitals(p);
        return lastVitals;
    }

    static Vitals vitals(ServerPlayer p) {
        var food = p.getFoodData();
        return new Vitals(p.getHealth(), p.getMaxHealth(), food.getFoodLevel(), food.getSaturationLevel(),
                effects(BodyPotion.activeEffects(p)), p.getAbsorptionAmount(), Math.max(0, p.getRemainingFireTicks()));
    }

    /** The wire's {@code {id, amplifier, duration}} rows (duration -1 for infinite) as effects. */
    static List<Vitals.Effect> effects(List<Map<String, Object>> rows) {
        var out = new ArrayList<Vitals.Effect>();
        for (var row : rows) {
            if (row.get("id") == null) continue;
            out.add(new Vitals.Effect((String) row.get("id"), ((Number) row.get("amplifier")).intValue(), ((Number) row.get("duration")).intValue()));
        }
        return out;
    }

    /**
     * An inventory row: a potion's id and effects come from {@link BodyPotion#describe}'s "potion" and "effects", and what
     * the stack is enchanted with from {@link BodyEnchantments#describe}'s "enchantments" (id to level).
     */
    @SuppressWarnings("unchecked")
    static Inventory.Stack stack(int slot, String item, int count, Map<String, Object> row) {
        var effects = row.get("effects") == null ? List.<Vitals.Effect>of() : effects((List<Map<String, Object>>) row.get("effects"));
        var enchantments = new TreeMap<String, Integer>();
        if (row.get("enchantments") != null) {
            ((Map<String, ? extends Number>) row.get("enchantments")).forEach((id, level) -> enchantments.put(id, level.intValue()));
        }
        return new Inventory.Stack(slot, item, count, (String) row.get("potion"), effects, enchantments,
                (String) row.getOrDefault("data", ""), ((Number) row.getOrDefault("uses_left", 0)).intValue());
    }

    @Override
    public Inventory inventory() {
        ServerPlayer p = runtime.player();
        if (p == null) return Inventory.empty(0);
        // asked for dozens of times a tick: described again only when a stack is another than it was
        boolean same = bag != null;
        for (int i = 0; i <= MAIN_SLOTS && same; i++) same = ItemStack.matches(bagStacks[i], i < MAIN_SLOTS ? p.getInventory().getItem(i) : p.getOffhandItem());
        if (same) return bag;
        for (int i = 0; i <= MAIN_SLOTS; i++) bagStacks[i] = (i < MAIN_SLOTS ? p.getInventory().getItem(i) : p.getOffhandItem()).copy();
        return bag = inventory(p);
    }

    /** The main 36 slots, and apart from them what the off hand holds; no player is an empty inventory with no room. */
    static Inventory inventory(ServerPlayer p) {
        if (p == null) return Inventory.empty(0);
        var counts = new TreeMap<String, Integer>();
        var uses = new TreeMap<String, List<Integer>>();
        var slots = new ArrayList<Inventory.Stack>();
        int free = 0;
        for (int i = 0; i < MAIN_SLOTS; i++) {
            var stack = p.getInventory().getItem(i);
            if (stack.isEmpty()) { free++; continue; }
            String item = BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
            counts.merge(item, stack.getCount(), Integer::sum);
            slots.add(described(p, i, item, stack));
            if (stack.isDamageableItem()) {
                uses.computeIfAbsent(item, k -> new ArrayList<>()).add(Math.max(1, stack.getMaxDamage() - stack.getDamageValue()));
            }
        }
        var arm = p.getOffhandItem();
        var offhand = arm.isEmpty() ? null
            : described(p, Inventory.OFFHAND_SLOT, BuiltInRegistries.ITEM.getKey(arm.getItem()).toString(), arm);
        return new Inventory(counts, free, uses, slots, offhand);
    }

    private static Inventory.Stack described(ServerPlayer p, int slot, String item, ItemStack stack) {
        var row = new LinkedHashMap<String, Object>();
        BodyPotion.describe(stack, row); // the same "potion" and "effects" the observation's inventory rows carry
        BodyEnchantments.describe(stack, row); // and its "enchantments": a trident is thrown only with Loyalty
        String data = ItemKeys.data(stack, p.registryAccess());
        if (!data.isEmpty()) row.put("data", data);
        if (stack.isDamageableItem()) row.put("uses_left", Math.max(1, stack.getMaxDamage() - stack.getDamageValue()));
        return stack(slot, item, stack.getCount(), row);
    }

    @Override
    public boolean busy() {
        return running != null && running.status() == Action.Status.RUNNING;
    }

    /** Also on a flight: it goes on while a block is placed. */
    @Override
    public boolean handsFree() {
        return !busy() || running instanceof Flights.Flight && creative();
    }

    /** The navigator's own {@link com.vulpine.mcb.core.nav.GoToAction}. */
    @Override
    public Action goTo(Goal goal, WalkRules rules) {
        if (busy()) return refused();
        walking = true;
        workCell = null;
        running = creative() && Flights.serves(goal) ? walks.fly(runtime, goal) : walks.goTo(runtime, goal, rules);
        return running;
    }

    /** This body is in creative mode: it flies, places for free and breaks instantly, as a creative player does. */
    @Override
    public boolean creative() {
        var p = runtime.player();
        return p != null && p.isCreative();
    }

    /** The block the running op (a break, place, use, container, furnace or station craft) works on; empty during a walk and between actions. */
    Optional<Cell> workBlock() {
        return busy() && !walking && workCell != null ? Optional.of(workCell) : Optional.empty();
    }

    @Override
    public boolean redirect(Goal.Near goal) {
        return busy() && walking && walks.redirect(runtime.bodyId(), goal);
    }

    @Override
    public Action breakBlock(Cell c, String tool) {
        return op("break_block", OpRequest.breakBlock(c, tool));
    }

    @Override
    public Action placeBlock(Cell c, String state) {
        return op("place_block", OpRequest.placeBlock(c, state));
    }

    @Override
    public Action placeBlock(Cell c, String state, String item) {
        return op("place_block", OpRequest.placeBlock(c, state, item));
    }

    @Override
    public Action useBlock(Cell c, String item) {
        return op("use_block", OpRequest.useBlock(c, item));
    }

    @Override
    public Action container(Cell c, ContainerOp kind, Map<String, Integer> items) {
        return op("container", OpRequest.container(c, kind, items));
    }

    @Override
    public Action fill(Cell c, List<SlotItem> slots) {
        return op("fill", OpRequest.fill(c, slots));
    }

    @Override
    public Action write(Cell c, boolean front, SignText text) {
        return op("write", OpRequest.write(c, front, text));
    }

    @Override
    public Action furnish(Fixture want) {
        return op("furnish", OpRequest.furnish(want));
    }

    @Override
    public Action hatch(Animal want, Cell spot) {
        return op("hatch", OpRequest.hatch(want, spot));
    }

    @Override
    public Action craft(String recipe, int times, Cell table) {
        return op("craft", OpRequest.craft(recipe, times, table));
    }

    @Override
    public Action craft(String recipe, int times, Cell table, Map<String, Integer> uses) {
        return op("craft", OpRequest.craft(recipe, times, table, uses));
    }

    @Override
    public Action furnace(Cell c, FurnaceOrder order) {
        return op("furnace", OpRequest.furnace(c, order));
    }

    @Override
    public Action equip(String item) {
        return op("equip", OpRequest.item(item));
    }

    @Override
    public Action fight(FightOrder order) {
        return op("fight", OpRequest.fight(order));
    }

    @Override
    public Action drink(String potion) {
        return op("drink", OpRequest.drink(potion));
    }

    @Override
    public Action throwPotion(String potion, String item, ThrowAt target) {
        return op("throw_potion", OpRequest.throwPotion(potion, item, target));
    }

    @Override
    public Action escape(EscapeOrder order) {
        return op("escape", OpRequest.escape(order));
    }

    @Override
    public Action pearlClose(double x, double z) {
        return op("pearl_close", OpRequest.pearlClose(x, z));
    }

    @Override
    public Action sleep(Cell head) {
        return op("sleep", OpRequest.sleep(head));
    }

    @Override
    public Action wear() {
        return op("wear", new JsonObject());
    }

    @Override
    public Action useEntity(String entity, String item) {
        return op("use_entity", OpRequest.useEntity(entity, item));
    }

    @Override
    public Action drop(Map<String, Integer> items, Cell toward) {
        return op("drop", OpRequest.drop(items, toward));
    }

    @Override
    public Action eat(String item) {
        return op("eat", OpRequest.item(item));
    }

    @Override
    public void cancel() {
        if (!busy()) return;
        if (walking) walks.stop(runtime.bodyId(), "job_cancel");
        else runtime.cancelForJob();
        // An op that ends without a reply of its own (none today) must still read cancelled.
        if (running instanceof ActionHandle handle && handle.status() == Action.Status.RUNNING) handle.fail("cancelled", "");
    }

    private Action op(String op, JsonObject request) {
        if (busy() && op.equals("place_block") && handsFree()) {
            var placed = new ActionHandle(); // settled when the call returns: the flight stays the running action
            runtime.jobOp(op, request, placed);
            return placed;
        }
        if (busy()) return refused();
        var handle = new ActionHandle();
        walking = false;
        workCell = OpRequest.workBlock(op, request).orElse(null);
        running = handle;
        runtime.jobOp(op, request, handle);
        return handle;
    }

    private static ActionHandle refused() {
        return ActionHandle.failed("busy", "another action is running");
    }
}
