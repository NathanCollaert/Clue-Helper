package com.cluehelper.show;

import com.cluehelper.model.Target;
import com.google.common.collect.Lists;
import java.util.*;
import java.util.stream.Stream;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.*;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.util.*;

/** Colours the line of a right-click menu that is to be picked, and learns from the menus what a left click does. */
@Singleton
public class MenuMarks
{
	private static final String CONFIG_GROUP = "cluehelper";
	private static final String CONFIG_KEY = "leftClicksSeenOtherwise";
	private static final float AFTER_EVERY_OTHER_PLUGIN = -100;
	private static final float BEFORE_EVERY_OTHER_PLUGIN = 100;

	@Inject
	EventBus eventBus;

	@Inject
	Client client;

	@Inject
	TargetFinder targetFinder;

	@Inject
	ConfigManager configManager;

	/** The things a hover showed to be otherwise than reckoned: another plugin may change what is on top. */
	volatile Set<String> seenOtherwise = Set.of();

	public void start()
	{
		eventBus.register(this);
		onProfileChanged(null);
	}

	public void stop()
	{
		eventBus.unregister(this);
	}

	/** The swaps are the profile's too. */
	@Subscribe
	public void onProfileChanged(ProfileChanged change)
	{
		String kept = configManager.getConfiguration(CONFIG_GROUP, CONFIG_KEY);
		seenOtherwise = new HashSet<>(Text.fromCSV(Objects.requireNonNullElse(kept, "")));
	}

	/** As reckoned until the thing was hovered. */
	public boolean isLeftClick(Clickable thing)
	{
		return thing.isLeftClick() != seenOtherwise.contains(keyOf(thing));
	}

	/** With what was reckoned in it: a setting changed since, or another amount picked in the bank, makes it a thing not seen yet. */
	private static String keyOf(Clickable thing)
	{
		return thing.getId() + " " + String.join("/", thing.getWords()).replace(",", "") + " " + thing.isLeftClick();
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
			.forEach(thing -> learn(thing, fromTheTop.stream()
				.filter(entry -> thing.isOn(entry) || entry.getType() == MenuAction.WALK)
				.findFirst()
				.filter(top -> Target.isAnyOf(top.getOption(), thing.getWords()) && linesToPickBeside(top, thing).findAny().isEmpty())
				.isPresent()));
	}

	private void learn(Clickable thing, boolean isLeftClick)
	{
		boolean isNew = isLeftClick == thing.isLeftClick() ? seenOtherwise.remove(keyOf(thing)) : seenOtherwise.add(keyOf(thing));
		if (isNew)
		{
			configManager.setConfiguration(CONFIG_GROUP, CONFIG_KEY, Text.toCSV(seenOtherwise));
		}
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

		/** As reckoned before its menu was seen. */
		boolean isLeftClick();
	}
}
