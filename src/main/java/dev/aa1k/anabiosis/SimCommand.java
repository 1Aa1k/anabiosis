package dev.aa1k.anabiosis;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

public final class SimCommand {
	private SimCommand() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher, AnabiosisConfig config) {
		dispatcher.register(Commands.literal("anabiosis")
				.then(Commands.literal("sim")
						.then(Commands.literal("add").executes(ctx -> {
							ServerLevel level = ctx.getSource().getLevel();
							BlockPos pos = BlockPos.containing(ctx.getSource().getPosition());
							if (SimRegionManager.add(level, pos)) {
								ctx.getSource().sendSuccess(() -> Component.literal(
										"Sim region marked at " + pos.toShortString()
												+ ". Stand here like you would AFK - when this area reloads after "
												+ "you've been away, the missed time replays for real."), true);
								return 1;
							}
							ctx.getSource().sendFailure(Component.literal(
									"Could not add sim region (limit " + config.maxSimRegions
											+ " per dimension, or one already exists here)."));
							return 0;
						}))
						.then(Commands.literal("remove").executes(ctx -> {
							ServerLevel level = ctx.getSource().getLevel();
							BlockPos here = BlockPos.containing(ctx.getSource().getPosition());
							BlockPos nearest = null;
							double best = Double.MAX_VALUE;
							for (BlockPos marker : SimRegionManager.list(level)) {
								double d = marker.distSqr(here);
								if (d < best) {
									best = d;
									nearest = marker;
								}
							}
							int range = ReplayEngine.PRESENCE_RANGE;
							if (nearest != null && best <= (double) range * range
									&& SimRegionManager.remove(level, nearest)) {
								BlockPos removed = nearest;
								ctx.getSource().sendSuccess(() -> Component.literal(
										"Sim region at " + removed.toShortString() + " removed."), true);
								return 1;
							}
							ctx.getSource().sendFailure(Component.literal("No sim region within 128 blocks."));
							return 0;
						}))
						.then(Commands.literal("list").executes(ctx -> {
							ServerLevel level = ctx.getSource().getLevel();
							var markers = SimRegionManager.list(level);
							if (markers.isEmpty()) {
								ctx.getSource().sendSuccess(() -> Component.literal("No sim regions in this dimension."), false);
							} else {
								StringBuilder sb = new StringBuilder("Sim regions (" + markers.size() + "):");
								for (BlockPos marker : markers) {
									sb.append("\n  ").append(marker.toShortString());
								}
								String msg = sb.toString();
								ctx.getSource().sendSuccess(() -> Component.literal(msg), false);
							}
							return markers.size();
						}))));
	}
}
