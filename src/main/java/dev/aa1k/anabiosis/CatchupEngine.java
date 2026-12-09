package dev.aa1k.anabiosis;

import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.block.BambooStalkBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.BuddingAmethystBlock;
import net.minecraft.world.level.block.CactusBlock;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.GrowingPlantHeadBlock;
import net.minecraft.world.level.block.NetherWartBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.WeatheringCopper;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Applies the random ticks a chunk statistically missed while unloaded.
 *
 * Jobs are queued on chunk load and drained a few per world tick, only once the
 * chunk has reached block-ticking status (so lighting and neighbors are in place,
 * and sapling tree generation is as safe as a vanilla random tick).
 *
 * Per eligible block, the number of missed random ticks is drawn from
 * Poisson(elapsedTicks * randomTickSpeed / 4096) - the exact distribution vanilla
 * would have produced - then capped, and the block's own randomTick is invoked
 * that many times so every vanilla growth condition (light, hydration, spacing)
 * is honored rather than reimplemented.
 */
public class CatchupEngine {
	private record Job(ChunkPos pos, long elapsedTicks, int deferrals) {}

	// A freshly loaded chunk may take a few ticks to reach ticking status; after
	// this many deferrals it is dropped (its stamp was already refreshed at load,
	// so nothing is lost beyond that one catch-up).
	private static final int MAX_DEFERRALS = 100;

	// Vanilla picks randomTickSpeed blocks per 16x16x16 section of 4096 each tick.
	private static final double SECTION_VOLUME = 4096.0;

	// Above this expected-tick count, a normal approximation to the Poisson draw
	// is indistinguishable in effect and avoids O(lambda) sampling work.
	private static final double NORMAL_APPROX_THRESHOLD = 32.0;

	private final AnabiosisConfig config;
	private final Map<ResourceKey<Level>, ArrayDeque<Job>> queues = new HashMap<>();
	private final Predicate<BlockState> eligible = this::isEligible;

	public CatchupEngine(AnabiosisConfig config) {
		this.config = config;
	}

	public void enqueue(ServerLevel level, ChunkPos pos, long elapsedTicks) {
		queues.computeIfAbsent(level.dimension(), k -> new ArrayDeque<>())
				.addLast(new Job(pos, elapsedTicks, 0));
	}

	// When the server is already busy (shared-vCPU box), shrink the catch-up
	// budget to one chunk per tick instead of piling on.
	private static final long BUSY_TICK_NANOS = 45_000_000L;

	public void tick(ServerLevel level) {
		ArrayDeque<Job> queue = queues.get(level.dimension());
		if (queue == null || queue.isEmpty()) {
			return;
		}
		int budget = level.getServer().getAverageTickTimeNanos() > BUSY_TICK_NANOS ? 1 : config.chunksPerTick;
		for (int i = 0; i < budget && !queue.isEmpty(); i++) {
			Job job = queue.pollFirst();
			if (!level.shouldTickBlocksAt(job.pos().pack())) {
				if (job.deferrals() < MAX_DEFERRALS) {
					queue.addLast(new Job(job.pos(), job.elapsedTicks(), job.deferrals() + 1));
				}
				continue;
			}
			processChunk(level, job.pos(), job.elapsedTicks());
		}
	}

	private void processChunk(ServerLevel level, ChunkPos pos, long elapsedTicks) {
		LevelChunk chunk = level.getChunkSource().getChunkNow(pos.x(), pos.z());
		if (chunk == null) {
			return;
		}
		int tickSpeed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
		if (tickSpeed <= 0) {
			return;
		}
		double lambda = elapsedTicks * tickSpeed / SECTION_VOLUME;
		int blocksTicked = 0;

		LevelChunkSection[] sections = chunk.getSections();
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		for (int i = 0; i < sections.length; i++) {
			LevelChunkSection section = sections[i];
			if (section.hasOnlyAir() || !section.maybeHas(eligible)) {
				continue;
			}
			int minX = pos.getMinBlockX();
			int minY = SectionPos.sectionToBlockCoord(level.getSectionYFromSectionIndex(i));
			int minZ = pos.getMinBlockZ();
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					for (int x = 0; x < 16; x++) {
						if (!isEligible(section.getBlockState(x, y, z))) {
							continue;
						}
						cursor.set(minX + x, minY + y, minZ + z);
						blocksTicked += applyMissedTicks(level, cursor, lambda);
					}
				}
			}
		}
		int machinesAdvanced = 0;
		if (config.furnaces || config.brewing) {
			for (BlockEntity be : chunk.getBlockEntities().values()) {
				machinesAdvanced += BlockEntityCatchup.catchUp(level, be, elapsedTicks, config);
			}
		}
		long farmItems = FarmRateRecorder.extrapolate(level, chunk, elapsedTicks);

		if (blocksTicked > 0 || machinesAdvanced > 0 || farmItems > 0) {
			Anabiosis.LOGGER.info(
					"Caught up chunk {} in {}: {} random ticks, {} machine ops, {} farm items over {} elapsed ticks",
					pos, level.dimension().identifier(), blocksTicked, machinesAdvanced, farmItems, elapsedTicks);
		}
	}

	private int applyMissedTicks(ServerLevel level, BlockPos pos, double lambda) {
		int count = sampleTickCount(level.getRandom(), lambda, config.maxTicksPerBlock);
		int applied = 0;
		for (int i = 0; i < count; i++) {
			// Re-read every iteration: growth changes the state, and a sapling may
			// have replaced itself (and neighbors) with a tree.
			BlockState state = level.getBlockState(pos);
			if (!isEligible(state) || !state.isRandomlyTicking()) {
				break;
			}
			state.randomTick(level, pos, level.getRandom());
			applied++;
		}
		return applied;
	}

	static int sampleTickCount(RandomSource random, double lambda, int cap) {
		if (lambda <= 0 || cap <= 0) {
			return 0;
		}
		long drawn;
		if (lambda < NORMAL_APPROX_THRESHOLD) {
			// Knuth's Poisson sampler
			double threshold = Math.exp(-lambda);
			int k = 0;
			double p = 1.0;
			do {
				k++;
				p *= random.nextDouble();
			} while (p > threshold);
			drawn = k - 1;
		} else {
			drawn = Math.round(lambda + random.nextGaussian() * Math.sqrt(lambda));
		}
		return (int) Math.min(Math.max(drawn, 0), cap);
	}

	private boolean isEligible(BlockState state) {
		Block block = state.getBlock();
		if (block instanceof CropBlock || block instanceof StemBlock) return config.crops;
		if (block instanceof NetherWartBlock) return config.netherWart;
		if (block instanceof SweetBerryBushBlock) return config.berries;
		if (block instanceof SaplingBlock) return config.saplings;
		if (block instanceof SugarCaneBlock || block instanceof CactusBlock
				|| block instanceof BambooStalkBlock) return config.canes;
		if (block instanceof CocoaBlock) return config.cocoa;
		// kelp, cave vines (glow berries), twisting/weeping vines all share this base
		if (block instanceof GrowingPlantHeadBlock) return config.kelp;
		if (block instanceof BuddingAmethystBlock) return config.amethyst;
		if (block instanceof WeatheringCopper) return config.copper;
		return false;
	}
}
