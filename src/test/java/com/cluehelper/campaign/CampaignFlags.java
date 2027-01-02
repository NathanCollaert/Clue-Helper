package com.cluehelper.campaign;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.*;
import com.cluehelper.route.*;
import com.cluehelper.travel.Course;
import java.util.*;
import java.util.stream.*;

/** What looked wrong while a step was played, without the player saying so. It is no failure, but a step to look at again. */
final class CampaignFlags
{
	private static final int MORE_THAN_A_FEW_TICKS = 5;
	/** A clicked emote has no mark for the 6 ticks in which it may still count. */
	private static final int LONGER_THAN_AN_EMOTE = 8;
	private static final String PLUGIN = "com.cluehelper";
	private static final String REFUSED = "Refused by the game: ";
	/** Left out: no chat is kept beside the recordings. */
	private static final String WHAT_THE_CHAT_SAID = ", which said ";
	static final List<Routes.NoRoute> LOADING = Arrays.asList(Routes.NoRoute.SEARCHING, Routes.NoRoute.MAP_NOT_READ);

	private final Set<String> raised = new LinkedHashSet<>();
	private int ticksLoading;
	private int ticksLoadingAtMost;
	private int ticksNotMarked;
	/** Of the last route found. Null before the first. */
	private List<String> movesLeft;

	List<String> inWords()
	{
		List<String> words = new ArrayList<>(raised);
		if (ticksLoadingAtMost >= MORE_THAN_A_FEW_TICKS)
		{
			words.add("Loading... for " + ticksLoadingAtMost + " ticks");
		}
		return words;
	}

	void raise(String flag)
	{
		raised.add(flag);
	}

	/** For every tick. */
	void see(Routes.Answer answer)
	{
		ticksLoading = LOADING.contains(answer.getWhyNone()) ? ticksLoading + 1 : 0;
		ticksLoadingAtMost = Math.max(ticksLoadingAtMost, ticksLoading);
		if (answer.getWhyNone() == Routes.NoRoute.SEARCH_FAILED)
		{
			raise("The search for a route failed");
		}
		if (answer.getWhyNone() == Routes.NoRoute.NO_WAY_IN_THE_DATA)
		{
			raise("The data has no way there");
		}
		if (answer.getRoute() != null)
		{
			see(answer.getRoute());
		}
	}

	private void see(Route route)
	{
		List<String> moves = route.getStretches().stream()
			.map(Course.Stretch::getMove)
			.filter(Objects::nonNull)
			.map(move -> Stream.of(move.getName(), move.getDestination()).filter(Objects::nonNull).collect(Collectors.joining(" ")))
			.collect(Collectors.toList());
		boolean isTheRestOfTheLast = movesLeft == null
			|| moves.size() <= movesLeft.size() && movesLeft.subList(movesLeft.size() - moves.size(), movesLeft.size()).equals(moves);
		if (!isTheRestOfTheLast)
		{
			raise("Another route on the way: " + (moves.isEmpty() ? "a walk" : String.join(", ", moves)));
		}
		movesLeft = moves;
	}

	/**
	 * For every tick.
	 *
	 * @param line what the box says now. Null for nothing
	 */
	void seeWhetherMarked(String line, boolean isInViewAndNotMarked)
	{
		ticksNotMarked = isInViewAndNotMarked ? ticksNotMarked + 1 : 0;
		if (ticksNotMarked == LONGER_THAN_AN_EMOTE)
		{
			raise("In view and not marked: " + line);
		}
	}

	/** The flag a line of the client's log raises: an error of the plugin, or a move the game refused. */
	static Optional<String> of(ILoggingEvent logged)
	{
		String message = logged.getFormattedMessage();
		if (message.startsWith(REFUSED))
		{
			return Optional.of("The game refused a move: " + message.substring(REFUSED.length()).split(WHAT_THE_CHAT_SAID)[0]);
		}
		IThrowableProxy thrown = logged.getThrowableProxy();
		boolean isOfThePlugin = logged.getLoggerName().startsWith(PLUGIN) || causes(thrown).anyMatch(CampaignFlags::wentThroughThePlugin);
		return logged.getLevel().isGreaterOrEqual(Level.WARN) && isOfThePlugin
			? Optional.of("Error in the log: " + message + (thrown == null ? "" : ", " + thrown.getClassName() + ": " + thrown.getMessage()))
			: Optional.empty();
	}

	private static Stream<IThrowableProxy> causes(IThrowableProxy thrown)
	{
		return Stream.iterate(thrown, Objects::nonNull, IThrowableProxy::getCause);
	}

	private static boolean wentThroughThePlugin(IThrowableProxy thrown)
	{
		return Stream.of(thrown.getStackTraceElementProxyArray()).anyMatch(element -> element.getStackTraceElement().getClassName().startsWith(PLUGIN));
	}
}
