package com.cluehelper.guide;

import com.cluehelper.Tables;
import com.cluehelper.memory.*;
import com.cluehelper.player.*;
import com.cluehelper.route.*;
import com.cluehelper.step.*;
import com.cluehelper.transport.*;
import java.util.*;
import java.util.function.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.RequiredArgsConstructor;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.client.game.*;
import net.runelite.client.plugins.cluescrolls.clues.item.*;
import static java.util.stream.Collectors.*;
import com.cluehelper.step.SubStep.Kind;
import com.cluehelper.step.SubStep.Tab;

@Singleton
@RequiredArgsConstructor
public final class SubSteps
{
	private static final int DUNGEON_OFFSET = 6400;
	private static final int DUNGEON_SOUTH_EDGE = 8800;
	public static final int ARRIVE_TILES = 3;
	/** The Agility Pyramid's course spans its foot; a cave's way in is a tile. */
	private static final int ON_WAY_IN_TILES = 40;
	/** The route is planned a tick behind the player: its first walk may start a step or two from where they stand now. */
	private static final int START_DRIFT_TILES = 4;
	private static final Set<Kind> BRINGS_WHAT_THE_TASK_NEEDS = EnumSet.of(Kind.WITHDRAW, Kind.CHANGE_BOOK,
		Kind.SPELLBOOK_SWAP);
	/** The walk from a landing to the place, a way in (a cave entrance) included. */
	private static final Set<Kind> WALKS_IN = EnumSet.of(Kind.WALK, Kind.EXIT, Kind.ENTER,
		Kind.WALK_TO_CLUE);
	/** Some teleports land anywhere in a small area, beyond the catalog's 0–2 tile spread. */
	static final int LANDING_TILES = 10;
	/** A wandering NPC: being in its area is enough. */
	static final int AREA_ARRIVE_TILES = 15;

	private static final String ENTRANA_SHIP = "Ship: Entrana";
	private static final String ENTRANA = "Entrana";
	private static final String DIG = "Dig";
	private static final String WALK_TO_DIG = "Walk to the dig spot";
	private static final String DEPOSIT = "Deposit";
	private static final String CREATE_LAST = "Create-last";
	private static final Map<String, Double> WORN_WEIGHTS = Tables.byKey("worn weight", row -> Double.parseDouble(row.text()));

	/** For item names. */
	final Client client;
	final Supplier<PlayerSnapshot> snapshot;
	final IntPredicate onlyInBankedKit;
	final StepNeeds stepNeeds;
	final Supplier<PlanStart> start;
	/** What the player risks in the Wilderness as deep as the level; null when the risk limit is off. */
	final BiFunction<PlayerSnapshot, Integer, WildernessRisk.AtRisk> atRisk;
	/** What the Entrana monks turn away. */
	final IntPredicate weaponOrArmour;
	/** The teleports, for the spirit tree a planted-tree task travels to. */
	final Supplier<List<CatalogRow>> catalog;
	/** For an item's weight and slot; null for one with no stats. */
	final IntFunction<ItemStats> itemStats;
	/** The staves that stand in for runes; none before the rune data loads. */
	final Supplier<Set<Integer>> staves;

	@Inject
	SubSteps(Client client, PlayerModel player, BankMemory bankMemory, StepNeeds stepNeeds, RoutePlanner routes, CombatGear gear,
		AvailabilityService availability, ItemManager itemManager, WildernessRisk risk)
	{
		this(client, player::now, bankMemory::onlyInBankedKit, stepNeeds, routes::getStart,
			risk::atRisk, gear::isWeaponOrArmour, () -> availability.getCatalog().getTeleports(),
			itemManager::getItemStats, () -> player.getRuneModel() == null ? Set.of() : player.getRuneModel().staves());
	}

	/** Client thread only. The route's legs as sub-steps, then the step's own acts. */
	public List<SubStep> of(Route route, Step step)
	{
		boolean takeFromStash = takeFromStash(step);
		List<SubStep> legs = new RouteSteps(route, step, takeFromStash).build();
		List<SubStep> steps = withWayInEquipped(legs, step.getData());
		steps = withWalkToWayIn(steps, step.getData());
		steps = withGearOnArrival(steps);
		steps = withEntranaDeposits(steps);
		steps = withRideItemsWorn(route, steps);
		steps = withStaffWielded(route, steps, step);
		steps = withWeightCut(route, steps, step);
		steps = withRiskBanked(route, steps, step);
		steps = withBankTasksShown(steps);
		steps = withTrackPlayedOnTheWay(steps);
		return withWalksNamedByWhatTheyLeadTo(steps);
	}

	/**
	 * A walk reads as what it leads to, the act or the way in after it past further walks: "Kill a hellhound", not "Walk
	 * to the clue". Not when gear goes on between, which would read out of order, nor for a dig: "Dig" reads as now, so
	 * its walk says where it goes. The line and outlines stay the walk's.
	 */
	private static List<SubStep> withWalksNamedByWhatTheyLeadTo(List<SubStep> steps)
	{
		List<SubStep> named = new ArrayList<>(steps);
		for (int i = 0; i < named.size(); i++)
		{
			SubStep walk = named.get(i);
			SubStep led = isWalk(walk) ? ledTo(steps, i + 1) : null;
			if (led != null)
			{
				named.set(i, walk.toBuilder().text(led.getText().equals(DIG) ? WALK_TO_DIG : led.getText()).build());
			}
		}
		return List.copyOf(named);
	}

	private static SubStep ledTo(List<SubStep> steps, int from)
	{
		for (int i = from; i < steps.size(); i++)
		{
			SubStep sub = steps.get(i);
			if (!isWalk(sub))
			{
				return !sub.isPreparation() && (sub.getKind() == Kind.ACT || sub.getKind() == Kind.ENTER) ? sub : null;
			}
		}
		return null;
	}

	static boolean isWalk(SubStep sub)
	{
		return sub.getKind() == Kind.WALK || sub.getKind() == Kind.WALK_TO_CLUE;
	}

	/** The walk to Cecilia asks for the track already: it can be picked while running there. */
	private static List<SubStep> withTrackPlayedOnTheWay(List<SubStep> steps)
	{
		SubStep play = steps.stream().filter(sub -> sub.getDone() == SubStep.Done.TRACK_PLAYING).findFirst().orElse(null);
		if (play == null)
		{
			return steps;
		}
		return steps.stream().map(sub -> sub.getKind() == Kind.WALK_TO_CLUE ? sub.toBuilder().text(play.getText()).tab(Tab.MUSIC).build() : sub)
			.collect(toUnmodifiableList());
	}

	/** Where the route goes, or with no legs yet the step's targets: a step with spawns outside it (green dragons) may not. */
	private static int wildernessDepth(Route route, Step step)
	{
		List<Leg> legs = route.getLegs();
		Stream<WorldPoint> tiles = legs.isEmpty() ? step.getTargets().stream() : legs.stream().map(Leg::getTo).filter(Objects::nonNull);
		return tiles.mapToInt(PositionRules::wildernessLevel).max().orElse(0);
	}

	/**
	 * Before the ship or the balloon to Entrana, every weapon and piece of armour carried or worn is left behind: in the bank
	 * at the route's last bank stop before it, else in the deposit box by the monks for the ship, or at a bank first for the
	 * balloon. Both turn away anyone with one.
	 */
	private List<SubStep> withEntranaDeposits(List<SubStep> steps)
	{
		int crossing = IntStream.range(0, steps.size()).filter(i -> isEntranaCrossing(steps.get(i))).findFirst().orElse(-1);
		if (crossing < 0)
		{
			return steps;
		}
		Set<Integer> banned = snapshot.get().carriedIds().stream().filter(weaponOrArmour::test).collect(toUnmodifiableSet());
		if (banned.isEmpty())
		{
			return steps;
		}
		List<SubStep> out = new ArrayList<>(steps);
		int bank = IntStream.range(0, crossing).filter(i -> steps.get(i).getKind() == Kind.BANK).reduce((first, last) -> last).orElse(-1);
		if (bank >= 0)
		{
			out.add(bank + 1, bankDeposit(banned));
		}
		else if (ENTRANA_SHIP.equals(steps.get(crossing).getRow().getName()))
		{
			out.add(crossing, entranaDeposit(banned));
		}
		else
		{
			out.addAll(0, List.of(LegSteps.openBank(null), bankDeposit(banned), LegSteps.closeBank()));
		}
		return List.copyOf(out);
	}

	/**
	 * A way in with a weight limit (the dive to the Mogre Camp): when the player would weigh too much after the bank, the
	 * fewest changes that get them under are made there, at a bank first if the route has none. The line to get under
	 * stays before the way in while they weigh too much, as the bank may not be enough.
	 */
	private List<SubStep> withWeightCut(Route route, List<SubStep> steps, Step step)
	{
		StepIndex.WayIn way = step.getData().getWayIn();
		int wayIn = IntStream.range(0, steps.size()).filter(i -> steps.get(i).getWayIn() != null).findFirst().orElse(-1);
		if (way == null || way.getMaxWeight() == 0 || wayIn < 0)
		{
			return steps;
		}
		double over = snapshot.get().getWeight() + withdrawnWeight(route) - way.getMaxWeight();
		if (over < 0)
		{
			return steps;
		}
		List<SubStep> out = new ArrayList<>(steps);
		out.add(wayIn, SubStep.of(Kind.ACT, "Get under " + way.getMaxWeight() + " kg").done(SubStep.Done.UNDER_WEIGHT).build());
		weightCut(over, step, steps).ifPresent(cut -> cutAtBank(out, wayIn, cut));
		return List.copyOf(out);
	}

	private double withdrawnWeight(Route route)
	{
		return route.getWithdraw().stream().mapToDouble(use -> carriedWeight(use.getItemId(), use.getQuantity())).sum();
	}

	/** Teleport items and gear go only when nothing else is enough. */
	private Optional<WeightCut.Cut> weightCut(double over, Step step, List<SubStep> steps)
	{
		Set<Integer> needed = neededIds(step, steps);
		Set<Integer> putOnSlots = steps.stream().filter(sub -> sub.getDone() == SubStep.Done.WORN)
			.flatMap(sub -> sub.getActItems().stream()).map(this::slot).filter(OptionalInt::isPresent).map(OptionalInt::getAsInt)
			.collect(toUnmodifiableSet());
		Set<Integer> neededAndTeleports = new HashSet<>(needed);
		catalog.get().forEach(row -> row.getRequirements().getItems().forEach(clause -> clause.ids().forEach(neededAndTeleports::add)));
		return weightCut(over, neededAndTeleports, putOnSlots).or(() -> weightCut(over, needed, putOnSlots));
	}

	/** Nothing {@code kept} deposited, and no piece put on in a slot something is put on in already or kept worn in. */
	private Optional<WeightCut.Cut> weightCut(double over, Set<Integer> kept, Set<Integer> putOnSlots)
	{
		PlayerSnapshot player = snapshot.get();
		List<WeightCut.Item> carried = player.getInventory().entrySet().stream()
			.filter(item -> !kept.contains(item.getKey()) && !isClue(item.getKey()))
			.map(item -> new WeightCut.Item(item.getKey(), carriedWeight(item.getKey(), item.getValue())))
			.filter(item -> item.getWeight() > 0).collect(toList());
		Map<Integer, WeightCut.Item> worn = new HashMap<>();
		Set<Integer> lockedSlots = new HashSet<>(putOnSlots);
		for (int itemId : player.getWorn().keySet())
		{
			double weight = wornWeight(itemId);
			if (kept.contains(itemId) || weight <= 0)
			{
				slot(itemId).ifPresent(lockedSlots::add);
			}
			else
			{
				slot(itemId).ifPresent(slot -> worn.put(slot, new WeightCut.Item(itemId, weight)));
			}
		}
		return WeightCut.pick(over, carried, worn, weightReducingPieces(player, lockedSlots));
	}

	/** The owned piece taking off the most in each slot not locked, the bank's only while banking counts. */
	private Map<Integer, WeightCut.Piece> weightReducingPieces(PlayerSnapshot player, Set<Integer> lockedSlots)
	{
		Map<Integer, WeightCut.Piece> best = new HashMap<>();
		for (int itemId : new TreeSet<>(stepNeeds.getOwnedItemIds().get()))
		{
			Double worn = WORN_WEIGHTS.get(client.getItemDefinition(itemId).getName());
			OptionalInt slot = slot(itemId);
			if (worn != null && slot.isPresent() && !lockedSlots.contains(slot.getAsInt()))
			{
				double saving = player.getInventory().containsKey(itemId) ? carriedWeight(itemId, 1) - worn : -worn;
				best.merge(slot.getAsInt(), new WeightCut.Piece(itemId, saving), (a, b) -> b.getSaving() > a.getSaving() ? b : a);
			}
		}
		return best;
	}

	/**
	 * What the route and the step use: each sub-step's items, each teleport's, and what the step needs carried or worn,
	 * its way in's gear included.
	 */
	private Set<Integer> neededIds(Step step, List<SubStep> steps)
	{
		Set<Integer> needed = new HashSet<>();
		for (SubStep sub : steps)
		{
			needed.addAll(sub.getActItems());
			needed.addAll(sub.getBankItems());
			if (sub.getRow() != null)
			{
				sub.getRow().getRequirements().getItems().forEach(clause -> clause.ids().forEach(needed::add));
			}
		}
		snapshot.get().carriedIds().stream().filter(itemId -> isStepNeed(step, itemId)).forEach(needed::add);
		return needed;
	}

	private boolean isClue(int itemId)
	{
		return client.getItemDefinition(itemId).getName().startsWith("Clue scroll");
	}

	/** A stack weighs as one item. */
	private double carriedWeight(int itemId, int count)
	{
		ItemStats stats = itemStats.apply(itemId);
		if (stats == null)
		{
			return 0;
		}
		return stats.getWeight() * (client.getItemDefinition(itemId).isStackable() ? 1 : count);
	}

	private double wornWeight(int itemId)
	{
		Double reduced = WORN_WEIGHTS.get(client.getItemDefinition(itemId).getName());
		return reduced != null ? reduced : carriedWeight(itemId, 1);
	}

	private OptionalInt slot(int itemId)
	{
		ItemStats stats = itemStats.apply(itemId);
		return stats == null || !stats.isEquipable() ? OptionalInt.empty() : OptionalInt.of(stats.getEquipment().getSlot());
	}

	/**
	 * At the route's last withdraw before the way in, or at a bank opened first: the deposits, then the pieces not carried
	 * withdrawn with the rest, then put on. Worn items to deposit come off before the bank opens, which hides the
	 * equipment tab.
	 */
	private void cutAtBank(List<SubStep> out, int wayIn, WeightCut.Cut cut)
	{
		int withdraw = IntStream.range(0, wayIn).filter(i -> out.get(i).getKind() == Kind.WITHDRAW).reduce((first, last) -> last).orElse(-1);
		if (withdraw < 0)
		{
			out.addAll(0, List.of(LegSteps.openBank(null), LegSteps.closeBank()));
			withdraw = 1;
		}
		Set<Integer> carried = snapshot.get().carriedIds();
		Set<Integer> fromBank = cut.getEquip().stream().filter(itemId -> !carried.contains(itemId)).collect(toCollection(TreeSet::new));
		out.set(withdraw, withAlsoWithdrawn(out.get(withdraw), fromBank));
		int putOn = withdraw;
		for (int piece : cut.getEquip())
		{
			out.add(++putOn, equip(Set.of(piece), fromBank));
		}
		int bank = withdraw > 0 && out.get(withdraw - 1).getKind() == Kind.BANK ? withdraw - 1 : withdraw;
		if (!cut.getDeposit().isEmpty())
		{
			out.add(withdraw, bankDeposit(Set.copyOf(cut.getDeposit())));
		}
		SubStep off = takeOffWorn(cut.getDeposit());
		if (off != null)
		{
			out.add(bank, off);
		}
	}

	/** Worn items to deposit come off before the bank opens, which hides the equipment tab; null when none is worn. */
	private SubStep takeOffWorn(Collection<Integer> deposit)
	{
		Set<Integer> offSlots = deposit.stream().filter(snapshot.get().getWorn()::containsKey).map(this::slot)
			.filter(OptionalInt::isPresent).map(OptionalInt::getAsInt).collect(toSet());
		EquipmentInventorySlot[] off = Arrays.stream(EquipmentInventorySlot.values()).filter(slot -> offSlots.contains(slot.getSlotIdx()))
			.toArray(EquipmentInventorySlot[]::new);
		return off.length == 0 ? null : takeOff(List.of(new SlotLimitationRequirement("Deposited", off))).build();
	}

	/**
	 * Into the Wilderness over the risk limit, the most valuable items neither the route nor the step uses go in the bank
	 * first. The master scroll book's own Wilderness teleport reads its scroll, taken out before the book is banked.
	 */
	private List<SubStep> withRiskBanked(Route route, List<SubStep> steps, Step step)
	{
		int depth = wildernessDepth(route, step);
		WildernessRisk.AtRisk risk = depth > 0 ? atRisk.apply(snapshot.get(), depth) : null;
		if (risk == null)
		{
			return steps;
		}
		Set<Integer> needed = neededIds(step, steps);
		if (steps.stream().anyMatch(ScrollBook::readsBookIntoWilderness))
		{
			needed.remove(BookScrolls.BOOK);
		}
		List<Integer> toBank = risk.toBank(itemId -> needed.contains(itemId) || isClue(itemId));
		if (toBank.isEmpty())
		{
			return withoutEmptyBankStop(steps);
		}
		return ScrollBook.withBanked(steps, bankDeposit(Set.copyOf(toBank)), takeOffWorn(toBank), toBank.contains(BookScrolls.BOOK));
	}

	/**
	 * The plan banks before the Wilderness from the step's needs alone; the items the route uses stay too, which can
	 * leave nothing to deposit. A bank stop that would only open and close the bank is left out.
	 */
	private static List<SubStep> withoutEmptyBankStop(List<SubStep> steps)
	{
		SubStep closeBank = LegSteps.closeBank();
		for (int i = 0; i + 1 < steps.size(); i++)
		{
			if (steps.get(i).getKind() == Kind.BANK && steps.get(i + 1).equals(closeBank))
			{
				List<SubStep> out = new ArrayList<>(steps);
				out.subList(i, i + 2).clear();
				return List.copyOf(out);
			}
		}
		return steps;
	}

	private SubStep withAlsoWithdrawn(SubStep withdraw, Set<Integer> itemIds)
	{
		if (itemIds.isEmpty())
		{
			return withdraw;
		}
		Set<Integer> bankItems = new HashSet<>(withdraw.getBankItems());
		bankItems.addAll(itemIds);
		List<String> items = new ArrayList<>(withdraw.getItems());
		items.addAll(itemNames(itemIds));
		Map<Integer, Integer> carriedAfter = new HashMap<>(withdraw.getCarriedAfterBank());
		itemIds.forEach(itemId -> carriedAfter.put(itemId, 1));
		String text = withdraw.getItems().isEmpty() ? LegSteps.WITHDRAW : withdraw.getText();
		return withdraw.toBuilder().text(text).bankItems(Set.copyOf(bankItems)).items(List.copyOf(items))
			.carriedAfterBank(Map.copyOf(carriedAfter)).build();
	}

	/**
	 * What a ride takes worn (a fairy ring's staff, the ghost captain's ghostspeak amulet) goes on before its first use
	 * in the route and stays on for the rest, so a chained code's later hops follow each other with nothing between them.
	 */
	private List<SubStep> withRideItemsWorn(Route route, List<SubStep> steps)
	{
		PlayerSnapshot player = snapshot.get();
		Set<Integer> withdrawn = withdrawnIds(route);
		Set<Set<Integer>> putOn = new HashSet<>();
		List<SubStep> out = new ArrayList<>();
		for (SubStep sub : steps)
		{
			for (Set<Integer> items : toWear(sub.getRow(), player))
			{
				if (putOn.add(items))
				{
					out.add(equip(items, withdrawn));
				}
			}
			out.add(sub);
		}
		return List.copyOf(out);
	}

	/**
	 * A task cast on a staff's runes (enchanting dragonstone) wields the staff the route brings first, as a line of its
	 * own: the one withdrawn, else the one carried, as the plan counts only that staff's runes. None when it brings runes
	 * instead or the staff is wielded already.
	 */
	private List<SubStep> withStaffWielded(Route route, List<SubStep> steps, Step step)
	{
		PlayerSnapshot player = snapshot.get();
		Set<Integer> withdrawn = withdrawnIds(route);
		Set<Integer> stepStaves = staves.get().stream().filter(id -> StepHighlights.isStepItem(step, id)).collect(toUnmodifiableSet());
		if (stepStaves.stream().anyMatch(player.getWorn()::containsKey))
		{
			return steps;
		}
		Set<Integer> withdrawnStaff = stepStaves.stream().filter(withdrawn::contains).collect(toUnmodifiableSet());
		Set<Integer> staff = !withdrawnStaff.isEmpty() ? withdrawnStaff
			: stepStaves.stream().filter(player.getInventory()::containsKey).collect(toUnmodifiableSet());
		return staff.isEmpty() ? steps : withBefore(steps, sub -> sub.isTask() ? List.of(equip(staff, withdrawn)) : List.of());
	}

	/**
	 * Each of the row's must-be-worn clauses, as its items, that the player wears none of and cannot do without (the
	 * Lumbridge elite diary lets them use fairy rings with no staff).
	 */
	private static List<Set<Integer>> toWear(CatalogRow row, PlayerSnapshot player)
	{
		if (row == null)
		{
			return List.of();
		}
		return row.getRequirements().getItems().stream()
			.filter(ItemClause::isMustBeWorn)
			.filter(clause -> !AvailabilityEngine.isWaived(clause, player, AvailabilityService.nowMinutes()))
			.map(clause -> clause.ids().collect(toUnmodifiableSet()))
			.filter(items -> items.stream().noneMatch(player.getWorn()::containsKey))
			.collect(toList());
	}

	private static Set<Integer> withdrawnIds(Route route)
	{
		return route.getWithdraw().stream().map(ItemUse::getItemId).collect(toSet());
	}

	/** Each sub-step, with the ones {@code before} gives for it ahead of it. */
	private static List<SubStep> withBefore(List<SubStep> steps, Function<SubStep, List<SubStep>> before)
	{
		List<SubStep> out = new ArrayList<>();
		for (SubStep sub : steps)
		{
			out.addAll(before.apply(sub));
			out.add(sub);
		}
		return List.copyOf(out);
	}

	/** Named by the piece the player has on them or the route withdraws, else by the lowest id of {@code gear}. */
	private SubStep equip(Set<Integer> gear, Set<Integer> withdrawn)
	{
		Set<Integer> carried = snapshot.get().carriedIds();
		int piece = gear.stream().filter(id -> carried.contains(id) || withdrawn.contains(id))
			.findFirst().orElse(gear.stream().sorted().findFirst().orElseThrow());
		return SubStep.of(Kind.ACT, "Equip the " + client.getItemDefinition(piece).getName()).actItems(gear)
			.worn(List.of(anyOf(client.getItemDefinition(piece).getName(), gear))).done(SubStep.Done.WORN).tab(Tab.INVENTORY).build();
	}

	/** The ship or a balloon: every row landing on Entrana. */
	private static boolean isEntranaCrossing(SubStep step)
	{
		return step.getKind() == Kind.TELEPORT && ENTRANA.equals(step.getRow().getPick());
	}

	private SubStep entranaDeposit(Set<Integer> banned)
	{
		return SubStep.of(Kind.ACT, "Deposit in the deposit box:").items(itemNames(banned))
			.actItems(banned).objectIds(Set.of(ObjectID.SARIM_DEPOSIT_BOX)).option(DEPOSIT)
			.done(SubStep.Done.ITEMS_GONE).build();
	}

	private SubStep bankDeposit(Set<Integer> banned)
	{
		return LegSteps.depositInBank().items(itemNames(banned)).actItems(banned)
			.tab(Tab.INVENTORY).done(SubStep.Done.ITEMS_GONE).build();
	}

	private List<String> itemNames(Set<Integer> ids)
	{
		return ids.stream().map(id -> client.getItemDefinition(id).getName()).sorted().collect(toUnmodifiableList());
	}

	/** What to do at the step once there, its STASH items taken out first when they wait there. */
	public List<SubStep> acts(Step step)
	{
		return Acts.of(step, takeFromStash(step), handInItems(step));
	}

	/** What the step's NPC is handed, by name: Charlie's item, or the one Falo the Bard asks for. */
	private List<String> handInItems(Step step)
	{
		StepRequirements requirements = step.getRequirements();
		List<ItemRequirement> handedIn = ClueTypes.FALO.equals(step.getType()) ? requirements.getItems() : requirements.getOwnItems();
		return handedIn.stream().map(item -> item.getCollectiveName(client)).collect(toList());
	}

	/** The step's items wait in its filled STASH unit, and the player has none of them on. */
	boolean takeFromStash(Step step)
	{
		if (step == null || step.getData().getStash() == null)
		{
			return false;
		}
		return stepNeeds.of(step).getStash() == StashMemory.State.FILLED
			&& !step.getRequirements().itemsFulfilledBy(PlayerSnapshot.items(snapshot.get().carriedItems()));
	}

	/**
	 * The exits a walk goes through, in order: the walk data's, starting on a start leg from the one the walk from the
	 * player's tile takes first. The step's way in has lines of its own, so it isn't one.
	 */
	private List<Exit> exitsOf(Leg leg, StepIndex.WayIn way)
	{
		PlanStart from = start.get();
		boolean fromHere = from != null && PositionRules.near(leg.getFrom(), from.getTile(), START_DRIFT_TILES);
		Exit seen = from != null && from.getKind() == PlanStart.Kind.SCENE && fromHere ? from.getWalk().exitTo(leg.getTo()) : null;
		List<Exit> exits = new ArrayList<>(leg.getExits());
		if (seen != null)
		{
			int at = exits.indexOf(seen);
			exits = at >= 0 ? exits.subList(at, exits.size()) : List.of(seen);
		}
		else if (fromHere && from.getKind() == PlanStart.Kind.SCENE && !exits.isEmpty())
		{
			exits.set(0, Objects.requireNonNullElse(from.getWalk().cheapestAlike(exits.get(0)), exits.get(0)));
		}
		return exits.stream().filter(exit -> !isWayIn(exit, way)).collect(toUnmodifiableList());
	}

	/** The withdraw list, with how many of each item the player carries once what is still to take is taken. */
	private SubStep withdraw(Step step, Route route)
	{
		Map<Integer, Integer> carried = snapshot.get().carriedItems();
		return LegSteps.withdraw(route, use -> withdrawLine(step, use)).toBuilder()
			.carriedAfterBank(route.getWithdraw().stream().collect(toUnmodifiableMap(ItemUse::getItemId,
				use -> carried.getOrDefault(use.getItemId(), 0) + toTake(step, use), Integer::sum)))
			.build();
	}

	/** "2 x Green dragon leather" while more than one is still to take, else the name alone. */
	private String withdrawLine(Step step, ItemUse use)
	{
		int itemId = use.getItemId();
		String name = client.getItemDefinition(itemId).getName();
		if (onlyInBankedKit.test(itemId))
		{
			return client.getItemDefinition(ItemID.HUNTSMANS_KIT).getName() + " (" + name + " inside)";
		}
		int amount = toTake(step, use);
		return amount > 1 ? amount + " x " + name : name;
	}

	/** A step need's use carries the whole banked stack, so what the need still lacks; a teleport's use, what it spends (its runes). */
	private int toTake(Step step, ItemUse use)
	{
		return isStepNeed(step, use.getItemId()) ? stillToTake(step, use.getItemId()) : use.getQuantity();
	}

	private boolean isStepNeed(Step step, int itemId)
	{
		return stepNeeds.of(step).getNeeds().stream().anyMatch(need -> need.getRequirement().fulfilledBy(itemId));
	}

	/** What the step data says core asks for, less what is carried, while a step need it counts towards is unmet. */
	private int stillToTake(Step step, int itemId)
	{
		Map<Integer, Integer> carried = snapshot.get().carriedItems();
		Item[] carriedNow = PlayerSnapshot.items(carried);
		boolean unmet = stepNeeds.of(step).getNeeds().stream().map(RequiredItems.Need::getRequirement)
			.anyMatch(requirement -> requirement.fulfilledBy(itemId) && !requirement.fulfilledBy(carriedNow));
		return unmet ? step.getData().getAmounts().getOrDefault(itemId, 1) - carried.getOrDefault(itemId, 0) : 0;
	}

	/**
	 * From the spirit tree at this tile, the teleport to the first of the player's grown trees in the tree's list; null
	 * when none is known grown.
	 */
	private CatalogRow plantedTreeTeleport(WorldPoint tree)
	{
		Set<String> grown = snapshot.get().getPlantedTrees();
		return catalog.get().stream()
			.filter(row -> row.getCategory() == Category.SPIRIT_TREE && tree.equals(row.getOrigin()))
			.filter(row -> row.getRequirements().getPlantedTrees().stream().anyMatch(grown::contains))
			.min(Comparator.comparing(row -> row.getClicks().toString())).orElse(null);
	}

	/** The sub-steps of one route, built leg by leg: each stage's walk and act in turn, then the step's own acts. */
	@RequiredArgsConstructor
	private final class RouteSteps
	{
		final List<SubStep> steps = new ArrayList<>();
		final HouseState house = snapshot.get().getHouse();
		final Route route;
		final Step step;
		final boolean takeFromStash;

		/** The STASH unit stands outside the step's way in: its items come before going in. */
		private boolean stashFirst()
		{
			return takeFromStash && stashOutsideWayIn(step);
		}

		List<SubStep> build()
		{
			if (route.isOpenBankStart() && !route.getWithdraw().isEmpty())
			{
				steps.add(withdraw(step, route));
			}
			List<Stage> stages = step.getStages().stream().filter(stage -> !stage.getTiles().isEmpty()).collect(toList());
			List<Leg> legs = route.getLegs();
			int stage = 0;
			WorldPoint start = legs.isEmpty() ? null : legs.get(0).getFrom();
			if (start != null && stages.size() > 1 && stages.get(0).getTiles().contains(start))
			{
				addStageReached(start, stages.get(0), route.getStartBook());
				stage++;
			}
			for (int i = 0; i < legs.size(); i++)
			{
				Leg leg = legs.get(i);
				Leg next = i + 1 < legs.size() ? legs.get(i + 1) : null;
				List<Exit> exits = leg.getKind() == Leg.Kind.WALK ? exitsOf(leg, step.getData().getWayIn()) : List.of();
				Stage reached = stage < stages.size() - 1 && stages.get(stage).getTiles().contains(leg.getTo()) ? stages.get(stage) : null;
				if (reached != null && leg.getKind() == Leg.Kind.WALK && (exits.isEmpty() || walksOnToStage(exits.get(exits.size() - 1), leg, reached)))
				{
					exits.forEach(exit -> steps.add(LegSteps.exit(exit)));
					if (entersStepArea(leg, step))
					{
						steps.add(LegSteps.enter(step.getData()));
					}
					steps.add(LegSteps.walkToStage(leg, reached, step.getData()));
				}
				else
				{
					addLeg(leg, next, exits);
				}
				if (reached != null)
				{
					addStageReached(leg.getTo(), reached, leg.getBookAfter());
					stage++;
				}
			}
			addLastActs(stages);
			addActsDoneAnywhere(steps, step);
			return steps;
		}

		/**
		 * The stage's act where the route reaches it; a route can also start on it (planned again on arriving in the house
		 * whose spirit tree is the stage).
		 */
		private void addStageReached(WorldPoint at, Stage reached, Book book)
		{
			CatalogRow toPlanted = step.getData().isToPlantedTree() ? plantedTreeTeleport(at) : null;
			if (toPlanted != null)
			{
				steps.add(LegSteps.teleport(Leg.teleport(at, toPlanted, toPlanted.getDuration(), book), house));
			}
			else
			{
				addStageAct(steps, reached.atPlace(at));
			}
		}

		private void addLeg(Leg leg, Leg next, List<Exit> exits)
		{
			switch (leg.getKind())
			{
				case WALK:
					addWalk(leg, next, exits);
					break;
				case WILDERNESS_EXIT:
					steps.add(SubStep.of(Kind.WILDERNESS_EXIT, "Walk south out of deep Wilderness")
						.waypoint(leg.getTo()).goal(leg.getTo()).build());
					break;
				case SWAP_TELEPORT:
					steps.add(LegSteps.swap(leg));
					steps.add(LegSteps.teleport(leg, house));
					break;
				case TELEPORT:
					steps.add(LegSteps.teleport(leg, house));
					break;
				case FAIRY_RING:
					steps.addAll(LegSteps.fairyRing(leg));
					break;
				case SPELLBOOK_CHANGE:
					steps.add(LegSteps.change(leg));
					break;
				case BANK:
					steps.add(LegSteps.openBank(leg.getTo()));
					steps.add(withdraw(step, route));
					break;
				default:
					throw new IllegalArgumentException("unhandled leg kind " + leg.getKind());
			}
		}

		/**
		 * A walk into the step's area goes in by its way in, with the STASH items first when the unit stands outside. A
		 * walk that goes on past an exit takes it first, then walks on as any walk does; the last exit of one that ends
		 * by its landing is the walk's own line.
		 */
		private void addWalk(Leg leg, Leg next, List<Exit> exits)
		{
			if (exits.size() > 1 || exits.size() == 1 && walksOnPast(exits.get(0), leg, step))
			{
				steps.add(LegSteps.exit(exits.get(0)));
				addWalk(leg, next, exits.subList(1, exits.size()));
				return;
			}
			if (exits.isEmpty() && entersStepArea(leg, step))
			{
				if (stashFirst())
				{
					steps.add(LegSteps.stashWalk(stashTile(step)));
					steps.addAll(Acts.fromStash(step));
				}
				steps.add(LegSteps.enter(step.getData()));
			}
			if (!exits.isEmpty())
			{
				steps.add(LegSteps.exit(exits.get(0)));
			}
			else if (!boardedThere(next))
			{
				steps.add(LegSteps.walk(leg, next, step, takeFromStash && !stashFirst()));
			}
		}

		/** The last stage's act, or the step's own acts once every stage is done. */
		private void addLastActs(List<Stage> stages)
		{
			Stage last = stages.isEmpty() ? null : stages.get(stages.size() - 1);
			if (last != null && last.getKind() != Stage.Kind.FINAL)
			{
				addStageAct(steps, last);
			}
			else
			{
				steps.addAll(Acts.of(step, takeFromStash && !stashFirst(), handInItems(step)));
			}
		}
	}

	/** After the last bank stop and book change, which may be what brings the task's items or spellbook. */
	private static void addActsDoneAnywhere(List<SubStep> steps, Step step)
	{
		int at = 0;
		for (int i = 0; i < steps.size(); i++)
		{
			if (BRINGS_WHAT_THE_TASK_NEEDS.contains(steps.get(i).getKind()))
			{
				at = i + 1;
			}
		}
		for (Stage stage : step.getStages())
		{
			if (stage.getTiles().isEmpty())
			{
				steps.add(at++, stageAct(stage));
			}
		}
	}

	/** Ends when the stage is dropped from the step, which brings a new plan. */
	static SubStep stageAct(Stage stage)
	{
		return SubStep.of(Kind.ACT, stage.getAct()).stage(stage)
			.npcIds(stage.getNpcIds()).objectIds(stage.getObjectIds()).option(stage.getOption()).spans(stage.getSpans()).build();
	}

	/** The step's way in, when the player is on it: near its start, any floor, and not yet inside. */
	static SubStep goingIn(Step step, WorldPoint at)
	{
		StepIndex.WayIn way = step == null ? null : step.getData().getWayIn();
		boolean byStart = way != null && at != null && way.getTile() != null && at.distanceTo2D(way.getTile()) <= ON_WAY_IN_TILES;
		boolean onIt = way != null && (byStart || way.isPartWay(at)) && !way.isInside(at);
		return onIt ? LegSteps.enter(step.getData()) : null;
	}

	/**
	 * A bank, fairy ring, ride or spirit tree used where it stands: its own sub-step leads the line there and outlines it
	 * or colours its menu from the start, so no "Walk to" comes before it.
	 */
	private static boolean boardedThere(Leg next)
	{
		return next != null && (next.getKind() == Leg.Kind.FAIRY_RING || next.getKind() == Leg.Kind.BANK
			|| next.getKind() == Leg.Kind.TELEPORT && next.getRow().isLocated() && !next.getRow().isInHouse());
	}

	/** The lectern makes again the tablet the player last made there in one click: the task's tablet skips its list. */
	List<SubStep> withCreateLast(List<SubStep> steps, Step step)
	{
		int lastMade = snapshot.get().getLastTabletMade();
		if (step.getData().getMaking().stream().noneMatch(part -> part.getMake() >= 0 && part.getMake() == lastMade))
		{
			return steps;
		}
		Set<String> taskOptions = step.getStages().stream().filter(stage -> stage.getKind() == Stage.Kind.TASK)
			.map(Stage::getOption).filter(Objects::nonNull).collect(toUnmodifiableSet());
		Predicate<SubStep> atTask = sub -> sub.getOption() != null && taskOptions.contains(sub.getOption());
		return steps.stream().map(sub -> atTask.test(sub) ? sub.toBuilder().option(CREATE_LAST).build() : sub)
			.collect(toUnmodifiableList());
	}

	/**
	 * A bank stop shows what is done in the bank from the way there on, while its line and outline lead to the bank. A
	 * bank opened only to close it again shows itself.
	 */
	private static List<SubStep> withBankTasksShown(List<SubStep> steps)
	{
		List<SubStep> out = new ArrayList<>(steps);
		for (int i = 0; i + 1 < out.size(); i++)
		{
			SubStep bank = out.get(i);
			SubStep task = out.get(i + 1);
			boolean onlyCloses = task.getKind() == Kind.WITHDRAW && task.getItems().isEmpty();
			if (bank.getKind() == Kind.BANK && !onlyCloses)
			{
				out.set(i, bank.toBuilder().text(task.getText()).items(task.getItems())
					.detail(task.getDetail() != null ? task.getDetail() : bank.getDetail()).build());
			}
		}
		return List.copyOf(out);
	}

	/** The STASH unit stands outside the step's way in (the Agility Pyramid's, at its foot): its items come first. */
	private static boolean stashOutsideWayIn(Step step)
	{
		WorldPoint stash = stashTile(step);
		StepIndex.WayIn way = step.getData().getWayIn();
		return stash != null && way != null && !way.isInside(stash);
	}

	/**
	 * The walk lands from the exit far from where it ends, so it walks on past the landing. A dig's walk goes on unless the
	 * landing is the spot: "Dig" reads as now.
	 */
	/** An exit that lands beyond the stage's own arrival distance (the Myths' Guild statue, 10 tiles from its rocks). */
	private static boolean walksOnToStage(Exit exit, Leg leg, Stage stage)
	{
		return !PositionRules.near(exit.getDestination(), leg.getTo(), LegSteps.arrivalTiles(stage));
	}

	private static boolean walksOnPast(Exit exit, Leg leg, Step step)
	{
		int landingTiles = step.getRequirements().getSpade() == SpadeNeed.SPADE ? ARRIVE_TILES : LANDING_TILES;
		return !PositionRules.near(exit.getDestination(), leg.getTo(), landingTiles);
	}

	/** The way in's own row, or another row through its object to where it lands (the crevice's rows from each tile round it). */
	static boolean isWayIn(Exit exit, StepIndex.WayIn way)
	{
		return way != null && exit.getDestination().equals(way.getTo())
			&& (exit.getOrigin().equals(way.getTile()) || way.getObject() >= 0 && exit.getObjectId() == way.getObject());
	}

	static WorldPoint stashTile(Step step)
	{
		return step.getData().getStash() == null ? null : step.getData().getStash().getTile();
	}

	/**
	 * A walk from outside the step's hand-written way in to its target, or to anything else inside it (a STASH unit
	 * behind the same slope). A task's way in leads to its places, not to Sherlock.
	 */
	private static boolean entersStepArea(Leg leg, Step step)
	{
		StepIndex.WayIn way = step.getData().getWayIn();
		boolean toTarget = step.getTargets().contains(leg.getTo()) && !hasPlacedStages(step);
		return way != null && (toTarget || way.isInside(leg.getTo())) && !way.isInside(leg.getFrom()) && canPass(leg, way);
	}

	/**
	 * A walk covers at most a tile a half-tick, so one that starts further from the way in than its time allows goes in
	 * another way (into an altar out of the Abyss, not through its ruins). Dungeon tiles are measured from above them:
	 * up through the Trollheim cave to the Trollweiss slope is a short walk.
	 */
	private static boolean canPass(Leg leg, StepIndex.WayIn way)
	{
		return way.getTile() == null || aboveGround(leg.getFrom()).distanceTo2D(aboveGround(way.getTile())) <= leg.getHalfTicks();
	}

	/** The surface tile over a dungeon's: the game lays most dungeons out this far north of where they lie. */
	private static WorldPoint aboveGround(WorldPoint tile)
	{
		return tile.getY() >= DUNGEON_SOUTH_EDGE ? new WorldPoint(tile.getX(), tile.getY() - DUNGEON_OFFSET, tile.getPlane()) : tile;
	}

	private static boolean hasPlacedStages(Step step)
	{
		return step.getStages().stream().anyMatch(stage -> stage.getKind() != Stage.Kind.FINAL && !stage.getTiles().isEmpty());
	}

	/** The stage's acts after the walk there; what it does anywhere goes before that walk. */
	private static void addStageAct(List<SubStep> steps, Stage stage)
	{
		int walk = steps.size();
		while (walk > 0 && (isWalk(steps.get(walk - 1)) || steps.get(walk - 1).getKind() == Kind.ENTER))
		{
			walk--;
		}
		steps.addAll(walk, stage.getBeforeAnywhere());
		steps.addAll(stageActs(stage));
	}

	/** Gear the act wants worn goes on just before, so each part of a three-step can wear its own. */
	static List<SubStep> stageActs(Stage stage)
	{
		List<SubStep> acts = new ArrayList<>(remove(stage.getEmptied()));
		acts.addAll(stage.getBeforeThere());
		acts.addAll(stage.getWorn().isEmpty() ? List.of() : equip(stage.getWorn()));
		acts.add(stageAct(stage));
		return List.copyOf(acts);
	}

	/** Take off what core's empty-slot requirements forbid; none when there are none. */
	static List<SubStep> remove(List<ItemRequirement> emptied)
	{
		return emptied.isEmpty() ? List.of() : List.of(takeOff(emptied).build());
	}

	private static SubStep.SubStepBuilder takeOff(List<ItemRequirement> emptied)
	{
		String slots = EmptySlots.slotNames(emptied);
		return SubStep.of(Kind.ACT, "Take off " + (slots.equals(EmptySlots.EVERYTHING) ? slots : "your " + slots)).emptied(emptied).done(SubStep.Done.SLOTS_EMPTY)
			.tab(Tab.EQUIPMENT);
	}

	/**
	 * Put on the needs named, done once worn items alone meet them. A need is listed by name ("A negative prayer bonus")
	 * until the pieces that meet it are picked.
	 */
	static List<SubStep> equip(List<String> wornNeeds)
	{
		return List.of(SubStep.of(Kind.ACT, "Equip:").items(wornNeeds)
			.wornNeeds(wornNeeds).done(SubStep.Done.WORN).tab(Tab.INVENTORY).build());
	}

	/**
	 * The act's gear goes on as soon as the route lands, before walking or going in: a course fails without its Graceful,
	 * Ape Atoll's monkeys and a dust devil's cave hurt without theirs.
	 */
	private static List<SubStep> withGearOnArrival(List<SubStep> steps)
	{
		int equip = IntStream.range(0, steps.size()).filter(i -> !steps.get(i).getWornNeeds().isEmpty()).findFirst().orElse(-1);
		if (equip < 0)
		{
			return steps;
		}
		int landed = equip;
		while (landed > 0 && WALKS_IN.contains(steps.get(landed - 1).getKind()))
		{
			landed--;
		}
		List<SubStep> out = new ArrayList<>(steps);
		out.add(landed, out.remove(equip));
		return List.copyOf(out);
	}

	List<SubStep> withWayInEquipped(List<SubStep> steps, StepIndex.Entry data)
	{
		PlayerSnapshot player = snapshot.get();
		List<StepIndex.Requires> worn = data.wornRequiresFor(player::finished, player.carriedIds());
		if (worn.isEmpty())
		{
			return steps;
		}
		List<SubStep> equip = new ArrayList<>();
		worn.stream().filter(need -> need.getPutOn() != null).forEach(need -> equip.addAll(putOn(need)));
		List<StepIndex.Requires> ownWear = worn.stream().filter(need -> need.getPutOn() == null).collect(toList());
		if (!ownWear.isEmpty())
		{
			equip.add(SubStep.of(Kind.ACT, "Equip the " + ownWear.stream().map(StepIndex.Requires::getName).collect(joining(" and ")))
				.actItems(ownWear.stream().flatMap(need -> need.getIds().stream()).collect(toUnmodifiableSet()))
				.wornWayIn(true).wayIn(data.getWayIn()).done(SubStep.Done.WORN).tab(Tab.INVENTORY).build());
		}
		return withBefore(steps, sub -> sub.getKind() == Kind.ENTER ? equip : List.of());
	}

	/** The slots the NPC's gear goes in are emptied first; the NPC then puts it on, so the gear itself is never clicked. */
	private static List<SubStep> putOn(StepIndex.Requires need)
	{
		StepIndex.PutOn by = need.getPutOn();
		List<SubStep> acts = new ArrayList<>();
		if (!by.getFree().isEmpty())
		{
			List<ItemRequirement> emptied = List.of(new SlotLimitationRequirement(by.getText(), by.getFree().toArray(EquipmentInventorySlot[]::new)));
			acts.add(takeOff(emptied).wornWayIn(true).build());
		}
		acts.add(SubStep.of(Kind.ACT, by.getText()).npcIds(Set.copyOf(by.getNpcs())).option(by.getOption())
			.wornWayIn(true).done(SubStep.Done.WORN).build());
		return acts;
	}

	static ItemRequirement anyOf(String name, Collection<Integer> ids)
	{
		return new AnyRequirementCollection(name, ids.stream().sorted().map(SingleItemRequirement::new).toArray(ItemRequirement[]::new));
	}

	/**
	 * On a route to the way in, its gear goes on first, then the walk there: the walk reads as going in. Gear that only
	 * works there goes on at the way in instead: a sled can only be ridden at the top of Trollweiss Mountain. Already on
	 * the way (diving to the Mogre Camp's rocks), there is nothing to walk back to. Gear an NPC puts on goes on where the
	 * NPC stands (Larry, at the Iceberg's landing).
	 */
	private static List<SubStep> withWalkToWayIn(List<SubStep> steps, StepIndex.Entry data)
	{
		StepIndex.WayIn way = data.getWayIn();
		Predicate<SubStep> equip = sub -> sub.getWayIn() != null && sub.getKind() == Kind.ACT;
		if (way == null || steps.stream().noneMatch(equip))
		{
			return steps;
		}
		Predicate<SubStep> walkBefore = way.isGearThere() ? equip : sub -> sub.getKind() == Kind.ENTER;
		return withBefore(steps, sub -> walkBefore.test(sub)
			? List.of(LegSteps.walkTo("Walk to " + way.getText(), way.getTile(), ARRIVE_TILES).wayIn(way).build()) : List.of());
	}

	/** Client thread only. Weapons and armour as the Entrana monks see them: any attack, defence or strength bonus. */
	@Singleton
	static class CombatGear
	{
		@Inject
		ItemManager itemManager;

		boolean isWeaponOrArmour(int itemId)
		{
			ItemStats stats = itemManager.getItemStats(itemId);
			ItemEquipmentStats bonuses = stats == null || !stats.isEquipable() ? null : stats.getEquipment();
			return bonuses != null && (bonuses.getAstab() != 0 || bonuses.getAslash() != 0 || bonuses.getAcrush() != 0
				|| bonuses.getAmagic() != 0 || bonuses.getArange() != 0 || bonuses.getDstab() != 0 || bonuses.getDslash() != 0
				|| bonuses.getDcrush() != 0 || bonuses.getDmagic() != 0 || bonuses.getDrange() != 0 || bonuses.getStr() != 0
				|| bonuses.getRstr() != 0 || bonuses.getMdmg() != 0);
		}
	}
}
