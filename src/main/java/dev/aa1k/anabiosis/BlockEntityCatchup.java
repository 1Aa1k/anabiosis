package dev.aa1k.anabiosis;

import dev.aa1k.anabiosis.mixin.AbstractFurnaceAccessor;
import dev.aa1k.anabiosis.mixin.BrewingStandAccessor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.AbstractCookingRecipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlastFurnaceBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import net.minecraft.world.level.block.entity.SmokerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/**
 * Advances timer-driven block entities (furnaces, brewing stands) arithmetically
 * over the elapsed unloaded time. Furnace state is a pure function of elapsed
 * ticks, fuel and input, so it is computed per smelt/fuel event rather than per
 * tick - a super-smelter's whole backlog costs a few dozen loop iterations.
 *
 * Deliberate limit: only what is already inside the machine advances (hopper
 * refill chains are sim regions' job). Smelting XP is banked via RecipesUsed
 * exactly as vanilla does, so collecting the output pays the same XP.
 */
public final class BlockEntityCatchup {
	private static final int SLOT_INPUT = 0;
	private static final int SLOT_FUEL = 1;
	private static final int SLOT_RESULT = 2;
	private static final int BREW_TIME_TOTAL = 400;
	private static final int BREW_INGREDIENT_SLOT = 3;
	private static final int BREW_FUEL_SLOT = 4;
	private static final int BREW_FUEL_USES = 20;

	private BlockEntityCatchup() {
	}

	public static int catchUp(ServerLevel level, BlockEntity be, long elapsedTicks, AnabiosisConfig config) {
		if (config.furnaces && be instanceof AbstractFurnaceBlockEntity furnace) {
			return catchUpFurnace(level, furnace, elapsedTicks);
		}
		if (config.brewing && be instanceof BrewingStandBlockEntity stand) {
			return catchUpBrewingStand(level, stand, elapsedTicks);
		}
		return 0;
	}

	private static int catchUpFurnace(ServerLevel level, AbstractFurnaceBlockEntity furnace, long elapsedTicks) {
		AbstractFurnaceAccessor acc = (AbstractFurnaceAccessor) furnace;
		NonNullList<ItemStack> items = acc.anabiosis$items();
		RecipeType<? extends AbstractCookingRecipe> recipeType = recipeTypeOf(furnace);

		long budget = elapsedTicks;
		int lit = acc.anabiosis$litTimeRemaining();
		int cooking = acc.anabiosis$cookingTimer();
		int smelted = 0;

		while (budget > 0) {
			ItemStack input = items.get(SLOT_INPUT);
			if (input.isEmpty()) {
				break;
			}
			RecipeHolder<? extends AbstractCookingRecipe> recipe = level.getServer().getRecipeManager()
					.getRecipeFor((RecipeType<AbstractCookingRecipe>) recipeType, new SingleRecipeInput(input), level)
					.orElse(null);
			if (recipe == null) {
				break;
			}
			ItemStack result = recipe.value().assemble(new SingleRecipeInput(input));
			if (result.isEmpty() || !hasRoomFor(items.get(SLOT_RESULT), result)) {
				break;
			}
			if (lit <= 0) {
				ItemStack fuel = items.get(SLOT_FUEL);
				int burn = acc.anabiosis$getBurnDuration(level.fuelValues(), fuel);
				if (burn <= 0) {
					cooking = 0; // vanilla decays progress while unlit; elapsed >> decay, so zero it
					break;
				}
				AbstractFurnaceAccessor.anabiosis$consumeFuel(items, fuel);
				lit = burn;
				acc.anabiosis$setLitTotalTime(burn);
			}
			int cookTotal = recipe.value().cookingTime();
			int step = (int) Math.min(budget, Math.min(lit, (long) cookTotal - cooking));
			budget -= step;
			lit -= step;
			cooking += step;
			if (cooking >= cookTotal) {
				cooking = 0;
				input.shrink(1);
				ItemStack out = items.get(SLOT_RESULT);
				if (out.isEmpty()) {
					items.set(SLOT_RESULT, result.copy());
				} else {
					out.grow(result.getCount());
				}
				// Bank the XP exactly like a vanilla smelt: RecipesUsed gains one
				// entry per item, paid out when a player takes from the output slot.
				furnace.setRecipeUsed(recipe);
				smelted++;
			}
		}

		acc.anabiosis$setLitTimeRemaining(lit);
		acc.anabiosis$setCookingTimer(cooking);
		syncLitState(level, furnace.getBlockPos(), lit > 0);
		if (smelted > 0) {
			furnace.setChanged();
		}
		return smelted;
	}

	private static int catchUpBrewingStand(ServerLevel level, BrewingStandBlockEntity stand, long elapsedTicks) {
		BrewingStandAccessor acc = (BrewingStandAccessor) stand;
		NonNullList<ItemStack> items = acc.anabiosis$items();

		long budget = elapsedTicks;
		int brewTime = acc.anabiosis$brewTime();
		int fuel = acc.anabiosis$fuel();
		int brews = 0;

		while (budget > 0) {
			if (fuel <= 0) {
				ItemStack fuelStack = items.get(BREW_FUEL_SLOT);
				if (!fuelStack.is(Items.BLAZE_POWDER)) {
					break;
				}
				fuelStack.shrink(1);
				fuel = BREW_FUEL_USES;
			}
			if (!BrewingStandAccessor.anabiosis$isBrewable(level.potionBrewing(), items)) {
				brewTime = 0;
				break;
			}
			// brewTime counts down from 400 when a brew is in progress; 0 = idle
			int remaining = brewTime > 0 ? brewTime : BREW_TIME_TOTAL;
			if (budget < remaining) {
				brewTime = remaining - (int) budget;
				budget = 0;
				break;
			}
			budget -= remaining;
			brewTime = 0;
			fuel--;
			BrewingStandAccessor.anabiosis$doBrew(level, stand.getBlockPos(), items);
			brews++;
		}

		acc.anabiosis$setBrewTime(brewTime);
		acc.anabiosis$setFuel(fuel);
		if (brews > 0) {
			stand.setChanged();
		}
		return brews;
	}

	private static RecipeType<? extends AbstractCookingRecipe> recipeTypeOf(AbstractFurnaceBlockEntity furnace) {
		if (furnace instanceof BlastFurnaceBlockEntity) return RecipeType.BLASTING;
		if (furnace instanceof SmokerBlockEntity) return RecipeType.SMOKING;
		return RecipeType.SMELTING;
	}

	private static boolean hasRoomFor(ItemStack output, ItemStack result) {
		if (output.isEmpty()) return true;
		if (!ItemStack.isSameItemSameComponents(output, result)) return false;
		return output.getCount() + result.getCount() <= output.getMaxStackSize();
	}

	private static void syncLitState(ServerLevel level, BlockPos pos, boolean lit) {
		BlockState state = level.getBlockState(pos);
		if (state.hasProperty(BlockStateProperties.LIT) && state.getValue(BlockStateProperties.LIT) != lit) {
			level.setBlock(pos, state.setValue(BlockStateProperties.LIT, lit), 3);
		}
	}
}
