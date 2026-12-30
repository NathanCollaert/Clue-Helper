package com.cluehelper.show;

import com.cluehelper.guide.Guide;
import com.cluehelper.model.Target;
import com.cluehelper.show.MenuMarks.Clickable;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.*;
import javax.inject.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InterfaceID.Toplevel;
import net.runelite.api.gameval.InterfaceID.ToplevelOsrsStretch;
import net.runelite.api.gameval.InterfaceID.ToplevelPreEoc;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.util.Text;

/** Finds in the open interfaces what the guide has the player click next: for a thing in another tab, the tab. */
@Singleton
public class PartFinder
{
	/** What holds the lines to pick, in each interface a click can open. */
	private static final List<Integer> LISTS = List.of(InterfaceID.Chatmenu.OPTIONS, InterfaceID.Menu.LJ_LAYER1,
		InterfaceID.MenuNew.TEXT, InterfaceID.TelenexusTeleport.UNIVERSE, InterfaceID.PohJewelleryBox.UNIVERSE,
		InterfaceID.CharteringMenuSide.LIST_CONTENT);
	/**
	 * The same, where the pick is a button and its name at most a label beside it. Teleport Maps and Nexus Map put such
	 * buttons into the windows of the game's lists, and over the viewport for the carpets, whose dialogue stays open
	 * under it: so these are looked at before the lines.
	 */
	private static final List<Integer> MAPS = List.of(InterfaceID.Glidermap.UNIVERSE, InterfaceID.FossilMushtrees.UNIVERSE, InterfaceID.FairyringsLog.CONTENTS,
		InterfaceID.Bookofscrolls.CONTENTS, InterfaceID.Skillmulti.UNIVERSE, InterfaceID.Smithing.UNIVERSE,
		InterfaceID.CraftingGold.UNIVERSE, InterfaceID.TeletabsCraftIf.UNIVERSE, InterfaceID.QuetzalMenu.ICONS,
		InterfaceID.QuetzalwhistleMenu.ICONS, InterfaceID.Menu.LJ_LAYER2, InterfaceID.MenuNew.INFINITE,
		InterfaceID.TelenexusTeleport.UNIVERSE, Toplevel.MAINMODAL, ToplevelOsrsStretch.MAINMODAL, ToplevelPreEoc.MAINMODAL);
	/**
	 * What those two put around a place's name: "[G] Annakarl (Demonic Ruins)" and "Respawn Point" on the nexus' map,
	 * "North Pollnivneach" for the carpet from Shantay Pass.
	 */
	private static final Pattern AROUND_THE_PLACE = Pattern.compile("^(\\[.+?]|North) | Point$| \\(.*\\)$");
	private static final int OPACITY_OF_A_PLACEHOLDER = 120;
	private static final String MINIGAME_SPELL = "Minigame Teleport";
	/** The balloon map's buttons all say "Travel". */
	private static final Map<String, Integer> BALLOON_STOPS = Map.of(
		"Castle Wars", InterfaceID.ZepBalloonMap.BTN_CAST,
		"Crafting Guild", InterfaceID.ZepBalloonMap.BTN_CRAFT,
		"Entrana", InterfaceID.ZepBalloonMap.BTN_ENT,
		"Grand Tree", InterfaceID.ZepBalloonMap.BTN_GNO,
		"Taverley", InterfaceID.ZepBalloonMap.BTN_TAV,
		"Varrock", InterfaceID.ZepBalloonMap.BTN_VARR);
	private static final List<String> PUT_ON = List.of("Wear", "Wield", "Equip", "Hold");
	private static final List<String> TAKE_OFF = List.of("Remove");
	/** So many left clicks are quicker than typing the amount, and slower than a line that has it. */
	private static final int LEFT_CLICKED_ONE_BY_ONE = 4;

	@Inject
	Client client;

	@Inject
	LeftClicks leftClicks;

	/** Empty for what is clicked in the world, and for what does not show now. */
	public List<Part> find(Guide.Entry entry)
	{
		Target target = entry.getTarget();
		Stream<Widget> widgets = entry.getWhere() != null ? itemsAt(entry.getWhere(), entry.itemsToClick())
			: target == null ? Stream.empty() : nextClickOf(target);
		return Stream.concat(widgets.map(widget -> partOf(widget, entry)), takenFromTheBank(entry)).collect(Collectors.toList());
	}

	private Part partOf(Widget widget, Guide.Entry entry)
	{
		List<String> words = wordsOn(widget, entry);
		return new Part(widget, widget.getItemId(), pictureOf(widget, entry), isALine(widget, entry.getTarget()),
			words, leftClicks.isOnTop(widget, words));
	}

	/** None for a tab, a button and a line in a list: any click on them does it. */
	private List<String> wordsOn(Widget widget, Guide.Entry entry)
	{
		Target target = entry.getTarget();
		if (entry.getWhere() == null)
		{
			boolean isTheThing = widget.getItemId() > 0 || target.getSpell() != null && Target.isTheSame(widget.getName(), target.getSpell());
			return isTheThing ? target.wordsOnTheThing() : List.of();
		}
		if (widget.getItemId() < 1)
		{
			return List.of();
		}
		if (entry.getWhere() == Guide.Where.BANK)
		{
			return amounts("Withdraw-", InventoryID.BANK, widget, entry);
		}
		if (entry.getWhere() == Guide.Where.WORN)
		{
			return TAKE_OFF;
		}
		return shown(InterfaceID.Bankside.ITEMS).isPresent() ? amounts("Deposit-", InventoryID.INV, widget, entry) : PUT_ON;
	}

	/** The options that move as many as are still to move, the quickest first. */
	private List<String> amounts(String verb, int container, Widget item, Guide.Entry entry)
	{
		int left = entry.getPictures().stream().filter(picture -> picture.getItem() == item.getItemId()).mapToInt(Guide.Picture::getLeft).sum();
		List<Object> amounts = new ArrayList<>(List.of(left, "X"));
		if (client.getItemContainer(container).count(item.getItemId()) <= left)
		{
			amounts.add(left == 1 ? 1 : 0, "All");
		}
		else if (left <= LEFT_CLICKED_ONE_BY_ONE && leftClicks.isOnTop(item, List.of(verb + 1))
			&& !Arrays.asList(item.getActions()).contains(verb + left))
		{
			amounts.add(1, 1);
		}
		return amounts.stream().map(amount -> verb + amount).collect(Collectors.toList());
	}

	private static Guide.Picture pictureOf(Widget widget, Guide.Entry entry)
	{
		return entry.getWhere() != Guide.Where.BANK ? null : entry.getPictures().stream()
			.filter(picture -> picture.getItem() == widget.getItemId())
			.findFirst()
			.orElse(null);
	}

	/** What has only its count left to show, on the item or on the placeholder of the last one. */
	private Stream<Part> takenFromTheBank(Guide.Entry entry)
	{
		return entry.getWhere() != Guide.Where.BANK ? Stream.empty() : entry.getPictures().stream()
			.filter(Guide.Picture::isTaken)
			.flatMap(picture -> partsOf(InterfaceID.Bankmain.ITEMS)
				.filter(part -> part.getItemId() == picture.getItem()
					|| part.getItemId() == client.getItemDefinition(picture.getItem()).getPlaceholderId())
				.limit(1)
				.map(part -> new Part(part, part.getItemId(), picture, false, List.of(), false)));
	}

	private static boolean isALine(Widget widget, Target target)
	{
		return target != null && target.picks().anyMatch(words -> Target.isTheLine(widget.getText(), words));
	}

	/** The bank shows its own items or the worn ones, and one button goes from the one to the other. */
	private Stream<Widget> itemsAt(Guide.Where where, List<Integer> items)
	{
		boolean isAmongTheWorn = where == Guide.Where.WORN;
		boolean areTheWornShown = shown(InterfaceID.Bankmain.WORNITEMS_CONTAINER).isPresent();
		if (!areTheWornShown && shown(InterfaceID.Bankmain.ITEMS).isEmpty())
		{
			return isAmongTheWorn ? worn(items) : carried(items);
		}
		if (isAmongTheWorn != areTheWornShown)
		{
			return shown(InterfaceID.Bankmain.WORNITEMS_BUTTON).stream();
		}
		return itemsIn(isAmongTheWorn ? InterfaceID.Bankmain.WORNITEMS_CONTAINER
			: where == Guide.Where.BANK ? InterfaceID.Bankmain.ITEMS : InterfaceID.Bankside.ITEMS, items);
	}

	/** The game fades an item for a moment when it is clicked: its act is under way then, and nothing is left to click. */
	private Stream<Widget> nextClickOf(Target target)
	{
		List<Widget> picked = picked(target);
		if (!picked.isEmpty())
		{
			return picked.stream();
		}
		if (target.getSpell() != null)
		{
			return target.getItems() != null && client.isWidgetSelected() ? carried(target.getItems())
				: inTheTab(SideTab.MAGIC, () -> spell(target).stream());
		}
		if (target.getPrayer() != null)
		{
			return inTheTab(SideTab.PRAYER, () -> prayer(target.getPrayer()).stream());
		}
		if (target.getMinigame() != null)
		{
			return shown(InterfaceID.Minigames.UNIVERSE).isPresent() ? minigameButton(target.getMinigame()).stream()
				: inTheTab(SideTab.MAGIC, () -> buttonIn(InterfaceID.MagicSpellbook.SPELLLAYER, MINIGAME_SPELL).stream());
		}
		if (target.getTrack() != null)
		{
			return inTheTab(SideTab.MUSIC, () -> lineIn(InterfaceID.Music.JUKEBOX, target.getTrack()).stream());
		}
		if (target.getEmote() != null)
		{
			return inTheTab(SideTab.EMOTES, () -> buttonIn(InterfaceID.Emote.CONTENTS, target.getEmote()).stream());
		}
		return target.getItems() == null ? Stream.empty() : carriedOrWorn(target.getItems()).filter(part -> part.getItemId() < 1 || part.getOpacity() == 0);
	}

	/** The charter ship opens its map beside its list. Either takes the click, so both are marked. */
	private List<Widget> picked(Target target)
	{
		return Stream.of(target.picks().map(pick -> buttonIn(InterfaceID.SailingMenu.CONTENT, pick)), target.picks().map(this::line))
			.flatMap(found -> found.flatMap(Optional::stream).limit(1))
			.collect(Collectors.toList());
	}

	/** Any one of the items: where one is carried and one worn, the one in the tab that is open. */
	private Stream<Widget> carriedOrWorn(List<Integer> items)
	{
		boolean isOneCarried = holdsOneOf(InventoryID.INV, items);
		boolean isOneWorn = holdsOneOf(InventoryID.WORN, items);
		return isOneWorn && (!isOneCarried || isOpen(SideTab.WORN)) ? worn(items).limit(1)
			: isOneCarried ? carried(items).limit(1)
			: Stream.empty();
	}

	private boolean holdsOneOf(int container, List<Integer> items)
	{
		ItemContainer held = client.getItemContainer(container);
		return held != null && items.stream().anyMatch(held::contains);
	}

	private Stream<Widget> carried(List<Integer> items)
	{
		return inTheTab(SideTab.INVENTORY, () -> itemsIn(InterfaceID.Inventory.ITEMS, items));
	}

	private Stream<Widget> worn(List<Integer> items)
	{
		return inTheTab(SideTab.WORN, () -> itemsIn(InterfaceID.Wornitems.UNIVERSE, items));
	}

	private Stream<Widget> inTheTab(SideTab tab, Supplier<Stream<Widget>> inside)
	{
		return isOpen(tab) ? inside.get() : tab.buttons.stream().map(this::shown).flatMap(Optional::stream);
	}

	private boolean isOpen(SideTab tab)
	{
		return client.getVarcIntValue(VarClientID.TOPLEVEL_PANEL) == tab.number;
	}

	/** The pick stands in the spellbook itself once a click on the spell unfolded it. */
	private Optional<Widget> spell(Target target)
	{
		return Stream.concat(target.picks(), Stream.of(target.getSpell()))
			.map(name -> buttonIn(InterfaceID.MagicSpellbook.SPELLLAYER, name))
			.flatMap(Optional::stream)
			.findFirst();
	}

	/** One the player's filters hide is found again by the button that sets them. */
	private Optional<Widget> prayer(String name)
	{
		return buttonIn(InterfaceID.Prayerbook.CONTAINER, name).or(() -> shown(InterfaceID.Prayerbook.FILTERBUTTON));
	}

	/** A button of the window has no name of its own: the first line of a text on it names the minigame. */
	private Optional<Widget> minigameButton(String minigame)
	{
		return partsOf(InterfaceID.Minigames.MINIGAMES)
			.filter(button -> Stream.of(button.getDynamicChildren()).anyMatch(text -> Target.isTheSame(text.getText().split("<br>")[0], minigame)))
			.findFirst();
	}

	/** What is left to pick once a click opened its list, map or dials. Empty while none is open that has it. */
	private Optional<Widget> line(String choice)
	{
		return shown(InterfaceID.Fairyrings.CONFIRM).filter(confirm -> codeDialled().equals(choice))
			.or(() -> Optional.ofNullable(BALLOON_STOPS.get(choice)).flatMap(this::shown))
			.or(() -> MAPS.stream().map(map -> buttonIn(map, choice)).flatMap(Optional::stream).findFirst())
			.or(() -> LISTS.stream().map(list -> lineIn(list, choice)).flatMap(Optional::stream).findFirst());
	}

	/** The letters of each dial, in the order of the varbit that holds how far it is turned. */
	private String codeDialled()
	{
		return String.format("%c %c %c", "ADCB".charAt(client.getVarbitValue(VarbitID.FAIRYRING_1)),
			"ILKJ".charAt(client.getVarbitValue(VarbitID.FAIRYRING_2)), "PSRQ".charAt(client.getVarbitValue(VarbitID.FAIRYRING_3)));
	}

	/** One of each item that is there. A placeholder counts as none: the game's has no amount, that of a layout is told by how faded it is. */
	private Stream<Widget> itemsIn(int component, List<Integer> items)
	{
		List<Widget> held = partsOf(component).filter(part -> part.getItemQuantity() > 0 && part.getOpacity() != OPACITY_OF_A_PLACEHOLDER).collect(Collectors.toList());
		return items.stream().flatMap(item -> held.stream().filter(part -> part.getItemId() == item).limit(1));
	}

	private Optional<Widget> lineIn(int list, String words)
	{
		return partsOf(list).filter(part -> Target.isTheLine(part.getText(), words)).findFirst();
	}

	private Optional<Widget> buttonIn(int component, String words)
	{
		return partsOf(component)
			.filter(part -> Stream.concat(Stream.of(part.getName(), placeNamed(part)), Stream.ofNullable(part.getActions()).flatMap(Stream::of))
				.anyMatch(text -> Target.isTheSame(text, words)))
			.findFirst();
	}

	private static String placeNamed(Widget button)
	{
		return AROUND_THE_PLACE.matcher(Text.removeTags(button.getName())).replaceAll("");
	}

	private Stream<Widget> partsOf(int component)
	{
		return shown(component).stream().flatMap(PartFinder::partsOf);
	}

	private static Stream<Widget> partsOf(Widget widget)
	{
		return Stream.concat(
			Stream.of(widget.getStaticChildren()).filter(part -> !part.isSelfHidden()).flatMap(part -> Stream.concat(Stream.of(part), partsOf(part))),
			Stream.of(widget.getDynamicChildren()).filter(part -> !part.isSelfHidden()));
	}

	/** An interface stays loaded after it closed: then it is hidden. */
	Optional<Widget> shown(int component)
	{
		return Optional.ofNullable(client.getWidget(component)).filter(widget -> !widget.isHidden());
	}

	/** Where it is on the screen is asked when it is drawn: a list scrolls and an item is dragged between two ticks. */
	@Value
	public static class Part implements Clickable
	{
		Widget widget;
		/** Below 1 for a part that shows no item. */
		int item;
		/** Of a bank item, with how many are had of how many are wanted. Else null. */
		Guide.Picture picture;
		/** A line of text to pick in a list. Not a track, which is boxed. */
		boolean line;
		List<String> words;
		boolean leftClick;

		@Override
		public int getId()
		{
			return item > 0 ? item : widget.getId();
		}

		/** A worn item is part of its slot, which has the menu. */
		@Override
		public boolean isOn(MenuEntry entry)
		{
			return entry.getParam1() == widget.getId() && (entry.getParam0() == -1 || entry.getParam0() == widget.getIndex());
		}
	}

	/** A tab of the side panel, with the number the game gives it and its button in each of the three layouts. */
	@RequiredArgsConstructor
	private enum SideTab
	{
		INVENTORY(3, List.of(Toplevel.STONE3, ToplevelOsrsStretch.STONE3, ToplevelPreEoc.STONE3)),
		WORN(4, List.of(Toplevel.STONE4, ToplevelOsrsStretch.STONE4, ToplevelPreEoc.STONE4)),
		PRAYER(5, List.of(Toplevel.STONE5, ToplevelOsrsStretch.STONE5, ToplevelPreEoc.STONE5)),
		MAGIC(6, List.of(Toplevel.STONE6, ToplevelOsrsStretch.STONE6, ToplevelPreEoc.STONE6)),
		EMOTES(12, List.of(Toplevel.STONE12, ToplevelOsrsStretch.STONE12, ToplevelPreEoc.STONE12)),
		MUSIC(13, List.of(Toplevel.STONE13, ToplevelOsrsStretch.STONE13, ToplevelPreEoc.STONE13));

		final int number;
		final List<Integer> buttons;
	}
}
