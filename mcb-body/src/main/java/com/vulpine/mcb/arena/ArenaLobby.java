package com.vulpine.mcb.arena;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.vulpine.mcb.core.arena.WavePresets;
import com.vulpine.mcb.core.arena.design.Designs;
import com.vulpine.mcb.core.arena.design.LobbyPads;
import com.vulpine.mcb.core.arena.design.Slots;
import com.vulpine.mcb.core.arena.kit.KitError;
import com.vulpine.mcb.core.arena.kit.KitLibrary;
import com.vulpine.mcb.core.arena.kit.StoredKit;
import com.vulpine.mcb.core.arena.lobby.FloatingBoard;
import com.vulpine.mcb.core.arena.lobby.KitShelf;
import com.vulpine.mcb.core.arena.lobby.LobbyAnswer;
import com.vulpine.mcb.core.arena.lobby.LobbyCalls;
import com.vulpine.mcb.core.arena.lobby.LobbyDesk;
import com.vulpine.mcb.core.arena.lobby.LobbyEvents;
import com.vulpine.mcb.core.arena.lobby.LobbyHost;
import com.vulpine.mcb.core.arena.lobby.LobbyMap;
import com.vulpine.mcb.core.arena.lobby.LobbySidebar;
import com.vulpine.mcb.core.arena.lobby.LobbyState;
import com.vulpine.mcb.core.arena.lobby.MatchStage;
import com.vulpine.mcb.core.arena.lobby.Menu;
import com.vulpine.mcb.core.arena.lobby.StationSigns;
import com.vulpine.mcb.core.arena.standings.Fit;
import com.vulpine.mcb.core.world.Cell;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dialog.Dialog;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.util.Prediction;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The arena server's lobby (docs/LOBBY_MENU.md): the live {@link LobbyHost} (who sits where, what is played, the match
 * itself and the bots asked of the companion host), and how it shows in the world: each player's dialogs, the {@code mcb:menu} clicks
 * and {@code /mcb lobby} commands coming back, the station signs' text, the text display above the spawn, the sidebar and
 * the Game Menu compass. It lives in the ArenaRuntime (one server run): a server that restarts opens a fresh lobby. Server
 * thread only.
 */
public final class ArenaLobby {
    private static final Logger LOG = LoggerFactory.getLogger("mcb-arena");
    /** The tag on the lobby's floating board, so a stale or duplicate one is found and removed. */
    public static final String DISPLAY_TAG = "mcb_lobby_display";
    /** The custom data marking the Game Menu compass: only it opens the menu (any other compass is a compass). */
    static final String MENU_ITEM_KEY = "mcb_game_menu";
    private static final CompoundTag MENU_ITEM_MARK = mark();
    static final int MENU_SLOT = 8, UPKEEP_TICKS = 20, GREET_DELAY = 40;
    /** Ticks between looks at the lobby's clock (its countdown, a host that stopped reporting). */
    static final int CLOCK_TICKS = 5;
    /** The event that tells the companion host there is work, so it reports at once instead of within seconds. */
    static final String WANTED = "arena_lobby_wanted";
    /** Where the jar carries the wave presets (arenas/waves). */
    private static final String WAVES = "mcb/arena_waves";
    private static final Gson GSON = new Gson();
    /** The floating board's place, local to the lobby's minimum corner. */
    static final double DISPLAY_X = 12.5, DISPLAY_Y = 5.5, DISPLAY_Z = 12.5;
    private static final int DISPLAY_BACKGROUND = 0xA0000000, DISPLAY_LINE_WIDTH = 320;

    private final MinecraftServer server;
    private final KitLibrary kits;
    private final MatchStage stage;
    private final ArenaEmit emit;
    /** The live lobby, opened when it is first needed: a server without a lobby arena never has one. */
    private LobbyHost host;
    /** The work last told to the companion host. */
    private String told;
    private final LobbyDesk desk = new LobbyDesk();
    private final ArenaLobbyMenu.Sessions sessions = new ArenaLobbyMenu.Sessions();
    /** The kits as last read, for a menu drawn while the kit file cannot be. */
    private List<StoredKit> known = List.of();
    /** What the signs, the floating board and the sidebar say now (empty or null: not drawn): only a change is written. */
    private Map<String, List<Menu.Line>> signs = Map.of();
    private List<Menu.Line> board = List.of();
    private LobbySidebar sidebar;
    private final ArenaBoard sidebarBoard;
    /** The floating board's entity placed by this run: any other tagged board is stale. */
    private UUID boardEntity;
    /** Real players who joined, and the tick their greeting title is due. */
    private final Map<UUID, Integer> greetings = new HashMap<>();
    /** Bots that joined since the last tick: each gets a waiting pad (after Carpet has put it at its spawn point). */
    private final Set<UUID> arrivals = new HashSet<>();
    /** Players whose match gear goes once they stand in the lobby, and the tick that stops being asked. */
    private final Map<String, Integer> strips = new HashMap<>();
    /** How long a strip waits for its player to come back to the lobby (a player who wandered off keeps their things). */
    static final int STRIP_WINDOW = 200;

    ArenaLobby(MinecraftServer server, KitLibrary kits, MatchStage stage, ArenaEmit emit) {
        this.server = server;
        this.kits = kits;
        this.stage = stage;
        this.emit = emit;
        this.sidebarBoard = new ArenaBoard(server, ArenaLogic.seriesBoardName(ArenaLobbyStations.LOBBY_ARENA));
    }

    private static CompoundTag mark() {
        var tag = new CompoundTag();
        tag.putBoolean(MENU_ITEM_KEY, true);
        return tag;
    }

    private int now() { return server.getTickCount(); }

    static boolean fake(ServerPlayer player) { return player instanceof EntityPlayerMPFake; }

    // ---- the live lobby

    private LobbyHost host() {
        if (host == null) {
            var maps = Designs.NAMES.stream().sorted().map(name -> LobbyMap.of(Designs.build(name))).toList();
            var waves = FabricLoader.getInstance().getModContainer("mcb-body").orElseThrow().findPath(WAVES).orElseThrow();
            host = new LobbyHost(UUID.randomUUID().toString(), maps, WavePresets.read(waves), KitShelf.of(kits), stage,
                    () -> ArenaStage.matchId(Instant.now()), () -> System.nanoTime() / 1e9);
        }
        return host;
    }

    /** The {@code arena_lobby} op: what the companion host and the dashboard ask ({@link LobbyCalls}). */
    Map<String, JsonElement> answer(JsonObject request) {
        var answer = LobbyCalls.answer(host(), request);
        refresh();
        return answer.asMap();
    }

    /** Does what {@code player} asks and shows them how it went, after whatever it changed for everyone. */
    private void act(ServerPlayer player, Map<String, Object> payload) {
        if (fake(player)) return;
        String name = player.getName().getString();
        var asked = GSON.toJsonTree(payload).getAsJsonObject();
        LobbyAnswer answer;
        try {
            answer = LobbyAnswer.of(host().lobby(), name, asked);
        } catch (RuntimeException error) {
            LOG.error("lobby: {} asked {}", name, asked, error);
            answer = LobbyAnswer.broken(asked);
        }
        refresh();
        if (answer.saved()) desk.saved(name);
        if (answer.bar() != null) {
            var bar = answer.bar();
            player.sendOverlayMessage(ArenaBoard.text(bar.text(), bar.color(), false, false));
        }
        if (answer.chat() != null) player.sendSystemMessage(Component.literal(answer.chat()));
        if (answer.close()) closeMenu(player);
        else if (answer.screen() != null) showScreen(player, sessions.of(name), answer.screen(), answer.notice());
    }

    private void refresh() {
        var runtime = ArenaRuntime.active();
        var record = runtime == null ? null : runtime.registry().get(ArenaLobbyStations.LOBBY_ARENA);
        var level = record == null ? null : runtime.levelOf(record.dimension());
        if (level != null) refresh(record, level);
    }

    /**
     * Shows what changed in the lobby: signs, board and sidebar are drawn, and the change itself does its part for the
     * players. The results open when a match ends and its gear goes, menus close when one starts, and whoever must ready up
     * again is told why. The companion host is told when there is new work for it.
     */
    private void refresh(ArenaRecord record, ServerLevel level) {
        var state = LobbyState.parse(host().lobby().snapshot());
        if (!state.equals(desk.state())) {
            var events = desk.update(state);
            draw(record, level);
            show(events, record, level);
        }
        var wanted = host().waiting();
        if (wanted != null && !wanted.equals(told)) emit.emit(WANTED, Map.of("work", wanted));
        told = wanted;
    }

    private void show(LobbyEvents events, ArenaRecord record, ServerLevel level) {
        for (var name : events.results()) {
            var player = online(name);
            if (player != null) showScreen(player, sessions.of(name), "recap", null);
        }
        if (events.closeMenus()) people().forEach(this::closeMenu);  // nothing hides the countdown's titles, nor the match
        for (var name : events.readyAgain()) {
            var player = online(name);
            if (player != null) title(player, Component.literal(LobbyEvents.READY_AGAIN), Component.literal(events.reason()));
        }
        if (!events.stripGear()) return;
        for (var player : people()) {
            // one still on the way back from the arena is stripped once they stand in the lobby (see tick)
            String name = player.getName().getString();
            strips.put(name, now() + STRIP_WINDOW);
            stripDue(name, record, level);
        }
    }

    private void closeMenu(ServerPlayer player) {
        if (player != null) ArenaLobbyDialogs.clear(player);
    }

    /** Every real player on the server. */
    private List<ServerPlayer> people() {
        return server.getPlayerList().getPlayers().stream().filter(p -> !fake(p)).toList();
    }

    /**
     * Strips {@code name} if a strip is pending for them, they stand in the lobby {@code record} and they play in no running
     * match: everything they carry goes (inventory, armour, crafting grid, the cursor, effects) but the Game Menu compass.
     */
    private boolean stripDue(String name, ArenaRecord record, ServerLevel level) {
        if (!strips.containsKey(name)) return false;
        var player = online(name);
        if (player == null || player.level() != level || !player.isAlive() || player.isSpectator()) return false;
        if (!record.box().containsPoint(player.getX(), player.getY(), player.getZ())) return false;
        var runtime = ArenaRuntime.active();
        if (runtime != null && runtime.inRunningMatch(player.getUUID())) return false;
        strips.remove(name);
        strip(player);
        return true;
    }

    /** Takes everything {@code player} carries but the Game Menu compass. */
    static void strip(ServerPlayer player) {
        player.getInventory().clearContent();
        for (var slot : player.inventoryMenu.getInputGridSlots()) slot.set(ItemStack.EMPTY);
        player.containerMenu.setCarried(ItemStack.EMPTY);
        player.removeAllEffects();
        keepCompass(player);
        player.containerMenu.broadcastChanges();
    }

    private ServerPlayer online(String name) {
        var player = server.getPlayerList().getPlayerByName(name);
        return player == null || fake(player) ? null : player;
    }

    /**
     * Shows the player {@code wanted} of their menu as it is now (null or not in it: its home). The menu is drawn afresh
     * each time, so what the lobby and the kit library say now is what they see.
     */
    private void showScreen(ServerPlayer player, ArenaLobbyMenu.Session session, String wanted, Menu.Line notice) {
        session.menu(desk.menu(player.getName().getString(), library()));
        String id = session.target(wanted);
        var screen = session.showing(id);
        if (screen != null) send(player, ArenaLobbyDialogs.screen(id, screen, notice));
    }

    /** The kit library, or the kits as last read when its file cannot be: a menu opens all the same. */
    private List<StoredKit> library() {
        try {
            known = kits.listKits();
        } catch (KitError error) {
            LOG.warn("lobby menu: {}", error.getMessage());
        }
        return known;
    }

    private void send(ServerPlayer player, Dialog dialog) {
        String why = ArenaLobbyDialogs.invalid(player, dialog);
        if (why != null) {
            LOG.warn("lobby dialog for {} does not encode: {}", player.getName().getString(), why);
            dialog = ArenaLobbyDialogs.notice("This screen could not be shown.", "red");
        }
        ArenaLobbyDialogs.show(player, dialog);
    }

    private static void title(ServerPlayer player, Component title, Component subtitle) {
        player.connection.send(new ClientboundSetTitlesAnimationPacket(10, 70, 20));
        player.connection.send(new ClientboundSetSubtitleTextPacket(subtitle));
        player.connection.send(new ClientboundSetTitleTextPacket(title));
    }

    // ---- opening and clicks

    /** The compass, the Esc screen's button, /mcb menu and the help sign: the menu's home. */
    void open(ServerPlayer player) { open(player, null); }

    /** Opens the menu at {@code screen} (null or not in the menu: its home). */
    void open(ServerPlayer player, String screen) {
        if (fake(player)) return;
        if (desk.state() == null) refresh();
        showScreen(player, sessions.of(player.getName().getString()), screen, null);
    }

    /** An {@code mcb:menu} click: page to a screen, change the unsaved settings, ask the lobby, close, or open the menu. */
    void click(ServerPlayer player, Optional<Tag> payload) {
        if (fake(player)) return;
        var values = ArenaLobbyDialogs.values(payload);
        if (!values.containsKey(ArenaLobbyMenu.TOKEN_KEY)) {
            // the static Quick Actions dialog (G): open a screen, or a station action answered on the action bar
            switch (ArenaLobbyMenu.quick(values)) {
                case ArenaLobbyMenu.Open o -> open(player, o.screen());
                case ArenaLobbyMenu.Dispatch d -> act(player, d.payload());
                default -> {}
            }
            return;
        }
        String token = values.get(ArenaLobbyMenu.TOKEN_KEY) instanceof String s ? s : null;
        String name = player.getName().getString();
        var session = sessions.get(name);
        if (session == null || session.menu() == null) {
            // no menu here (the server restarted under an open dialog): start over
            if (ArenaLobbyMenu.CLOSE_TOKEN.equals(token)) ArenaLobbyDialogs.clear(player);
            else open(player);
            return;
        }
        switch (session.click(token, values)) {
            case ArenaLobbyMenu.Go go -> showScreen(player, session, go.screen(), null);
            case ArenaLobbyMenu.Dispatch dispatch -> {
                String next = desk.draft(name, dispatch.payload());
                if (next != null) showScreen(player, session, next, null);
                else act(player, dispatch.payload());
            }
            case ArenaLobbyMenu.Close close -> ArenaLobbyDialogs.clear(player);
            case ArenaLobbyMenu.Open reopen -> open(player, reopen.screen());
            case ArenaLobbyMenu.Ignored ignored -> {
                LOG.debug("lobby click from {} ignored: {}", name, ignored.why());
                // a click on something no longer there: show the home that is
                showScreen(player, session, null, null);
            }
        }
    }

    /** Entry points for the custom click mixin, the compass, the wall signs, /mcb menu and /mcb lobby (no lobby: say where the menu is). */
    public static void clicked(ServerPlayer player, Optional<Tag> payload) {
        var lobby = here();
        if (lobby != null) lobby.click(player, payload);
        else if (!fake(player)) {
            var values = ArenaLobbyDialogs.values(payload);
            if (ArenaLobbyMenu.CLOSE_TOKEN.equals(values.get(ArenaLobbyMenu.TOKEN_KEY))) ArenaLobbyDialogs.clear(player);
            else ArenaLobbyDialogs.show(player, ArenaLobbyDialogs.notice(ArenaLobbyMenu.NOT_HERE, "yellow"));
        }
    }

    /** What a player asks of the lobby on a wall sign or with {@code /mcb lobby}: {@code {"action": "join", "team": "red"}}. */
    public static void asked(ServerPlayer player, Map<String, Object> payload) {
        var lobby = here();
        if (lobby != null) lobby.act(player, payload);
        else if (!fake(player)) player.sendSystemMessage(Component.literal(ArenaLobbyMenu.NOT_HERE));
    }

    public static void openFor(ServerPlayer player) {
        var lobby = here();
        if (lobby != null) lobby.open(player);
        else if (!fake(player)) ArenaLobbyDialogs.show(player, ArenaLobbyDialogs.notice(ArenaLobbyMenu.NOT_HERE, "yellow"));
    }

    /** The lobby when this server has a {@code lobby} arena, else null. */
    private static ArenaLobby here() {
        var runtime = ArenaRuntime.active();
        if (runtime == null || runtime.registry().get(ArenaLobbyStations.LOBBY_ARENA) == null) return null;
        return runtime.lobby();
    }

    public static void joined(ServerPlayer player) {
        var runtime = ArenaRuntime.active();
        if (runtime == null) return;
        runtime.lobby().arrivals.add(player.getUUID());
        if (!fake(player)) runtime.lobby().greetings.put(player.getUUID(), runtime.lobby().now() + GREET_DELAY);
    }

    /** A player left: their menu goes with them. */
    public static void left(ServerPlayer player) {
        var runtime = ArenaRuntime.active();
        if (runtime == null) return;
        runtime.lobby().sessions.drop(player.getName().getString());
        runtime.lobby().greetings.remove(player.getUUID());
        runtime.lobby().arrivals.remove(player.getUUID());
    }

    // ---- the tick

    /** A bot goes to a free waiting pad, facing the room, so the cell players arrive on stays clear. */
    static void toPad(ServerPlayer bot, ServerLevel level) {
        var others = new ArrayList<Cell>();
        for (var player : level.players()) if (player != bot) others.add(cell(player));
        if (bot.level() == level && LobbyPads.settled(cell(bot), others)) return;
        var pad = LobbyPads.free(others);
        bot.teleportTo(level, pad.x() + .5, pad.y(), pad.z() + .5, Set.of(), 180f, 0f, true);
    }

    private static Cell cell(ServerPlayer player) {
        var at = player.blockPosition();
        return new Cell(at.getX(), at.getY(), at.getZ());
    }

    /** A bot that joined in the lobby goes to a pad; a person who joined in a match arena comes to the lobby, their match gear gone. */
    private void arrived(ServerPlayer player, ArenaRecord lobby, ServerLevel level) {
        var arena = ArenaGuard.arenaAt(player.level(), player.blockPosition());
        String name = arena == null ? null : arena.name();
        if (fake(player)) {
            if (lobby.name().equals(name)) toPad(player, level);
        } else if (ArenaLogic.strandedOnJoin(name, lobby.name(), false, player.isCreative() || player.isSpectator())) {
            var spawn = Slots.LOBBY_SPAWN;
            player.teleportTo(level, spawn.x() + .5, spawn.y(), spawn.z() + .5, Set.of(), 0f, 0f, true);
            strip(player);
        }
    }

    /** Whoever just joined, the lobby's clock, greetings, and (every second) the Game Menu compass for everyone standing in the lobby. */
    void tick(ArenaRecord lobby, ServerLevel level) {
        int now = now();
        for (var id : arrivals) {
            var player = server.getPlayerList().getPlayer(id);
            if (player != null && lobby != null && level != null && player.isAlive()) arrived(player, lobby, level);
        }
        arrivals.clear();
        if (lobby != null && level != null && now % CLOCK_TICKS == 0) {
            host().tick();
            refresh(lobby, level);
        }
        if (!greetings.isEmpty()) {
            for (Iterator<Map.Entry<UUID, Integer>> it = greetings.entrySet().iterator(); it.hasNext(); ) {
                var entry = it.next();
                if (entry.getValue() > now) continue;
                it.remove();
                var player = server.getPlayerList().getPlayer(entry.getKey());
                if (player != null && lobby != null)
                    title(player, Component.literal("MCB Arena").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD),
                            Component.literal("Right-click the compass to play").withStyle(ChatFormatting.YELLOW));
            }
        }
        if (lobby != null && level != null && now % UPKEEP_TICKS == 0) {
            if (!strips.isEmpty()) {
                strips.values().removeIf(until -> until < now);
                for (var name : List.copyOf(strips.keySet())) stripDue(name, lobby, level);
            }
            for (var player : level.players()) {
                if (fake(player) || !player.isAlive() || player.isSpectator()) continue;
                if (lobby.box().containsPoint(player.getX(), player.getY(), player.getZ())) keepCompass(player);
            }
        }
    }

    // ---- the Game Menu compass

    static ItemStack compass() {
        var stack = new ItemStack(Items.COMPASS);
        stack.set(DataComponents.CUSTOM_NAME, plain("Game Menu", ChatFormatting.GOLD));
        stack.set(DataComponents.LORE, new ItemLore(List.of(plain("Right-click to open", ChatFormatting.GRAY))));
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(mark()));
        stack.set(DataComponents.MAX_STACK_SIZE, 1);  // never a stack of Game Menus
        return stack;
    }

    private static MutableComponent plain(String text, ChatFormatting color) {
        return Component.literal(text).withStyle(style -> style.withItalic(false).withColor(color));
    }

    public static boolean isMenuCompass(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.is(Items.COMPASS)) return false;
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.matchedBy(MENU_ITEM_MARK);
    }

    /**
     * Exactly one Game Menu compass, in hotbar slot 9 unless the player already carries it in their inventory or on the
     * cursor. A copy left anywhere else (the crafting grid, an open chest) goes, so one can't be handed a new compass
     * while the old waits in the grid and come out with a stack.
     */
    private static void keepCompass(ServerPlayer player) {
        var inventory = player.getInventory();
        dropOutside(player.inventoryMenu, inventory);
        if (player.containerMenu != player.inventoryMenu) dropOutside(player.containerMenu, inventory);
        var cursor = player.containerMenu.getCarried();
        boolean carried = isMenuCompass(cursor);
        if (carried && cursor.getCount() > 1) cursor.setCount(1);
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (!isMenuCompass(stack)) continue;
            if (carried) inventory.setItem(i, ItemStack.EMPTY);  // one is enough
            else if (stack.getCount() > 1) stack.setCount(1);
            carried = true;
        }
        if (carried) return;
        var old = inventory.getItem(MENU_SLOT);
        inventory.setItem(MENU_SLOT, compass());
        if (!old.isEmpty() && !inventory.add(old)) player.drop(old, false, Prediction.SERVER_ONLY);
    }

    /** Removes Game Menu compasses from the menu's slots that are not the player's own inventory. */
    private static void dropOutside(AbstractContainerMenu menu, Inventory inventory) {
        for (var slot : menu.slots) if (slot.container != inventory && isMenuCompass(slot.getItem())) slot.set(ItemStack.EMPTY);
    }

    // ---- signs, the floating board and the sidebar

    /** Draws what the state changed. */
    private void draw(ArenaRecord record, ServerLevel level) {
        if (desk.state() == null) return;
        var lines = StationSigns.of(desk.state());
        var changed = new LinkedHashMap<String, List<Menu.Line>>();
        for (var entry : lines.entrySet())
            if (!entry.getValue().equals(signs.get(entry.getKey()))) changed.put(entry.getKey(), entry.getValue());
        writeSigns(record, level, changed);
        signs = lines;
        var display = FloatingBoard.of(desk.state());
        if (!display.equals(board)) placeBoard(record, level, display);
        board = display;
        // only on a change: showing it takes the sidebar back from a match's own board
        var side = LobbySidebar.of(desk.state());
        if (!side.equals(sidebar)) sidebarBoard.show(side.title(), Fit.fit(side.sections(), Fit.BOARD_LINES));
        sidebar = side;
    }

    private void writeSigns(ArenaRecord record, ServerLevel level, Map<String, List<Menu.Line>> text) {
        int[] origin = record.origin();
        for (var entry : text.entrySet()) {
            var station = ArenaLobbyStations.byId(entry.getKey());
            if (station == null) continue;
            var pos = new BlockPos(origin[0] + station.signX(), origin[1] + station.signY(), origin[2] + station.signZ());
            if (!(level.getBlockEntity(pos) instanceof SignBlockEntity sign)) continue;
            var lines = new ArrayList<Component>();
            for (var line : entry.getValue()) lines.add(ArenaBoard.text(line.text(), line.color(), line.bold(), false));
            while (lines.size() < SignText.LINES) lines.add(Component.empty());
            sign.setText(new SignText(lines, lines, DyeColor.BLACK, true), SignTextSlot.FRONT);
            sign.setWaxed(true);
            sign.setChanged();
            var state = level.getBlockState(pos);
            level.sendBlockUpdated(pos, state, state, Block.UPDATE_ALL);
        }
    }

    private void placeBoard(ArenaRecord record, ServerLevel level, List<Menu.Line> lines) {
        Display.TextDisplay board = null;
        for (var found : level.getEntitiesOfClass(Display.TextDisplay.class, area(record), e -> e.entityTags().contains(DISPLAY_TAG))) {
            if (board == null && (boardEntity == null || found.getUUID().equals(boardEntity))) board = found;
            else found.discard();
        }
        if (lines.isEmpty()) {
            if (board != null) board.discard();
            boardEntity = null;
            return;
        }
        var text = Component.empty();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            if (i > 0) text.append("\n");
            text.append(ArenaBoard.text(line.text(), line.color(), line.bold(), false));
        }
        if (board == null) {
            board = new Display.TextDisplay(EntityTypes.TEXT_DISPLAY, level);
            int[] origin = record.origin();
            board.setPos(origin[0] + DISPLAY_X, origin[1] + DISPLAY_Y, origin[2] + DISPLAY_Z);
            board.addTag(DISPLAY_TAG);
            board.setBillboardConstraints(Display.BillboardConstraints.CENTER);
            board.setBackgroundColor(DISPLAY_BACKGROUND);
            board.setLineWidth(DISPLAY_LINE_WIDTH);
            board.setText(text);
            level.addFreshEntity(board);
        } else {
            board.setText(text);
        }
        boardEntity = board.getUUID();
    }

    private static AABB area(ArenaRecord record) {
        var box = record.box();
        return new AABB(box.minX(), box.minY(), box.minZ(), box.maxX() + 1.0, box.maxY() + 1.0, box.maxZ() + 1.0);
    }

    /** An arena finished building: when it is the lobby, its signs, board and sidebar are drawn again (the signs are blank). */
    void built(ArenaRecord record, ServerLevel level) {
        if (!isLobby(record)) return;
        signs = Map.of();
        board = List.of();
        draw(record, level);
    }

    /** An arena is being removed: when it is the lobby, its board and sidebar go. */
    void removed(ArenaRecord record, ServerLevel level) {
        if (!isLobby(record)) return;
        for (var found : level.getEntitiesOfClass(Display.TextDisplay.class, area(record), e -> e.entityTags().contains(DISPLAY_TAG)))
            found.discard();
        boardEntity = null;
        sidebarBoard.hide();
        sidebar = null;
    }

    private static boolean isLobby(ArenaRecord record) { return record.name().equals(ArenaLobbyStations.LOBBY_ARENA); }

    /** A board loaded from a chunk file that this run did not place: left from an earlier run or a duplicate. */
    boolean staleBoard(Entity entity) {
        return entity instanceof Display.TextDisplay && entity.entityTags().contains(DISPLAY_TAG)
                && !entity.getUUID().equals(boardEntity);
    }

    void close() {
        sessions.clear();
        greetings.clear();
        arrivals.clear();
        strips.clear();
    }
}
