package com.cluehelper.route;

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
			OpenRows rows = transports.openRows(player.get());
			Map<Transport, List<Integer>> toPutOn = transports.toPutOn(player.get());
			WorldPoint tile = player.get().getTile();
			executor.execute(() -> answer = answerTo(area.get(), startOf(tile, teleportsOnThePlayersBook, toPutOn, rows), rows));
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

	private Answer answerTo(Area area, RouteSearch.Start start, OpenRows rows)
	{
		Optional<WalkCosts> costs = walks.costsTo(area, rows);
		if (costs.isEmpty())
		{
			return new Answer(null, NoRoute.MAP_NOT_READ);
		}
		return RouteSearch.quickest(start, costs.get())
			.map(route -> new Answer(route, null))
			.orElse(new Answer(null, NoRoute.NOTHING_REACHES));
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
		NOTHING_REACHES
	}
}
