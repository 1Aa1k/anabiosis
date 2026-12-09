package dev.aa1k.anabiosis;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The black-box farm simulator. Farms whose mechanics cannot be lazily computed
 * (mob grinders, iron farms, observer contraptions) all share one property: their
 * output funnels through a hopper into a container. So instead of simulating the
 * farm, measure it - while the chunk is loaded, every hopper pushing into a
 * terminal (non-hopper) container has its throughput and item mix recorded. When
 * the chunk reloads after being away, the container is credited rate x elapsed.
 *
 * Guardrails against item-printing: credit is only extrapolated up to
 * observation-multiplier times the duration actually watched, only after a
 * minimum observation period, gaps over GAP_CAP_TICKS between pushes do not
 * inflate observed time, and the container's real capacity is the hard cap.
 */
public final class FarmRateRecorder {
	public record Observation(long observedTicks, long lastSeen, long totalItems, Map<String, Long> counts) {
		public static final Codec<Observation> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.LONG.fieldOf("observed_ticks").forGetter(Observation::observedTicks),
				Codec.LONG.fieldOf("last_seen").forGetter(Observation::lastSeen),
				Codec.LONG.fieldOf("total_items").forGetter(Observation::totalItems),
				Codec.unboundedMap(Codec.STRING, Codec.LONG).fieldOf("counts").forGetter(Observation::counts)
		).apply(instance, Observation::new));
	}

	public record Entry(long pos, Observation observation) {
		public static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.LONG.fieldOf("pos").forGetter(Entry::pos),
				Observation.CODEC.fieldOf("observation").forGetter(Entry::observation)
		).apply(instance, Entry::new));
	}

	public static final Codec<List<Entry>> RATES_CODEC = Entry.CODEC.listOf();

	// A pause between hopper pushes longer than this (60s) does not count as
	// observed time - mob farms produce in bursts and idle gaps would dilute the
	// measured rate below what the farm really does.
	private static final long GAP_CAP_TICKS = 1200;

	// Keep only the most common item types per hopper to bound attachment size.
	private static final int MAX_TRACKED_ITEM_TYPES = 8;

	// Products the random-tick engine already regrows. If the recorder also paid
	// out for them, an auto-harvest crop farm would be credited twice for the same
	// growth (panel-review catch). The recorder simply never tracks these.
	private static final java.util.Set<String> GROWABLE_PRODUCTS = java.util.Set.of(
			"minecraft:wheat", "minecraft:wheat_seeds", "minecraft:carrot", "minecraft:potato",
			"minecraft:beetroot", "minecraft:beetroot_seeds", "minecraft:melon_slice", "minecraft:melon",
			"minecraft:pumpkin", "minecraft:sugar_cane", "minecraft:bamboo", "minecraft:cactus",
			"minecraft:kelp", "minecraft:dried_kelp", "minecraft:sweet_berries", "minecraft:glow_berries",
			"minecraft:nether_wart", "minecraft:cocoa_beans");

	private static AnabiosisConfig config;

	private FarmRateRecorder() {
	}

	public static void init(AnabiosisConfig loadedConfig) {
		config = loadedConfig;
	}

	/** Called from HopperBlockEntityMixin whenever a hopper pushed items out. */
	public static void record(ServerLevel level, BlockPos hopperPos, Map<Item, Integer> moved) {
		if (config == null || !config.farmRecorder || !feedsTerminalContainer(level, hopperPos)) {
			return;
		}
		LevelChunk chunk = level.getChunkSource().getChunkNow(
				hopperPos.getX() >> 4, hopperPos.getZ() >> 4);
		if (chunk == null) {
			return;
		}
		List<Entry> entries = chunk.getAttached(Anabiosis.FARM_RATES);
		Map<Long, Observation> byPos = new HashMap<>();
		if (entries != null) {
			for (Entry e : entries) {
				byPos.put(e.pos(), e.observation());
			}
		}

		long now = level.getGameTime();
		long key = hopperPos.asLong();
		Observation old = byPos.get(key);
		long observed = old == null ? 0 : old.observedTicks()
				+ Math.min(Math.max(now - old.lastSeen(), 0), GAP_CAP_TICKS);
		long total = (old == null ? 0 : old.totalItems());
		Map<String, Long> counts = new HashMap<>(old == null ? Map.of() : old.counts());
		boolean anyTracked = false;
		for (Map.Entry<Item, Integer> m : moved.entrySet()) {
			String id = BuiltInRegistries.ITEM.getKey(m.getKey()).toString();
			if (GROWABLE_PRODUCTS.contains(id)) {
				continue;
			}
			counts.merge(id, (long) m.getValue(), Long::sum);
			total += m.getValue();
			anyTracked = true;
		}
		if (!anyTracked && old == null) {
			return; // pure crop-product flow; leave no attachment entry at all
		}
		trimToLargest(counts);
		byPos.put(key, new Observation(observed, now, total, counts));

		List<Entry> updated = new ArrayList<>(byPos.size());
		byPos.forEach((p, o) -> updated.add(new Entry(p, o)));
		chunk.setAttached(Anabiosis.FARM_RATES, updated);
	}

	/** Called from CatchupEngine when a chunk reloads after elapsed unloaded ticks. */
	public static long extrapolate(ServerLevel level, LevelChunk chunk, long elapsedTicks) {
		if (config == null || !config.farmRecorder) {
			return 0;
		}
		List<Entry> entries = chunk.getAttached(Anabiosis.FARM_RATES);
		if (entries == null || entries.isEmpty()) {
			return 0;
		}
		long credited = 0;
		List<Entry> updated = new ArrayList<>(entries.size());
		for (Entry entry : entries) {
			Observation obs = entry.observation();
			if (obs.observedTicks() < config.farmMinObservationTicks || obs.totalItems() <= 0) {
				updated.add(entry);
				continue;
			}
			BlockPos hopperPos = BlockPos.of(entry.pos());
			Container target = terminalContainerOf(level, hopperPos);
			if (target == null) {
				continue; // farm dismantled or hopper re-aimed; drop the stale rate
			}
			long creditTicks = Math.min(elapsedTicks, obs.observedTicks() * config.farmObservationMultiplier);
			double rate = (double) obs.totalItems() / obs.observedTicks();
			long budget = (long) (rate * creditTicks * config.farmEfficiency);
			long inserted = distribute(target, obs.counts(), obs.totalItems(), budget);
			credited += inserted;
			// Payout decay (panel-review catch): offline credit must be re-earned by
			// revisiting the farm, so "train once, mint forever" cannot work. Halve
			// the observation after every payout that actually inserted items.
			if (inserted > 0) {
				Map<String, Long> halved = new HashMap<>();
				obs.counts().forEach((k, v) -> {
					if (v / 2 > 0) halved.put(k, v / 2);
				});
				updated.add(new Entry(entry.pos(), new Observation(
						obs.observedTicks() / 2, obs.lastSeen(), obs.totalItems() / 2, halved)));
			} else {
				updated.add(entry);
			}
		}
		chunk.setAttached(Anabiosis.FARM_RATES, updated.isEmpty() ? null : updated);
		return credited;
	}

	private static boolean feedsTerminalContainer(ServerLevel level, BlockPos hopperPos) {
		return terminalContainerOf(level, hopperPos) != null;
	}

	private static Container terminalContainerOf(ServerLevel level, BlockPos hopperPos) {
		BlockState hopperState = level.getBlockState(hopperPos);
		if (!hopperState.hasProperty(HopperBlock.FACING)) {
			return null;
		}
		Direction facing = hopperState.getValue(HopperBlock.FACING);
		BlockEntity be = level.getBlockEntity(hopperPos.relative(facing));
		if (be instanceof HopperBlockEntity || !(be instanceof Container container)) {
			return null;
		}
		return container;
	}

	/** Insert `budget` items into the container, split proportionally by observed mix. */
	private static long distribute(Container target, Map<String, Long> counts, long totalObserved, long budget) {
		long inserted = 0;
		List<Map.Entry<String, Long>> mix = new ArrayList<>(counts.entrySet());
		mix.sort(Comparator.comparingLong(Map.Entry<String, Long>::getValue).reversed());
		for (Map.Entry<String, Long> m : mix) {
			Item item = BuiltInRegistries.ITEM.getValue(Identifier.parse(m.getKey()));
			long share = budget * m.getValue() / totalObserved;
			inserted += insert(target, item, share);
		}
		if (inserted > 0 && target instanceof BlockEntity be) {
			be.setChanged();
		}
		return inserted;
	}

	private static long insert(Container target, Item item, long count) {
		long inserted = 0;
		for (int slot = 0; slot < target.getContainerSize() && count > 0; slot++) {
			ItemStack existing = target.getItem(slot);
			int max = Math.min(target.getMaxStackSize(), new ItemStack(item).getMaxStackSize());
			if (existing.isEmpty()) {
				int put = (int) Math.min(count, max);
				target.setItem(slot, new ItemStack(item, put));
				count -= put;
				inserted += put;
			} else if (existing.is(item) && existing.getCount() < max) {
				int put = (int) Math.min(count, max - existing.getCount());
				existing.grow(put);
				count -= put;
				inserted += put;
			}
		}
		return inserted;
	}

	private static void trimToLargest(Map<String, Long> counts) {
		while (counts.size() > MAX_TRACKED_ITEM_TYPES) {
			String smallest = null;
			long min = Long.MAX_VALUE;
			for (Map.Entry<String, Long> e : counts.entrySet()) {
				if (e.getValue() < min) {
					min = e.getValue();
					smallest = e.getKey();
				}
			}
			counts.remove(smallest);
		}
	}
}
