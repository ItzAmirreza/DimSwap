package me.badpa.dimswap.commands;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import me.badpa.dimswap.DimSwap;
import me.badpa.dimswap.config.Config;
import me.badpa.dimswap.data.StateStore;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.TickTask;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

public class DimSwapCommands {

    @SubscribeEvent
    public void register(RegisterCommandsEvent event) {
        CommandDispatcher<CommandSourceStack> d = event.getDispatcher();

        d.register(Commands.literal("dimswap")
                .requires(s -> s.hasPermission(2))
                .then(Commands.literal("go")
                        .then(Commands.argument("dim", DimensionArgument.dimension())
                                .executes(DimSwapCommands::executeGo)
                                .then(Commands.argument("gamemode", StringArgumentType.word())
                                        .executes(DimSwapCommands::executeGoWithGamemode))))
                .then(Commands.literal("reload")
                        .executes(DimSwapCommands::executeReload))
                .then(Commands.literal("status")
                        .executes(DimSwapCommands::executeStatusSelf)
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(DimSwapCommands::executeStatusOther)))
                .then(Commands.literal("reset")
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("group", StringArgumentType.word())
                                        .executes(DimSwapCommands::executeReset))))
                .then(Commands.literal("clone-from")
                        .requires(s -> s.hasPermission(4))
                        .then(Commands.argument("source", DimensionArgument.dimension())
                                .executes(DimSwapCommands::executeCloneFrom))));

        // Register config-driven aliases. Restart server to refresh after editing aliases.
        for (Config.Alias alias : Config.aliases()) {
            d.register(Commands.literal(alias.name())
                    .requires(s -> s.hasPermission(alias.permissionLevel()))
                    .executes(ctx -> runAlias(ctx, alias)));
        }
    }

    private static int runAlias(CommandContext<CommandSourceStack> ctx, Config.Alias alias) {
        if ("clone".equals(alias.type())) {
            return runCloneAlias(ctx, alias);
        }
        return runGoAlias(ctx, alias);
    }

    private static int executeGo(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        ServerLevel target = DimensionArgument.getDimension(ctx, "dim");
        return teleport(p, target, null);
    }

    private static int executeGoWithGamemode(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        ServerLevel target = DimensionArgument.getDimension(ctx, "dim");
        String gm = StringArgumentType.getString(ctx, "gamemode");
        return teleport(p, target, gm);
    }

    private static int executeReload(CommandContext<CommandSourceStack> ctx) {
        Config.load();
        ctx.getSource().sendSuccess(() -> Component.literal(
                "DimSwap config reloaded. (Restart the server to pick up new aliases.)"), true);
        return 1;
    }

    private static int executeStatusSelf(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer p = ctx.getSource().getPlayerOrException();
        return reportStatus(ctx, p);
    }

    private static int executeStatusOther(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerPlayer p = EntityArgument.getPlayer(ctx, "player");
        return reportStatus(ctx, p);
    }

    private static int reportStatus(CommandContext<CommandSourceStack> ctx, ServerPlayer p) {
        ResourceKey<Level> dim = p.level().dimension();
        String currentGroup = Config.groupForDim(dim);
        StringBuilder sb = new StringBuilder();
        sb.append("DimSwap status for ").append(p.getName().getString()).append(":\n");
        sb.append("  Current dim: ").append(dim.location()).append(" (group: ").append(currentGroup).append(")\n");
        sb.append("  Saved snapshots:");
        boolean any = false;
        for (String g : Config.groups().keySet()) {
            if (StateStore.has(p, g)) {
                sb.append(" ").append(g);
                any = true;
            }
        }
        if (!any) sb.append(" (none)");
        ctx.getSource().sendSuccess(() -> Component.literal(sb.toString()), false);
        return 1;
    }

    private static int executeReset(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        Collection<ServerPlayer> players = EntityArgument.getPlayers(ctx, "player");
        String group = StringArgumentType.getString(ctx, "group");
        for (ServerPlayer p : players) {
            StateStore.clear(p, group);
        }
        int n = players.size();
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Cleared DimSwap snapshot '" + group + "' for " + n + " player(s)."), true);
        return n;
    }

    private static int runGoAlias(CommandContext<CommandSourceStack> ctx, Config.Alias alias) {
        try {
            ServerPlayer p = ctx.getSource().getPlayerOrException();
            ServerLevel target = ctx.getSource().getServer().getLevel(alias.dimension());
            if (target == null) {
                ctx.getSource().sendFailure(Component.literal(
                        "Dimension does not exist: " + alias.dimension().location()));
                return 0;
            }
            return teleport(p, target, alias.gamemode());
        } catch (CommandSyntaxException e) {
            ctx.getSource().sendFailure(Component.literal(e.getMessage()));
            return 0;
        }
    }

    private static int runCloneAlias(CommandContext<CommandSourceStack> ctx, Config.Alias alias) {
        ServerLevel source = ctx.getSource().getServer().getLevel(alias.dimension());
        if (source == null) {
            ctx.getSource().sendFailure(Component.literal(
                    "Clone source dimension does not exist: " + alias.dimension().location()));
            return 0;
        }
        return performClone(ctx, source);
    }

    /**
     * Clone all chunks of {@code source} into the first non-default group's
     * first dimension (the "creative" target). Requires op-level 4. The server
     * must be restarted afterwards for cloned chunks to take effect.
     */
    private static int executeCloneFrom(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        ServerLevel source = DimensionArgument.getDimension(ctx, "source");
        return performClone(ctx, source);
    }

    private static int performClone(CommandContext<CommandSourceStack> ctx, ServerLevel source) {
        MinecraftServer server = ctx.getSource().getServer();

        // Pick the first non-default group's first dimension as target
        ResourceKey<Level> targetKey = null;
        for (var entry : Config.groups().entrySet()) {
            if (!"default".equals(entry.getKey()) && !entry.getValue().isEmpty()) {
                targetKey = entry.getValue().get(0);
                break;
            }
        }
        if (targetKey == null) {
            ctx.getSource().sendFailure(Component.literal(
                    "DimSwap: no non-default group is configured. Edit config/dimswap.json."));
            return 0;
        }

        ServerLevel target = server.getLevel(targetKey);
        if (target == null) {
            ctx.getSource().sendFailure(Component.literal(
                    "Target dimension not loaded: " + targetKey.location()));
            return 0;
        }
        if (source == target) {
            ctx.getSource().sendFailure(Component.literal("Source and target are the same dimension."));
            return 0;
        }

        final ResourceKey<Level> targetKeyFinal = targetKey;
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Cloning " + source.dimension().location() + " -> " + targetKeyFinal.location() +
                "... players in target dim will be teleported out."), true);

        // Move any players out of target dim before overwriting
        for (ServerPlayer p : new ArrayList<>(target.players())) {
            var spawn = source.getSharedSpawnPos();
            p.changeDimension(new DimensionTransition(
                    source,
                    new Vec3(spawn.getX() + 0.5, spawn.getY() + 0.1, spawn.getZ() + 0.5),
                    Vec3.ZERO, p.getYRot(), p.getXRot(),
                    DimensionTransition.DO_NOTHING));
            p.sendSystemMessage(Component.literal(
                    "[DimSwap] Moved out — creative dim is being re-cloned."));
        }

        // Flush all worlds to disk
        for (ServerLevel level : server.getAllLevels()) {
            try {
                level.save(null, true, false);
            } catch (Throwable t) {
                DimSwap.LOGGER.warn("save flush failed for {}", level.dimension().location(), t);
            }
        }

        // Lock saves while we copy
        for (ServerLevel level : server.getAllLevels()) level.noSave = true;
        try {
            Path sourceDir = dimensionPath(server, source);
            Path targetDir = dimensionPath(server, target);
            DimSwap.LOGGER.info("DimSwap clone: {} -> {}", sourceDir, targetDir);

            for (String folder : List.of("region", "entities", "poi")) {
                Path src = sourceDir.resolve(folder);
                Path dst = targetDir.resolve(folder);
                if (Files.exists(src)) {
                    deleteRecursive(dst);
                    Files.createDirectories(dst);
                    copyRecursive(src, dst);
                    DimSwap.LOGGER.info("  copied {}", folder);
                }
            }
        } catch (IOException e) {
            DimSwap.LOGGER.error("DimSwap clone failed", e);
            ctx.getSource().sendFailure(Component.literal("Clone failed: " + e.getMessage()));
            return 0;
        } finally {
            for (ServerLevel level : server.getAllLevels()) level.noSave = false;
        }

        // Drop a marker file the auto-restart wrapper watches for, then halt.
        Path flag = Path.of(".restart-requested");
        try {
            Files.deleteIfExists(flag);
            Files.createFile(flag);
            DimSwap.LOGGER.info("DimSwap: restart flag written to {}", flag.toAbsolutePath());
        } catch (IOException e) {
            DimSwap.LOGGER.warn("DimSwap: could not write restart flag — server will stop but not auto-restart", e);
        }

        final MinecraftServer srv = server;
        srv.getPlayerList().broadcastSystemMessage(
                Component.literal("[DimSwap] Clone complete. Server restarting in 5 seconds...")
                        .withStyle(ChatFormatting.YELLOW), false);
        ctx.getSource().sendSuccess(() -> Component.literal(
                "Clone complete. Server restarting in 5s."), true);

        srv.tell(new TickTask(srv.getTickCount() + 100, () -> {
            srv.getPlayerList().broadcastSystemMessage(
                    Component.literal("[DimSwap] Restarting now — see you in ~30 seconds.")
                            .withStyle(ChatFormatting.GOLD), false);
            srv.halt(false);
        }));
        return 1;
    }

    private static Path dimensionPath(MinecraftServer server, ServerLevel level) {
        ResourceKey<Level> key = level.dimension();
        Path worldDir = server.getWorldPath(LevelResource.ROOT);
        if (Level.OVERWORLD.equals(key)) return worldDir;
        if (Level.NETHER.equals(key))    return worldDir.resolve("DIM-1");
        if (Level.END.equals(key))       return worldDir.resolve("DIM1");
        return worldDir
                .resolve("dimensions")
                .resolve(key.location().getNamespace())
                .resolve(key.location().getPath());
    }

    private static void deleteRecursive(Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.delete(p); } catch (IOException ignored) {}
            });
        }
    }

    private static void copyRecursive(Path src, Path dst) throws IOException {
        try (var stream = Files.walk(src)) {
            for (Path s : (Iterable<Path>) stream::iterator) {
                Path d = dst.resolve(src.relativize(s));
                if (Files.isDirectory(s)) {
                    Files.createDirectories(d);
                } else {
                    Files.copy(s, d, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    /**
     * Teleport the player to {@code target}. If the dimension differs from their
     * current one, this fires {@link net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerChangedDimensionEvent}
     * which our DimensionChangeHandler intercepts to swap state.
     */
    private static int teleport(ServerPlayer p, ServerLevel target, String gamemode) {
        ServerLevel current = p.serverLevel();
        if (current.dimension().equals(target.dimension())) {
            p.sendSystemMessage(Component.literal("Already in " + target.dimension().location()));
            return 0;
        }

        // Use the player's CURRENT coordinates — if a saved position exists for
        // the target group, PlayerState.apply() will move them to it afterwards.
        // Otherwise they land at the same x/y/z in the target dim (useful for
        // overworld-clone style setups).
        Vec3 pos = new Vec3(p.getX(), p.getY(), p.getZ());
        p.changeDimension(new DimensionTransition(
                target, pos, Vec3.ZERO, p.getYRot(), p.getXRot(),
                DimensionTransition.DO_NOTHING));

        if (gamemode != null && !gamemode.isBlank()) {
            GameType gm = GameType.byName(gamemode, null);
            if (gm != null) {
                p.setGameMode(gm);
            } else {
                p.sendSystemMessage(Component.literal("Unknown gamemode: " + gamemode));
            }
        }

        DimSwap.LOGGER.debug("DimSwap: teleported {} -> {}",
                p.getName().getString(), target.dimension().location());
        return 1;
    }
}
