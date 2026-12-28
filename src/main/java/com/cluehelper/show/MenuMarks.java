package com.cluehelper.show;

import com.cluehelper.model.Target;
import com.google.common.collect.Lists;
import java.util.*;
import java.util.stream.Stream;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.client.eventbus.*;
import net.runelite.client.util.ColorUtil;

/** Colours the line of a right-click menu that is to be picked, and learns from the menus what a left click does. */
@Singleton
public class MenuMarks
{
	private static final float AFTER_EVERY_OTHER_PLUGIN = -100;
	private static final float BEFORE_EVERY_OTHER_PLUGIN = 100;

	@Inject
	EventBus eventBus;

	@Inject
	Client client;

	@Inject
	TargetFinder targetFinder;

	/** For what was hovered: whether its line on top was one to pick. */
	final Map<List<Object>, Boolean> seenOnTop = new HashMap<>();

	public void start()
	{
		eventBus.register(this);
	}

	public void stop()
	{
		eventBus.unregister(this);
		seenOnTop.clear();
	}

	/** By the game's own order until the thing was hovered: a plugin or a setting may change what is on top. */
	public boolean isLeftClick(Clickable thing)
	{
		return seenOnTop.getOrDefault(keyOf(thing), thing.isLeftClick());
	}

	/** With the game's own order in it: a bank's items get another one with another amount picked, and are then not seen yet. */
	private static List<Object> keyOf(Clickable thing)
	{
		return List.of(thing.getId(), thing.getWords(), thing.isLeftClick());
	}

	@Subscribe(priority = AFTER_EVERY_OTHER_PLUGIN)
	public void onPostMenuSort(PostMenuSort sorted)
	{
		if (client.isMenuOpen() || client.isWidgetSelected() || client.isKeyPressed(KeyCode.KC_SHIFT))
		{
			return;
		}
		List<MenuEntry> fromTheTop = Lists.reverse(List.of(client.getMenu().getMenuEntries()));
		thingsWithWords()
			.filter(thing -> fromTheTop.stream().anyMatch(thing::isOn))
			.forEach(thing -> seenOnTop.put(keyOf(thing), fromTheTop.stream()
				.filter(entry -> thing.isOn(entry) || entry.getType() == MenuAction.WALK)
				.findFirst()
				.filter(top -> Target.isAnyOf(top.getOption(), thing.getWords()) && linesToPickBeside(top, thing).findAny().isEmpty())
				.isPresent()));
	}

	@Subscribe(priority = AFTER_EVERY_OTHER_PLUGIN)
	public void onMenuOpened(MenuOpened opened)
	{
		thingsWithWords().forEach(thing -> colorTheLineOf(thing, opened.getMenuEntries()));
	}

	private Stream<Clickable> thingsWithWords()
	{
		return Stream.<Clickable>concat(targetFinder.getFound().stream(), targetFinder.getParts().stream())
			.filter(thing -> !thing.getWords().isEmpty());
	}

	/** One line, and in the menu that opens beside it the place to pick. */
	private static void colorTheLineOf(Clickable thing, MenuEntry[] entries)
	{
		thing.getWords().stream()
			.flatMap(words -> Stream.of(entries).filter(entry -> thing.isOn(entry) && Target.isTheSame(entry.getOption(), words)))
			.findFirst()
			.ifPresent(line ->
			{
				color(line);
				linesToPickBeside(line, thing).forEach(MenuMarks::color);
			});
	}

	/** Of the menu that opens beside a line. A click on the line itself opens a list, which takes longer. */
	private static Stream<MenuEntry> linesToPickBeside(MenuEntry line, Clickable thing)
	{
		return line.getSubMenu() == null ? Stream.empty() : Stream.of(line.getSubMenu().getMenuEntries())
			.filter(beside -> Target.isAnyOf(beside.getOption(), thing.getWords()));
	}

	private static void color(MenuEntry line)
	{
		line.setOption(ColorUtil.prependColorTag(line.getOption(), SceneMarks.OUTLINE));
	}

	/** Other plugins compare the option clicked with the game's own words. */
	@Subscribe(priority = BEFORE_EVERY_OTHER_PLUGIN)
	public void onMenuOptionClicked(MenuOptionClicked click)
	{
		click.getMenuEntry().setOption(click.getMenuOption().replace(ColorUtil.colorTag(SceneMarks.OUTLINE), ""));
	}

	/** Something marked that has a menu. */
	public interface Clickable
	{
		/** The same for all that have the same menu. */
		int getId();

		boolean isOn(MenuEntry entry);

		/** The options that do what is asked, the first the one to pick. None where any click does it. */
		List<String> getWords();

		/** By the game's own order. */
		boolean isLeftClick();

		/** Of a part of an interface only the first five can be a left click. A thing in the world has no more. */
		static boolean isFirst(List<String> words, String[] options)
		{
			return words.isEmpty() || options != null && Stream.of(options)
				.limit(5)
				.filter(option -> option != null && !option.isEmpty())
				.findFirst()
				.filter(first -> Target.isAnyOf(first, words))
				.isPresent();
		}
	}
}
