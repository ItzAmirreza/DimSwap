package me.badpa.dimswap.events;

import me.badpa.dimswap.DimSwap;
import me.badpa.dimswap.config.Config;
import me.badpa.dimswap.data.PlayerState;
import me.badpa.dimswap.data.StateStore;
import me.badpa.dimswap.events.TabListHandler;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.EnumSet;
import java.util.List;

/**
 * Save state of FROM-dim before the travel, restore TO-dim state after arrival.
 *
 * Save phase uses {@link EntityTravelToDimensionEvent} (pre-travel) so we capture
 * what the player actually had while still in the old dimension.
 * Restore phase uses {@link PlayerEvent.PlayerChangedDimensionEvent} (post-travel)
 * so we modify them on the new server-side context.
 */
public class DimensionChangeHandler {

    @SubscribeEvent
    public void onTravel(EntityTravelToDimensionEvent event) {
        if (event.isCanceled()) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;

        ResourceKey<Level> from = player.level().dimension();
        ResourceKey<Level> to = event.getDimension();
        String fromGroup = Config.groupForDim(from);
        String toGroup = Config.groupForDim(to);
        if (fromGroup.equals(toGroup)) return;

        try {
            PlayerState snap = PlayerState.capture(player, fromGroup);
            StateStore.save(player, fromGroup, snap);
            DimSwap.LOGGER.debug("DimSwap: saved state for {} in group '{}'",
                    player.getName().getString(), fromGroup);
        } catch (Throwable t) {
            DimSwap.LOGGER.error("DimSwap: failed to save state for {} in group '{}'",
                    player.getName().getString(), fromGroup, t);
        }
    }

    @SubscribeEvent
    public void onChanged(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;

        String fromGroup = Config.groupForDim(event.getFrom());
        String toGroup = Config.groupForDim(event.getTo());
        if (fromGroup.equals(toGroup)) return;

        try {
            PlayerState saved = StateStore.load(player, toGroup);
            if (saved != null) {
                saved.apply(player, toGroup);
                DimSwap.LOGGER.debug("DimSwap: restored state for {} in group '{}'",
                        player.getName().getString(), toGroup);
            } else {
                PlayerState.wipe(player, toGroup);
                DimSwap.LOGGER.debug("DimSwap: first visit — wiped state for {} entering group '{}'",
                        player.getName().getString(), toGroup);
            }
        } catch (Throwable t) {
            DimSwap.LOGGER.error("DimSwap: failed to restore state for {} in group '{}' — wiping defensively",
                    player.getName().getString(), toGroup, t);
            try { PlayerState.wipe(player, toGroup); } catch (Throwable ignored) {}
        }

        // Refresh tab-list. Broadcast immediately and again 2 ticks later — the
        // packet writer calls getTabListDisplayName which fires TabListNameFormat
        // (handled in TabListHandler), so each broadcast picks up the player's
        // CURRENT group from the freshly-resolved level().dimension().
        refreshTabList(player);
        var server = player.server;
        server.tell(new net.minecraft.server.TickTask(server.getTickCount() + 2,
                () -> refreshTabList(player)));
    }

    private static void refreshTabList(ServerPlayer player) {
        try {
            var packet = new ClientboundPlayerInfoUpdatePacket(
                    EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME),
                    List.of(player));
            player.server.getPlayerList().broadcastAll(packet);
        } catch (Throwable t) {
            DimSwap.LOGGER.debug("DimSwap: tab-list refresh failed (non-fatal)", t);
        }
    }
}
