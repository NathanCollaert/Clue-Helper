package com.cluehelper.travel;

import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.*;
import com.cluehelper.player.PlayerState;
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
	/** The Wilderness levels a teleport can ask for, the deepest first. */
	private static final int[] WILDERNESS_LEVELS = {30, 20, 0};
	private static final int NOWHERE = -1;

	@Inject
	BakedFile bakedFile;

	@Inject
	Evaluator evaluator;

	@Inject
	ScheduledExecutorService executor;

	volatile List<Transport> all = List.of();

	/** What a walk can follow besides the map: the rides, which have a start, and the crossings. */
	volatile List<Transport> rides = List.of();
	volatile List<Transport> crossings = List.of();

	/** The rows with a need for something worn: the only ones that can ask for an item to be put on. */
	volatile List<Transport> rowsAskingWorn = List.of();

	volatile List<Bank> banks = List.of();

	/** Set once every list above is read: until then a judging is made from part of the catalog, or none of it. */
	@Getter
	volatile boolean loaded;

	public void load()
	{
		executor.execute(() ->
		{
			all = bakedFile.load(TRANSPORTS_FILE, Transport.class);
			rides = all.stream().filter(transport -> transport.getStart() != null).collect(Collectors.toList());
			crossings = bakedFile.load(CROSSINGS_FILE, Transport.class);
			rowsAskingWorn = Stream.concat(all.stream(), crossings.stream())
				.filter(row -> row.getNeeds() != null && wornLeavesOf(row.getNeeds()).findAny().isPresent())
				.collect(Collectors.toList());
			banks = bakedFile.load(BANKS_FILE, Bank.class);
			loaded = true;
		});
	}

	/**
	 * Which rides and crossings the player can use, each judged once, with what is carried taken as worn: see
	 * {@link #toPutOn}. Asked on the client thread, where a var is read; the flood that follows them asks no condition.
	 */
	public OpenRows openRows(PlayerState player)
	{
		PlayerState wearing = player.withCarriedWorn();
		return OpenRows.of(rides, crossings, row -> holdsFor(row, wearing));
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
			return List.of(new Bank("the open bank", Area.of(player.getTile()), null, true));
		}
		return banks.stream().filter(bank -> holds(bank.getNeeds(), player)).collect(Collectors.toList());
	}

	/** What every loaded row, crossing and bank asks, and the spellbook each spell is on: all a judging reads of them. */
	public Stream<Condition> conditions()
	{
		Stream<Condition> spellbooks = all.stream().map(Transport::getSpellbook).filter(Objects::nonNull).distinct().map(Transports::onTheBook);
		Stream<Condition> needs = Stream.concat(all.stream(), crossings.stream()).map(Transport::getNeeds);
		return Stream.of(needs, banks.stream().map(Bank::getNeeds), spellbooks).flatMap(conditions -> conditions).filter(Objects::nonNull);
	}

	/**
	 * Every transport whose needs hold with what is carried taken as worn, wherever it starts, and every teleport from
	 * anywhere that fails only because the player stands too deep in the Wilderness. None until the catalog is loaded.
	 */
	public List<Usable> usable(PlayerState player)
	{
		PlayerState wearing = player.withCarriedWorn();
		return all.stream()
			.map(transport -> new Usable(transport, isOnPlayersSpellbook(transport, player),
				deepestWildernessOf(transport, wearing), evaluator.wildernessLevelOf(transport.getLanding().aTile())))
			.filter(usable -> usable.getWildernessAtMost() != NOWHERE)
			.collect(Collectors.toList());
	}

	/**
	 * What the player carries and has to put on before a row can be used, for each row that is open only once it is
	 * worn. A row that lacks anything else may be among them; it is open to no one, so nothing asks for it.
	 */
	public Map<Transport, List<Integer>> toPutOn(PlayerState player)
	{
		Map<Transport, List<Integer>> toPutOn = new HashMap<>();
		for (Transport row : rowsAskingWorn)
		{
			List<Integer> carriedOfWhatIsMissing = evaluator.missing(row.getNeeds(), player).stream()
				.flatMap(Transports::wornLeavesOf)
				.flatMap(worn -> worn.getItems().stream().filter(player.getCarried()::containsKey).limit(1))
				.distinct()
				.collect(Collectors.toList());
			if (!carriedOfWhatIsMissing.isEmpty())
			{
				toPutOn.put(row, carriedOfWhatIsMissing);
			}
		}
		return toPutOn;
	}

	private static Stream<Condition.Wears> wornLeavesOf(Condition condition)
	{
		return condition.getWears() != null ? Stream.of(condition.getWears())
			: Stream.of(condition.getAll(), condition.getAny())
				.filter(Objects::nonNull)
				.flatMap(List::stream)
				.flatMap(Transports::wornLeavesOf);
	}

	/**
	 * The player's own Wilderness level where the transport's needs hold there. Else, for a teleport from anywhere,
	 * the deepest shallower level they hold at. {@link #NOWHERE} where they hold at none.
	 */
	private int deepestWildernessOf(Transport transport, PlayerState player)
	{
		int levelHere = evaluator.wildernessLevelOf(player.getTile());
		if (holdsFor(transport, player))
		{
			return levelHere;
		}
		return transport.getStart() != null ? NOWHERE : IntStream.of(WILDERNESS_LEVELS)
			.filter(level -> level < levelHere && holdsFor(transport, evaluator.atWildernessLevel(player, level)))
			.findFirst()
			.orElse(NOWHERE);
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
		/** False for a spell of another book than the player's: its other needs hold, the book has to be changed. */
		boolean onPlayersSpellbook;
		/** The deepest Wilderness level it can be used at: the player's own level, or a shallower one to walk to first. */
		int wildernessAtMost;
		/** The Wilderness level of where it lands: what a move after it has to work at. */
		int landsAtWilderness;
	}
}
