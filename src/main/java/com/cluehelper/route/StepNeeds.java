package com.cluehelper.route;

import com.cluehelper.Tables;
import com.cluehelper.memory.StashMemory;
import com.cluehelper.player.*;
import com.cluehelper.step.*;
import com.cluehelper.transport.AvailabilityService;
import java.util.*;
import java.util.function.*;
import java.util.stream.IntStream;
import javax.inject.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.plugins.cluescrolls.clues.item.*;
import static java.util.stream.Collectors.*;

/** Client thread only: reads varbits. */
@Singleton
@RequiredArgsConstructor
public class StepNeeds
{
	/** Copy of core's {@code ClueScrollOverlay.HAS_SPADE} (1.13.2). */
	private static final ItemRequirement SPADE = ItemRequirements.any("Spade", ItemRequirements.item(ItemID.SPADE),
		ItemRequirements.item(ItemID.EASTER23_SPADE));
	/** Core's {@code ClueScrollOverlay.HAS_LIGHT}. */
	private static final ItemRequirement LIGHT = anyOf("Light source", IntStream.of(Tables.ids("light sources")).boxed().collect(toList()));
	private static final int NO_FIRE_PIT = -1;
	private static final int LIT = 1;
	/** Entrana's chapel to its landings; its nearest balloon, at Taverley, is farther. */
	private static final int MADE_THERE_TILES = 64;

	/** Names, real levels and varbits. */
	final Client client;
	final IntFunction<StashMemory.State> stashStates;
	final BiFunction<GearBonus, Collection<Integer>, Map<Integer, GearPicker.Piece>> gearPieces;
	/** What gear is picked from: carried, and stored while banking counts. */
	@Getter
	final Supplier<Set<Integer>> ownedItemIds;
	/** The quests that waive a step's way-in items. */
	final Predicate<Quest> finishedQuests;
	/** Where the player stands; null while unknown. */
	final Supplier<WorldPoint> playerTile;
	/** One requirement per hand-data entry or core item less its rejects, so a re-plan's needs equal the last ones. */
	final Map<Object, ItemRequirement> wayInItems = new HashMap<>();
	/** By whether the player is at the place, which a made-there alternative depends on. */
	final Map<Map.Entry<StepIndex.Alternative, Boolean>, ItemRequirement> widened = new HashMap<>();
	final Map<Integer, ItemRequirement> keys = new HashMap<>();
	/** One requirement per item id picked from a first-preferred brought-if-owned entry, for the same reason. */
	final Map<Integer, ItemRequirement> ownedPicks = new HashMap<>();

	@Inject
	StepNeeds(Client client, StashMemory stash, GearPieces gearPieces, AvailabilityService availability, PlayerModel player)
	{
		this(client, stash::state, gearPieces::of, () -> ownedItemIds(player.getSnapshot(), availability.getBankedSnapshot()),
			player::finished, () -> player.getPosition().getTile());
	}

	public RequiredItems of(Step step)
	{
		StepRequirements requirements = step.getRequirements();
		if (requirements == null)
		{
			return RequiredItems.NONE;
		}
		List<RequiredItems.Need> needs = new ArrayList<>();
		if (requirements.getSpade() == SpadeNeed.SPADE)
		{
			needs.add(new RequiredItems.Need("spade", SPADE, false));
		}
		if ((requirements.needsLight() || step.getData().isLight()) && !firePitLit(requirements))
		{
			needs.add(new RequiredItems.Need("light source", LIGHT, false));
		}
		for (ItemRequirement item : requirements.getItems())
		{
			String name = item.getCollectiveName(client);
			if (!EmptySlots.metByEmptySlots(item) && !isOptional(name, step.getData()))
			{
				needs.add(new RequiredItems.Need(name, withAlternatives(item, step), true));
			}
		}
		for (ItemRequirement item : requirements.getOwnItems())
		{
			needs.add(new RequiredItems.Need(item.getCollectiveName(client), item, false));
		}
		needs.addAll(wayInNeeds(step));
		ItemRequirement key = ownedKey(step);
		if (key != null)
		{
			needs.add(new RequiredItems.Need(key.getCollectiveName(client), key, false));
		}
		needs.addAll(gearNeeds(step));
		return RequiredItems.builder()
			.needs(List.copyOf(needs))
			.stash(stash(requirements))
			.preferred(step.getData().getRequires().stream().filter(StepIndex.Requires::isFirstPreferred)
				.map(way -> way.getIds().get(0)).collect(toSet()))
			.spadeAtLeprechaun(client.getVarbitValue(VarbitID.FARMING_TOOLS_SPADE) > 0)
			.build();
	}

	/** The items the way in takes, less those waived, fetched on the way there or used up going in. */
	private List<RequiredItems.Need> wayInNeeds(Step step)
	{
		List<RequiredItems.Need> needs = new ArrayList<>();
		boolean gettingLeft = isGettingLeft(step);
		for (StepIndex.Requires way : taskDone(step) ? List.<StepIndex.Requires>of() : step.getData().requiresFor(finishedQuests))
		{
			if (way.isWaivedByVarbits(client::getVarbitValue))
			{
				continue;
			}
			boolean fetchedOnTheWay = gettingLeft && way.getFrom() != null;
			ItemRequirement item = way.isBroughtIfOwned() ? owned(way) : wayInItem(way);
			if (!fetchedOnTheWay && !usedUpGoingIn(way, step) && item != null)
			{
				needs.add(new RequiredItems.Need(way.getName(), item, false));
			}
		}
		return needs;
	}

	private List<RequiredItems.Need> gearNeeds(Step step)
	{
		List<RequiredItems.Need> needs = new ArrayList<>();
		Set<Integer> owned = step.getData().getGear().isEmpty() ? Set.of() : ownedItemIds.get();
		for (StepIndex.Gear gear : step.getData().getGear())
		{
			GearRequirement worn = new GearRequirement(gear.getName(), gear.getAtLeast(), gearPieces.apply(gear.getBonus(), owned));
			needs.add(new RequiredItems.Need(gear.getName(), worn, false));
		}
		return needs;
	}

	/** Any of the way's ids; one needing a level is left out until the player has it. */
	private ItemRequirement wayInItem(StepIndex.Requires way)
	{
		StepIndex.ItemLevels levels = way.getItemLevels();
		List<Integer> ids = levels == null ? way.getIds() : way.getIds().stream()
			.filter(id -> levels.isUsableAt(id, skill -> Math.max(client.getRealSkillLevel(skill), client.getBoostedSkillLevel(skill))))
			.collect(toList());
		return wayInItems.computeIfAbsent(levels == null ? way : List.of(way, ids), key -> anyOf(way.getName(), ids));
	}

	/**
	 * Null while the player owns none of the item; else any of it, so a carried one does without a bank stop, or only
	 * the first owned for a first-preferred item (the least charged lockpick).
	 */
	private ItemRequirement owned(StepIndex.Requires way)
	{
		Set<Integer> owned = ownedItemIds.get();
		Integer first = way.getIds().stream().filter(owned::contains).findFirst().orElse(null);
		if (first == null || !way.isFirstPreferred())
		{
			return first == null ? null : wayInItem(way);
		}
		return ownedPicks.computeIfAbsent(first, id -> anyOf(way.getName(), List.of(id)));
	}

	private boolean isOptional(String name, StepIndex.Entry data)
	{
		List<StepIndex.Level> from = data.getOptionalFrom().get(name);
		List<Integer> with = data.getOptionalWith().get(name);
		return data.getOptional().contains(name)
			|| from != null && from.stream().allMatch(level -> client.getRealSkillLevel(level.getSkill()) >= level.getLevel())
			|| with != null && with.stream().anyMatch(varbit -> client.getVarbitValue(varbit) > 0);
	}

	/** Core's item, or the hand data's other way to the same thing; core's bank tag then lacks the other items. */
	private ItemRequirement withAlternatives(ItemRequirement accepted, Step step)
	{
		StepIndex.Entry data = step.getData();
		ItemRequirement item = data.getRejects().isEmpty() ? accepted
			: wayInItems.computeIfAbsent(List.of(accepted, data.getRejects()), key -> withoutRejected(accepted, data.getRejects()));
		StepIndex.Alternative other = data.getAlternatives().stream()
			.filter(alternative -> item.fulfilledBy(alternative.getInstead())).findFirst().orElse(null);
		if (other == null)
		{
			return item;
		}
		boolean here = other.isMadeThere() && isAtThePlace(step);
		return widened.computeIfAbsent(Map.entry(other, here), key -> new AlternativeRequirement(item, other.getAll().stream()
			.map(ids -> part(ids, other.getCounts())).collect(toUnmodifiableList()), other.isMadeThere(), here));
	}

	/** Core's item less the ids the game doesn't take for it. */
	private static ItemRequirement withoutRejected(ItemRequirement item, Set<Integer> rejected)
	{
		return new ItemRequirement()
		{
			@Override
			public boolean fulfilledBy(int itemId)
			{
				return !rejected.contains(itemId) && item.fulfilledBy(itemId);
			}

			@Override
			public boolean fulfilledBy(Item[] items)
			{
				return Arrays.stream(items).anyMatch(owned -> fulfilledBy(owned.getId()));
			}

			@Override
			public String getCollectiveName(Client client)
			{
				return item.getCollectiveName(client);
			}
		};
	}

	/** On the step's island or in its area: a made-there item carried here was made here. */
	private boolean isAtThePlace(Step step)
	{
		WorldPoint tile = playerTile.get();
		return step.getTargets().stream().anyMatch(place -> PositionRules.near(tile, place, MADE_THERE_TILES));
	}

	/** Any of these ids, as many as {@code counts} says or one, named by them: "Grimy cadantine or Cadantine". */
	private AlternativeRequirement.Part part(List<Integer> ids, Map<Integer, Integer> counts)
	{
		String name = ids.stream().map(id -> client.getItemDefinition(id).getName()).distinct().collect(joining(" or "));
		ItemRequirement[] each = ids.stream().map(id -> counts.containsKey(id) ? ItemRequirements.xOfItem(id, counts.get(id)) : ItemRequirements.item(id))
			.toArray(ItemRequirement[]::new);
		return new AlternativeRequirement.Part(name, ItemRequirements.any(name, each));
	}

	/** A skill challenge whose task core marked done: the way to the task's place (a talisman for its ruins) isn't needed. */
	private static boolean taskDone(Step step)
	{
		return ClueTypes.SKILL.equals(step.getType()) && step.getStages().stream().noneMatch(stage -> stage.getKind() == Stage.Kind.TASK);
	}

	/** An item used on the way in (the rope tied to the Genie's crevice) is no longer needed once inside. */
	private boolean usedUpGoingIn(StepIndex.Requires way, Step step)
	{
		StepIndex.WayIn wayIn = step.getData().getWayIn();
		WorldPoint tile = playerTile.get();
		return wayIn != null && tile != null && wayIn.isInside(tile) && way.getIds().stream().anyMatch(wayIn.getUse()::contains);
	}

	/** Gear is picked from all of these, the bank only while banking counts. */
	public static Set<Integer> ownedItemIds(PlayerSnapshot snapshot, PlayerSnapshot banked)
	{
		Set<Integer> ids = new HashSet<>(snapshot == null ? Set.of() : snapshot.carriedIds());
		if (banked != null)
		{
			ids.addAll(banked.storedIds());
		}
		return ids;
	}

	/** A lit fire pit lights the step, as core counts it. */
	private boolean firePitLit(StepRequirements requirements)
	{
		int firePitVarbitId = requirements.getFirePitVarbitId();
		return firePitVarbitId != NO_FIRE_PIT && client.getVarbitValue(firePitVarbitId) == LIT;
	}

	private StashMemory.State stash(StepRequirements requirements)
	{
		return requirements.hasStash() ? stashStates.apply(requirements.getStashObjectId()) : StashMemory.State.NONE;
	}

	/** A stage that gets an item (a key, the battered key) is still ahead. */
	private static boolean isGettingLeft(Step step)
	{
		return step.getStages().stream().anyMatch(stage -> stage.getKind() == Stage.Kind.KEY);
	}

	/**
	 * The step's key once its kill stage is dropped, the key or its ring being owned (StageTarget): brought along, out of
	 * the bank when it's there. Null while the key is still to be got, or for a step without one.
	 */
	private ItemRequirement ownedKey(Step step)
	{
		return isGettingLeft(step) ? null : step.getData().getTargets().stream()
			.filter(target -> target.getKind() == StepIndex.Target.Kind.KEY && target.getKeyTile() != null)
			.findFirst().map(target -> keys.computeIfAbsent(target.getKey(), ItemRequirements::item)).orElse(null);
	}

	/** Any one of the items, under one name. */
	static ItemRequirement anyOf(String name, Collection<Integer> ids)
	{
		return ItemRequirements.any(name, ids.stream().map(ItemRequirements::item).toArray(ItemRequirement[]::new));
	}
}
