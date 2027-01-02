package com.cluehelper.route;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.*;
import com.cluehelper.player.*;
import com.cluehelper.travel.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.stream.*;
import javax.inject.*;
import lombok.*;
import lombok.experimental.PackagePrivate;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.eventbus.*;

/**
 * The one place that asks for a route to the step of the clue in hand, and holds the answer. It asks by itself, each
 * tick that something a route depends on is another than at the last ask.
 */
@Slf4j
@Singleton
public class Routes
{
	/** What a way in asks where some things cannot be brought: true for a player who can leave them at a bank first. */
	private static final String LEFT_AT_A_BANK = "left at a bank";
	private static final int SEARCHES_AGAIN = 3;
	private static final int INVENTORY_SLOTS = 28;
	/** A player further than this from where the last search was asked did not walk there. */
	private static final int WALKED_AT_MOST = 10;
	private static final int RUN_IN_A_TICK = 2;
	private static final float AFTER_THE_PLAYER_AND_THE_CLUE_ARE_READ = -3;
	// Learned at every visit to the own house: never learned, the house was never seen inside.
	private static final String HOUSE_SEEN = "house exit portal";

	@Inject
	Client client;

	@Inject
	EventBus eventBus;

	@Inject
	PlayerReader playerReader;

	@Inject
	ClueInHand clueInHand;

	@Inject
	@PackagePrivate
	Transports transports;

	@Inject
	@PackagePrivate
	Walks walks;

	@Inject
	@PackagePrivate
	Evaluator evaluator;

	@Inject
	@PackagePrivate
	DeathCosts deathCosts;

	@Inject
	ClientThread clientThread;

	@Inject
	ScheduledExecutorService executor;

	@Inject
	@PackagePrivate
	ClueHelperConfig config;

	/** The rows the game refused since the login. Like every field but the answer, for the client thread only. */
	final Set<Transport> refused = new HashSet<>();

	/** The last question a search was asked. Null while there is nothing to ask. */
	Question asked;

	boolean searching;

	/** The newest question is of a new step, or of a player a move took away: its answer is not left for the next tick. */
	boolean isAnswerAwaited;

	/** The tick until which the player carries out a move of the held route. */
	int heldUntil;
	Transport heldFor;

	/** The player's tile as last read. Null before the first. */
	WorldPoint standsOn;

	/** The route is for a scroll that was not read yet: held for when it is, and not told. */
	boolean isAhead;

	/** What the player can use now and after the bank, as last judged and kept while the player is the same but for the tile. Null until the first. */
	Judged judged;

	boolean bankWasOpen;

	/**
	 * The places still to go to when the bank's screen last closed: a stop held for them counts as made. Null until one
	 * closes, and again once nothing can be asked: a step held anew begins with no bank left.
	 */
	List<Area> placesWhenABankWasLeft;

	/** The one test of a closed tile: the floods kept are told apart by it. */
	final Predicate<WorldPoint> inTheWilderness = tile -> evaluator.wildernessLevelOf(tile) > 0;

	/**
	 * The last question that nothing answered with the Wilderness closed. That holds at every tile walked to outside it,
	 * so it is not searched for again there: the floods of both searches are more than are kept. Null where the last
	 * search found a way round, or needed none. For the search alone.
	 */
	volatile Question withNoWayRound;

	/** The last question nothing reached, at the tile it was last asked from, and what was found to shut its way. For the search alone. */
	volatile Question shutFor;
	volatile Answer whatShutIt;

	/** What the last search found, a route to a step that cannot be done yet among it. */
	Answer found = new Answer(null, NoRoute.NO_PLAYER);

	/** What is told of it: no route while the player lacks something the step asks. */
	@Getter
	volatile Answer answer = found;

	public void start()
	{
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
	}

	/**
	 * Asks for a route when the step, the place or what the player can use is another than at the last ask. What a
	 * condition can ask is read here, on the client thread; the flood and the search run on the executor.
	 */
	@Subscribe(priority = AFTER_THE_PLAYER_AND_THE_CLUE_ARE_READ)
	public void onGameTick(GameTick tick)
	{
		Optional<PlayerState> player = playerReader.state();
		player.map(PlayerState::getTile).ifPresent(this::takeNoteOfALanding);
		Optional<Step> stepInHand = clueInHand.steps().stream().findFirst();
		boolean isStillToDo = stepInHand.isPresent() && player.isPresent() && !placesStillToDo(stepInHand.get(), player.get()).isEmpty();
		Optional<Step> stepNotReadYet = isStillToDo ? Optional.empty() : clueInHand.stepNotReadYet();
		isAhead = stepNotReadYet.isPresent();
		Optional<Step> step = stepNotReadYet.or(() -> stepInHand);
		List<Area> places = step.isEmpty() || player.isEmpty() ? List.of() : placesStillToDo(step.get(), player.get());
		boolean bankOpen = player.map(PlayerState::isBankOpen).orElse(false);
		boolean bankClosedThisTick = bankWasOpen && !bankOpen;
		bankWasOpen = bankOpen;
		// The bank's closing comes before the tick that brings a last withdrawal's inventory change: asked now, the
		// item would be in neither, and the route would send the player to a bank for it.
		if (bankClosedThisTick)
		{
			placesWhenABankWasLeft = isAhead ? List.of() : places;
			return;
		}
		NoRoute nothingToAsk = whyNothingCanBeAsked(places, player);
		if (nothingToAsk != null)
		{
			askNothing(isAhead && player.isPresent() ? NoRoute.NO_CLUE : nothingToAsk);
			return;
		}
		Question now = questionOf(places, step.get().getNeeds(), player.get());
		Why why = whyToSearch(now);
		boolean isTheSameStep = why != Why.FIRST && why != Why.NEW_STEP;
		if (!isTheSameStep)
		{
			found = new Answer(null, NoRoute.SEARCHING);
		}
		tell();
		// What a move spends leaves the inventory at its click. Asked then, another route would show until the landing.
		if (why == null || isTheSameStep && isHeld() || why == Why.NEW_PLACE && isInsideAShortcut())
		{
			return;
		}
		log.debug("Route asked for: {}", why);
		isAnswerAwaited |= !isTheSameStep || !isWalkedToFromTheLastAsk();
		asked = now;
		heldUntil = 0;
		if (!searching)
		{
			search(now);
		}
	}

	private boolean isHeld()
	{
		return client.getTickCount() < heldUntil;
	}

	/** As in a pipe or on a log. Asked from there only a teleport would lead on. */
	private boolean isInsideAShortcut()
	{
		return isWalkedToFromTheLastAsk() && !walks.canStandOn(standsOn);
	}

	private boolean isWalkedToFromTheLastAsk()
	{
		return standsOn.distanceTo(asked.getTile()) <= WALKED_AT_MOST;
	}

	/** The move is done once the player is carried off, however far from its row's tile or near to where it was clicked. */
	private void takeNoteOfALanding(WorldPoint tile)
	{
		Route held = found.getRoute();
		if (held != null && heldFor != null && isHeld() && tile.distanceTo(standsOn) > RUN_IN_A_TICK)
		{
			found = new Answer(held.landedAt(tile, heldFor), null);
			heldUntil = 0;
		}
		standsOn = tile;
	}

	/**
	 * Keeps the route as it is while the player carries out its next move, at most for so many ticks.
	 *
	 * @param move null while a crossing carries the player: then no jump of theirs counts as a landing
	 */
	public void hold(Transport move, int ticks)
	{
		heldFor = move;
		heldUntil = client.getTickCount() + ticks;
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged change)
	{
		if (change.getGameState() == GameState.LOGIN_SCREEN)
		{
			refused.clear();
			askNothing(NoRoute.NO_PLAYER);
		}
	}

	/** Closes a row the game refused though its needs hold, until the player logs out. On the client thread. */
	public void refuse(Transport row)
	{
		refused.add(row);
		heldUntil = 0;
	}

	/**
	 * Answers with what was found and what the player lacks at this tick, on the client thread, where a condition is
	 * judged. That changes with nothing to search for again, as when a spade is picked up.
	 */
	private void tell()
	{
		Answer told = isAhead ? new Answer(null, NoRoute.NO_CLUE) : whatWasFoundForThePlayerNow();
		if (!told.equals(answer))
		{
			answer = told;
		}
	}

	private Answer whatWasFoundForThePlayerNow()
	{
		Condition lackedByTheStep = lackedOf(judged.getStepNeeds());
		boolean cannotBeDone = lackedByTheStep != null && (found.getRoute() != null || found.getWhyNone() == NoRoute.NO_WAY_IN_THE_DATA);
		Condition lackedByTheWay = found.getWhyNone() == NoRoute.NOTHING_REACHES ? lackedOf(whatTheWayAsks(found.getRows())) : found.getLackedByTheWay();
		return new Answer(cannotBeDone ? null : found.getRoute(),
			cannotBeDone ? NoRoute.STEP_CANNOT_BE_DONE : found.getWhyNone(), found.getRows(), lackedByTheWay, lackedByTheStep);
	}

	/** Null where the player owns or has done all of it. */
	private Condition lackedOf(Condition needs)
	{
		return needs == null ? null : evaluator.missing(needs, judged.getOwningAll()).orElse(null);
	}

	/** All the closed ways, and of the rows that are the same way any one. A row the game refused can ask nothing. */
	private static Condition whatTheWayAsks(List<Transport> closed)
	{
		List<Transport> asking = closed.stream().filter(row -> row.getNeeds() != null).collect(Collectors.toList());
		return Condition.builder().all(asking.stream()
			.map(row -> Condition.builder()
				.any(asking.stream().filter(row::isTheSameWayAs).map(Transport::getNeeds).distinct().collect(Collectors.toList()))
				.build())
			.distinct()
			.collect(Collectors.toList())).build();
	}

	private void askNothing(NoRoute why)
	{
		asked = null;
		placesWhenABankWasLeft = null;
		if (answer.getWhyNone() != why)
		{
			found = new Answer(null, why);
			answer = found;
		}
	}

	/**
	 * The rows and teleports are judged again only for a player who changed in something a condition can ask, or for
	 * another step. No row asks a place but by its Wilderness level, which is no part of the judging, so a walk keeps it.
	 * Visible in the package for the tests.
	 *
	 * @param places    the place of each part still to do, the step's own last
	 * @param stepNeeds what the step asks; null where it asks nothing
	 */
	Question questionOf(List<Area> places, Condition stepNeeds, PlayerState player)
	{
		PlayerState asJudged = evaluator.outsideTheWilderness(player);
		Settings settings = new Settings(usesTheBank(player), config.allowedSpellbookChanges(), places.size() > 1);
		if (!isJudgedFor(asJudged, player, stepNeeds, settings))
		{
			judged = judge(player, asJudged, stepNeeds, settings);
		}
		Question read = new Question(places, player.getTile(), judged.getNow(), judged.getAfterTheBank(),
			new Supplies(player, judged.getPlayerAfterTheBank(), judged.getStorages(), transports.usesTakenByVar(player)),
			riskOf(places, stepNeeds, player), config.saveConsumables(), config.avoidWilderness());
		for (Transport row : refused)
		{
			read = read.without(row);
		}
		return read;
	}

	/**
	 * What a death would cost. Nothing is banked for it with the setting at 0, with no bank to use, from inside the
	 * Wilderness, for places that all lie outside it, or once a bank was opened and left.
	 */
	private Risk riskOf(List<Area> places, Condition stepNeeds, PlayerState player)
	{
		boolean isBankedFor = config.wildernessRisk() > 0 && usesTheBank(player) && !inTheWilderness.test(player.getTile())
			&& !places.equals(placesWhenABankWasLeft)
			&& places.stream().anyMatch(place -> place.getRectangles().stream().flatMap(Area.Rectangle::tiles).anyMatch(inTheWilderness));
		return isBankedFor ? Risk.of(player, judged.getPrices(), stepNeeds, deathCosts.kept(), config.wildernessRisk()) : Risk.NONE;
	}

	/**
	 * Judges twice: for the player as they stand, and for the player who took everything owned out at a bank, with
	 * what the step's own items need from the bank. Once only where the bank is not used. A judging made before the
	 * catalog is read keeps no player, so the next tick judges again.
	 */
	private Judged judge(PlayerState player, PlayerState asJudged, Condition stepNeeds, Settings settings)
	{
		log.debug("Rows and teleports judged");
		boolean catalogRead = transports.isLoaded();
		List<Condition> leavesReadingANumber = leavesReadingANumber(stepNeeds);
		List<Boolean> verdicts = evaluator.verdicts(leavesReadingANumber, player);
		CanUse now = canUse(player, settings);
		if (!settings.isBankUsed())
		{
			return new Judged(catalogRead ? asJudged : null, leavesReadingANumber, verdicts, stepNeeds, settings, now, null, null, Map.of(), Map.of(),
				ableToPutAnythingOn(asJudged.carryingAll(List.of())));
		}
		List<Bank> banks = transports.openBanks(player);
		Map<Remembered.Storage, Remembered.Seen> storages = evaluator.storagesToTakeFrom(player);
		Set<String> seenThen = new HashSet<>(player.getSeenNow());
		seenThen.add(LEFT_AT_A_BANK);
		PlayerState afterTheBank = evaluator.outsideTheWilderness(player.carryingAll(storages.values())).toBuilder().seenNow(seenThen).build();
		CanUse then = canUse(afterTheBank, settings);
		// A row was judged with what is carried taken as worn, so what it lacks is looked for the same way.
		PlayerState wearing = player.withCarriedWorn();
		PlayerState wearingAfterTheBank = afterTheBank.withCarriedWorn();
		AfterTheBank whatTheBankGives = new AfterTheBank(then, banks, toTake(now, then, wearing, wearingAfterTheBank, storages.values()),
			forTheStep(stepNeeds, player, wearingAfterTheBank, storages.values()));
		Stream<Integer> atRisk = Stream.of(player.getCarried(), player.getWorn(), whatTheBankGives.getForTheStep()).map(Map::keySet).flatMap(Set::stream);
		Stream<Integer> takenForARow = whatTheBankGives.getToTake().values().stream().map(Map::keySet).flatMap(Set::stream);
		Stream<Integer> storedInsteadOfAnother = transports.interchangeableFor(stepNeeds)
			.filter(item -> storages.values().stream().anyMatch(storage -> storage.getItems().containsKey(item)));
		return new Judged(catalogRead ? asJudged : null, leavesReadingANumber, verdicts, stepNeeds, settings, now, whatTheBankGives, afterTheBank,
			storages, deathCosts.pricesOf(Stream.of(atRisk, takenForARow, storedInsteadOfAnother).flatMap(items -> items), player), ableToPutAnythingOn(afterTheBank));
	}

	/** With all that is carried worn and nothing in the way: a slot to empty is something to do, not something the player lacks. */
	private static PlayerState ableToPutAnythingOn(PlayerState player)
	{
		return player.withCarriedWorn().toBuilder().wornBySlot(Map.of()).freeInventorySlots(INVENTORY_SLOTS).build();
	}

	/**
	 * The last judging holds for a player wherever they stand, at the same step, whose levels and vars give every
	 * leaf that reads one the same verdict, and while the settings are as they were.
	 */
	private boolean isJudgedFor(PlayerState asJudged, PlayerState player, Condition stepNeeds, Settings settings)
	{
		return judged != null && asJudged.equals(judged.getPlayer()) && Objects.equals(stepNeeds, judged.getStepNeeds())
			&& evaluator.verdicts(judged.getLeavesReadingANumber(), player).equals(judged.getVerdicts())
			&& settings.equals(judged.getSettings());
	}

	/** The setting, read on the client thread into the question so a search never sees it change. An ultimate ironman has no bank to use. */
	private boolean usesTheBank(PlayerState player)
	{
		return config.useTheBank() && evaluator.hasStorage(player, Remembered.Storage.BANK);
	}

	/** Walked again only for another step, or once the catalog is read: a walk over the catalog takes about 1.4 ms. */
	private List<Condition> leavesReadingANumber(Condition stepNeeds)
	{
		boolean walkedOverTheCatalog = judged != null && judged.getPlayer() != null;
		return walkedOverTheCatalog && Objects.equals(stepNeeds, judged.getStepNeeds()) ? judged.getLeavesReadingANumber()
			: evaluator.leavesReadingANumber(Stream.concat(transports.conditions(), Stream.ofNullable(stepNeeds)));
	}

	private CanUse canUse(PlayerState player, Settings settings)
	{
		List<Transports.Usable> usable = transports.usable(player, settings.getSpellbookChanges());
		CanUse toAPart = settings.isPartStillToDo() ? canUse(player, usable.stream()
			.filter(row -> !row.isSpellbookLeftChanged())
			.collect(Collectors.toList()), null) : null;
		return canUse(player, usable, toAPart);
	}

	private CanUse canUse(PlayerState player, List<Transports.Usable> usable, CanUse toAPart)
	{
		List<Transports.Usable> teleportsOnThePlayersBook = usable.stream()
			.filter(row -> row.isOnPlayersSpellbook() && row.getTransport().getStart() == null)
			.collect(Collectors.toList());
		return new CanUse(teleportsOnThePlayersBook, transports.toPutOn(player), transports.openRows(player, usable), toAPart);
	}

	/** For each teleport, ride and crossing only the bank opens: the items to take out for it, each with the need it is for. None for one that something has to be left for. */
	private Map<Transport, Map<Integer, Condition.Has>> toTake(CanUse now, CanUse then, PlayerState wearing, PlayerState wearingAfterTheBank,
		Collection<Remembered.Seen> storages)
	{
		Set<Transport> teleportsNow = now.getTeleports().stream().map(Transports.Usable::getTransport).collect(Collectors.toSet());
		Map<Transport, Map<Integer, Condition.Has>> toTake = new HashMap<>();
		Stream.concat(
				then.getTeleports().stream().map(Transports.Usable::getTransport).filter(teleport -> !teleportsNow.contains(teleport)),
				then.getRows().openButNotIn(now.getRows()).stream())
			.forEach(row -> toTake.put(row, evaluator.toTake(row.getNeeds(), wearing, wearingAfterTheBank, storages)));
		return toTake;
	}

	/**
	 * The step's own items to take out, where the storages and a huntsman's kit hold every item the step lacks: a stop
	 * for them is forced. A need that is no item is the guide's, and keeps no stop from being forced. Nothing where
	 * the step lacks no item, or lacks one that is owned nowhere.
	 */
	private Map<Integer, Condition.Has> forTheStep(Condition stepNeeds, PlayerState player, PlayerState wearingAfterTheBank,
		Collection<Remembered.Seen> storages)
	{
		if (stepNeeds == null || !evaluator.ownsEveryItem(stepNeeds, wearingAfterTheBank))
		{
			return Map.of();
		}
		PlayerState wearingWithWhatACarriedKitHolds = player.carryingAll(List.of()).withCarriedWorn();
		return evaluator.toTake(stepNeeds, wearingWithWhatACarriedKitHolds, wearingAfterTheBank, storages);
	}

	/** Null where a search would be asked what the last one was, and the held route can still be paid and its list is the same. */
	private Why whyToSearch(Question now)
	{
		if (asked == null)
		{
			return Why.FIRST;
		}
		if (!now.getPlaces().equals(asked.getPlaces()))
		{
			return Why.NEW_STEP;
		}
		if (!now.getNow().getRows().equals(asked.getNow().getRows()))
		{
			return Why.ROWS_CHANGED;
		}
		if (!now.getNow().equals(asked.getNow()) || now.getSaving() != asked.getSaving()
			|| now.getAvoiding() != asked.getAvoiding())
		{
			return Why.TELEPORTS_CHANGED;
		}
		if (!Objects.equals(now.getAfterTheBank(), asked.getAfterTheBank()) || now.getRisk().isOverTheLimit() != asked.getRisk().isOverTheLimit())
		{
			return Why.BANK_CHANGED;
		}
		if (!now.getTile().equals(asked.getTile()))
		{
			return Why.NEW_PLACE;
		}
		Route held = found.getRoute();
		if (held == null)
		{
			return null;
		}
		if (now.getSupplies().firstUnpaid(held).isPresent())
		{
			return Why.CANNOT_BE_PAID;
		}
		boolean listChanged = held.getStop() != null && now.getAfterTheBank() != null
			&& !held.getStop().equals(stopOf(held, now));
		return listChanged ? Why.LIST_CHANGED : null;
	}

	/** The stop of a route with what to take out and what to bank there, counted from what the player has now. */
	private Route.BankStop stopOf(Route route, Question question)
	{
		List<Route.Withdrawal> withdrawals = question.getSupplies().toWithdraw(route, question.getAfterTheBank());
		boolean leadsInside = Stream.concat(route.getPartsAfterStretches().stream(), Stream.of(route.getStretches().size()))
			.anyMatch(stretches -> stretches > 0 && inTheWilderness.test(RouteSearch.lastTileOf(route.getStretches().subList(0, stretches))));
		Map<Integer, Integer> toTake = new LinkedHashMap<>();
		Map<Integer, Integer> toDeposit = new LinkedHashMap<>();
		(leadsInside ? question.getRisk() : Risk.NONE)
			.toMove(route.rowsAfterTheStop(), withdrawals, question.getSupplies().getStorages().values())
			.forEach((item, amount) -> (amount > 0 ? toTake : toDeposit).put(item, Math.abs(amount)));
		PlayerState player = question.getSupplies().getPlayer();
		route.rowsAfterTheStop().stream().flatMap(Transport::notLetIn).forEach(item ->
		{
			int held = player.getCarried().getOrDefault(item, 0) + player.getWorn().getOrDefault(item, 0);
			if (held > 0)
			{
				toDeposit.put(item, held);
			}
		});
		return route.getStop().withWithdrawals(question.getSupplies().withdrawalsOf(toTake)).withDeposits(toDeposit);
	}

	/** One search runs at a time. Its answer comes back to the client thread, where the newest question waits. */
	private void search(Question question)
	{
		searching = true;
		RouteSearch.Followed followed = followed(found.getRoute(), question, placesWhenABankWasLeft);
		// A search that throws is answered too: without an answer no other would ever run.
		CompletableFuture.supplyAsync(() -> answerTo(question, followed), executor)
			.exceptionally(thrown ->
			{
				log.error("The search for a route failed", thrown);
				return new Answer(null, NoRoute.SEARCH_FAILED);
			})
			.thenAccept(justFound -> clientThread.invokeLater(() -> take(question, justFound)));
	}

	/**
	 * What a new search keeps to while it can, on the way to the next place: the held route's stop while something of
	 * its list is still to take out, and the teleports before it; once all of it is carried, or once the player opened a
	 * bank and left it at this step, the teleports after the stop, as those of a route with none. What was left in the
	 * bank is not fetched again for the margin's sake. Null where no route is held.
	 *
	 * @param held                   the route the player holds; null where none is held
	 * @param placesWhenABankWasLeft the places still to go to when the bank's screen last closed; null where none closed
	 */
	RouteSearch.Followed followed(Route held, Question question, List<Area> placesWhenABankWasLeft)
	{
		if (held == null)
		{
			return null;
		}
		Route.BankStop stop = held.getStop();
		List<Course.Stretch> stretches = held.getStretches().subList(0, held.stretchesToTheNextPlace());
		if (stop == null)
		{
			return new RouteSearch.Followed(teleportsStillToTake(stretches, question.getTile()), false);
		}
		boolean stopStillToMake = question.getAfterTheBank() != null
			&& !question.getPlaces().equals(placesWhenABankWasLeft)
			&& !stopOf(held, question).hasNothingToMove();
		List<Course.Stretch> stillToFollow = stopStillToMake ? stretches.subList(0, stop.getAfterStretches())
			: stretches.subList(stop.getAfterStretches(), stretches.size());
		return new RouteSearch.Followed(teleportsStillToTake(stillToFollow, question.getTile()), stopStillToMake);
	}

	/** The teleports among stretches that the player has not taken yet, in order. */
	private static List<Transport> teleportsStillToTake(List<Course.Stretch> stretches, WorldPoint tile)
	{
		return Route.stillToTake(stretches, tile).stream()
			.filter(Course.Stretch::isTeleport)
			.map(Course.Stretch::getMove)
			.collect(Collectors.toList());
	}

	/**
	 * An answer for another step than the one asked about by now is dropped. One for an earlier tile of this step is
	 * held until the newest question is answered.
	 */
	private void take(Question question, Answer justFound)
	{
		searching = false;
		if (asked != null && asked.getPlaces().equals(question.getPlaces()))
		{
			found = justFound;
			tell();
			if (isAnswerAwaited)
			{
				isAnswerAwaited = asked != question;
				eventBus.post(new WayAnswered());
			}
			log.debug("Route answered: {}", found.getRoute() == null ? found.getWhyNone() : "a route");
		}
		if (justFound.getWhyNone() == NoRoute.MAP_NOT_READ)
		{
			// Asked again at the next tick, until the map is read.
			asked = null;
		}
		else if (asked != null && asked != question)
		{
			search(asked);
		}
	}

	/**
	 * What a route from a tile can begin with: the teleports and, for each shallower Wilderness level some of them work
	 * at, the walk to the nearest tile no deeper than it. Slow where there is such a walk to find.
	 */
	public RouteSearch.Start startOf(WorldPoint tile, List<Transports.Usable> teleports, Map<Transport, List<Integer>> toPutOn, OpenRows rows)
	{
		int levelHere = evaluator.wildernessLevelOf(tile);
		List<RouteSearch.WayOut> waysOut = teleports.stream()
			.map(Transports.Usable::getWildernessAtMost)
			.filter(level -> level < levelHere)
			.distinct()
			.flatMap(level -> walks.courseOut(tile, rows, reached -> evaluator.wildernessLevelOf(reached) <= level)
				.map(walk -> new RouteSearch.WayOut(walk, level))
				.stream())
			.collect(Collectors.toList());
		return new RouteSearch.Start(tile, levelHere, teleports, waysOut, toPutOn);
	}

	/**
	 * What a route can go on with from a tile on its way, with no walk out of the Wilderness: too slow to find for every
	 * tile of a place, so one too deep there for a teleport counts as left on foot.
	 */
	private RouteSearch.Start startOnTheWay(WorldPoint tile, CanUse canUse)
	{
		return new RouteSearch.Start(tile, evaluator.wildernessLevelOf(tile), canUse.getTeleports(), List.of(), canUse.getToPutOn());
	}

	/** Null where a route can be asked for. */
	private NoRoute whyNothingCanBeAsked(List<Area> places, Optional<PlayerState> player)
	{
		if (player.isEmpty())
		{
			return NoRoute.NO_PLAYER;
		}
		if (places.isEmpty())
		{
			return clueInHand.isStepUnknown() ? NoRoute.STEP_NOT_IN_THE_DATA : clueInHand.steps().isEmpty() ? NoRoute.NO_CLUE : NoRoute.NO_ONE_PLACE;
		}
		if (player.get().isInInstance() || player.get().isAboardBoat())
		{
			return NoRoute.OFF_THE_MAP;
		}
		if (usesTheBank(player.get()) && !player.get().getStored().containsKey(Remembered.Storage.BANK))
		{
			return NoRoute.BANK_NOT_SEEN;
		}
		boolean houseNeverSeen = player.get().varbit(VarbitID.POH_HOUSE_LOCATION) != 0
			&& !player.get().getRemembered().containsKey(HOUSE_SEEN);
		return houseNeverSeen ? NoRoute.HOUSE_NOT_SEEN : null;
	}

	/** The parts that are asked now and that the player has not done, in order. */
	public List<Step.Part> partsStillToDo(Step step, PlayerState player)
	{
		return Stream.ofNullable(step.getParts()).flatMap(List::stream)
			.filter(part -> part.getOnlyWhen() == null || evaluator.holds(part.getOnlyWhen(), player))
			.filter(part -> part.getDone() == null || !evaluator.holds(part.getDone(), player))
			.collect(Collectors.toList());
	}

	/**
	 * The place of each part still to do, in order, and last the step's own. None for a step that has no one place. On
	 * the client thread, where a condition is judged.
	 */
	public List<Area> placesStillToDo(Step step, PlayerState player)
	{
		return Stream.concat(partsStillToDo(step, player).stream().map(Step.Part::getPlace), areaOf(step).stream())
			.collect(Collectors.toList());
	}

	/** Where the step's act counts: its area, or its one tile where no source gives an area. */
	private static Optional<Area> areaOf(Step step)
	{
		WorldPoint tile = step.getTile();
		return step.getArea() != null ? Optional.of(step.getArea()) : Optional.ofNullable(tile).map(Area::of);
	}

	/**
	 * The route as the settings "Avoid Wilderness" and "Wilderness risk" let it go. A way round is searched for first,
	 * and then, with too much at risk, one with the Wilderness closed as far as the bank: what lies inside is reached
	 * only by a stop. The search with the Wilderness open is made only where neither is found: to go through it, or to
	 * say that nothing else reaches. A player who stands in the Wilderness is searched for as without the settings.
	 *
	 * @param followed what the player follows of the route they hold; null where none is held
	 */
	Answer answerTo(Question asked, RouteSearch.Followed followed)
	{
		boolean guidesThroughIt = asked.getAvoiding() != ClueHelperConfig.AvoidWilderness.ALWAYS;
		boolean isAPlaceInside = asked.getPlaces().stream()
			.anyMatch(place -> place.getRectangles().stream().flatMap(Area.Rectangle::tiles).allMatch(inTheWilderness));
		boolean goesRoundIt = asked.getAvoiding() != ClueHelperConfig.AvoidWilderness.NEVER && !inTheWilderness.test(asked.getTile());
		if (goesRoundIt && isAPlaceInside && !guidesThroughIt)
		{
			return new Answer(null, NoRoute.IN_THE_WILDERNESS);
		}
		List<Question> withTheWildernessClosed = new ArrayList<>();
		if (goesRoundIt && !isAPlaceInside)
		{
			withTheWildernessClosed.add(asked.withClosedTiles(inTheWilderness));
		}
		if (guidesThroughIt && asked.getRisk().isOverTheLimit())
		{
			withTheWildernessClosed.add(asked.withNow(asked.getNow().withClosedTiles(inTheWilderness)));
		}
		if (!asked.isTheSameButForTheTile(withNoWayRound))
		{
			withNoWayRound = null;
			boolean nothingReaches = !withTheWildernessClosed.isEmpty();
			for (Question closed : withTheWildernessClosed)
			{
				Answer found = searchFor(closed, followed);
				if (found.getRoute() != null || found.getWhyNone() == NoRoute.MAP_NOT_READ)
				{
					return found;
				}
				nothingReaches &= found.getWhyNone() == NoRoute.NOTHING_REACHES;
			}
			withNoWayRound = nothingReaches ? asked : null;
		}
		Answer through = searchFor(asked, followed);
		if (through.getWhyNone() == NoRoute.NOTHING_REACHES)
		{
			return whatShutsTheWay(asked);
		}
		return through.getRoute() == null || guidesThroughIt || withTheWildernessClosed.isEmpty() ? through
			: new Answer(null, NoRoute.ONLY_THROUGH_THE_WILDERNESS);
	}

	/** Found once for a player who walks on with the same to use: it takes a flood to each place, which is not kept. */
	private Answer whatShutsTheWay(Question asked)
	{
		if (!asked.isTheSameButForTheTile(shutFor) || asked.getTile().distanceTo(shutFor.getTile()) > WALKED_AT_MOST)
		{
			whatShutIt = findWhatShutsTheWay(asked);
		}
		shutFor = asked;
		return whatShutIt;
	}

	/**
	 * The closed rows on the way that asks the least of the player, from where they get by the teleports they own.
	 * Where there is no way with those open either, the baked data has none.
	 */
	private Answer findWhatShutsTheWay(Question asked)
	{
		CanUse owned = asked.getAfterTheBank() == null ? asked.getNow() : asked.getAfterTheBank().getCanUse();
		List<Transport> shut = new ArrayList<>();
		WorldPoint tile = asked.getTile();
		for (int place = 0; place < asked.getPlaces().size(); place++)
		{
			CanUse canUse = asked.toThePlace(place, owned);
			OpenRows everyRow = canUse.getRows().withClosedRowsOpen(transports::ticksToOpen);
			Optional<Route> way = RouteSearch.quickest(startOf(tile, canUse.getTeleports(), Map.of(), everyRow),
				walks.costsOnceTo(asked.getPlaces().get(place), everyRow), row -> 0, null);
			if (way.isEmpty())
			{
				return new Answer(null, NoRoute.NO_WAY_IN_THE_DATA);
			}
			List<Transport> closed = everyRow.openButNotIn(canUse.getRows());
			way.get().rows().stream().filter(closed::contains).flatMap(taken -> closed.stream().filter(taken::isTheSameWayAs)).forEach(shut::add);
			tile = way.get().getStretches().isEmpty() ? tile : RouteSearch.lastTileOf(way.get().getStretches());
		}
		return new Answer(null, NoRoute.NOTHING_REACHES, shut, null, null);
	}

	/** The deepest Wilderness level a route enters, 0 where it stays outside. */
	public int wildernessLevelOf(Route route)
	{
		return route.getStretches().stream()
			.flatMap(stretch -> stretch.getTiles().stream())
			.mapToInt(evaluator::wildernessLevelOf)
			.max()
			.orElse(0);
	}

	/**
	 * Floods, searches, and counts what the route spends against what the player has. A step in parts is flooded from its
	 * last place back and searched part by part, and one whole route over their places is ranked, paid and given. The answer is the route without a stop, or
	 * the one through a bank where that ranks better, or where the step's own items force it. A route that cannot be
	 * paid is not given: the row it could not pay is closed, before the stop or after it, and the search runs again; a
	 * row closed before the stop is taken after one where the bank holds what it lacks. That can miss a route that would
	 * have paid another row with the same coins; it never gives one that cannot be followed. Of a cooldown that both
	 * sides of the stop would start, each side is searched without, and the quicker of the two is the answer.
	 * Visible in the package for the comparison with the judge, which has no use for what shuts the way.
	 *
	 * @param followed what the player follows of the route they hold; null where none is held
	 */
	Answer searchFor(Question asked, RouteSearch.Followed followed)
	{
		ToIntFunction<Transport> feeOf = row -> asked.getSupplies().feeOf(row, asked.getSaving());
		ToIntFunction<Transport> feeAfterTheStop = row -> asked.getSupplies().afterTheStop().feeOf(row, asked.getSaving());
		boolean followsAStop = followed != null && followed.isStopStillToMake();
		Question left = asked;
		List<Transport> ranShort = new ArrayList<>();
		Condition lacked = null;
		for (int search = 0; search <= SEARCHES_AGAIN; search++)
		{
			Question toSearch = left;
			CanUse now = left.toThePlace(0, left.getNow());
			Optional<WalkCosts> costs = costsToThePlace(0, left, left.getNow(), feeOf);
			if (costs.isEmpty())
			{
				return new Answer(null, NoRoute.MAP_NOT_READ);
			}
			RouteSearch.Start start = startOf(left.getTile(), now.getTeleports(), now.getToPutOn(), now.getRows());
			Optional<Route> withoutAStop = RouteSearch.quickest(start, costs.get(), feeOf,
					followed == null || followsAStop ? null : followed.getTeleports())
				.flatMap(route -> onToThePlacesAfter(route, toSearch, toSearch.getNow(), feeOf));
			int rankToBeat = left.getAfterTheBank() != null && left.getAfterTheBank().isForced() ? RouteSearch.NO_BOUND
				: RouteSearch.rankToBeat(withoutAStop, feeOf, followed);
			Optional<Route> route = throughABank(left, start, rankToBeat, feeOf, feeAfterTheStop, followsAStop ? followed.getTeleports() : null)
				.filter(throughABank -> RouteSearch.rankOf(throughABank, feeOf, feeAfterTheStop) < rankToBeat)
				.or(() -> withoutAStop);
			if (route.isEmpty())
			{
				return new Answer(null, search == 0 ? NoRoute.NOTHING_REACHES : NoRoute.CANNOT_BE_PAID, ranShort, lacked, null);
			}
			Optional<Condition.Cooldown> startedTwice = Supplies.startedTwice(route.get());
			if (startedTwice.isPresent())
			{
				return Stream.of(left.withoutAfterTheStop(startedTwice.get()), left.withoutBeforeTheStop(startedTwice.get()))
					.map(oneSide -> searchFor(oneSide, followed))
					.filter(answer -> answer.getRoute() != null)
					.min(Comparator.comparingInt(answer -> RouteSearch.rankOf(answer.getRoute(), feeOf, feeAfterTheStop)))
					.orElse(new Answer(null, NoRoute.CANNOT_BE_PAID));
			}
			Optional<Supplies.Unpaid> unpaid = asked.getSupplies().firstUnpaid(route.get());
			if (unpaid.isEmpty())
			{
				return new Answer(route.get(), null);
			}
			ranShort.add(unpaid.get().getRow());
			lacked = lacked == null ? asked.getSupplies().lackedFor(route.get()) : lacked;
			left = left.without(unpaid.get());
		}
		return new Answer(null, NoRoute.CANNOT_BE_PAID, ranShort, lacked, null);
	}

	/**
	 * What the way to one of the places costs with all that follows it: each tile of a place before the last begins at
	 * the rank of the best way on from it, so the place taken is the one the whole route is quickest over. That way on
	 * is weighed as if the route had spent nothing yet. Nothing until the map is read.
	 */
	private Optional<WalkCosts> costsToThePlace(int place, Question asked, CanUse canUse, ToIntFunction<Transport> feeOf)
	{
		Area area = asked.getPlaces().get(place);
		OpenRows rows = asked.toThePlace(place, canUse).getRows();
		if (place == asked.getPlaces().size() - 1)
		{
			return walks.costsTo(area, rows);
		}
		CanUse onward = asked.toThePlace(place + 1, canUse);
		return costsToThePlace(place + 1, asked, canUse, feeOf).flatMap(costsOnward -> walks.costsTo(
			RouteSearch.ranksOfTheWayOnFrom(area, tile -> startOnTheWay(tile, onward), costsOnward, feeOf), rows));
	}

	/**
	 * A route to the first place still to go to, and on from where it ends to each place after it. The teleports weighed
	 * on the way are those that can still be taken once the route so far is. Empty where a place cannot be reached.
	 *
	 * @param canUse what the player can use from here on: now, or after the bank where the route stops at one
	 */
	private Optional<Route> onToThePlacesAfter(Route toTheFirst, Question asked, CanUse canUse, ToIntFunction<Transport> feeOf)
	{
		Route route = toTheFirst;
		for (int place = 1; place < asked.getPlaces().size(); place++)
		{
			CanUse onward = asked.toThePlace(place, canUse);
			Predicate<Transport> stillToTake = asked.getSupplies().stillToTakeAfter(route);
			List<Transports.Usable> teleports = onward.getTeleports().stream()
				.filter(teleport -> stillToTake.test(teleport.getTransport()))
				.collect(Collectors.toList());
			WorldPoint reached = route.getStretches().isEmpty() ? asked.getTile() : RouteSearch.lastTileOf(route.getStretches());
			Optional<Route> next = RouteSearch.quickest(startOf(reached, teleports, onward.getToPutOn(), onward.getRows()),
				costsToThePlace(place, asked, canUse, feeOf).orElseThrow(), feeOf, null);
			if (next.isEmpty())
			{
				return next;
			}
			route = route.reachingAPart().then(next.get());
		}
		return Optional.of(route);
	}

	/**
	 * The best route that stops at a bank, before the first place still to go to, with the list of what to take out there
	 * for all that follows. At the bank the player has open, the route from there, with no flood to the banks. No flood
	 * is made where a stop cannot win: none for the rows the bank opens where it opens nothing and no stop is forced,
	 * and none to the banks where the stop and all that follows rank no better from any bank than the bound.
	 */
	private Optional<Route> throughABank(Question asked, RouteSearch.Start start, int rankToBeat, ToIntFunction<Transport> feeOf,
		ToIntFunction<Transport> feeAfterTheStop, List<Transport> followed)
	{
		AfterTheBank afterTheBank = asked.getAfterTheBank();
		if (afterTheBank == null || afterTheBank.getToTake().isEmpty() && !afterTheBank.isForced() && !asked.getRisk().isOverTheLimit())
		{
			return Optional.empty();
		}
		CanUse then = asked.toThePlace(0, afterTheBank.getCanUse());
		WalkCosts costsAfterTheStop = costsToThePlace(0, asked, afterTheBank.getCanUse(), feeAfterTheStop).orElseThrow();
		Map<WorldPoint, RouteSearch.Rest> restByTile = RouteSearch.restsFrom(afterTheBank.getBanks(),
			tile -> startOnTheWay(tile, then), costsAfterTheStop, afterTheBank.getToTake(), feeAfterTheStop);
		Function<Route, Optional<Route>> finish = toTheFirst -> onToThePlacesAfter(toTheFirst, asked, afterTheBank.getCanUse(), feeAfterTheStop)
			.map(route -> route.withStop(stopOf(route, asked)))
			.filter(route -> !route.getStop().hasNothingToMove());
		RouteSearch.Rest here = restByTile.get(asked.getTile());
		if (here != null && here.getBank().isOpen())
		{
			return finish.apply(RouteSearch.fromTheOpenBank(here, costsAfterTheStop));
		}
		if (restByTile.values().stream().noneMatch(rest -> rest.rank() < rankToBeat))
		{
			return Optional.empty();
		}
		Map<WorldPoint, Integer> rankOfTheRestByTile = new HashMap<>();
		restByTile.forEach((tile, rest) -> rankOfTheRestByTile.put(tile, rest.rank()));
		WalkCosts toTheBanks = walks.costsTo(rankOfTheRestByTile, asked.toThePlace(0, asked.getNow()).getRows()).orElseThrow();
		return RouteSearch.throughABank(start, toTheBanks, restByTile, costsAfterTheStop, finish, feeOf, rankToBeat, followed);
	}

	/**
	 * Posted on the client thread when a new step has its first answer, and when a move took the player away and the way
	 * on is found. That is between two ticks: what waited for it is shown at once, from what the last tick read of the player.
	 */
	public static final class WayAnswered
	{
	}

	/** What a search is asked: everything it needs of the player and the step, as read at one tick. */
	@Value
	static class Question
	{
		/** Where to go, in order: the place of each part still to do, and last the step's own. */
		List<Area> places;
		WorldPoint tile;
		@With
		CanUse now;
		/** Null where the bank is not used. */
		@With
		AfterTheBank afterTheBank;
		Supplies supplies;
		Risk risk;
		ClueHelperConfig.SaveConsumables saving;
		ClueHelperConfig.AvoidWilderness avoiding;

		boolean isTheSameButForTheTile(Question other)
		{
			return other != null && places.equals(other.places) && now.equals(other.now)
				&& Objects.equals(afterTheBank, other.afterTheBank) && risk.equals(other.risk);
		}

		/** The same question where no walk, ride or teleport may enter some tiles. */
		Question withClosedTiles(Predicate<WorldPoint> closed)
		{
			return withNow(now.withClosedTiles(closed)).withAfterTheBank(
				afterTheBank == null ? null : afterTheBank.withCanUse(afterTheBank.canUse.withClosedTiles(closed)));
		}

		/** The same question for a player who cannot use one row, with or without the bank: a teleport, a ride or a crossing. */
		Question without(Transport row)
		{
			return withNow(now.without(row)).withAfterTheBank(afterTheBank == null ? null : afterTheBank.without(row));
		}

		/**
		 * The same question with a row closed where it could not be paid: before a stop, or after it. One closed before
		 * the stop is taken after one where the bank holds what it lacks, such as the coins for a second toll.
		 */
		Question without(Supplies.Unpaid unpaid)
		{
			if (unpaid.isAfterTheStop())
			{
				return withAfterTheBank(afterTheBank.without(unpaid.getRow()));
			}
			Map<Integer, Condition.Has> toTake = afterTheBank == null ? Map.of() : supplies.toTakeFor(unpaid.getRow());
			AfterTheBank withAStop = toTake.isEmpty() ? afterTheBank : afterTheBank.withAStopFor(unpaid.getRow(), toTake);
			return withNow(now.without(unpaid.getRow())).withAfterTheBank(withAStop);
		}

		Question withoutBeforeTheStop(Condition.Cooldown cooldown)
		{
			return withNow(now.without(cooldown));
		}

		Question withoutAfterTheStop(Condition.Cooldown cooldown)
		{
			return withAfterTheBank(afterTheBank.withCanUse(afterTheBank.canUse.without(cooldown)));
		}

		/** Of what the player can use, what they can on the way to one of the places. */
		CanUse toThePlace(int place, CanUse canUse)
		{
			return place == places.size() - 1 ? canUse : canUse.getToAPart();
		}
	}

	/** What a player can travel by: the teleports on their book, what to put on for a row, and the open rides and crossings. */
	@Value
	static class CanUse
	{
		List<Transports.Usable> teleports;
		Map<Transport, List<Integer>> toPutOn;
		OpenRows rows;
		/**
		 * The same but for what leaves the player on another spellbook: what can be used on the way to a part before the
		 * last, as what follows it was judged for the spellbook of now. Null where no such part is still to do.
		 */
		CanUse toAPart;

		CanUse withClosedTiles(Predicate<WorldPoint> closed)
		{
			return new CanUse(teleports, toPutOn, rows.withClosedTiles(closed), toAPart == null ? null : toAPart.withClosedTiles(closed));
		}

		CanUse without(Transport row)
		{
			List<Transports.Usable> otherTeleports = teleports.stream()
				.filter(usable -> usable.getTransport() != row)
				.collect(Collectors.toList());
			return new CanUse(otherTeleports, toPutOn, rows.without(row), toAPart == null ? null : toAPart.without(row));
		}

		/** The same without the teleports that wait for a cooldown. No ride or crossing waits for one. */
		CanUse without(Condition.Cooldown cooldown)
		{
			List<Transports.Usable> otherTeleports = teleports.stream()
				.filter(usable -> !Supplies.waitsFor(usable.getTransport(), cooldown))
				.collect(Collectors.toList());
			return new CanUse(otherTeleports, toPutOn, rows, toAPart == null ? null : toAPart.without(cooldown));
		}
	}

	/** What a stop at a bank gives: where it can be made, and what the player can travel by with everything owned carried. */
	@Value
	static class AfterTheBank
	{
		@With
		CanUse canUse;
		/** The banks the player can open as they stand. */
		List<Bank> banks;
		/**
		 * For each row only the bank opens: the items to take out for it, each with the need it is for. No amounts,
		 * which change with every coin spent: they are counted for the one route held (Supplies.toWithdraw).
		 */
		Map<Transport, Map<Integer, Condition.Has>> toTake;
		/** The step's own items to take out, each with the need it is for. Not empty: a stop is forced. */
		Map<Integer, Condition.Has> forTheStep;

		AfterTheBank without(Transport row)
		{
			Map<Transport, Map<Integer, Condition.Has>> stillToTake = new HashMap<>(toTake);
			stillToTake.remove(row);
			return new AfterTheBank(canUse.without(row), banks, stillToTake, forTheStep);
		}

		/** The same with a row that the bank pays for only after a stop, as for a second use. */
		AfterTheBank withAStopFor(Transport row, Map<Integer, Condition.Has> itemsForIt)
		{
			Map<Transport, Map<Integer, Condition.Has>> withTheRow = new HashMap<>(toTake);
			withTheRow.put(row, itemsForIt);
			return new AfterTheBank(canUse, banks, withTheRow, forTheStep);
		}

		boolean isForced()
		{
			return !forTheStep.isEmpty();
		}
	}

	/** The settings a judging is made with, read on the client thread so a search never sees one change. */
	@Value
	static class Settings
	{
		/** The setting is on and the account has a bank. */
		boolean bankUsed;
		ClueHelperConfig.SpellbookChanges spellbookChanges;
		/** A part before the step's last is not done. */
		boolean partStillToDo;
	}

	/** What the rows and teleports were judged for, and what the judging gave. */
	@Value
	static class Judged
	{
		/** Outside the Wilderness, so another tile is the same player. */
		PlayerState player;
		/** Of the catalog's conditions and the step's needs, those that read a level or a var, which the player's equality leaves out. */
		List<Condition> leavesReadingANumber;
		List<Boolean> verdicts;
		/** What the step asks, for its own items. Null where it asks nothing. */
		Condition stepNeeds;
		Settings settings;
		CanUse now;
		/** Null where the bank is not used, and so is the player after it. */
		AfterTheBank afterTheBank;
		/** The player with everything owned carried, outside the Wilderness as every bank is. */
		PlayerState playerAfterTheBank;
		/** What can be taken out at a bank, the bank first. Empty where the bank is not used. */
		Map<Remembered.Storage, Remembered.Seen> storages;
		/** What is carried, worn or could be taken out, as the client prices it. Empty where the bank is not used. */
		Map<Integer, DeathCosts.Price> prices;
		/** The player with everything owned carried and worn: what they lack still is owned nowhere. */
		PlayerState owningAll;
	}

	@Value
	@AllArgsConstructor
	public static class Answer
	{
		/** Null where there is no route. */
		Route route;
		/** Null with a route. */
		NoRoute whyNone;
		/** The closed rows that shut the way where nothing reaches, or those that ran short where a route cannot be paid. Else empty. */
		List<Transport> rows;
		/**
		 * What those closed rows ask that the player owns or has done nowhere, or the items the best route spends too many
		 * of where none can be paid. Null where nothing.
		 */
		Condition lackedByTheWay;
		/** What the step itself asks that the player owns or has done nowhere. There is no route then. Null where nothing. */
		Condition lackedByTheStep;

		private Answer(Route route, NoRoute whyNone)
		{
			this(route, whyNone, List.of(), null, null);
		}
	}

	/** Why a search is asked for. */
	enum Why
	{
		/** Nothing was asked since there was nothing to ask. */
		FIRST,
		/** Another clue, or a part of the step that is done now. */
		NEW_STEP,
		/** A ride's or a crossing's yes or no. */
		ROWS_CHANGED,
		/** The teleports the player can use, what is to put on for a row, or the setting. */
		TELEPORTS_CHANGED,
		/** What a stop at a bank gives: the open banks, and what the player could use after it; or the setting Use the bank. */
		BANK_CHANGED,
		NEW_PLACE,
		/** What is carried no longer pays the held route. */
		CANNOT_BE_PAID,
		/** What is carried changes what the held route's stop takes out: an item taken out, a coin spent. */
		LIST_CHANGED
	}

	public enum NoRoute
	{
		/** A new step, and its route is not found yet. */
		SEARCHING,
		NO_CLUE,
		/** The baked data does not know the step of the clue in hand: the plugin's gap. */
		STEP_NOT_IN_THE_DATA,
		/** A step done anywhere, or whose place is found on the way: a skill challenge, hot and cold. */
		NO_ONE_PLACE,
		/** No player was read yet since the login. */
		NO_PLAYER,
		/** In an instance that is no house, or aboard a boat: where the player is on the map is not known. */
		OFF_THE_MAP,
		/** The account has a bank the plugin never saw open: what a stop there would give is not known. */
		BANK_NOT_SEEN,
		/** The account has a house the plugin never saw inside: what it has is not known. */
		HOUSE_NOT_SEEN,
		MAP_NOT_READ,
		/** A way leads there, and the step itself asks something the player lacks. */
		STEP_CANNOT_BE_DONE,
		/** Every way asks something the player lacks. */
		NOTHING_REACHES,
		/** No way leads to the step whatever the player has: the plugin's gap. */
		NO_WAY_IN_THE_DATA,
		/** Avoid Wilderness is on Always, and a place still to go to lies in the Wilderness alone. */
		IN_THE_WILDERNESS,
		/** Avoid Wilderness is on Always, and nothing reaches the step but through the Wilderness. */
		ONLY_THROUGH_THE_WILDERNESS,
		/** Every route found spends more of something than the player has, or starts a cooldown twice. */
		CANNOT_BE_PAID,
		/** The search threw: the plugin's fault. */
		SEARCH_FAILED
	}
}
