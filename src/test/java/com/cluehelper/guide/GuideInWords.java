package com.cluehelper.guide;

import com.cluehelper.model.Condition;
import com.cluehelper.model.Step;
import com.cluehelper.player.PlayerState;
import com.cluehelper.route.Route;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

/** What the guide holds, as the development panel writes it. */
public final class GuideInWords
{
	private GuideInWords()
	{
	}

	/** What the box is to show, a part of it a line. */
	public static String of(Guide.Shown shown, IntFunction<String> nameOfItem, Function<Condition, String> conditionInWords)
	{
		if (shown == null)
		{
			return "nothing";
		}
		String crossing = shown.getCrossing() == null ? "" : " | on the way: " + shown.getCrossing().getOption();
		if (shown.saysNothing())
		{
			return "nothing" + crossing;
		}
		return (shown.getNow() == null ? "no line" : entry(shown.getNow(), nameOfItem))
			+ (shown.getDanger() == null ? "" : " | danger: " + shown.getDanger())
			+ (shown.getNotes().isEmpty() ? "" : " | notes: " + String.join(" / ", shown.getNotes()))
			+ (shown.getMissing() == null ? "" : " | missing: " + conditionInWords.apply(shown.getMissing()))
			+ (shown.getAfter() == null ? "" : " | then: " + shown.getAfter().getLine())
			+ crossing;
	}

	/** Every entry of the list, with ">" before the one the guide stands on. */
	public static String listOf(Guide guide, Step step, PlayerState player, Route route, IntFunction<String> nameOfItem)
	{
		List<Guide.Entry> entries = guide.listOf(step, player, route);
		Guide.Entry now = guide.getShown() == null ? null : guide.getShown().getNow();
		return entries.isEmpty() ? "empty" : entries.stream()
			.map(entry -> (entry.equals(now) ? "> " : "") + entry(entry, nameOfItem))
			.collect(Collectors.joining("; "));
	}

	private static String entry(Guide.Entry entry, IntFunction<String> nameOfItem)
	{
		return entry.getSubStep().getLine() + entry.getPictures().stream()
			.map(picture -> " " + nameOfItem.apply(picture.getItem()) + (picture.getCount() == null ? "" : " " + picture.getCount())
				+ (picture.isTaken() ? " taken" : ""))
			.collect(Collectors.joining(","));
	}
}
