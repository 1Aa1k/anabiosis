package dev.aa1k.anabiosis;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sim-region markers. A marker is NOT a chunk loader - nothing stays loaded and
 * nothing ticks while the player is away. It only designates "when this area
 * reloads, replay the missed time for real" (see ReplayEngine), with the marker
 * standing in as the phantom AFK-player position for spawning rules.
 */
public final class SimRegionManager {
	private static final Map<ResourceKey<Level>, Set<Long>> MARKERS = new HashMap<>();
	private static AnabiosisConfig config;

	private SimRegionManager() {
	}

	public static void init(AnabiosisConfig loadedConfig) {
		config = loadedConfig;
	}

	public static void onServerStarted(MinecraftServer server) {
		MARKERS.clear();
		for (ServerLevel level : server.getAllLevels()) {
			List<Long> stored = level.getAttached(Anabiosis.SIM_MARKERS);
			if (stored != null && !stored.isEmpty()) {
				MARKERS.put(level.dimension(), new HashSet<>(stored));
				Anabiosis.LOGGER.info("Loaded {} sim region(s) in {}",
						stored.size(), level.dimension().identifier());
			}
		}
	}

	public static synchronized boolean add(ServerLevel level, BlockPos pos) {
		Set<Long> set = MARKERS.computeIfAbsent(level.dimension(), k -> new HashSet<>());
		if (set.size() >= config.maxSimRegions || !set.add(pos.asLong())) {
			return false;
		}
		persist(level, set);
		return true;
	}

	public static synchronized boolean remove(ServerLevel level, BlockPos pos) {
		Set<Long> set = MARKERS.get(level.dimension());
		if (set == null || !set.remove(pos.asLong())) {
			return false;
		}
		persist(level, set);
		return true;
	}

	public static synchronized List<BlockPos> list(ServerLevel level) {
		Set<Long> set = MARKERS.get(level.dimension());
		List<BlockPos> out = new ArrayList<>();
		if (set != null) {
			for (long pos : set) {
				out.add(BlockPos.of(pos));
			}
		}
		return out;
	}

	/** The marker (if any) whose region contains this chunk. */
	public static BlockPos markerCovering(ResourceKey<Level> dimension, ChunkPos chunkPos) {
		Set<Long> set = MARKERS.get(dimension);
		if (set == null) {
			return null;
		}
		int r = config.simRadiusChunks;
		for (long pos : set) {
			BlockPos marker = BlockPos.of(pos);
			if (Math.max(Math.abs((marker.getX() >> 4) - chunkPos.x()),
					Math.abs((marker.getZ() >> 4) - chunkPos.z())) <= r) {
				return marker;
			}
		}
		return null;
	}

	private static void persist(ServerLevel level, Set<Long> set) {
		level.setAttached(Anabiosis.SIM_MARKERS, set.isEmpty() ? null : new ArrayList<>(set));
	}
}
