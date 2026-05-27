package me.badpa.dimswap.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.badpa.dimswap.DimSwap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Custom JSON config at config/dimswap.json. Reloadable via /dimswap reload.
 *
 * Example file:
 * <pre>
 * {
 *   "groups": {
 *     "default":  ["minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"],
 *     "creative": ["dimswap_creative:flat"]
 *   },
 *   "save": {
 *     "enderChest": true, "xp": true, "effects": true, "food": true,
 *     "air": true, "fire": true, "health": false, "gamemode": true,
 *     "position": true, "curios": true
 *   },
 *   "aliases": [
 *     {"name": "creative", "dimension": "dimswap_creative:flat", "gamemode": "creative", "permissionLevel": 0},
 *     {"name": "survival", "dimension": "minecraft:overworld",   "gamemode": "survival", "permissionLevel": 0}
 *   ]
 * }
 * </pre>
 */
public final class Config {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path CONFIG_PATH = FMLPaths.CONFIGDIR.get().resolve("dimswap.json");

    private static Map<String, List<ResourceKey<Level>>> groups = new LinkedHashMap<>();
    private static Map<ResourceKey<Level>, String> dimensionToGroup = new HashMap<>();
    private static SaveFlags save = new SaveFlags();
    private static List<Alias> aliases = new ArrayList<>();
    private static Map<String, String> tabLabels = new HashMap<>();
    private static Map<String, Map<String, Boolean>> groupOverrides = new HashMap<>();

    private Config() {}

    /** Load (or create with defaults) the config file. */
    public static synchronized void load() {
        try {
            if (!Files.exists(CONFIG_PATH)) {
                writeDefaults();
            }
            String text = Files.readString(CONFIG_PATH);
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            parse(root);
            DimSwap.LOGGER.info("DimSwap config loaded: {} groups, {} aliases", groups.size(), aliases.size());
        } catch (Exception e) {
            DimSwap.LOGGER.error("Failed to load DimSwap config — using defaults", e);
            applyDefaults();
        }
    }

    private static void writeDefaults() throws IOException {
        Files.createDirectories(CONFIG_PATH.getParent());
        String defaults = """
                {
                  "groups": {
                    "default":  ["minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"]
                  },
                  "save": {
                    "enderChest": true,
                    "xp": true,
                    "effects": true,
                    "food": true,
                    "air": true,
                    "fire": true,
                    "health": false,
                    "gamemode": true,
                    "position": true,
                    "curios": true
                  },
                  "aliases": []
                }
                """;
        Files.writeString(CONFIG_PATH, defaults);
    }

    private static void parse(JsonObject root) {
        Map<String, List<ResourceKey<Level>>> newGroups = new LinkedHashMap<>();
        Map<ResourceKey<Level>, String> newDimToGroup = new HashMap<>();

        if (root.has("groups") && root.get("groups").isJsonObject()) {
            JsonObject groupsObj = root.getAsJsonObject("groups");
            for (var entry : groupsObj.entrySet()) {
                String groupName = entry.getKey();
                List<ResourceKey<Level>> dims = new ArrayList<>();
                if (entry.getValue().isJsonArray()) {
                    for (var dimElem : entry.getValue().getAsJsonArray()) {
                        ResourceLocation rl = ResourceLocation.tryParse(dimElem.getAsString());
                        if (rl != null) {
                            ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, rl);
                            dims.add(key);
                            newDimToGroup.put(key, groupName);
                        }
                    }
                }
                newGroups.put(groupName, dims);
            }
        }
        groups = newGroups;
        dimensionToGroup = newDimToGroup;

        SaveFlags newSave = new SaveFlags();
        if (root.has("save") && root.get("save").isJsonObject()) {
            JsonObject s = root.getAsJsonObject("save");
            newSave.enderChest = asBool(s, "enderChest", true);
            newSave.xp         = asBool(s, "xp", true);
            newSave.effects    = asBool(s, "effects", true);
            newSave.food       = asBool(s, "food", true);
            newSave.air        = asBool(s, "air", true);
            newSave.fire       = asBool(s, "fire", true);
            newSave.health     = asBool(s, "health", false);
            newSave.gamemode   = asBool(s, "gamemode", true);
            newSave.position   = asBool(s, "position", true);
            newSave.curios     = asBool(s, "curios", true);
        }
        save = newSave;

        List<Alias> newAliases = new ArrayList<>();
        if (root.has("aliases") && root.get("aliases").isJsonArray()) {
            for (var elem : root.getAsJsonArray("aliases")) {
                if (!elem.isJsonObject()) continue;
                JsonObject a = elem.getAsJsonObject();
                String name = a.has("name") ? a.get("name").getAsString() : null;
                String type = a.has("type") ? a.get("type").getAsString() : "go";
                // "go" aliases use "dimension"; "clone" aliases use "source"
                String dim = a.has("dimension") ? a.get("dimension").getAsString()
                        : (a.has("source") ? a.get("source").getAsString() : null);
                String gm = a.has("gamemode") ? a.get("gamemode").getAsString() : null;
                int permLevel = a.has("permissionLevel") ? a.get("permissionLevel").getAsInt() : 0;
                if (name == null || dim == null) continue;
                ResourceLocation rl = ResourceLocation.tryParse(dim);
                if (rl == null) continue;
                newAliases.add(new Alias(name, type, ResourceKey.create(Registries.DIMENSION, rl), gm, permLevel));
            }
        }
        aliases = newAliases;

        Map<String, String> newLabels = new HashMap<>();
        if (root.has("tabLabels") && root.get("tabLabels").isJsonObject()) {
            JsonObject obj = root.getAsJsonObject("tabLabels");
            for (var entry : obj.entrySet()) {
                if (entry.getValue().isJsonPrimitive()) {
                    newLabels.put(entry.getKey(), entry.getValue().getAsString());
                }
            }
        }
        tabLabels = newLabels;

        Map<String, Map<String, Boolean>> newOverrides = new HashMap<>();
        if (root.has("groupOverrides") && root.get("groupOverrides").isJsonObject()) {
            JsonObject all = root.getAsJsonObject("groupOverrides");
            for (var groupEntry : all.entrySet()) {
                if (!groupEntry.getValue().isJsonObject()) continue;
                Map<String, Boolean> flags = new HashMap<>();
                for (var flagEntry : groupEntry.getValue().getAsJsonObject().entrySet()) {
                    if (flagEntry.getValue().isJsonPrimitive()) {
                        flags.put(flagEntry.getKey(), flagEntry.getValue().getAsBoolean());
                    }
                }
                newOverrides.put(groupEntry.getKey(), flags);
            }
        }
        groupOverrides = newOverrides;
    }

    private static boolean asBool(JsonObject o, String k, boolean d) {
        return o.has(k) ? o.get(k).getAsBoolean() : d;
    }

    private static void applyDefaults() {
        groups = new LinkedHashMap<>();
        groups.put("default", List.of(
                ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse("minecraft:overworld")),
                ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse("minecraft:the_nether")),
                ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse("minecraft:the_end"))
        ));
        dimensionToGroup = new HashMap<>();
        for (ResourceKey<Level> k : groups.get("default")) dimensionToGroup.put(k, "default");
        save = new SaveFlags();
        aliases = new ArrayList<>();
    }

    /** Returns the group name a dimension belongs to (or "default" if unassigned). */
    public static String groupForDim(ResourceKey<Level> dim) {
        return dimensionToGroup.getOrDefault(dim, "default");
    }

    public static SaveFlags save() { return save; }
    public static List<Alias> aliases() { return Collections.unmodifiableList(aliases); }
    public static Map<String, List<ResourceKey<Level>>> groups() { return Collections.unmodifiableMap(groups); }

    /** Returns the tab-list label for a group, or null if none configured (caller decides fallback). */
    public static String tabLabel(String group) { return tabLabels.get(group); }

    /**
     * Returns the effective save-flag for a group: per-group override if set,
     * otherwise the global default. Used by capture/apply to know which fields
     * to persist for which group.
     */
    public static SaveFlags saveForGroup(String group) {
        Map<String, Boolean> overrides = groupOverrides.get(group);
        if (overrides == null || overrides.isEmpty()) return save;
        SaveFlags merged = new SaveFlags();
        merged.enderChest = overrides.getOrDefault("enderChest", save.enderChest);
        merged.xp         = overrides.getOrDefault("xp",         save.xp);
        merged.effects    = overrides.getOrDefault("effects",    save.effects);
        merged.food       = overrides.getOrDefault("food",       save.food);
        merged.air        = overrides.getOrDefault("air",        save.air);
        merged.fire       = overrides.getOrDefault("fire",       save.fire);
        merged.health     = overrides.getOrDefault("health",     save.health);
        merged.gamemode   = overrides.getOrDefault("gamemode",   save.gamemode);
        merged.position   = overrides.getOrDefault("position",   save.position);
        merged.curios     = overrides.getOrDefault("curios",     save.curios);
        return merged;
    }

    public static final class SaveFlags {
        public boolean enderChest = true;
        public boolean xp = true;
        public boolean effects = true;
        public boolean food = true;
        public boolean air = true;
        public boolean fire = true;
        public boolean health = false;
        public boolean gamemode = true;
        public boolean position = true;
        public boolean curios = true;
    }

    /**
     * @param type "go" for teleport-and-swap-state aliases (uses {@code dimension} + {@code gamemode}),
     *             or "clone" for clone-from aliases (uses {@code dimension} as the source).
     */
    public record Alias(String name, String type, ResourceKey<Level> dimension, String gamemode, int permissionLevel) {}
}
