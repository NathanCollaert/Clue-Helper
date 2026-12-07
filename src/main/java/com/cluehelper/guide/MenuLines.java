package com.cluehelper.guide;

import com.cluehelper.Tables;
import com.cluehelper.poh.PohService;
import com.cluehelper.transport.MenuLine;
import java.awt.Color;
import java.awt.Rectangle;
import java.util.*;
import java.util.regex.*;
import java.util.function.*;
import javax.inject.*;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.*;
import net.runelite.client.util.*;
import static java.util.stream.Collectors.*;

/**
 * Teleport interfaces are read from their scripts' arguments, before better-teleport-menu rewrites them. Lines and menu
 * options are recoloured, never rewritten or hidden. One that carries its own colour (Easy Teleports colours its names,
 * every line alike) is boxed instead, as its colour would win over ours. Client thread only.
 */
@Singleton
public class MenuLines
{
	/** {@link MenuAction} declares the five options of a kind one after another, first to fifth. */
	private static final Set<MenuAction> GROUND_ITEM_OPTIONS = EnumSet.range(MenuAction.GROUND_ITEM_FIRST_OPTION,
		MenuAction.GROUND_ITEM_FIFTH_OPTION);
	private static final int LIST_TITLE = 219;
	private static final int LIST_TITLE_ALT = 9142;
	private static final int LIST_LINE = 218;
	private static final int LIST_LINE_ALT = 9143;
	private static final int NEXUS_LINE = 2675;
	private static final int BOX_LINE = 1688;
	public static final String HOTKEYS = "123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
	/** A minigame card's text is its name, a break, then its places. */
	private static final String LINE_BREAK = "<br>";
	/**
	 * The Pendant of Ates' and the balloon's maps have one button per place, by the place its catalog line names: the
	 * button's widget, or a parent's widget and the button's index among its dynamic children (the mushtree's).
	 */
	private static final Map<String, int[]> MAP_BUTTONS = Tables.byKey("map buttons", Tables.Row::ids);
	private static final String MAP_TELEPORT = "Teleport";
	private static final String MAP_REGION = "Select";
	private static final int[] BOAT_LISTS = {InterfaceID.SailingBoatSelection.BOATS_CONTAINER_RECENT,
		InterfaceID.SailingBoatSelection.BOATS_CONTAINER};
	private static final String BOAT_LOCATION = "location ";
	private static final String BOAT_TELEPORT = "teleport to";
	/** In both boat lists a boat's Teleport To frame is this many children before its Location line. */
	private static final int BOAT_BUTTON_BEFORE_LOCATION = 10;
	/** A boat's name in the list starts with its hotkey ("3 - Almighty Shine"); the recent boat's has none. */
	private static final Pattern BOAT_KEY = Pattern.compile("^(\\d+) - ");
	/** Same cyan as {@code Highlighter.COLOUR}, the colour of every Clue Helper highlight. */
	private static final int TEXT_COLOUR = 0x40D0FF;
	/** The dialogue option to pick alone is blue, as Quest Helper marks it, with its hotkey in front. */
	private static final int CHAT_OPTION_COLOUR = 0x0000FF;
	/** The grey of the info box's item lines. */
	private static final int PICK_COLOUR = 0xBEBEBE;

	@Inject
	Client client;
	@Inject
	FairyDials fairyDials;
	@Inject
	SceneObjects sceneObjects;
	@Inject
	LeftClicks leftClicks;
	@Inject
	EasyTeleportsNames easyTeleportsNames;
	@Inject
	PohService poh;
	final Map<String, int[]> listLines = new HashMap<>();
	String listTitle;
	/** The open list's labels as the game passed them, tags and all, before any plugin rewrites the lines. */
	final List<String> listLabels = new ArrayList<>();
	boolean listFresh;
	final Map<Integer, int[]> nexusLines = new HashMap<>();
	final Map<Integer, int[]> boxLines = new HashMap<>();
	final Map<Widget, Integer> originalTextColours = new IdentityHashMap<>();
	/** A numbered chat option's own words, put back with its colour and read in place of the number. */
	final Map<Widget, String> originalTexts = new IdentityHashMap<>();

	/** Call from a handler at priority 2, ahead of better-teleport-menu's at 1. */
	public void onScriptPreFired(ScriptPreFired event)
	{
		switch (event.getScriptId())
		{
			case LIST_TITLE:
			case LIST_TITLE_ALT:
				listLines.clear();
				listLabels.clear();
				listTitle = objectTail();
				break;
			case LIST_LINE:
			case LIST_LINE_ALT:
			{
				int[] ints = intTail(6);
				String label = objectTail();
				if (ints != null && label != null)
				{
					int[] line = {ints[0], ints[3]};
					listLines.put(MenuLabels.normalise(label), line);
					listLabels.add(label);
					listFresh = true;
				}
				break;
			}
			case NEXUS_LINE:
			{
				// [index, 10, y, struct id, line number, 1, parity, component]
				int[] ints = intTail(8);
				if (ints != null)
				{
					nexusLines.put(ints[3], new int[]{ints[7], ints[0]});
					poh.onNexusLine(ints[3], ints[4]);
				}
				break;
			}
			case BOX_LINE:
			{
				int[] ints = intTail(7);
				if (ints != null)
				{
					boxLines.put(ints[6], new int[]{ints[0], ints[4]});
				}
				break;
			}
			default:
				break;
		}
	}

	/**
	 * Once per list, a tick after its lines are drawn. Hands over the labels as the game passed them: it greys a planted
	 * spirit tree that can't be used in the label itself, which another plugin may recolour once drawn.
	 */
	public void takeFreshList(BiConsumer<String, List<String>> reader)
	{
		if (!listFresh)
		{
			return;
		}
		listFresh = false;
		reader.accept(listTitle, List.copyOf(listLabels));
	}

	/** The open list's line named so (also a map button drawn over the list), counted from 0; -1 for none. */
	int listIndex(String label)
	{
		int[] line = listLines.get(MenuLabels.normalise(label));
		return line == null ? -1 : line[1];
	}

	public void onWidgetClosed(WidgetClosed event)
	{
		originalTextColours.keySet().removeIf(line -> WidgetUtil.componentToInterface(line.getId()) == event.getGroupId());
		originalTexts.keySet().removeIf(line -> WidgetUtil.componentToInterface(line.getId()) == event.getGroupId());
		if (event.getGroupId() == InterfaceID.MENU)
		{
			listLines.clear();
		}
		else if (event.getGroupId() == InterfaceID.TELENEXUS_TELEPORT)
		{
			nexusLines.clear();
		}
		else if (event.getGroupId() == InterfaceID.POH_JEWELLERY_BOX)
		{
			boxLines.clear();
		}
	}

	/** Whether any of the target's lines is on screen, coloured or outlined: the menu is open at the teleport's line. */
	public boolean showing(MenuTarget target)
	{
		return target != MenuTarget.NONE && !lineWidgets(target).widgets.isEmpty();
	}

	/**
	 * The teleport's own click on its item: the option the target marks, or any action of its own while it marks none (an
	 * item with one teleport). Another option (the scroll book's default while Open is marked) or one that only opens a list (the book's
	 * Open) is no click of the teleport's, so the game's answer to it is no refusal.
	 */
	boolean isTeleportClick(MenuTarget target, String option)
	{
		String destination = target.destination();
		return destination == null ? MenuLabels.isOwnTeleport(option) : shows(option, destination) && !MenuLabels.isOpener(destination);
	}

	/** A click on one of the target's map buttons (a balloon's destination) is its teleport's click. */
	boolean isMapButton(MenuTarget target, Widget clicked)
	{
		return clicked != null && lineWidgets(target).mapButtons.stream().anyMatch(button -> button.getId() == clicked.getId());
	}

	/** Only the target's lines without text (map icons, region shields, travel log codes); text lines are coloured. */
	public List<Rectangle> lines(MenuTarget target)
	{
		List<Rectangle> out = new ArrayList<>();
		Found found = lineWidgets(target);
		for (Widget widget : found.widgets)
		{
			boolean boxed = found.mapButtons.contains(widget) || !Widgets.hasTextInside(widget) || isColouredByEasyTeleports(widget);
			Rectangle shown = boxed ? Widgets.clipped(widget) : null;
			if (shown != null && !shown.isEmpty())
			{
				out.add(shown);
			}
		}
		return out;
	}

	/**
	 * Call every client tick: it also puts back the colour of lines no longer wanted.
	 *
	 * @param scroll a scroll whose book entry's name and charges are coloured too, or null
	 */
	public void colourLines(MenuTarget target, ScrollBook.Scroll scroll)
	{
		Set<Widget> wanted = wantedLines(target, scroll);
		restoreLinesExcept(wanted);
		for (Widget line : wanted)
		{
			originalTextColours.putIfAbsent(line, line.getTextColor());
			int colour = isChatOption(line) ? CHAT_OPTION_COLOUR : TEXT_COLOUR;
			if (line.getTextColor() != colour)
			{
				line.setTextColor(colour);
			}
			if (isChatOption(line) && !originalTexts.containsKey(line))
			{
				originalTexts.put(line, line.getText());
				line.setText("[" + line.getIndex() + "] " + line.getText());
			}
		}
	}

	/** The chat menu's title is child 0, so an option's index is its hotkey. */
	private static boolean isChatOption(Widget line)
	{
		return WidgetUtil.componentToInterface(line.getId()) == InterfaceID.CHATMENU;
	}

	private String ownText(Widget line)
	{
		return originalTexts.getOrDefault(line, line.getText());
	}

	/** Puts back the colour of every line coloured. */
	public void restoreLines()
	{
		restoreLinesExcept(Set.of());
	}

	private Set<Widget> wantedLines(MenuTarget target, ScrollBook.Scroll scroll)
	{
		Set<Widget> wanted = Collections.newSetFromMap(new IdentityHashMap<>());
		Found found = lineWidgets(target);
		found.widgets.stream().filter(line -> !found.mapButtons.contains(line) && !isColouredByEasyTeleports(line))
			.flatMap(line -> Widgets.descendants(line).stream()).filter(Widgets::hasText).forEach(wanted::add);
		if (scroll != null)
		{
			for (int text : new int[]{scroll.getCharges(), scroll.getTitle()})
			{
				Widget line = client.getWidget(text);
				if (Widgets.visible(line) && Widgets.hasText(line))
				{
					wanted.add(line);
				}
			}
		}
		return wanted;
	}

	private void restoreLinesExcept(Set<Widget> kept)
	{
		for (Iterator<Map.Entry<Widget, Integer>> it = originalTextColours.entrySet().iterator(); it.hasNext(); )
		{
			Map.Entry<Widget, Integer> line = it.next();
			if (!kept.contains(line.getKey()))
			{
				line.getKey().setTextColor(line.getValue());
				String text = originalTexts.remove(line.getKey());
				if (text != null)
				{
					line.getKey().setText(text);
				}
				it.remove();
			}
		}
	}

	private boolean isColouredByEasyTeleports(Widget line)
	{
		return Widgets.descendants(line).stream().anyMatch(text -> isColouredByEasyTeleports(text.getText()));
	}

	/**
	 * Easy Teleports colours the names it shows again on every frame, so the guide boxes such a line instead of
	 * recolouring it. A colour tag on any other line, the game's own included, is recoloured. The guide never writes a tag
	 * into a line's text (it sets the text colour), so any tag is another plugin's or the game's.
	 */
	private boolean isColouredByEasyTeleports(String text)
	{
		return text != null && text.contains("<col=") && easyTeleportsNames.renamed(text);
	}

	/**
	 * Call on {@code MenuOpened}. Each alternative target marks its own option, on its own item; never a second option on
	 * a thing already marked (the talisman's "Teleport menu" beside its left click to the same place).
	 */
	public void colourMenu(MenuTarget target)
	{
		colourMenu(target, new HashSet<>());
	}

	private void colourMenu(MenuTarget target, Set<String> markedThings)
	{
		if (target == null || target == MenuTarget.NONE)
		{
			return;
		}
		MenuEntry[] entries = client.getMenu().getMenuEntries();
		int row = pickRow(entries, target);
		if (row >= 0 && markedThings.add(thingOf(entries[row], row)))
		{
			colour(entries[row]);
			colourSubMenuLine(entries[row].getSubMenu(), target.destination());
		}
		target.getAlternatives().forEach(alternative -> colourMenu(alternative, markedThings));
	}

	/** The thing an entry acts on, by its name; an entry with none (a worn item's swapped left click) stands alone. */
	private static String thingOf(MenuEntry entry, int row)
	{
		String name = entry.getTarget() == null ? "" : Text.removeTags(entry.getTarget());
		return name.isEmpty() ? "#" + row : name;
	}

	/** Only the topmost line naming the destination, else the one its hotkey picks. */
	private void colourSubMenuLine(Menu sub, String destination)
	{
		if (sub == null || destination == null)
		{
			return;
		}
		MenuEntry[] options = sub.getMenuEntries();
		boolean exact = Arrays.stream(options).anyMatch(option -> namesExactly(option.getOption(), destination));
		for (int i = options.length - 1; i >= 0; i--)
		{
			if (exact ? namesExactly(options[i].getOption(), destination) : shows(options[i].getOption(), destination))
			{
				colour(options[i]);
				return;
			}
		}
		int line = MenuLabels.hotkeyIndex(destination);
		if (line >= 0 && line < options.length)
		{
			colour(options[options.length - 1 - line]);
		}
	}

	/** Coloured over any colour Easy Teleports gave it. */
	private static void colour(MenuEntry entry)
	{
		entry.setOption(coloured(TEXT_COLOUR, Text.removeTags(entry.getOption())));
	}

	private Found lineWidgets(MenuTarget target)
	{
		Found found = new Found();
		collect(target, found);
		return found;
	}

	/** The charter map's marker and the destination list's line both carry the port's name as their action. */
	private boolean charter(String destination, Found out)
	{
		boolean found = false;
		for (Widget marker : dynamicChildren(InterfaceID.SailingMenu.CONTENT))
		{
			if (Widgets.visible(marker) && namesPlace(marker, destination))
			{
				out.add(marker);
				found = true;
			}
		}
		Widget[] rows = dynamicChildren(InterfaceID.CharteringMenuSide.LIST_CONTENT);
		for (int i = 0; i + 1 < rows.length; i++)
		{
			if (Widgets.visible(rows[i]) && namesPlace(rows[i], destination))
			{
				out.add(rows[i + 1]);
				found = true;
			}
		}
		return found;
	}

	private boolean placeButton(String destination, Found out)
	{
		for (Map.Entry<String, int[]> place : MAP_BUTTONS.entrySet())
		{
			int[] at = place.getValue();
			Widget button = at.length > 1 ? child(at) : client.getWidget(at[0]);
			if (Widgets.visible(button) && MenuLabels.matches(place.getKey(), destination))
			{
				out.addMapButton(button);
				return true;
			}
		}
		return false;
	}

	private Widget[] dynamicChildren(int component)
	{
		Widget parent = client.getWidget(component);
		Widget[] children = parent == null || parent.isHidden() ? null : parent.getDynamicChildren();
		return Widgets.orNone(children);
	}

	private static boolean namesPlace(Widget widget, String label)
	{
		return widget.getActions() != null
			&& Arrays.stream(widget.getActions()).anyMatch(action -> action != null && MenuLabels.matches(action, label));
	}

	private void collect(MenuTarget target, Found out)
	{
		if (target == null || target == MenuTarget.NONE)
		{
			return;
		}
		switch (target.getLine())
		{
			case NEXUS:
				nexus(target, out);
				break;
			case BOX:
				out.add(child(boxLines.get(target.getLineId())));
				break;
			case FAIRY_CODE:
				fairyCode(target, out);
				break;
			case MINIGAME:
				minigame(target, out);
				break;
			case QUETZAL:
				quetzal(target.getIcon(), out);
				break;
			case BOAT:
				boat(target.getLineName(), out);
				break;
			default:
				labelled(target, out);
				break;
		}
		for (MenuTarget alternative : target.getAlternatives())
		{
			collect(alternative, out);
		}
	}

	/** The row of the first kind found, in order of preference; -1 for none. */
	private int pickRow(MenuEntry[] entries, MenuTarget target)
	{
		String destination = target.destination();
		// An option named exactly so wins over one that only starts the same: a ladder's "Climb-up" over its "Climb".
		List<Predicate<MenuEntry>> preferred = List.of(entry -> destination != null && namesExactly(entry.getOption(), destination),
			entry -> isDestination(entry, target, destination), entry -> leadsToDestination(entry, target, destination),
			entry -> MenuLabels.isOpener(entry.getOption()), entry -> entry.getType() == MenuAction.GAME_OBJECT_FIRST_OPTION
				&& leftClicks.goesThroughOpened(entry.getIdentifier(), entry.getOption(), destination));
		return preferred.stream().mapToInt(wanted -> rowOf(entries, target, wanted)).filter(row -> row >= 0).findFirst().orElse(-1);
	}

	/** The target's line in the open nexus list, also while it is scrolled out of sight; null for none. */
	Widget nexusLine(MenuTarget target)
	{
		return target.getLine() == MenuLine.NEXUS ? child(nexusLines.get(target.getLineId())) : null;
	}

	private void nexus(MenuTarget target, Found out)
	{
		int[] at = nexusLines.get(target.getLineId());
		if (Widgets.visible(child(at)))
		{
			out.add(labelOf(at));
			return;
		}
		Widget region = null;
		for (Widget icon : dynamicChildren(InterfaceID.TelenexusTeleport.FRAME))
		{
			if (!Widgets.visible(icon) || icon.getActions() == null)
			{
				continue;
			}
			if (Widgets.hasAction(icon.getActions(), MAP_TELEPORT) && MenuLabels.matches(icon.getName(), target.getLineName()))
			{
				out.add(icon);
				return;
			}
			if (Widgets.hasAction(icon.getActions(), MAP_REGION) && MenuLabels.matches(icon.getName(), target.getLineKey()))
			{
				region = icon;
			}
		}
		out.add(region);
	}

	private void fairyCode(MenuTarget target, Found out)
	{
		String letters = FairyDials.letters(target.getLineKey());
		if (letters == null)
		{
			return;
		}
		Widget row = fairyDials.shownLogRow(target, letters);
		out.add(row);
		if (row != null)
		{
			FairyDials.codeBeside(row).forEach(out::add);
		}
		if (fairyDials.isDialled(letters))
		{
			out.add(client.getWidget(InterfaceID.Fairyrings.CONFIRM));
		}
	}

	/** After the card, a game with several places asks which one next: the row's place is its path's option. */
	private void minigame(MenuTarget target, Found out)
	{
		if (Widgets.visible(client.getWidget(InterfaceID.Minigames.MINIGAMES)))
		{
			out.addMapButton(minigameCard(target));
			return;
		}
		labelled(target, out);
	}

	/**
	 * The Minigame Teleport spell opens a grid of cards, one per minigame, each with the game's name and its places;
	 * the card whose name is the row's game is boxed whole, icon and all. A row names the game before its place.
	 *
	 * @return the card of the target's game, also while it is scrolled out of sight, or null when the target is no
	 * minigame or its card isn't in the grid
	 */
	Widget minigameCard(MenuTarget target)
	{
		if (target.getLine() != MenuLine.MINIGAME)
		{
			return null;
		}
		String game = target.getLineName().split(": ")[0];
		for (int card = InterfaceID.Minigames.MINIGAME_21; card <= InterfaceID.Minigames.MINIGAME_1; card++)
		{
			Widget widget = client.getWidget(card);
			if (widget != null && !widget.isHidden() && hasTextMatching(widget, game))
			{
				return widget;
			}
		}
		return null;
	}

	private static boolean hasTextMatching(Widget widget, String label)
	{
		return Widgets.descendants(widget).stream()
			.anyMatch(part -> part.getText() != null && MenuLabels.matches(part.getText().split(LINE_BREAK, 2)[0], label));
	}

	private void quetzal(int[] at, Found out)
	{
		Widget icons = client.getWidget(InterfaceID.QuetzalMenu.ICONS);
		if (!Widgets.visible(icons))
		{
			icons = client.getWidget(InterfaceID.QuetzalwhistleMenu.ICONS);
		}
		if (!Widgets.visible(icons))
		{
			return;
		}
		out.add(iconAt(icons.getDynamicChildren(), at));
	}

	/** The icon placed where the quetzal table puts the site; y counts from the map's top, as the table does. */
	private static Widget iconAt(Widget[] icons, int[] at)
	{
		return icons == null ? null : Arrays.stream(icons)
			.filter(icon -> icon != null && !icon.isHidden() && icon.getOriginalX() == at[0] && icon.getOriginalY() == at[1])
			.findFirst().orElse(null);
	}

	/**
	 * The boat at the dock: its Teleport To button boxed, found from its dock's line; that line coloured instead if the
	 * button is not where it should be.
	 */
	private void boat(String dock, Found out)
	{
		forEachBoatAt(dock, (widgets, location) ->
		{
			Widget button = boatButton(widgets, location);
			out.add(button != null ? button : widgets.get(location));
		});
	}

	/** The open boat list's hotkey for the boat at the dock; null while the list is closed or for the recent boat. */
	String boatKey(String dock)
	{
		List<String> keys = new ArrayList<>();
		forEachBoatAt(dock, (widgets, location) ->
		{
			Widget name = boatName(widgets, location);
			Matcher key = name == null ? null : BOAT_KEY.matcher(Text.removeTags(name.getText()).trim());
			if (key != null && key.find())
			{
				keys.add(key.group(1));
			}
		});
		return keys.isEmpty() ? null : keys.get(0);
	}

	/** Each boat at the dock in the open lists, as the list's widgets and the index of the boat's Location line. */
	private void forEachBoatAt(String dock, BiConsumer<List<Widget>, Integer> boat)
	{
		for (int list : BOAT_LISTS)
		{
			List<Widget> widgets = Widgets.descendants(client.getWidget(list));
			for (int i = 0; i < widgets.size(); i++)
			{
				Widget location = widgets.get(i);
				if (Widgets.visible(location) && Widgets.hasText(location) && isLocation(location.getText(), dock))
				{
					boat.accept(widgets, i);
				}
			}
		}
	}

	/** The boat's Teleport To frame, boxed as a button; null if what stands there has text. */
	private static Widget boatButton(List<Widget> widgets, int location)
	{
		Widget frame = location < BOAT_BUTTON_BEFORE_LOCATION ? null : widgets.get(location - BOAT_BUTTON_BEFORE_LOCATION);
		return frame == null || Widgets.hasTextInside(frame) ? null : frame;
	}

	/** The boat's name: the last text line before its dock's line other than its Teleport To button's. */
	private static Widget boatName(List<Widget> widgets, int location)
	{
		for (int i = location - 1; i >= 0; i--)
		{
			Widget line = widgets.get(i);
			if (Widgets.hasText(line) && !MenuLabels.normalise(line.getText()).equals(BOAT_TELEPORT))
			{
				return line;
			}
		}
		return null;
	}

	private static boolean isLocation(String text, String dock)
	{
		String shown = MenuLabels.normalise(text);
		return shown.startsWith(BOAT_LOCATION) && shown.endsWith(MenuLabels.normalise(dock));
	}

	private void labelled(MenuTarget target, Found out)
	{
		String destination = target.destination();
		if (destination == null || charter(destination, out) || placeButton(destination, out) || listLine(destination, out))
		{
			return;
		}
		chatOption(target.getPath(), out);
	}

	/** The list line naming the destination, else the one its hotkey picks; false when the list has neither. */
	private boolean listLine(String destination, Found out)
	{
		Map.Entry<String, int[]> named = exactElseLoose(listLines.entrySet(), line -> namesExactly(line.getKey(), destination),
			line -> MenuLabels.matches(line.getKey(), destination));
		if (named != null)
		{
			Widget line = child(named.getValue());
			out.add(Widgets.visible(line) ? line : drawnOverList(named.getValue(), destination));
			return true;
		}
		int index = MenuLabels.hotkeyIndex(destination);
		if (index < 0)
		{
			return false;
		}
		int[] line = listLines.values().stream().filter(listed -> listed[1] == index).findFirst().orElse(null);
		Widget keyed = line == null ? null : child(line);
		if (Widgets.visible(keyed))
		{
			out.add(keyed);
			return true;
		}
		Widget button = line == null ? null : drawnOverList(line, destination);
		if (button != null)
		{
			out.add(button);
			return true;
		}
		Widget place = mapPlace(index);
		out.addMapButton(place);
		return place != null;
	}

	/**
	 * A map drawn over the list with no button named after the place (the mounted Xeric's talisman) labels it with its
	 * hotkey first, "2. Hosidius", over the marker that is clicked: the clickable widget nearest the label.
	 */
	private Widget mapPlace(int hotkey)
	{
		List<Widget> drawn = Widgets.descendants(client.getWidget(InterfaceID.MENU, 0));
		Widget label = drawn.stream()
			.filter(widget -> Widgets.visible(widget) && Widgets.hasText(widget)
				&& MenuLabels.hotkeyIndex(Text.removeTags(widget.getText())) == hotkey)
			.findFirst().orElse(null);
		if (label == null)
		{
			return null;
		}
		Rectangle at = label.getBounds();
		return drawn.stream()
			.filter(widget -> Widgets.visible(widget) && !Widgets.hasText(widget) && isClickable(widget))
			.min(Comparator.comparingDouble(widget -> centreDistance(widget.getBounds(), at)))
			.orElse(label);
	}

	private static boolean isClickable(Widget widget)
	{
		String[] actions = widget.getActions();
		return actions != null && Arrays.stream(actions).anyMatch(action -> action != null && !action.isEmpty());
	}

	private static double centreDistance(Rectangle a, Rectangle b)
	{
		return Math.hypot(a.getCenterX() - b.getCenterX(), a.getCenterY() - b.getCenterY());
	}

	/** The shown chat option for the last label of the path that one of them names. */
	private void chatOption(List<String> path, Found out)
	{
		List<Widget> options = Arrays.stream(dynamicChildren(InterfaceID.Chatmenu.OPTIONS)).filter(Widgets::visible).collect(toList());
		for (int i = path.size() - 1; i >= 0; i--)
		{
			String label = path.get(i);
			Widget option = exactElseLoose(options, line -> namesExactly(ownText(line), label), line -> shows(ownText(line), label));
			if (option != null)
			{
				out.add(option);
				return;
			}
		}
	}

	/** The first candidate that is the label exactly, else the first that only matches it; null for neither. */
	private static <T> T exactElseLoose(Collection<T> candidates, Predicate<T> exact, Predicate<T> loose)
	{
		return candidates.stream().filter(exact).findFirst().or(() -> candidates.stream().filter(loose).findFirst()).orElse(null);
	}

	/**
	 * A line that is the label itself, also under its Easy Teleports name, wins over one that only starts the same: the
	 * camulet's "Enakhra's Temple Entrance." over its "Enakhra's Temple.".
	 */
	private boolean namesExactly(String line, String label)
	{
		String wanted = MenuLabels.normalise(label);
		return line != null && easyTeleportsNames.readings(line).stream().anyMatch(reading -> MenuLabels.normalise(reading).equals(wanted));
	}

	/**
	 * Another plugin's map drawn over the hidden list (spirit-tree-map): its button for the destination, a widget in the
	 * list's interface named after it, with an action.
	 */
	private Widget drawnOverList(int[] listLine, String destination)
	{
		return Widgets.descendants(client.getWidget(WidgetUtil.componentToInterface(listLine[0]), 0)).stream()
			.filter(widget -> Widgets.visible(widget) && widget.getActions() != null && MenuLabels.matches(widget.getName(), destination))
			.findFirst().orElse(null);
	}

	/** Whether the shown option or line names the label, also under a name Easy Teleports gave it. */
	private boolean shows(String shown, String label)
	{
		return easyTeleportsNames.readings(shown).stream().anyMatch(reading -> MenuLabels.matches(reading, label));
	}

	private boolean isDestination(MenuEntry entry, MenuTarget target, String destination)
	{
		if (target.getLine() == MenuLine.FAIRY_CODE && target.getLineKey() != null)
		{
			return MenuLabels.isRingDestination(entry.getOption(), target.getLineKey());
		}
		return destination != null && shows(entry.getOption(), destination);
	}

	private boolean leadsToDestination(MenuEntry entry, MenuTarget target, String destination)
	{
		List<String> path = target.getPath();
		for (int i = 0; i < path.size() - 1; i++)
		{
			if (shows(entry.getOption(), path.get(i)))
			{
				return true;
			}
		}
		Menu sub = entry.getSubMenu();
		return sub != null && destination != null
			&& Arrays.stream(sub.getMenuEntries()).anyMatch(option -> shows(option.getOption(), destination));
	}

	private int rowOf(MenuEntry[] entries, MenuTarget target, Predicate<MenuEntry> wanted)
	{
		for (int i = entries.length - 1; i >= 0; i--)
		{
			if (isOptionOnTarget(entries[i], target) && wanted.test(entries[i]))
			{
				return i;
			}
		}
		return -1;
	}

	private boolean isOptionOnTarget(MenuEntry entry, MenuTarget target)
	{
		if (target.getItemIds().contains(entry.getItemId()))
		{
			return true;
		}
		Widget widget = entry.getWidget();
		if (widget != null && (target.getItemIds().contains(LeftClicks.itemOn(widget)) || target.getWidgetIds().contains(widget.getId())))
		{
			return true;
		}
		if (entry.getItemId() <= 0 && target.getItemNames().contains(MenuLabels.normalise(entry.getTarget())))
		{
			return true;
		}
		if (GROUND_ITEM_OPTIONS.contains(entry.getType()) && target.getItemIds().contains(entry.getIdentifier()))
		{
			return true;
		}
		if (LeftClicks.OBJECT_OPTIONS.contains(entry.getType()) && sceneObjects.isFormOf(entry.getIdentifier(), target.getObjectIds()))
		{
			return true;
		}
		NPC npc = entry.getNpc();
		return npc != null && (sceneObjects.npcOf(target.getNpcIds()).test(npc) || SceneObjects.isNamed(npc, target.getNpcNames()));
	}

	private Widget child(int[] at)
	{
		if (at == null)
		{
			return null;
		}
		Widget parent = client.getWidget(at[0]);
		return parent == null ? null : parent.getChild(at[1]);
	}

	/**
	 * A nexus row has no text: its label is the child at the same index in the text layer just before the row's layer
	 * ({@code TEXT1} before {@code ROWS1}, and the same for a place's second line).
	 */
	private Widget labelOf(int[] row)
	{
		Widget label = child(new int[]{row[0] - 1, row[1]});
		return label != null && Widgets.hasText(label) ? label : child(row);
	}

	private int[] intTail(int count)
	{
		int size = client.getIntStackSize();
		if (size < count)
		{
			return null;
		}
		int[] tail = new int[count];
		System.arraycopy(client.getIntStack(), size - count, tail, 0, count);
		return tail;
	}

	private String objectTail()
	{
		int size = client.getObjectStackSize();
		Object last = size < 1 ? null : client.getObjectStack()[size - 1];
		return last instanceof String ? (String) last : null;
	}

	/** A hotkey or fairy ring code as the info box names it: upper case, in the colour of the menu line it presses. */
	static String keyText(String key)
	{
		return coloured(TEXT_COLOUR, key.toUpperCase(Locale.ROOT));
	}

	/** What to click in an item or object, apart from the white item it is clicked on. */
	static String pickColoured(String text)
	{
		return coloured(PICK_COLOUR, text);
	}

	private static String coloured(int rgb, String text)
	{
		return ColorUtil.wrapWithColorTag(text, new Color(rgb));
	}

	private static final class Found
	{
		final List<Widget> widgets = new ArrayList<>();
		/** A map's place buttons are boxed, not recoloured: their text sits on the map's art. */
		final Set<Widget> mapButtons = Collections.newSetFromMap(new IdentityHashMap<>());

		void add(Widget widget)
		{
			if (Widgets.visible(widget))
			{
				widgets.add(widget);
			}
		}

		void addMapButton(Widget button)
		{
			if (Widgets.visible(button))
			{
				widgets.add(button);
				mapButtons.add(button);
			}
		}
	}
}
