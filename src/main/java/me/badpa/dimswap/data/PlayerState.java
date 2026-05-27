package me.badpa.dimswap.data;

import me.badpa.dimswap.DimSwap;
import me.badpa.dimswap.compat.CuriosCompat;
import me.badpa.dimswap.config.Config;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.GameType;

/**
 * A snapshot of a player's complete state, serializable to NBT.
 * Captures and applies all the bits we care about for cross-dimension isolation.
 */
public final class PlayerState {
    private final CompoundTag tag;

    private PlayerState(CompoundTag tag) {
        this.tag = tag;
    }

    public CompoundTag toNbt() { return tag; }
    public static PlayerState fromNbt(CompoundTag tag) { return new PlayerState(tag); }

    // ── Capture ──────────────────────────────────────────────────────────────

    public static PlayerState capture(ServerPlayer player, String group) {
        Config.SaveFlags flags = Config.saveForGroup(group);
        HolderLookup.Provider regs = player.registryAccess();
        CompoundTag t = new CompoundTag();

        // Vanilla main inventory (always saved — this is the core feature)
        ListTag inv = new ListTag();
        player.getInventory().save(inv);
        t.put("Inventory", inv);
        t.putInt("SelectedItemSlot", player.getInventory().selected);

        if (flags.enderChest) {
            ListTag ec = player.getEnderChestInventory().createTag(regs);
            t.put("EnderItems", ec);
        }

        if (flags.xp) {
            t.putInt("XpLevel", player.experienceLevel);
            t.putFloat("XpP", player.experienceProgress);
            t.putInt("XpTotal", player.totalExperience);
        }

        if (flags.effects) {
            ListTag effects = new ListTag();
            for (MobEffectInstance effect : player.getActiveEffects()) {
                Tag enc = MobEffectInstance.CODEC.encodeStart(NbtOps.INSTANCE, effect).result().orElse(null);
                if (enc != null) effects.add(enc);
            }
            t.put("ActiveEffects", effects);
        }

        if (flags.food) {
            FoodData fd = player.getFoodData();
            CompoundTag food = new CompoundTag();
            food.putInt("foodLevel", fd.getFoodLevel());
            food.putFloat("foodSaturationLevel", fd.getSaturationLevel());
            food.putFloat("foodExhaustionLevel", fd.getExhaustionLevel());
            t.put("Food", food);
        }

        if (flags.air)    t.putInt("Air", player.getAirSupply());
        if (flags.fire)   t.putInt("Fire", player.getRemainingFireTicks());
        if (flags.health) t.putFloat("Health", player.getHealth());

        if (flags.gamemode) {
            t.putString("GameMode", player.gameMode.getGameModeForPlayer().getName());
        }

        if (flags.position) {
            CompoundTag pos = new CompoundTag();
            pos.putString("Dim", player.level().dimension().location().toString());
            pos.putDouble("X", player.getX());
            pos.putDouble("Y", player.getY());
            pos.putDouble("Z", player.getZ());
            pos.putFloat("Yaw", player.getYRot());
            pos.putFloat("Pitch", player.getXRot());
            t.put("Pos", pos);
        }

        // Optional Curios capability
        if (flags.curios && DimSwap.curiosLoaded) {
            try {
                Tag curios = CuriosCompat.save(player);
                if (curios != null) t.put("Curios", curios);
            } catch (Throwable th) {
                DimSwap.LOGGER.error("DimSwap: Curios save failed (continuing without)", th);
            }
        }

        return new PlayerState(t);
    }

    // ── Apply ────────────────────────────────────────────────────────────────

    public void apply(ServerPlayer player, String group) {
        Config.SaveFlags flags = Config.saveForGroup(group);
        HolderLookup.Provider regs = player.registryAccess();

        // Wipe live state first to ensure a clean slate
        wipe(player, group);

        if (tag.contains("Inventory", Tag.TAG_LIST)) {
            player.getInventory().load(tag.getList("Inventory", Tag.TAG_COMPOUND));
        }
        if (tag.contains("SelectedItemSlot", Tag.TAG_INT)) {
            player.getInventory().selected = Math.max(0, Math.min(8, tag.getInt("SelectedItemSlot")));
        }

        if (flags.enderChest && tag.contains("EnderItems", Tag.TAG_LIST)) {
            player.getEnderChestInventory().fromTag(tag.getList("EnderItems", Tag.TAG_COMPOUND), regs);
        }

        if (flags.xp) {
            if (tag.contains("XpLevel"))   player.experienceLevel    = tag.getInt("XpLevel");
            if (tag.contains("XpP"))       player.experienceProgress = tag.getFloat("XpP");
            if (tag.contains("XpTotal"))   player.totalExperience    = tag.getInt("XpTotal");
        }

        if (flags.effects && tag.contains("ActiveEffects", Tag.TAG_LIST)) {
            for (Tag t : tag.getList("ActiveEffects", Tag.TAG_COMPOUND)) {
                MobEffectInstance.CODEC.parse(NbtOps.INSTANCE, t).result().ifPresent(player::addEffect);
            }
        }

        if (flags.food && tag.contains("Food", Tag.TAG_COMPOUND)) {
            CompoundTag food = tag.getCompound("Food");
            FoodData fd = player.getFoodData();
            if (food.contains("foodLevel"))            fd.setFoodLevel(food.getInt("foodLevel"));
            if (food.contains("foodSaturationLevel"))  fd.setSaturation(food.getFloat("foodSaturationLevel"));
            if (food.contains("foodExhaustionLevel"))  fd.setExhaustion(food.getFloat("foodExhaustionLevel"));
        }

        if (flags.air  && tag.contains("Air"))    player.setAirSupply(tag.getInt("Air"));
        if (flags.fire && tag.contains("Fire"))   player.setRemainingFireTicks(tag.getInt("Fire"));
        if (flags.health && tag.contains("Health")) player.setHealth(tag.getFloat("Health"));

        if (flags.gamemode && tag.contains("GameMode", Tag.TAG_STRING)) {
            GameType gm = GameType.byName(tag.getString("GameMode"), GameType.SURVIVAL);
            player.setGameMode(gm);
        }

        if (flags.curios && DimSwap.curiosLoaded && tag.contains("Curios")) {
            try {
                CuriosCompat.load(player, tag.get("Curios"));
            } catch (Throwable th) {
                DimSwap.LOGGER.error("DimSwap: Curios load failed", th);
            }
        }

        // Teleport to saved position (player is already in the new dim — just move them within it)
        if (flags.position && tag.contains("Pos", Tag.TAG_COMPOUND)) {
            CompoundTag pos = tag.getCompound("Pos");
            String dimStr = pos.getString("Dim");
            ResourceLocation rl = ResourceLocation.tryParse(dimStr);
            if (rl != null) {
                ResourceKey<Level> targetDim = ResourceKey.create(Registries.DIMENSION, rl);
                if (player.level().dimension().equals(targetDim)) {
                    player.connection.teleport(
                            pos.getDouble("X"), pos.getDouble("Y"), pos.getDouble("Z"),
                            pos.getFloat("Yaw"), pos.getFloat("Pitch")
                    );
                }
            }
        }
    }

    // ── Wipe ─────────────────────────────────────────────────────────────────

    /**
     * Clear all swappable state on the player. Used when entering a group for the
     * first time, or as a defensive fallback when restore fails.
     */
    public static void wipe(ServerPlayer player, String group) {
        Config.SaveFlags flags = Config.saveForGroup(group);

        player.getInventory().clearContent();
        player.containerMenu.broadcastChanges();
        player.getInventory().setChanged();

        if (flags.enderChest) {
            player.getEnderChestInventory().clearContent();
        }

        if (flags.xp) {
            player.experienceLevel = 0;
            player.experienceProgress = 0f;
            player.totalExperience = 0;
        }

        if (flags.effects) {
            player.removeAllEffects();
        }

        if (flags.food) {
            FoodData fd = player.getFoodData();
            fd.setFoodLevel(20);
            fd.setSaturation(5f);
            fd.setExhaustion(0f);
        }

        if (flags.air)    player.setAirSupply(player.getMaxAirSupply());
        if (flags.fire)   player.setRemainingFireTicks(0);
        if (flags.health) player.setHealth(player.getMaxHealth());

        if (flags.curios && DimSwap.curiosLoaded) {
            try { CuriosCompat.clear(player); }
            catch (Throwable th) { DimSwap.LOGGER.error("DimSwap: Curios wipe failed", th); }
        }
    }
}
