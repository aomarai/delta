package com.aomarai.delta.client.ui.palette;

import com.aomarai.delta.DeltaMod;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.world.level.block.Block;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;
import org.jspecify.annotations.NullMarked;

/**
 * The reloadable block list (M11, #231): on every resource reload,
 * enumerates {@link BuiltInRegistries#BLOCK} and rebuilds the
 * {@link PaletteIndex} held in {@link #currentIndex()}. The palette
 * window reads the current index; reloads are cheap (one pass over
 * the registry) and the index is immutable once built.
 */
@EventBusSubscriber(modid = DeltaMod.MODID, value = Dist.CLIENT)
@NullMarked
public final class PaletteReloadListener implements PreparableReloadListener {

    private static PaletteIndex currentIndex = PaletteIndex.build(List.of());

    private PaletteReloadListener() {}

    @SubscribeEvent
    public static void onAddReloadListener(AddClientReloadListenersEvent event) {
        event.addListener(Identifier.fromNamespaceAndPath(DeltaMod.MODID, "palette"),
                new PaletteReloadListener());
    }

    /** The index from the last reload (empty before the first). */
    public static PaletteIndex currentIndex() {
        return currentIndex;
    }

    @Override
    public CompletableFuture<Void> reload(SharedState sharedState, Executor backgroundExecutor,
            PreparationBarrier preparationBarrier, Executor gameThreadExecutor) {
        List<PaletteEntry> entries = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK.stream().toList()) {
            Identifier key = BuiltInRegistries.BLOCK.getKey(block);
            if (key == null) {
                continue;
            }
            entries.add(new PaletteEntry(key.toString(),
                    block.getName().getString(), List.of()));
        }
        currentIndex = PaletteIndex.build(entries);
        DeltaMod.LOGGER.info("Delta palette index rebuilt: {} blocks", entries.size());
        return CompletableFuture.completedFuture(null);
    }
}
