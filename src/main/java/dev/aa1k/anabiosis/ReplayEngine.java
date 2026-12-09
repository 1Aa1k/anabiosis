package dev.aa1k.anabiosis;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fast-forward replay: when a sim region reloads after being away, actually run
 * the missed time - real spawn attempts, real entity AI/physics, real hoppers -
 * compressed into a per-tick compute budget. No extrapolation, nothing stays
 * loaded while away; the cost is paid once, at reload, in real simulation.
 *
 * The region's marker acts as the phantom AFK player: vanilla's spawn rules
 * (24-128 blocks from a "player", spawner-block activation range, despawn
 * radius) are evaluated against it via the mixins in dev.aa1k.anabiosis.mixin.
 *
 * Deliberately NOT replayed: random ticks (engine 1 settles those statistically),
 * furnaces/brewing stands (engine 2 advances them arithmetically), and scheduled
 * ticks / redstone (BY DESIGN, per the author: replay is for farm stuff only -
 * clocks, pistons, and observers must never run faster than realtime).
 */
public final class ReplayEngine {
	private static final class Job {
		final BlockPos marker;
		final List<ChunkPos> chunks;
		final AABB bounds;
		long remainingTicks;
		long replayed;

		Job(BlockPos marker, List<ChunkPos> chunks, AABB bounds, long remainingTicks) {
			this.marker = marker;
			this.chunks = chunks;
			this.bounds = bounds;
			this.remainingTicks = remainingTicks;
		}
	}

	// Vanilla despawn/spawn sphere around a player.
	public static final int PRESENCE_RANGE = 128;
	// Passive-mob (animal) spawning runs once per 400 ticks in vanilla.
	private static final int FRIENDLY_SPAWN_INTERVAL = 400;
	// Emulate a full AFK player's spawnable-chunk count so the global mob cap
	// behaves like it would with someone actually standing at the farm.
	private static final int EMULATED_SPAWNABLE_CHUNKS = 289;

	private static final Map<ResourceKey<Level>, List<Job>> JOBS = new HashMap<>();
	private static AnabiosisConfig config;

	private ReplayEngine() {
	}

	public static void init(AnabiosisConfig loadedConfig) {
		config = loadedConfig;
	}

	/** Called on chunk load; starts a replay when the marker's own chunk reloads. */
	public static void maybeStart(ServerLevel level, LevelChunk chunk, long elapsedTicks) {
		if (config == null || !config.simRegionsEnabled) {
			return;
		}
		BlockPos marker = SimRegionManager.markerCovering(level.dimension(), chunk.getPos());
		if (marker == null || !ChunkPos.containing(marker).equals(chunk.getPos())) {
			return;
		}
		List<Job> jobs = JOBS.computeIfAbsent(level.dimension(), k -> new ArrayList<>());
		for (Job job : jobs) {
			if (job.marker.equals(marker)) {
				return; // already replaying this region
			}
		}
		long ticks = Math.min(elapsedTicks, config.replayMaxTicks);
		int r = config.simRadiusChunks;
		ChunkPos center = ChunkPos.containing(marker);
		List<ChunkPos> chunks = new ArrayList<>();
		for (int cx = center.x() - r; cx <= center.x() + r; cx++) {
			for (int cz = center.z() - r; cz <= center.z() + r; cz++) {
				chunks.add(new ChunkPos(cx, cz));
			}
		}
		AABB bounds = new AABB(
				(center.x() - r) << 4, level.getMinY(), (center.z() - r) << 4,
				((center.x() + r) << 4) + 16, level.getMaxY(), ((center.z() + r) << 4) + 16);
		jobs.add(new Job(marker, chunks, bounds, ticks));
		Anabiosis.LOGGER.info("Replaying sim region at {} for {} missed ticks", marker.toShortString(), ticks);
	}

	/** Budgeted fast-forward, called at end of every world tick. */
	public static void tick(ServerLevel level) {
		List<Job> jobs = JOBS.get(level.dimension());
		if (jobs == null || jobs.isEmpty()) {
			return;
		}
		long deadline = System.nanoTime() + config.replayMsPerTick * 1_000_000L;
		Job job = jobs.getFirst();
		while (System.nanoTime() < deadline && job.remainingTicks > 0) {
			replayOneTick(level, job);
			job.remainingTicks--;
			job.replayed++;
		}
		if (job.remainingTicks <= 0) {
			jobs.removeFirst();
			Anabiosis.LOGGER.info("Sim region at {} caught up ({} ticks replayed)",
					job.marker.toShortString(), job.replayed);
		}
	}

	/** Is an active replay treating `pos` as within its phantom player's presence? */
	public static boolean phantomPresenceAt(ResourceKey<Level> dimension, BlockPos pos, int range) {
		List<Job> jobs = JOBS.get(dimension);
		if (jobs == null) {
			return false;
		}
		for (Job job : jobs) {
			long r = Math.min(range, PRESENCE_RANGE);
			if (job.marker.distSqr(pos) <= r * r) {
				return true;
			}
		}
		return false;
	}

	/** Phantom-player distance rule for a natural-spawn position: 24 < d <= 128. */
	public static boolean phantomAllowsSpawnAt(ResourceKey<Level> dimension, BlockPos pos) {
		List<Job> jobs = JOBS.get(dimension);
		if (jobs == null) {
			return false;
		}
		for (Job job : jobs) {
			double d = job.marker.distSqr(pos);
			if (d > 24 * 24 && d <= (double) PRESENCE_RANGE * PRESENCE_RANGE) {
				return true;
			}
		}
		return false;
	}

	private static void replayOneTick(ServerLevel level, Job job) {
		List<Entity> entities = level.getEntities((Entity) null, job.bounds,
				e -> !(e instanceof ServerPlayer) && !e.isRemoved());

		// Natural spawning, evaluated with vanilla's own state + caps. The local
		// per-player cap normally requires a real player; treat it as satisfied.
		NaturalSpawner.SpawnState state = NaturalSpawner.createState(
				EMULATED_SPAWNABLE_CHUNKS, entities,
				(pos, consumer) -> {
					LevelChunk c = level.getChunkSource().getChunkNow(ChunkPos.getX(pos), ChunkPos.getZ(pos));
					if (c != null) {
						consumer.accept(c);
					}
				},
				new LocalMobCapCalculator(level.getChunkSource().chunkMap) {
					@Override
					public boolean canSpawn(MobCategory category, ChunkPos chunkPos) {
						return true;
					}
				});
		boolean spawnMobs = level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS);
		boolean spawnMonsters = spawnMobs
				&& level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.SPAWN_MONSTERS);
		boolean friendlies = spawnMobs && job.replayed % FRIENDLY_SPAWN_INTERVAL == 0;
		List<MobCategory> categories = NaturalSpawner.getFilteredSpawningCategories(state, friendlies, spawnMonsters);
		if (!categories.isEmpty()) {
			for (ChunkPos chunkPos : job.chunks) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
				if (chunk != null) {
					NaturalSpawner.spawnForChunk(level, chunk, state, categories);
				}
			}
		}

		// Real entity simulation: AI, pathing, water push, falling, dying. A mob's
		// noActionTime only resets with a player within 32 blocks, and stroll goals
		// refuse to run above 100 - the phantom player must reset it or every mob
		// stands frozen for the whole replay.
		for (Entity entity : entities) {
			if (!entity.isRemoved() && entity.getBoundingBox().intersects(job.bounds)) {
				if (entity instanceof net.minecraft.world.entity.Mob mob && mob.getNoActionTime() > 0) {
					mob.setNoActionTime(0);
				}
				level.tickNonPassenger(entity);
			}
		}

		// Farm plumbing. Furnaces/brewing excluded: engine 2 already advanced them.
		for (ChunkPos chunkPos : job.chunks) {
			LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
			if (chunk == null) {
				continue;
			}
			for (Map.Entry<BlockPos, BlockEntity> e : chunk.getBlockEntities().entrySet()) {
				BlockEntity be = e.getValue();
				if (be instanceof HopperBlockEntity hopper) {
					HopperBlockEntity.pushItemsTick(level, e.getKey(), level.getBlockState(e.getKey()), hopper);
				} else if (be instanceof SpawnerBlockEntity spawner) {
					SpawnerBlockEntity.serverTick(level, e.getKey(), level.getBlockState(e.getKey()), spawner);
				}
			}
		}
	}
}
