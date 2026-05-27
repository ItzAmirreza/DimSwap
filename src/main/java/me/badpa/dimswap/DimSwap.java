package me.badpa.dimswap;

import com.mojang.logging.LogUtils;
import me.badpa.dimswap.commands.DimSwapCommands;
import me.badpa.dimswap.config.Config;
import me.badpa.dimswap.events.DimensionChangeHandler;
import me.badpa.dimswap.events.TabListHandler;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(DimSwap.MODID)
public class DimSwap {
    public static final String MODID = "dimswap";
    public static final Logger LOGGER = LogUtils.getLogger();

    /** True if Curios is loaded; checked lazily in CuriosCompat. */
    public static boolean curiosLoaded = false;

    public DimSwap(IEventBus modBus, ModContainer container) {
        modBus.addListener(this::commonSetup);

        Config.load();

        NeoForge.EVENT_BUS.register(new DimensionChangeHandler());
        NeoForge.EVENT_BUS.register(new DimSwapCommands());
        NeoForge.EVENT_BUS.register(new TabListHandler());

        LOGGER.info("DimSwap {} loaded", container.getModInfo().getVersion());
    }

    private void commonSetup(FMLCommonSetupEvent event) {
        curiosLoaded = ModList.get().isLoaded("curios");
        LOGGER.info("Curios detected: {} (Curios slots {} be swapped on dimension change)",
                curiosLoaded, curiosLoaded ? "will" : "will NOT");
    }
}
