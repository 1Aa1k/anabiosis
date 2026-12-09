package dev.aa1k.anabiosis;

import com.mojang.serialization.Codec;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Anabiosis implements ModInitializer {
	public static final String MOD_ID = "anabiosis";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	// Game time (per-world) when the chunk was last live: stamped at load and at
	// unload. Elapsed unloaded time = gameTime(load) - stamp(unload). A crash that
	// skips the unload event leaves the load-time stamp, which overcounts by the
	// loaded duration - acceptable, and strictly bounded by max-ticks-per-block.
	public static final AttachmentType<Long> LAST_LIVE_TIME = AttachmentRegistry.createPersistent(
			Identifier.fromNamespaceAndPath(MOD_ID, "last_live_time"), Codec.LONG);

	// Per-chunk observed farm output rates, keyed by hopper position.
	public static final AttachmentType<java.util.List<FarmRateRecorder.Entry>> FARM_RATES =
			AttachmentRegistry.createPersistent(
					Identifier.fromNamespaceAndPath(MOD_ID, "farm_rates"), FarmRateRecorder.RATES_CODEC);

	// Per-level sim region markers (packed BlockPos longs).
	public static final AttachmentType<java.util.List<Long>> SIM_MARKERS =
			AttachmentRegistry.createPersistent(
					Identifier.fromNamespaceAndPath(MOD_ID, "sim_markers"), Codec.LONG.listOf());

	@Override
	public void onInitialize() {
		AnabiosisConfig config = AnabiosisConfig.load(FabricLoader.getInstance().getConfigDir());
		FarmRateRecorder.init(config);
		SimRegionManager.init(config);
		ReplayEngine.init(config);
		CatchupEngine engine = new CatchupEngine(config);

		net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED
				.register(SimRegionManager::onServerStarted);
		net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register(
				(dispatcher, registryAccess, environment) -> SimCommand.register(dispatcher, config));

		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, newlyGenerated) -> {
			if (newlyGenerated) {
				return;
			}
			Long stamp = chunk.getAttached(LAST_LIVE_TIME);
			if (stamp != null) {
				long elapsed = level.getGameTime() - stamp;
				if (elapsed >= config.minElapsedTicks) {
					engine.enqueue(level, chunk.getPos(), elapsed);
					ReplayEngine.maybeStart(level, chunk, elapsed);
				}
			}
			chunk.setAttached(LAST_LIVE_TIME, level.getGameTime());
		});

		ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) ->
				chunk.setAttached(LAST_LIVE_TIME, level.getGameTime()));

		ServerTickEvents.END_LEVEL_TICK.register(level -> {
			engine.tick(level);
			ReplayEngine.tick(level);
		});

		LOGGER.info("Anabiosis initialized: catch-up {} ticks/block max, {} chunks/tick",
				config.maxTicksPerBlock, config.chunksPerTick);
	}
}
