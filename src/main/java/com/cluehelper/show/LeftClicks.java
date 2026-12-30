package com.cluehelper.show;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Target;
import com.cluehelper.step.SceneFinder;
import java.util.*;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.*;
import javax.inject.*;
import lombok.Value;
import net.runelite.api.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.*;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.game.ItemVariationMapping;

/** What a left click does on a thing whose menu was not seen yet: by the game's own order and the settings of Menu Entry Swapper. */
@Singleton
public class LeftClicks
{
	private static final String SWAPPER = "menuentryswapper";
	/** What the swapper keeps for "Use", and for a person or a thing that is walked past. */
	private static final int NO_OPTION_OF_ITS_OWN = -1;
	private static final String USE = "Use";
	private static final int OPTIONS_ABOVE_USE = 3;
	/** Of a part of an interface. The others are only in its menu. */
	private static final int OPTIONS_A_LEFT_CLICK_CAN_DO = 5;

	@Inject
	Client client;

	@Inject
	ConfigManager configManager;

	@Inject
	BakedFile bakedFile;

	@Inject
	ScheduledExecutorService executor;

	@Inject
	SceneFinder sceneFinder;

	volatile List<Swap> swaps = List.of();

	public void start()
	{
		executor.execute(() -> swaps = bakedFile.load("menu-swaps", Swap.class));
	}

	/** The switches leave the one the game's yellow arrow points at as it is: a clue wants to talk to them. */
	boolean isOnTop(NPC npc, List<String> words)
	{
		NPCComposition shown = npc.getTransformedComposition();
		List<String> options = Arrays.asList(shown.getActions());
		return isOnTop("npc_" + shown.getId(), words, options, npc == client.getHintArrowNpc() ? first(options.stream()) : switched(shown.getName(), options));
	}

	/** Not every object of a kind has the kind's menu: the first option of a nexus is the place chosen for it, and is left out where none is. */
	boolean isOnTop(TileObject object, List<String> words)
	{
		ObjectComposition shown = sceneFinder.shownNow(object);
		String[] usual = shown.getActions();
		List<String> options = IntStream.range(0, usual.length)
			.mapToObj(i -> object.isOpShown(i) ? Optional.ofNullable(object.getOpOverride(i)).orElse(usual[i]) : null)
			.collect(Collectors.toList());
		return isOnTop("object_" + shown.getId(), words, options, switched(shown.getName(), options));
	}

	/** Any click does it on a part with no words. */
	boolean isOnTop(Widget part, List<String> words)
	{
		if (words.isEmpty())
		{
			return true;
		}
		String item = part.getItemId() < 1 ? "" : "_" + ItemVariationMapping.map(part.getItemId());
		if (part.getId() == InterfaceID.Inventory.ITEMS)
		{
			return isOnTopOfACarriedItem("item" + item, client.getItemDefinition(part.getItemId()), words);
		}
		boolean isWorn = WidgetUtil.componentToInterface(part.getId()) == InterfaceID.WORNITEMS;
		boolean isInASlot = part.getItemId() > 0 && part.getActions() == null;
		String[] options = (isInASlot ? client.getWidget(part.getId()) : part).getActions();
		List<String> numberedFromOne = new ArrayList<>(List.of(""));
		numberedFromOne.addAll(options == null ? List.of() : Arrays.asList(options));
		return isOnTop(isWorn ? "wornitem" + item : "ui_" + part.getId() + (isInASlot ? "" : item), words, numberedFromOne,
			first(numberedFromOne.stream().limit(1 + OPTIONS_A_LEFT_CLICK_CAN_DO)));
	}

	/** Not an option with the place to pick in the menu that opens beside it. The place itself may have been put on top. */
	private boolean isOnTopOfACarriedItem(String key, ItemComposition item, List<String> words)
	{
		boolean isPickedBesideALine = Stream.ofNullable(item.getSubops()).flatMap(Stream::of).filter(Objects::nonNull)
			.flatMap(Stream::of).anyMatch(line -> Target.isAnyOf(line, words));
		List<String> options = isPickedBesideALine ? List.of() : Arrays.asList(item.getInventoryActions());
		List<String> inOrder = new ArrayList<>(options);
		inOrder.add(Math.min(OPTIONS_ABOVE_USE, options.size()), USE);
		return isOnTop(key, words, options, switched(item.getName(), inOrder));
	}

	/** By the player's own swap of the thing, kept as the number of an option or the hash of a line in the menu beside one. */
	private boolean isOnTop(String key, List<String> words, List<String> options, String withoutASwap)
	{
		String kept = setting(key);
		if (kept == null)
		{
			return Target.isAnyOf(withoutASwap, words);
		}
		int swap = Integer.parseInt(kept);
		return swap == NO_OPTION_OF_ITS_OWN ? words.contains(USE)
			: swap >= 0 && swap < options.size() ? Target.isAnyOf(options.get(swap), words)
			: words.stream().anyMatch(line -> line.hashCode() == swap);
	}

	/** None while the swapper is off. */
	private String setting(String key)
	{
		return Boolean.parseBoolean(configManager.getConfiguration("runelite", SWAPPER + "plugin")) ? configManager.getConfiguration(SWAPPER, key) : null;
	}

	private static String first(Stream<String> options)
	{
		return options.filter(option -> option != null && !option.isEmpty()).findFirst().orElse(null);
	}

	/** The option the switches put on top, or the first where none does. */
	private String switched(String name, List<String> options)
	{
		String first = first(options.stream());
		return swaps.stream()
			.filter(swap -> Target.isTheSame(first, swap.getOption()) && (swap.getName() == null || Target.isTheSame(name, swap.getName())))
			.filter(swap -> swap.getValue().equals(setting(swap.getSetting())))
			.flatMap(swap -> options.stream().filter(option -> option != null && Target.isTheSame(option.split(" \\(")[0], swap.getSwapped())))
			.findFirst()
			.orElse(first);
	}

	/** One switch of Menu Entry Swapper: while the setting has the value, an option on top gives its place to another. */
	@Value
	public static class Swap
	{
		String option;
		/** The only thing it is for. Null for any. */
		String name;
		String swapped;
		String setting;
		String value;
	}
}
