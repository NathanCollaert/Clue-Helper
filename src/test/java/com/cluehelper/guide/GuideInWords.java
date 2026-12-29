package com.cluehelper.guide;

import com.cluehelper.model.Condition;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.Collectors;

/** What the guide holds, as the game log writes it. */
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
		String crossing = shown.getCrossing() == null ? "" : " | on the way: " + shown.getCrossing().getRow().getTarget().getOption();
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

	private static String entry(Guide.Entry entry, IntFunction<String> nameOfItem)
	{
		return entry.getSubStep().getLine() + entry.getPictures().stream()
			.map(picture -> " " + nameOfItem.apply(picture.getItem()) + (picture.getCount() == null ? "" : " " + picture.getCount())
				+ (picture.isTaken() ? " taken" : ""))
			.collect(Collectors.joining(","));
	}
}
