package com.cluehelper.guide;

import com.cluehelper.memory.*;
import com.cluehelper.player.*;
import com.cluehelper.route.*;
import com.cluehelper.step.*;
import java.util.*;
import java.util.function.Predicate;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.widgets.*;
import net.runelite.client.util.Text;
import static java.util.stream.Collectors.*;
import com.cluehelper.step.SubStep.Tab;

/**
 * A skill challenge's task act: the items it is done with, the making step reached, the spell cast on an item and the
 * interface option it picks. Client thread only.
 */
@Singleton
final class TaskActs
{
	private static final int[] PRODUCT_SCREENS = {InterfaceID.CraftingGold.UNIVERSE, InterfaceID.Smithing.UNIVERSE,
		InterfaceID.TeletabsCraftIf.UNIVERSE};

	@Inject
	Client client;
	@Inject
	PlayerModel player;
	@Inject
	BankMemory bankMemory;
	@Inject
	StepNeeds stepNeeds;
	@Inject
	LeftClicks leftClicks;

	/** The items the task needs that the player carries, outlined (used on each other, not clicked once). */
	Highlights withItems(Highlights shown, SubStep current, Step step)
	{
		if (current == null || !current.isTask() || step == null)
		{
			return shown;
		}
		Set<Integer> carried = player.carriedIds();
		if (neededFromCarriedKit(step) != null)
		{
			return shown.toBuilder().items(Set.of(ItemID.HUNTSMANS_KIT)).tab(Tab.INVENTORY).build();
		}
		Integer staff = staffToWield(step);
		if (staff != null)
		{
			Set<Integer> wield = Set.of(staff);
			return shown.toBuilder().items(wield).fillItems(leftClicks.wears(staff) ? wield : Set.of()).tab(Tab.INVENTORY).build();
		}
		StepIndex.Cast cast = step.getData().getCast();
		if (cast != null && cast.getOn().stream().anyMatch(carried::contains))
		{
			return withCast(shown, cast, carried);
		}
		// Cast already: the act's line stays the same after the cast, so nothing else drops its spell and tab
		Highlights afterCast = cast == null ? shown : shown.toBuilder().spellWidget(Highlights.NONE.getSpellWidget()).tab(Tab.NONE).build();
		if (step.getData().isPlants())
		{
			return outlined(afterCast, carried.stream().filter(step.getData().getPlantItems()::contains).collect(toUnmodifiableSet()), Tab.INVENTORY);
		}
		StepIndex.Making making = makingNow(step, carried);
		if (current.getStage().getOption() != null && making == null)
		{
			return afterCast;
		}
		Set<Integer> items = carried.stream().filter(id -> making != null
				? making.getItems().stream().anyMatch(group -> group.contains(id)) : StepHighlights.isStepItem(step, id))
			.collect(toUnmodifiableSet());
		return outlined(afterCast, items, items.isEmpty() ? afterCast.getTab() : Tab.INVENTORY);
	}

	/** The items outlined, filled where their left click puts them on or uses them. */
	private Highlights outlined(Highlights shown, Set<Integer> items, Tab tab)
	{
		return shown.toBuilder().items(items).fillItems(items.stream().filter(leftClicks::wearsOrUses).collect(toUnmodifiableSet()))
			.tab(tab).build();
	}

	/**
	 * What to do first (switch book, take out of the kit, wield the staff), else the making step
	 * reached; null when none applies.
	 */
	String detail(Step step)
	{
		Book book = step == null ? null : step.getData().getBook();
		if (book != null && book != player.currentBook())
		{
			return "Switch to the " + book.name().toLowerCase(Locale.ROOT) + " spellbook first";
		}
		String inKit = neededFromCarriedKit(step);
		if (inKit != null)
		{
			return "Take the " + inKit + " out of the huntsman's kit";
		}
		Integer staff = staffToWield(step);
		if (staff != null)
		{
			return "Wield the " + client.getItemDefinition(staff).getName() + " first";
		}
		StepIndex.Making making = makingNow(step, player.carriedIds());
		return making == null ? null : making.getText();
	}

	/** The product the task picks and the button that confirms it, if any, outlined while their interface is open. */
	List<Widget> choice(SubStep current, Step step)
	{
		Widget product = makeOption(products(current, step));
		if (product == null)
		{
			return List.of();
		}
		StepIndex.Making making = makingNow(step, player.carriedIds());
		Widget confirm = making == null || making.getConfirm() < 0 ? null : client.getWidget(making.getConfirm());
		boolean picked = confirm != null && !confirm.isHidden() && isPicked(product, confirm);
		return picked ? List.of(product, confirm) : List.of(product);
	}

	/**
	 * The screen names the picked product under the list by the name on its button ("Barrows: Level 83" at the tablet
	 * lectern), so its confirm button waits for the right one: it reads the same for any product picked.
	 */
	private boolean isPicked(Widget product, Widget confirm)
	{
		String name = Widgets.descendants(product).stream().filter(Widgets::hasText).map(text -> Text.removeTags(text.getText()))
			.findFirst().orElse(null);
		Widget screen = client.getWidget(WidgetUtil.componentToInterface(confirm.getId()), 0);
		return name != null && Widgets.descendants(screen).stream().filter(Widgets::hasText)
			.anyMatch(text -> Text.removeTags(text.getText()).startsWith(name + ":"));
	}

	/** The task's tablet in the lectern's list, also while it is scrolled out of sight; null for none. */
	Widget listedTablet(SubStep current, Step step)
	{
		Set<Integer> products = products(current, step);
		return Widgets.descendants(client.getWidget(InterfaceID.TeletabsCraftIf.TABLETS_SCROLL_LAYER)).stream()
			.filter(shown -> !shown.isHidden() && products.contains(shown.getItemId())).findFirst()
			.map(TaskActs::clicked).orElse(null);
	}

	/** The making step's product, else what the act makes: the item it is done once held (a black d'hide body). */
	private Set<Integer> products(SubStep current, Step step)
	{
		StepIndex.Making making = step == null ? null : makingNow(step, player.carriedIds());
		if (making != null && making.getMake() >= 0)
		{
			return Set.of(making.getMake());
		}
		return current != null && current.getDone() == SubStep.Done.ITEM_HELD ? current.getHeldWhenDone() : Set.of();
	}

	/**
	 * The product in the "How many do you wish to make?" box (its option, A to R), or in a screen that shows each product
	 * as its item: the furnace's jewellery, the anvil's smithing, the lectern's tablets (the item sits in its button).
	 */
	private Widget makeOption(Set<Integer> products)
	{
		if (products.isEmpty())
		{
			return null;
		}
		for (int screen : PRODUCT_SCREENS)
		{
			if (Widgets.shown(client, screen))
			{
				return Widgets.descendants(client.getWidget(screen)).stream()
					.filter(shown -> Widgets.visible(shown) && products.contains(shown.getItemId())).findFirst()
					.map(TaskActs::clicked).orElse(null);
			}
		}
		if (!Widgets.shown(client, InterfaceID.Skillmulti.UNIVERSE))
		{
			return null;
		}
		for (int id = InterfaceID.Skillmulti.A; id <= InterfaceID.Skillmulti.R; id++)
		{
			Widget option = client.getWidget(id);
			if (option != null && !option.isHidden()
				&& Widgets.descendants(option).stream().anyMatch(shown -> products.contains(shown.getItemId())))
			{
				return option;
			}
		}
		return null;
	}

	/** The widget, or the nearest one around it, that takes the click. */
	private static Widget clicked(Widget widget)
	{
		for (Widget at = widget; at != null; at = at.getParent())
		{
			if (at.getActions() != null && Arrays.stream(at.getActions()).anyMatch(Objects::nonNull))
			{
				return at;
			}
		}
		return widget;
	}

	/** The name of a step item only the carried huntsman's kit holds, or null. */
	private String neededFromCarriedKit(Step step)
	{
		Set<Integer> carried = player.carriedIds();
		BankMemory.Seen kit = carried.contains(ItemID.HUNTSMANS_KIT) ? bankMemory.getKit() : null;
		if (kit == null || step == null)
		{
			return null;
		}
		Item[] held = PlayerSnapshot.oneOfEach(carried);
		for (RequiredItems.Need need : stepNeeds.of(step).getNeeds())
		{
			if (!need.getRequirement().fulfilledBy(held))
			{
				Integer stored = kit.items.keySet().stream().filter(need.getRequirement()::fulfilledBy).findFirst().orElse(null);
				if (stored != null)
				{
					return client.getItemDefinition(stored).getName().toLowerCase(Locale.ROOT);
				}
			}
		}
		return null;
	}

	/** The spell's button until it is picked (the last of its buttons shown), then the items it is cast on. */
	private Highlights withCast(Highlights shown, StepIndex.Cast cast, Set<Integer> carried)
	{
		boolean picked = client.isWidgetSelected();
		Set<Integer> items = picked ? carried.stream().filter(cast.getOn()::contains).collect(toUnmodifiableSet()) : Set.of();
		int spellWidget = picked ? -1 : cast.getWidgets().stream().filter(id -> Widgets.shown(client, id)).reduce((first, last) -> last)
			.orElse(cast.getWidgets().isEmpty() ? -1 : cast.getWidgets().get(0));
		return shown.toBuilder().items(items).fillItems(items).spellWidget(spellWidget)
			.tab(picked ? Tab.INVENTORY : Tab.MAGIC).build();
	}

	/** A carried staff the task's runes come from, while no such staff is wielded; null otherwise. */
	private Integer staffToWield(Step step)
	{
		PlayerSnapshot snapshot = player.now();
		RuneModel runes = player.getRuneModel();
		if (step == null || runes == null)
		{
			return null;
		}
		Set<Integer> staves = runes.staves();
		Predicate<Integer> stepStaff = id -> staves.contains(id) && StepHighlights.isStepItem(step, id);
		boolean wielding = snapshot.getWorn().keySet().stream().anyMatch(stepStaff);
		return wielding ? null : snapshot.getInventory().keySet().stream().filter(stepStaff).findFirst().orElse(null);
	}

	/** The furthest making step whose worked-on item is carried; null before any is, or for a task made of nothing. */
	private static StepIndex.Making makingNow(Step step, Set<Integer> carried)
	{
		List<StepIndex.Making> making = step == null ? List.of() : step.getData().getMaking();
		StepIndex.Making now = null;
		for (StepIndex.Making part : making)
		{
			if (!part.getItems().isEmpty() && part.getItems().get(0).stream().anyMatch(carried::contains))
			{
				now = part;
			}
		}
		return now;
	}
}
