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
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.callback.ClientThread;

/** The one place that asks for a route to the step of the clue in hand, and holds the answer. */
@Singleton
public class Routes
{
	private static final int SEARCHES_AGAIN = 3;

	@Inject
	PlayerReader playerReader;

	@Inject
	ClueInHand clueInHand;

	@Inject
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
	ClueHelperConfig config;

	@Getter
	volatile Answer answer = new Answer(null, NoRoute.NOT_ASKED);

	/**
	 * Asks for the route from where the player stands now. What a condition can ask is read on the client thread; the
	 * flood and the search run on the executor, and the answer is there when they end.
	 */
	public void search()
	{
		clientThread.invoke(() ->
		{
			Optional<Area> area = clueInHand.steps().stream().findFirst().flatMap(Routes::areaOf);
			Optional<PlayerState> player = playerReader.state();
			NoRoute nothingToAsk = whyNothingCanBeAsked(area, player);
			if (nothingToAsk != null)
			{
				answer = new Answer(null, nothingToAsk);
				return;
			}
			List<Transports.Usable> teleportsOnThePlayersBook = transports.usable(player.get()).stream()
				.filter(usable -> usable.isOnPlayersSpellbook() && usable.getTransport().getStart() == null)
				.collect(Collectors.toList());
			Question asked = new Question(area.get(), player.get().getTile(), teleportsOnThePlayersBook, transports.toPutOn(player.get()),
				transports.openRows(player.get()), new Supplies(player.get()), config.saveConsumables());
			executor.execute(() -> answer = answerTo(asked));
		});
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
	 */
	Answer answerTo(Question asked)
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
			Optional<Route> route = RouteSearch.quickest(start, costs.get(), row -> asked.getSupplies().feeOf(row, asked.getSaving()));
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

	@Value
	public static class Answer
	{
		/** Null where there is no route. */
		Route route;
		/** Null with a route. */
		NoRoute whyNone;
	}

	public enum NoRoute
	{
		NOT_ASKED,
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
