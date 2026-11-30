package com.cluehelper.route;

import com.cluehelper.player.Book;
import com.cluehelper.player.Container;
import java.util.Map;
import java.util.stream.Collectors;

/** A route as one line of a golden file: its ticks, its legs, what it spends and withdraws, and the book it ends on. */
public final class RouteText
{
	private RouteText()
	{
	}

	/** @param input what the route was planned from, which says what its legs spend */
	public static String describe(PlanInput input, Route route)
	{
		if (route == null)
		{
			return "none";
		}
		int rank = route.getRankHalfTicks() - tieBreakHalfTicks(route);
		String extras = rank != route.getHalfTicks() ? " (rank " + (rank + 1) / 2 + ")" : "";
		Map<String, Integer> spent = RouteSpends.spent(input, route);
		Book endBook = RouteSpends.endBook(input, route);
		String spends = spent.isEmpty() ? "" : " " + spent;
		String ends = endBook != route.getStartBook() ? " leaves you on " + endBook : "";
		return route.getTicks() + "t" + extras + ": " + (route.isOpenBankStart() ? "(at the open bank) " : "") + route.describe() + spends
			+ ends + withdraw(route);
	}

	/** The part of the rank that only breaks near-ties: {@link PlanContext#TELEPORT_TIE_HALF_TICKS} per transport leg. */
	private static int tieBreakHalfTicks(Route route)
	{
		return (int) route.getLegs().stream().filter(Leg::isTransport).count() * PlanContext.TELEPORT_TIE_HALF_TICKS;
	}

	private static String withdraw(Route route)
	{
		if (!route.isBanked())
		{
			return "";
		}
		String items = route.getWithdraw().stream().map(use -> use.getItemId() + (use.getContainer() == Container.GROUP_STORAGE ? " (group)" : ""))
			.collect(Collectors.joining(", "));
		return " withdraw [" + items + "]" + (route.isDepositFirst() ? " deposit first" : "");
	}
}
