package com.vulpine.mcb.core.arena.kit;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The kit library: the four built-in kits (read-only) plus the custom kits saved in one JSON file. The file is read
 * again when it changes on disk and written atomically (a temporary file, then a replace), so a crash never leaves a
 * half-written library. One instance serves one file; calls are synchronized.
 */
public final class KitLibrary {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final int WRITE_ATTEMPTS = 5;

    private final Path path;
    private final Clock clock;
    private final Map<String, StoredKit> custom = new LinkedHashMap<>();
    private long loadedStamp = Long.MIN_VALUE;

    public KitLibrary(Path path) {
        this(path, Clock.systemUTC());
    }

    public KitLibrary(Path path, Clock clock) {
        this.path = path;
        this.clock = clock;
    }

    public Path path() {
        return path;
    }

    // ---- reads ----------------------------------------------------------------------------------------------

    public synchronized List<StoredKit> listKits() {
        reload();
        var out = new ArrayList<StoredKit>();
        BuiltinKits.all().forEach(k -> out.add(builtin(k)));
        custom.values().stream()
                .sorted(Comparator.comparing((StoredKit k) -> k.name().toLowerCase(Locale.ROOT)).thenComparing(StoredKit::id))
                .forEach(out::add);
        return out;
    }

    public synchronized boolean hasKit(String id) {
        var key = normalize(id);
        if (key == null) return false;
        reload();
        return BuiltinKits.isBuiltin(key) || custom.containsKey(key);
    }

    public synchronized StoredKit getKit(String id) {
        var key = normalize(id);
        if (key == null) throw new KitError("not_found", "Kit id is required");
        return lookup(key);
    }

    public synchronized List<String> kitIds() {
        return listKits().stream().map(StoredKit::id).toList();
    }

    // ---- writes ---------------------------------------------------------------------------------------------

    public synchronized StoredKit create(JsonElement spec) {
        reload();
        var kit = KitValidator.validateOrThrow(spec);
        String id;
        if (kit.id() != null) {
            if (BuiltinKits.isBuiltin(kit.id())) {
                throw new KitError("readonly_builtin", "Kit id '" + kit.id() + "' is reserved for a built-in class");
            }
            if (custom.containsKey(kit.id())) {
                throw new KitError("duplicate_id", "A kit with id '" + kit.id() + "' already exists");
            }
            id = kit.id();
        } else {
            id = uniqueId(slugify(kit.name()));
        }
        var now = now();
        var stored = new StoredKit(id, kit.name(), kit.description(), kit.items(), false, now, now);
        custom.put(id, stored);
        persist();
        return stored;
    }

    public synchronized StoredKit update(String id, JsonElement spec) {
        reload();
        var key = normalize(id);
        if (key == null) throw new KitError("not_found", "Kit id is required");
        if (BuiltinKits.isBuiltin(key)) throw new KitError("readonly_builtin", "Built-in kit '" + key + "' cannot be changed");
        var existing = custom.get(key);
        if (existing == null) throw new KitError("not_found", "Unknown kit '" + key + "'");
        var kit = KitValidator.validateOrThrow(spec);
        if (kit.id() != null && !kit.id().equals(key)) {
            throw new KitValidationError(List.of(
                    new Issue(KitValidationError.CODE, "Cannot change kit id from " + key + " to " + kit.id())));
        }
        var stored = new StoredKit(key, kit.name(), kit.description(), kit.items(), false, existing.createdAt(), now());
        custom.put(key, stored);
        persist();
        return stored;
    }

    public synchronized String delete(String id) {
        reload();
        var key = normalize(id);
        if (key == null) throw new KitError("not_found", "Kit id is required");
        if (BuiltinKits.isBuiltin(key)) throw new KitError("readonly_builtin", "Built-in kit '" + key + "' cannot be deleted");
        if (custom.remove(key) == null) throw new KitError("not_found", "Unknown kit '" + key + "'");
        persist();
        return key;
    }

    /** A copy of {@code source} as a new custom kit; the name defaults to "<name> Copy" cut to the name limit. */
    public synchronized StoredKit duplicate(String source, String newName, String newId, String description) {
        return cloneAndTweak(source, newName, newId, description, KitTweak.NONE);
    }

    /** A copy of {@code source} with the tweak applied, validated as strictly as any new kit; nothing saved on failure. */
    public synchronized StoredKit cloneAndTweak(String source, String newName, String newId, String description,
            KitTweak tweak) {
        var base = getKit(source);
        var name = newName != null ? newName : cut(base.name() + " Copy", Limits.MAX_NAME_LEN);
        var items = tweak(base.items(), tweak);
        return create(KitJson.spec(newId, name, description != null ? description : base.description(), items));
    }

    // ---- internals ------------------------------------------------------------------------------------------

    private static List<GiveEntry> tweak(List<GiveEntry> source, KitTweak tweak) {
        var items = new ArrayList<GiveEntry>();
        for (var entry : source) {
            if (!tweak.removeItems().contains(entry.item())) items.add(entry);
        }
        for (int i = 0; i < items.size(); i++) {
            var replacement = tweak.replaceItems().get(items.get(i).item());
            if (replacement != null) items.set(i, replacement);
        }
        items.addAll(tweak.addItems());
        for (int i = 0; i < items.size(); i++) {
            var changes = tweak.enchantTweaks().get(items.get(i).item());
            if (changes == null) continue;
            var enchantments = new TreeMap<>(items.get(i).enchantments());
            changes.forEach((id, level) -> {
                if (level == null) enchantments.remove(id);
                else enchantments.put(id, level);
            });
            var old = items.get(i);
            items.set(i, new GiveEntry(old.item(), old.count(), enchantments, old.potion()));
        }
        return items;
    }

    private StoredKit lookup(String key) {
        reload();
        for (var kit : BuiltinKits.all()) {
            if (kit.id().equals(key)) return builtin(kit);
        }
        var stored = custom.get(key);
        if (stored == null) throw new KitError("not_found", "Unknown kit '" + key + "'");
        return stored;
    }

    private static StoredKit builtin(Kit kit) {
        return new StoredKit(kit.id(), kit.name(), kit.description(), kit.items(), true, null, null);
    }

    private static String normalize(String id) {
        if (id == null) return null;
        var key = id.trim().toLowerCase(Locale.ROOT);
        return key.isEmpty() ? null : key;
    }

    private String now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max);
    }

    static String slugify(String name) {
        var slug = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (slug.isEmpty()) slug = "kit";
        slug = cut(slug, 40).replaceAll("-+$", "");
        return slug.isEmpty() ? "kit" : slug;
    }

    private String uniqueId(String base) {
        var id = base;
        for (int n = 2; BuiltinKits.isBuiltin(id) || custom.containsKey(id); n++) id = base + "-" + n;
        return id;
    }

    private void reload() {
        long stamp;
        try {
            stamp = Files.exists(path) ? Files.getLastModifiedTime(path).toMillis() : -1L;
        } catch (IOException e) {
            throw new KitError("corrupt_store", "Cannot read the kit library " + path + ": " + e.getMessage());
        }
        if (stamp == loadedStamp) return;
        var loaded = new LinkedHashMap<String, StoredKit>();
        if (stamp >= 0) readInto(loaded);
        custom.clear();
        custom.putAll(loaded);
        loadedStamp = stamp;
    }

    private void readInto(Map<String, StoredKit> into) {
        JsonElement root;
        try {
            root = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
        } catch (IOException | JsonParseException e) {
            throw new KitError("corrupt_store", "The kit library " + path.getFileName() + " is not valid JSON: "
                    + e.getMessage());
        }
        if (!root.isJsonObject() || !root.getAsJsonObject().has("kits") || !root.getAsJsonObject().get("kits").isJsonObject()) {
            throw new KitError("corrupt_store", "The kit library " + path.getFileName() + " has no 'kits' object");
        }
        for (var e : root.getAsJsonObject().getAsJsonObject("kits").entrySet()) {
            var key = e.getKey();
            if (BuiltinKits.isBuiltin(key)) continue;
            if (!e.getValue().isJsonObject()) {
                throw new KitError("corrupt_store", "Stored kit '" + key + "' is not an object");
            }
            var obj = e.getValue().getAsJsonObject();
            var result = KitValidator.validate(obj);
            if (!result.ok()) {
                throw new KitError("corrupt_store", "Stored kit '" + key + "' is invalid: "
                        + String.join("; ", result.issues().stream().map(Issue::message).toList()));
            }
            var kit = result.kit();
            into.put(key, new StoredKit(key, kit.name(), kit.description(), kit.items(), false,
                    text(obj, "created_at"), text(obj, "updated_at")));
        }
    }

    private static String text(JsonObject obj, String key) {
        var el = obj.get(key);
        return el != null && el.isJsonPrimitive() ? el.getAsString() : null;
    }

    private void persist() {
        var kits = new JsonObject();
        custom.keySet().stream().sorted().forEach(id -> {
            var kit = custom.get(id);
            var o = new JsonObject();
            o.addProperty("created_at", kit.createdAt());
            o.addProperty("description", kit.description());
            o.addProperty("id", kit.id());
            o.add("items", KitJson.give(kit.items()));
            o.addProperty("name", kit.name());
            o.addProperty("updated_at", kit.updatedAt());
            kits.add(id, o);
        });
        var root = new JsonObject();
        root.add("kits", kits);
        root.addProperty("schema", KitJson.SCHEMA);
        root.addProperty("updated_at", now());
        var tmp = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            var parent = path.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(tmp, GSON.toJson(root) + "\n", StandardCharsets.UTF_8);
            replace(tmp);
            loadedStamp = Files.getLastModifiedTime(path).toMillis();
        } catch (IOException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException ignored) {
                // the write error below is the one that matters
            }
            throw new KitError("store_write_failed", "Cannot save the kit library: " + e.getMessage());
        }
    }

    /** Atomic replace; on Windows another process (a virus scanner, an editor) can hold the target for a moment. */
    private void replace(Path tmp) throws IOException {
        for (int attempt = 1; ; attempt++) {
            try {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                return;
            } catch (AccessDeniedException e) {
                if (attempt >= WRITE_ATTEMPTS) throw e;
                try {
                    Thread.sleep(40L * attempt);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
    }
}
