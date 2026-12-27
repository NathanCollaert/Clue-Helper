package com.cluehelper.travel;

import com.cluehelper.ClueHelperConfig.SpellbookChanges;
import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.*;
import com.cluehelper.player.*;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.*;
import javax.inject.*;
import lombok.*;
import net.runelite.api.gameval.VarbitID;

/** The baked catalog of teleports, rides, crossings and banks, and which of them a player can use. */
@Singleton
public class Transports
{
	private static final String TRANSPORTS_FILE = "transports";
	private static final String CROSSINGS_FILE = "crossings";
	private static final String BANKS_FILE = "banks";
	private static final String CHANGES_FILE = "spellbook-changes";
	private static final String WAYS_IN_FILE = "ways-in";
	private static final int TICKS_TO_OPEN_A_REFUSED_ROW = 500;

	@Inject
	BakedFile bakedFile;

	@Inject
	Evaluator evaluator;

	@Inject
	ScheduledExecutorService executor;

	volatile List<Transport> all = List.of();

	/**
	 * What a walk can follow besides the map: the rides, which have a start, the spells after a change at a place among
	 * them, and the crossings.
	 */
	volatile List<Transport> rides = List.of();
	volatile List<Transport> crossings = List.of();

	/** The rows with a need for something worn: the only ones that can ask for an item to be put on. */
	volatile List<Transport> rowsAskingWorn = List.of();

	/** Each item of a need that several items meet, over every row. */
	volatile Set<Integer> interchangeable = Set.of();

	volatile List<Bank> banks = List.of();

	volatile List<SpellbookChange> changes = List.of();

	/** The start and the landing of each way that asks something and that some step is not reached without. Its ticks say how much it asks. */
	volatile List<Transport> waysIn = List.of();

	/**
	 * For each spell cast from anywhere, the move that makes a change to its spellbook and then casts it, by the change:
	 * a teleport, or a ride from where a change at a place is made.
	 */
	volatile Map<Transport, Map<SpellbookChange, Transport>> afterAChange = Map.of();

	/** Set once every list above is read: until then a judging is made from part of the catalog, or none of it. */
	@Getter
	volatile boolean loaded;

	public void load()
	{
		executor.execute(() ->
		{
			all = bakedFile.load(TRANSPORTS_FILE, Transport.class);
			crossings = bakedFile.load(CROSSINGS_FILE, Transport.class);
			rowsAskingWorn = Stream.concat(all.stream(), crossings.stream())
				.filter(row -> row.getNeeds() != null && leavesOf(row.getNeeds()).anyMatch(leaf -> leaf.getWears() != null))
				.collect(Collectors.toList());
			banks = bakedFile.load(BANKS_FILE, Bank.class);
			changes = bakedFile.load(CHANGES_FILE, SpellbookChange.class);
			waysIn = bakedFile.load(WAYS_IN_FILE, Transport.class);
			afterAChange = all.stream()
				.filter(spell -> spell.getSpellbook() != null && spell.getStart() == null)
				.collect(Collectors.toMap(spell -> spell, spell -> changes.stream()
					.filter(change -> change.getGives() == spell.getSpellbook())
					.collect(Collectors.toMap(change -> change, change -> change.before(spell)))));
			Stream<Transport> afterAChangeAtAPlace = afterAChange.values().stream().flatMap(byChange -> byChange.values().stream());
			rides = Stream.concat(all.stream(), afterAChangeAtAPlace)
				.filter(transport -> transport.getStart() != null)
				.collect(Collectors.toList());
			interchangeable = conditions().flatMap(Transports::interchangeableIn).collect(Collectors.toSet());
			loaded = true;
		});
	}

	/**
	 * Which rides and crossings the player can use, with what is carried taken as worn: see {@link #toPutOn}. A ride is
	 * open where {@link #usable} gave it for the same player, so a spell after a change at a place is open as its two
	 * parts are; each crossing is judged once. Each open row from the player's house comes with its walk there. Asked on
	 * the client thread, where a var is read; the flood that follows them asks no condition.
	 */
	public OpenRows openRows(PlayerState player, List<Usable> usable)
	{
		PlayerState wearing = player.withCarriedWorn();
		// The rows loaded, found again by identity: a row's own hash walks all its needs.
		Set<Transport> open = Collections.newSetFromMap(new IdentityHashMap<>());
		usable.stream().map(Usable::getTransport).filter(transport -> transport.getStart() != null).forEach(open::add);
		crossings.stream().filter(crossing -> holdsFor(crossing, wearing)).forEach(open::add);
		return OpenRows.of(rides, crossings, open::contains, row -> walkInsideTheHouse(row, player.getRemembered()));
	}

	/**
	 * For a row with a walk inside the house, the shortest walk remembered to a piece its needs ask and the house has:
	 * a row may ask any of the jewellery boxes, and one removed keeps its old walk. Else the row's marked default.
	 */
	private static int walkInsideTheHouse(Transport row, Map<String, Remembered.Value> remembered)
	{
		if (row.getWalkInsideTheHouse() == 0)
		{
			return 0;
		}
		return leavesOf(row.getNeeds())
			.map(Condition::getFact)
			.filter(piece -> piece != null && remembered.containsKey(piece) && remembered.get(piece).getValue() > 0)
			.map(piece -> remembered.get(Fact.walkTo(piece)))
			.filter(Objects::nonNull)
			.mapToInt(Remembered.Value::getValue)
			.min()
			.orElse(row.getWalkInsideTheHouse());
	}

	/**
	 * The banks the player can open, as they stand: a bank asks for nothing to be put on. While the bank's screen is
	 * open, only the one where they stand, whatever the tile and whether or not the baked file has it. On the client
	 * thread.
	 */
	public List<Bank> openBanks(PlayerState player)
	{
		if (player.isBankOpen())
		{
			return List.of(new Bank("the open bank", Area.of(player.getTile()), null, true, null));
		}
		return banks.stream().filter(bank -> holds(bank.getNeeds(), player)).collect(Collectors.toList());
	}

	/**
	 * What every loaded row, crossing, bank and spellbook change asks, and the spellbook each spell is on: all a judging
	 * reads of them.
	 */
	public Stream<Condition> conditions()
	{
		Stream<Condition> spellbooks = all.stream().map(Transport::getSpellbook).filter(Objects::nonNull).distinct().map(Transports::onTheBook);
		Stream<Condition> needs = Stream.concat(all.stream(), crossings.stream()).map(Transport::getNeeds);
		return Stream.of(needs, banks.stream().map(Bank::getNeeds), changes.stream().map(SpellbookChange::getNeeds), spellbooks)
			.flatMap(conditions -> conditions)
			.filter(Objects::nonNull);
	}

	/**
	 * The value now of each var that counts the uses taken of a spellbook change. On the client thread, for what pays a
	 * route on the search's thread, which may not read a varbit.
	 */
	public Map<Condition.Var, Integer> usesTakenByVar(PlayerState player)
	{
		return changes.stream()
			.map(SpellbookChange::getCharge)
			.filter(Objects::nonNull)
			.map(Transport.Charge::getCountedBy)
			.distinct()
			.collect(Collectors.toMap(counter -> counter,
				counter -> counter.isVarp() ? player.varp(counter.getId()) : player.varbit(counter.getId())));
	}

	/**
	 * Every transport whose needs hold with what is carried taken as worn, wherever it starts and however deep in the
	 * Wilderness the player stands. Then, for each spell among them that is of another spellbook than the player's, the
	 * teleport that changes to its spellbook first, by every change that is allowed and whose needs hold: each change is
	 * judged once, and such a teleport never as a row. None until the catalog is loaded.
	 */
	public List<Usable> usable(PlayerState player, SpellbookChanges allowed)
	{
		PlayerState wearing = evaluator.outsideTheWilderness(player.withCarriedWorn());
		List<Usable> usable = all.stream()
			.filter(transport -> holdsFor(transport, wearing))
			.map(transport -> new Usable(transport, isOnPlayersSpellbook(transport, player),
				deepestWildernessOf(transport), evaluator.wildernessLevelOf(transport.getLanding().aTile()), false))
			.collect(Collectors.toList());
		List<SpellbookChange> open = changes.stream()
			.filter(change -> isAllowed(change, allowed) && holds(change.getNeeds(), wearing))
			.collect(Collectors.toList());
		List<Usable> afterAnOpenChange = usable.stream()
			.filter(spell -> !spell.isOnPlayersSpellbook())
			.flatMap(spell -> open.stream()
				.filter(afterAChange.getOrDefault(spell.getTransport(), Map.of())::containsKey)
				// A change works at least to level 35 of the Wilderness, so how deep the two work is how deep the spell does.
				.map(change -> new Usable(afterAChange.get(spell.getTransport()).get(change), true, spell.getWildernessAtMost(),
					spell.getLandsAtWilderness(), !change.isForOneCast())))
			.collect(Collectors.toList());
		usable.addAll(afterAnOpenChange);
		return usable;
	}

	private static boolean isAllowed(SpellbookChange change, SpellbookChanges allowed)
	{
		return allowed == SpellbookChanges.ALL || allowed == SpellbookChanges.SPELLBOOK_SWAP && change.isForOneCast();
	}

	/**
	 * What the player carries and has to put on before a row can be used, for each row that is open only once it is
	 * worn. A row that lacks anything else may be among them; it is open to no one, so nothing asks for it. A spell
	 * cast after a spellbook change asks what the spell alone does.
	 */
	public Map<Transport, List<Integer>> toPutOn(PlayerState player)
	{
		Map<Transport, List<Integer>> toPutOn = new HashMap<>();
		for (Transport row : rowsAskingWorn)
		{
			List<Integer> carriedOfWhatIsMissing = evaluator.missing(row.getNeeds(), player).stream()
				.flatMap(Transports::leavesOf)
				.map(Condition::getWears)
				.filter(Objects::nonNull)
				.flatMap(worn -> worn.getItems().stream().filter(player.getCarried()::containsKey).limit(1))
				.distinct()
				.collect(Collectors.toList());
			if (!carriedOfWhatIsMissing.isEmpty())
			{
				toPutOn.put(row, carriedOfWhatIsMissing);
				afterAChange.getOrDefault(row, Map.of()).values()
					.forEach(changeThenSpell -> toPutOn.put(changeThenSpell, carriedOfWhatIsMissing));
			}
		}
		return toPutOn;
	}

	/** Every item that can do for a need of a row or of the step where another does. */
	public Stream<Integer> interchangeableFor(Condition stepNeeds)
	{
		return Stream.concat(interchangeable.stream(), Stream.ofNullable(stepNeeds).flatMap(Transports::interchangeableIn));
	}

	private static Stream<Integer> interchangeableIn(Condition needs)
	{
		return leavesOf(needs)
			.flatMap(leaf -> Stream.concat(Stream.ofNullable(leaf.getHas()).map(Condition.Has::getItems), Stream.ofNullable(leaf.getWears()).map(Condition.Wears::getItems)))
			.filter(items -> items.size() > 1)
			.flatMap(List::stream);
	}

	/** The leaves under a condition's all and any: each thing it asks to hold. */
	public static Stream<Condition> leavesOf(Condition condition)
	{
		return condition.getAll() == null && condition.getAny() == null ? Stream.of(condition)
			: Stream.of(condition.getAll(), condition.getAny())
				.filter(Objects::nonNull)
				.flatMap(List::stream)
				.flatMap(Transports::leavesOf);
	}

	/** How much a closed ride or crossing asks, in ticks. None for one every step is reached without: that is never what shuts the way. */
	public OptionalInt ticksToOpen(Transport row)
	{
		return row.getNeeds() == null ? OptionalInt.of(TICKS_TO_OPEN_A_REFUSED_ROW)
			: waysIn.stream().filter(row::isTheSameWayAs).mapToInt(Transport::getTicks).findFirst();
	}

	/** The deepest level a transport's needs allow. Every teleport from anywhere asks one; 0 for a ride, which is taken where it starts. */
	public static int deepestWildernessOf(Transport transport)
	{
		return Stream.ofNullable(transport.getNeeds())
			.flatMap(Transports::leavesOf)
			.map(Condition::getPlace)
			.filter(place -> place != null && place.getWildernessAtMost() != null)
			.mapToInt(Condition.Place::getWildernessAtMost)
			.min()
			.orElse(0);
	}

	private boolean holdsFor(Transport transport, PlayerState player)
	{
		return holds(transport.getNeeds(), player);
	}

	private boolean holds(Condition needsOrNone, PlayerState player)
	{
		return needsOrNone == null || evaluator.holds(needsOrNone, player);
	}

	private boolean isOnPlayersSpellbook(Transport transport, PlayerState player)
	{
		Transport.Spellbook book = transport.getSpellbook();
		return book == null || evaluator.holds(onTheBook(book), player);
	}

	/** The varbit numbers the books in the order of the enum. */
	private static Condition onTheBook(Transport.Spellbook book)
	{
		return Condition.builder()
			.var(new Condition.Var(false, VarbitID.SPELLBOOK, Condition.Var.Test.IS, book.ordinal()))
			.build();
	}

	@Value
	public static class Usable
	{
		Transport transport;
		/**
		 * False for a spell of another book than the player's: its other needs hold, the book has to be changed. True
		 * for a spell cast after a spellbook change, which is that change.
		 */
		boolean onPlayersSpellbook;
		/** The deepest Wilderness level it can be used at, wherever the player stands. */
		int wildernessAtMost;
		/** The Wilderness level of where it lands: what a move after it has to work at. */
		int landsAtWilderness;
		/** True where it leaves the player on another spellbook: what works after it was judged for the one before. */
		boolean spellbookLeftChanged;
	}
}
