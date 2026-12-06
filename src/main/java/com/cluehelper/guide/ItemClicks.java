package com.cluehelper.guide;

import com.cluehelper.player.Container;
import com.cluehelper.step.SubStep.Tab;
import java.util.*;
import java.util.function.IntFunction;
import javax.inject.*;
import static java.util.stream.Collectors.*;

/**
 * The items a line has the player click: each outlined, filled where its left click does what the line needs, and that
 * option coloured in its menu where it doesn't. Client thread only.
 */
@Singleton
final class ItemClicks
{
	@Inject
	LeftClicks leftClicks;
	@Inject
	RowTargets rowTargets;

	/** @param optionOf what a click on each item must do; null outlines it only */
	Highlights.HighlightsBuilder show(Highlights.HighlightsBuilder shown, Set<Integer> items, Container in, IntFunction<String> optionOf)
	{
		return outline(shown, items, in, optionOf).menuTarget(menu(items, optionOf));
	}

	/**
	 * Outlined and filled, with the tab they are in opened, but their menu left alone: the line's own target stays (what
	 * a task's items are used on). With no items the tab stays as it is.
	 */
	Highlights.HighlightsBuilder outline(Highlights.HighlightsBuilder shown, Set<Integer> items, Container in, IntFunction<String> optionOf)
	{
		shown.items(items).fillItems(items.stream().filter(id -> leftClicks.does(in, id, optionOf.apply(id))).collect(toUnmodifiableSet()));
		return items.isEmpty() ? shown : shown.tab(in == Container.WORN ? Tab.EQUIPMENT : Tab.INVENTORY);
	}

	/** One menu target per option (Wield on the axe, Wear on the boots), the others its alternatives. */
	private MenuTarget menu(Set<Integer> items, IntFunction<String> optionOf)
	{
		Map<String, Set<Integer>> byOption = items.stream().filter(id -> optionOf.apply(id) != null)
			.collect(groupingBy(optionOf::apply, TreeMap::new, toUnmodifiableSet()));
		List<MenuTarget> each = byOption.entrySet().stream().map(option -> rowTargets.items(option.getValue(), option.getKey()))
			.collect(toList());
		return each.isEmpty() ? MenuTarget.NONE : each.get(0).toBuilder().alternatives(List.copyOf(each.subList(1, each.size()))).build();
	}
}
