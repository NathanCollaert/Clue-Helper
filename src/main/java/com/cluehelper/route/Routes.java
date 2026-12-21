package com.cluehelper.route;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.*;
import com.cluehelper.player.*;
import com.cluehelper.travel.*;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Collectors;
import javax.inject.*;
import lombok.*;
import lombok.experimental.PackagePrivate;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.*;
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
	private static final int SEARCHES_AGAIN = 3;
	/** The game lands a teleport up to this many tiles from where its row says. */
	private static final int LANDED_WITHIN = 5;
	private static final int NO_ANIMATION = -1;
	private static final float AFTER_THE_PLAYER_AND_THE_CLUE_ARE_READ = -3;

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

	/** The rows and teleports as last judged, kept while the player is the same but for the tile. Null until the first. */
	Judged judged;

	@Getter
	volatile Answer answer = new Answer(null, NoRoute.NO_PLAYER);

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
		Optional<Area> area = clueInHand.steps().stream().findFirst().flatMap(Routes::areaOf);
		Optional<PlayerState> player = playerReader.state();
		NoRoute nothingToAsk = whyNothingCanBeAsked(area, player);
		if (nothingToAsk != null)
		{
			askNothing(nothingToAsk);
			return;
		}
		Question now = questionOf(area.get(), player.get());
		Why why = whyToSearch(now);
		boolean isTheSameStep = why != Why.FIRST && why != Why.NEW_STEP;
		// What a move spends leaves the inventory at its click. Asked then, another route would show until the landing.
		if (why == null || isTheSameStep && client.getLocalPlayer().getAnimation() != NO_ANIMATION)
		{
			return;
		}
		if (why == Why.NEW_STEP)
		{
			answer = new Answer(null, NoRoute.SEARCHING);
		}
		log.debug("Route asked for: {}", why);
		asked = now;
		if (!searching)
		{
			search(now);
		}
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
	}

	private void askNothing(NoRoute why)
	{
		asked = null;
		if (answer.getWhyNone() != why)
		{
			answer = new Answer(null, why);
		}
	}

	/**
	 * The rows and teleports are judged again only for a player who changed in something a condition can ask. No row
	 * asks a place but by its Wilderness level, so a step within one level keeps the judging. Visible in the package for
	 * the tests.
	 */
	Question questionOf(Area area, PlayerState player)
	{
		PlayerState asJudged = evaluator.atWildernessLevel(player, evaluator.wildernessLevelOf(player.getTile()));
		if (judged == null || !asJudged.equals(judged.getPlayer()))
		{
			judged = judge(player, asJudged);
		}
		Question read = new Question(area, player.getTile(), judged.getTeleports(), judged.getToPutOn(), judged.getRows(),
			new Supplies(player), config.saveConsumables());
		for (Transport row : refused)
		{
			read = read.without(row);
		}
		return read;
	}

	/** A judging made before the catalog is read keeps no player, so the next tick judges again. */
	private Judged judge(PlayerState player, PlayerState asJudged)
	{
		log.debug("Rows and teleports judged");
		boolean catalogRead = transports.isLoaded();
		List<Transports.Usable> teleportsOnThePlayersBook = transports.usable(player).stream()
			.filter(usable -> usable.isOnPlayersSpellbook() && usable.getTransport().getStart() == null)
			.collect(Collectors.toList());
		return new Judged(catalogRead ? asJudged : null, teleportsOnThePlayersBook, transports.toPutOn(player),
			transports.openRows(player));
	}

	/** Null where a search would be asked what the last one was, and the held route can still be paid. */
	private Why whyToSearch(Question now)
	{
		if (asked == null)
		{
			return Why.FIRST;
		}
		if (!now.getArea().equals(asked.getArea()))
		{
			return Why.NEW_STEP;
		}
		if (!now.getRows().equals(asked.getRows()))
		{
			return Why.ROWS_CHANGED;
		}
		if (!now.getTeleports().equals(asked.getTeleports()) || !now.getToPutOn().equals(asked.getToPutOn()) || now.getSaving() != asked.getSaving())
		{
			return Why.TELEPORTS_CHANGED;
		}
		if (!now.getTile().equals(asked.getTile()))
		{
			return Why.NEW_PLACE;
		}
		Route held = answer.getRoute();
		return held != null && now.getSupplies().firstUnpaid(held).isPresent() ? Why.CANNOT_BE_PAID : null;
	}

	/** One search runs at a time. Its answer comes back to the client thread, where the newest question waits. */
	private void search(Question question)
	{
		searching = true;
		List<Transport> followed = teleportsStillToTake(question.getTile());
		executor.execute(() ->
		{
			Answer found = answerTo(question, followed);
			clientThread.invokeLater(() -> take(question, found));
		});
	}

	/**
	 * The teleports of the held route the player has not taken yet, in order: what a new search keeps to while it can.
	 * One whose landing the player stands at is taken, and so is every one before it. Null where no route is held.
	 */
	private List<Transport> teleportsStillToTake(WorldPoint tile)
	{
		Route held = answer.getRoute();
		if (held == null)
		{
			return null;
		}
		List<Transport> toTake = new ArrayList<>();
		for (Course.Stretch stretch : held.getStretches())
		{
			Transport move = stretch.getMove();
			if (move != null && move.getStart() == null)
			{
				toTake.add(move);
				WorldPoint landing = stretch.getTiles().get(1);
				if (landing.distanceTo(tile) <= LANDED_WITHIN)
				{
					toTake.clear();
				}
			}
		}
		return toTake;
	}

	/**
	 * An answer for another step than the one asked about by now is dropped. One for an earlier tile of this step is
	 * held until the newest question is answered.
	 */
	private void take(Question question, Answer found)
	{
		searching = false;
		if (asked != null && asked.getArea().equals(question.getArea()))
		{
			answer = found;
			log.debug("Route answered: {}", found.getRoute() == null ? found.getWhyNone() : "a route");
		}
		if (found.getWhyNone() == NoRoute.MAP_NOT_READ)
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

	/** Null where a route can be asked for. */
	private static NoRoute whyNothingCanBeAsked(Optional<Area> area, Optional<PlayerState> player)
	{
		if (area.isEmpty())
		{
			return NoRoute.NO_PLACE;
		}
		if (player.isEmpty())
		{
			return NoRoute.NO_PLAYER;
		}
		return player.get().isInInstance() || player.get().isAboardBoat() ? NoRoute.OFF_THE_MAP : null;
	}

	/** Where the step's act counts: its area, or its one tile where no source gives an area. */
	private static Optional<Area> areaOf(Step step)
	{
		WorldPoint tile = step.getTile();
		return step.getArea() != null ? Optional.of(step.getArea())
			: Optional.ofNullable(tile).map(only -> new Area(List.of(
				new Area.Rectangle(only.getX(), only.getY(), only.getX(), only.getY(), only.getPlane()))));
	}

	/**
	 * Floods, searches, and counts what the route spends against what the player has. A route that cannot be paid is
	 * not given: the row it could not pay is closed and the search runs again. That can miss a route that would have
	 * paid another row with the same coins; it never gives one that cannot be followed.
	 *
	 * @param followed the teleports still to take of the route the player follows; null where none is followed
	 */
	Answer answerTo(Question asked, List<Transport> followed)
	{
		Question left = asked;
		for (int search = 0; search <= SEARCHES_AGAIN; search++)
		{
			Optional<WalkCosts> costs = walks.costsTo(left.getArea(), left.getRows());
			if (costs.isEmpty())
			{
				return new Answer(null, NoRoute.MAP_NOT_READ);
			}
			RouteSearch.Start start = startOf(left.getTile(), left.getTeleports(), left.getToPutOn(), left.getRows());
			Optional<Route> route = RouteSearch.quickest(start, costs.get(), row -> asked.getSupplies().feeOf(row, asked.getSaving()), followed);
			if (route.isEmpty())
			{
				return new Answer(null, search == 0 ? NoRoute.NOTHING_REACHES : NoRoute.CANNOT_BE_PAID);
			}
			Optional<Transport> unpaid = asked.getSupplies().firstUnpaid(route.get());
			if (unpaid.isEmpty())
			{
				return new Answer(route.get(), null);
			}
			left = left.without(unpaid.get());
		}
		return new Answer(null, NoRoute.CANNOT_BE_PAID);
	}

	/** What a search is asked: everything it needs of the player and the step, as read at one tick. */
	@Value
	static class Question
	{
		Area area;
		WorldPoint tile;
		List<Transports.Usable> teleports;
		Map<Transport, List<Integer>> toPutOn;
		OpenRows rows;
		Supplies supplies;
		ClueHelperConfig.SaveConsumables saving;

		/** The same question for a player who cannot use one row: a teleport, a ride or a crossing. */
		Question without(Transport row)
		{
			List<Transports.Usable> otherTeleports = teleports.stream()
				.filter(usable -> usable.getTransport() != row)
				.collect(Collectors.toList());
			return new Question(area, tile, otherTeleports, toPutOn, rows.without(row), supplies, saving);
		}
	}

	/** What the rows and teleports were judged for, and what the judging gave. */
	@Value
	static class Judged
	{
		/** At its own Wilderness level, so another tile at that level is the same player. */
		PlayerState player;
		List<Transports.Usable> teleports;
		Map<Transport, List<Integer>> toPutOn;
		OpenRows rows;
	}

	@Value
	public static class Answer
	{
		/** Null where there is no route. */
		Route route;
		/** Null with a route. */
		NoRoute whyNone;
	}

	/** Why a search is asked for. */
	enum Why
	{
		/** Nothing was asked since there was nothing to ask. */
		FIRST,
		NEW_STEP,
		/** A ride's or a crossing's yes or no. */
		ROWS_CHANGED,
		/** The teleports the player can use, what is to put on for a row, or the setting. */
		TELEPORTS_CHANGED,
		NEW_PLACE,
		/** What is carried no longer pays the held route. */
		CANNOT_BE_PAID
	}

	public enum NoRoute
	{
		/** A new step, and its route is not found yet. */
		SEARCHING,
		/** No clue in hand, or its step has no one place. */
		NO_PLACE,
		/** No player was read yet since the login. */
		NO_PLAYER,
		/** In an instance or aboard a boat. */
		OFF_THE_MAP,
		MAP_NOT_READ,
		NOTHING_REACHES,
		/** Every route found spends more of something than the player has. */
		CANNOT_BE_PAID
	}
}
