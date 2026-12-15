package com.cluehelper.route;

import com.cluehelper.model.*;
import com.cluehelper.player.*;
import com.cluehelper.travel.*;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Collectors;
import javax.inject.*;
import lombok.*;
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
	Walks walks;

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
			List<Transport> teleportsOnThePlayersBook = transports.usable(player.get()).stream()
				.filter(usable -> usable.isOnPlayersSpellbook() && usable.getTransport().getStart() == null)
				.map(Transports.Usable::getTransport)
				.collect(Collectors.toList());
			OpenRows rows = transports.openRows(player.get());
			WorldPoint start = player.get().getTile();
			executor.execute(() -> answer = answerTo(area.get(), start, teleportsOnThePlayersBook, rows));
		});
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

	private Answer answerTo(Area area, WorldPoint start, List<Transport> teleports, OpenRows rows)
	{
		Optional<WalkCosts> costs = walks.costsTo(area, rows);
		if (costs.isEmpty())
		{
			return new Answer(null, NoRoute.MAP_NOT_READ);
		}
		return RouteSearch.quickest(start, teleports, costs.get())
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
