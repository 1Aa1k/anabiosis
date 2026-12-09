package dev.aa1k.anabiosis;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public class AnabiosisConfig {
	private static final String FILE_NAME = "anabiosis.properties";

	// Hard cap on catch-up random ticks applied to a single block; also bounds the
	// work a chunk unloaded for weeks can demand. 96 makes full growth from stage 0
	// near-certain even for crowded crops (~0.15 growth chance per random tick, so
	// ~14 expected stages vs the 7 wheat needs); 48 left half a test farm 1-2 short.
	public int maxTicksPerBlock = 96;

	// Reloads under this many game ticks are ignored (players hopping in and out of
	// render distance would otherwise queue no-op work). 1200 = 1 minute.
	public int minElapsedTicks = 1200;

	// Catch-up jobs processed per world tick; keeps a mass-reload (server start,
	// elytra flight home) from stalling the tick loop.
	public int chunksPerTick = 4;

	public boolean crops = true;       // wheat, carrots, potatoes, beetroot, pumpkin/melon stems
	public boolean netherWart = true;
	public boolean berries = true;     // sweet berry bushes
	public boolean saplings = true;    // may grow into trees on reload
	public boolean canes = true;       // sugar cane, cactus, bamboo
	public boolean cocoa = true;
	public boolean kelp = true;        // kelp, cave vines (glow berries), twisting/weeping vines
	public boolean amethyst = true;    // budding amethyst grows clusters
	// Copper oxidation changes how builds look, so it is opt-in.
	public boolean copper = false;

	// Timer-driven block entities, advanced arithmetically (only the machine's own
	// slots; hopper refill chains are sim regions' job). Smelting XP banks normally.
	public boolean furnaces = true;    // furnace, blast furnace, smoker
	public boolean brewing = true;

	// Black-box farm recorder: measures hopper->container throughput while loaded,
	// credits rate x elapsed on reload. OFF by default - it is gameable by feeding
	// hoppers manually; sim regions (real replay) are the honest alternative.
	public boolean farmRecorder = false;
	// Fraction of the observed rate paid out (1.0 = exactly what was measured).
	public double farmEfficiency = 1.0;
	// Credit at most observedTime x this per absence: run a farm for an hour, earn
	// up to ten hours of offline production. Keeps unwatched farms honest.
	public int farmObservationMultiplier = 10;
	// No payouts until the farm has been watched at least this long (5 min).
	public int farmMinObservationTicks = 6000;

	// Sim regions: /anabiosis sim add marks a farm (NOT a chunk loader - nothing
	// stays loaded). On reload after an absence, the missed time is replayed as
	// real simulation - spawns, entity AI, hoppers - within a per-tick compute
	// budget, with the marker acting as the phantom AFK player.
	public boolean simRegionsEnabled = true;
	public int maxSimRegions = 8;       // per dimension; idle regions cost nothing
	public int simRadiusChunks = 2;     // 5x5 chunks replayed per region
	// Absences longer than this are truncated (default 6 real-time hours). This is
	// the honest cost ceiling: replayed time is actually simulated, never scaled.
	public int replayMaxTicks = 432000;
	// Compute budget per real server tick while a replay is running (~60% of the
	// 50ms tick). Fast-forward speed is roughly budget / cost-per-replayed-tick.
	public int replayMsPerTick = 30;

	public static AnabiosisConfig load(Path configDir) {
		AnabiosisConfig config = new AnabiosisConfig();
		Path file = configDir.resolve(FILE_NAME);
		Properties props = new Properties();

		if (Files.exists(file)) {
			try (InputStream in = Files.newInputStream(file)) {
				props.load(in);
			} catch (IOException e) {
				Anabiosis.LOGGER.warn("Could not read {}, using defaults", file, e);
			}
			config.maxTicksPerBlock = getInt(props, "max-ticks-per-block", config.maxTicksPerBlock);
			config.minElapsedTicks = getInt(props, "min-elapsed-ticks", config.minElapsedTicks);
			config.chunksPerTick = getInt(props, "chunks-per-tick", config.chunksPerTick);
			config.crops = getBool(props, "crops", config.crops);
			config.netherWart = getBool(props, "nether-wart", config.netherWart);
			config.berries = getBool(props, "berries", config.berries);
			config.saplings = getBool(props, "saplings", config.saplings);
			config.canes = getBool(props, "canes", config.canes);
			config.cocoa = getBool(props, "cocoa", config.cocoa);
			config.kelp = getBool(props, "kelp", config.kelp);
			config.amethyst = getBool(props, "amethyst", config.amethyst);
			config.copper = getBool(props, "copper", config.copper);
			config.furnaces = getBool(props, "furnaces", config.furnaces);
			config.brewing = getBool(props, "brewing", config.brewing);
			config.farmRecorder = getBool(props, "farm-recorder", config.farmRecorder);
			config.farmEfficiency = getDouble(props, "farm-efficiency", config.farmEfficiency);
			config.farmObservationMultiplier = getInt(props, "farm-observation-multiplier", config.farmObservationMultiplier);
			config.farmMinObservationTicks = getInt(props, "farm-min-observation-ticks", config.farmMinObservationTicks);
			config.simRegionsEnabled = getBool(props, "sim-regions-enabled", config.simRegionsEnabled);
			config.maxSimRegions = getInt(props, "max-sim-regions", config.maxSimRegions);
			config.simRadiusChunks = getInt(props, "sim-radius-chunks", config.simRadiusChunks);
			config.replayMaxTicks = getInt(props, "replay-max-ticks", config.replayMaxTicks);
			config.replayMsPerTick = getInt(props, "replay-ms-per-tick", config.replayMsPerTick);
		} else {
			config.write(file);
		}
		return config;
	}

	private void write(Path file) {
		Properties props = new Properties();
		props.setProperty("max-ticks-per-block", String.valueOf(maxTicksPerBlock));
		props.setProperty("min-elapsed-ticks", String.valueOf(minElapsedTicks));
		props.setProperty("chunks-per-tick", String.valueOf(chunksPerTick));
		props.setProperty("crops", String.valueOf(crops));
		props.setProperty("nether-wart", String.valueOf(netherWart));
		props.setProperty("berries", String.valueOf(berries));
		props.setProperty("saplings", String.valueOf(saplings));
		props.setProperty("canes", String.valueOf(canes));
		props.setProperty("cocoa", String.valueOf(cocoa));
		props.setProperty("kelp", String.valueOf(kelp));
		props.setProperty("amethyst", String.valueOf(amethyst));
		props.setProperty("copper", String.valueOf(copper));
		props.setProperty("furnaces", String.valueOf(furnaces));
		props.setProperty("brewing", String.valueOf(brewing));
		props.setProperty("farm-recorder", String.valueOf(farmRecorder));
		props.setProperty("farm-efficiency", String.valueOf(farmEfficiency));
		props.setProperty("farm-observation-multiplier", String.valueOf(farmObservationMultiplier));
		props.setProperty("farm-min-observation-ticks", String.valueOf(farmMinObservationTicks));
		props.setProperty("sim-regions-enabled", String.valueOf(simRegionsEnabled));
		props.setProperty("max-sim-regions", String.valueOf(maxSimRegions));
		props.setProperty("sim-radius-chunks", String.valueOf(simRadiusChunks));
		props.setProperty("replay-max-ticks", String.valueOf(replayMaxTicks));
		props.setProperty("replay-ms-per-tick", String.valueOf(replayMsPerTick));
		try (OutputStream out = Files.newOutputStream(file)) {
			props.store(out, "Anabiosis - unloaded-chunk growth catch-up");
		} catch (IOException e) {
			Anabiosis.LOGGER.warn("Could not write default config {}", file, e);
		}
	}

	private static int getInt(Properties props, String key, int fallback) {
		String raw = props.getProperty(key);
		if (raw == null) return fallback;
		try {
			return Integer.parseInt(raw.trim());
		} catch (NumberFormatException e) {
			Anabiosis.LOGGER.warn("Invalid value for {}: '{}', using {}", key, raw, fallback);
			return fallback;
		}
	}

	private static double getDouble(Properties props, String key, double fallback) {
		String raw = props.getProperty(key);
		if (raw == null) return fallback;
		try {
			return Double.parseDouble(raw.trim());
		} catch (NumberFormatException e) {
			Anabiosis.LOGGER.warn("Invalid value for {}: '{}', using {}", key, raw, fallback);
			return fallback;
		}
	}

	private static boolean getBool(Properties props, String key, boolean fallback) {
		String raw = props.getProperty(key);
		return raw == null ? fallback : Boolean.parseBoolean(raw.trim());
	}
}
