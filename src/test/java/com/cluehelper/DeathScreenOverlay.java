package com.cluehelper;

import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
import com.cluehelper.route.ReckonedDeath;
import com.cluehelper.route.Routes;
import com.google.inject.Injector;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.inject.Inject;
import net.runelite.api.Client;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.util.QuantityFormatter;
import net.runelite.client.util.Text;

/**
 * Draws what the plugin reckons a death takes beside the game's own screen "Items Kept on Death" while that is open,
 * with a red edge round each item the two say something else about.
 */
class DeathScreenOverlay extends Overlay
{
	private static final int WIDTH = 330;
	private static final int PADDING = 8;
	private static final int CELL_WIDTH = 52;
	private static final int CELL_HEIGHT = 50;
	private static final int LINE_HEIGHT = 16;
	private static final int ITEM_HEIGHT = 32;
	private static final Color BACKGROUND = new Color(60, 52, 41, 245);
	private static final Color EDGE = new Color(26, 23, 18);
	private static final Color TITLE = new Color(255, 152, 31);
	private static final Color WORDS = new Color(230, 225, 210);
	/**
	 * With a skull or without, with Protect Item or without. The game's list of what is kept cannot be counted for it: it
	 * holds a Max cape too that takes no such place. The number that differs least is taken.
	 */
	private static final List<Integer> PIECES_A_DEATH_CAN_LEAVE = List.of(3, 4, 0, 1);
	private static final String KILLED_BY_A_PLAYER = "Killed by a player";
	private static final int TICKED = 897;
	private static final Color DIFFERS = new Color(255, 60, 60);

	/** The game's lists on its screen, and whether the player loses what is on it. */
	private enum GameList
	{
		KEPT(InterfaceID.Deathkeep.KEPT, false),
		GRAVE(InterfaceID.Deathkeep.GRAVE, false),
		KILLER(InterfaceID.Deathkeep.PKER, true),
		COINS(InterfaceID.Deathkeep.COINS, true),
		DELETED(InterfaceID.Deathkeep.DELETED, true);

		private final int widget;
		private final boolean lost;

		GameList(int widget, boolean lost)
		{
			this.widget = widget;
			this.lost = lost;
		}
	}

	@Inject
	private Client client;

	@Inject
	private ItemManager itemManager;

	private ReckonedDeath reckoned;
	private int keptBySettings;
	private Map<Integer, String> differences = Map.of();
	private String said = "";

	@Inject
	private DeathScreenOverlay()
	{
		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ALWAYS_ON_TOP);
	}

	/** On the client thread, every tick. Gives the panel's line, and the log what both screens say when that changes. */
	String follow(Injector mainPlugin, Consumer<String> log)
	{
		Optional<PlayerState> player = mainPlugin.getInstance(PlayerReader.class).state();
		if (!isOpen(client.getWidget(InterfaceID.Deathkeep.UNIVERSE)) || player.isEmpty())
		{
			reckoned = null;
			return "open \"Items Kept on Death\" on the worn equipment tab to set the two side by side";
		}
		if (!isTicked(KILLED_BY_A_PLAYER))
		{
			reckoned = null;
			return "tick \"" + KILLED_BY_A_PLAYER + "\" on the game's screen: the plugin reckons no other death";
		}
		Map<GameList, Map<Integer, Integer>> game = new EnumMap<>(GameList.class);
		Stream.of(GameList.values()).forEach(list -> game.put(list, itemsIn(client.getWidget(list.widget))));
		Routes routes = mainPlugin.getInstance(Routes.class);
		keptBySettings = ReckonedDeath.keptBySettings(routes);
		reckoned = Stream.concat(Stream.of(keptBySettings), PIECES_A_DEATH_CAN_LEAVE.stream())
			.map(pieces -> ReckonedDeath.of(routes, player.get(), OptionalInt.of(pieces)))
			.min(Comparator.comparingInt(death -> differencesWith(death, game).size()))
			.orElseThrow();
		differences = differencesWith(reckoned, game);
		String words = differences.isEmpty() ? "the two say the same" : "they differ on " + differences.entrySet().stream()
			.map(difference -> nameOf(difference.getKey()) + ": " + difference.getValue())
			.collect(Collectors.joining("; "));
		logWhenItChanges(game, words, log);
		return words;
	}

	private static boolean isOpen(Widget screen)
	{
		return screen != null && !screen.isHidden();
	}

	/** The box of a choice comes right before its words, after the words of the choice above it. */
	private boolean isTicked(String choice)
	{
		boolean ticked = false;
		for (Widget widget : withAllInside(client.getWidget(InterfaceID.Deathkeep.CONTENTS)).collect(Collectors.toList()))
		{
			if (Text.removeTags(widget.getText()).trim().equals(choice))
			{
				return ticked;
			}
			ticked = widget.getText().isEmpty() && (ticked || widget.getSpriteId() == TICKED);
		}
		return false;
	}

	private static Map<Integer, Integer> itemsIn(Widget list)
	{
		Map<Integer, Integer> items = new HashMap<>();
		withAllInside(list).filter(widget -> widget.getItemId() > 0 && widget.getItemQuantity() > 0)
			.forEach(widget -> items.merge(widget.getItemId(), widget.getItemQuantity(), Integer::sum));
		return items;
	}

	private static Stream<Widget> withAllInside(Widget widget)
	{
		return widget == null || widget.isSelfHidden() ? Stream.empty() : Stream.concat(Stream.of(widget),
			Stream.of(widget.getStaticChildren(), widget.getDynamicChildren(), widget.getNestedChildren())
				.flatMap(Stream::of).flatMap(DeathScreenOverlay::withAllInside));
	}

	private static Map<Integer, String> differencesWith(ReckonedDeath reckoned, Map<GameList, Map<Integer, Integer>> game)
	{
		Map<Integer, ReckonedDeath.Item> reckonedById = reckoned.getItems().stream()
			.collect(Collectors.toMap(ReckonedDeath.Item::getId, item -> item));
		Set<Integer> all = new TreeSet<>(reckonedById.keySet());
		game.values().forEach(items -> all.addAll(items.keySet()));
		Map<Integer, String> found = new LinkedHashMap<>();
		for (int item : all)
		{
			whatDiffers(item, reckonedById.get(item), game).ifPresent(difference -> found.put(item, difference));
		}
		return found;
	}

	private static Optional<String> whatDiffers(int id, ReckonedDeath.Item item, Map<GameList, Map<Integer, Integer>> game)
	{
		String listsOfTheGame = game.entrySet().stream()
			.filter(list -> list.getValue().containsKey(id))
			.map(list -> list.getKey() + " " + list.getValue().get(id))
			.collect(Collectors.joining(" and "));
		if (item == null || listsOfTheGame.isEmpty())
		{
			return Optional.of(item == null ? "only the game lists it, as " + listsOfTheGame : "the game does not list it");
		}
		boolean isKeptWithoutItsRunes = PlayerState.RUNE_POUCHES.contains(id) && game.get(GameList.KEPT).containsKey(id);
		int lostInTheGame = game.entrySet().stream().filter(list -> list.getKey().lost).mapToInt(list -> list.getValue().getOrDefault(id, 0)).sum();
		int costsCoins = item.getCostOfOne() > 0 ? item.getLost() : 0;
		return lostInTheGame == costsCoins || isKeptWithoutItsRunes ? Optional.empty()
			: Optional.of("the game has " + listsOfTheGame + ", the plugin keeps " + item.getKept() + " and loses " + item.getLost() + " at " + item.getCostOfOne());
	}

	private void logWhenItChanges(Map<GameList, Map<Integer, Integer>> game, String words, Consumer<String> log)
	{
		String lists = game.entrySet().stream().map(list -> list.getKey() + " " + inWords(list.getValue())).collect(Collectors.joining(", "));
		String ofThePlugin = reckoned.getItems().stream()
			.map(item -> nameOf(item.getId()) + " (" + item.getId() + ") keeps " + item.getKept() + " loses " + item.getLost() + " at " + item.getCostOfOne()
				+ ", kept by " + item.getKeptBy())
			.collect(Collectors.joining("; "));
		String shownByTheGame = withAllInside(client.getWidget(InterfaceID.Deathkeep.CONTENTS))
			.filter(widget -> !widget.getText().isEmpty() || widget.getSpriteId() > 0)
			.map(widget -> widget.getText().isEmpty() ? "sprite " + widget.getSpriteId() : Text.removeTags(widget.getText()))
			.collect(Collectors.joining(" | "));
		String now = "DEATH\t" + words + "\tgame: " + lists + "\tplugin: a death costs " + reckoned.getCost() + ", its settings leave " + keptBySettings + "; "
			+ ofThePlugin + "\ton the game's screen: " + shownByTheGame;
		if (!now.equals(said))
		{
			log.accept(now);
			said = now;
		}
	}

	private String inWords(Map<Integer, Integer> items)
	{
		return items.entrySet().stream().map(item -> item.getValue() + " " + nameOf(item.getKey()) + " (" + item.getKey() + ")")
			.collect(Collectors.joining(", ", "[", "]"));
	}

	private String nameOf(int item)
	{
		return itemManager.getItemComposition(item).getMembersName();
	}

	@Override
	public Dimension render(Graphics2D graphics)
	{
		Widget frame = client.getWidget(InterfaceID.Deathkeep.FRAME);
		if (reckoned == null || !isOpen(frame))
		{
			return null;
		}
		List<ReckonedDeath.Item> kept = itemsWith(ReckonedDeath.Item::getKept);
		List<ReckonedDeath.Item> lost = itemsWith(ReckonedDeath.Item::getLost);
		List<ReckonedDeath.Item> free = lost.stream().filter(item -> item.getCostOfOne() == 0).collect(Collectors.toList());
		List<ReckonedDeath.Item> costly = lost.stream().filter(item -> item.getCostOfOne() > 0).collect(Collectors.toList());
		List<String> closing = List.of("A death would cost " + QuantityFormatter.formatNumber(reckoned.getCost()),
			keptBySettings == reckoned.getKept() ? "" : "Your settings and skull leave " + keptBySettings + ", the game's screen fits " + reckoned.getKept(),
			differences.isEmpty() ? "" : differences.size() + " differ, see \"Death screen\" on the panel");

		int height = 2 * PADDING + 2 * LINE_HEIGHT + heightOf(kept) + heightOf(free) + heightOf(costly) + closing.size() * LINE_HEIGHT;
		Rectangle beside = beside(frame.getBounds(), height);
		graphics.setColor(BACKGROUND);
		graphics.fill(beside);
		graphics.setColor(EDGE);
		graphics.draw(beside);
		int x = beside.x + PADDING;
		int y = beside.y + PADDING + LINE_HEIGHT;
		graphics.setFont(FontManager.getRunescapeBoldFont());
		drawWords(graphics, "Clue Helper: items kept on death", TITLE, x, y);
		graphics.setFont(FontManager.getRunescapeSmallFont());
		y += LINE_HEIGHT;
		y = drawList(graphics, "Kept", kept, ReckonedDeath.Item::getKept, x, y);
		y = drawList(graphics, "Costs nothing: stays, or to the grave", free, ReckonedDeath.Item::getLost, x, y);
		y = drawList(graphics, "Costs coins: lost, or a repair", costly, ReckonedDeath.Item::getLost, x, y);
		for (String line : closing)
		{
			drawWords(graphics, line, differences.isEmpty() ? WORDS : TITLE, x, y);
			y += LINE_HEIGHT;
		}
		return null;
	}

	private List<ReckonedDeath.Item> itemsWith(ToIntFunction<ReckonedDeath.Item> amount)
	{
		return reckoned.getItems().stream().filter(item -> amount.applyAsInt(item) > 0).collect(Collectors.toCollection(ArrayList::new));
	}

	private static int heightOf(List<ReckonedDeath.Item> items)
	{
		return LINE_HEIGHT + (items.size() + perRow() - 1) / perRow() * CELL_HEIGHT;
	}

	private static int perRow()
	{
		return (WIDTH - 2 * PADDING) / CELL_WIDTH;
	}

	/** Right of the game's screen, left of it where there is no room, and at the canvas's edge where neither has. */
	private Rectangle beside(Rectangle frame, int height)
	{
		int right = frame.x + frame.width + PADDING;
		int left = frame.x - PADDING - WIDTH;
		int x = right + WIDTH <= client.getCanvasWidth() ? right : Math.max(0, left);
		return new Rectangle(x, Math.max(0, Math.min(frame.y, client.getCanvasHeight() - height - 1)), WIDTH, height);
	}

	private int drawList(Graphics2D graphics, String heading, List<ReckonedDeath.Item> items, ToIntFunction<ReckonedDeath.Item> amountOf, int x, int y)
	{
		drawWords(graphics, heading + (items.isEmpty() ? ": none" : ""), TITLE, x, y);
		for (int index = 0; index < items.size(); index++)
		{
			ReckonedDeath.Item item = items.get(index);
			int left = x + index % perRow() * CELL_WIDTH;
			int top = y + PADDING / 2 + index / perRow() * CELL_HEIGHT;
			int amount = amountOf.applyAsInt(item);
			graphics.drawImage(itemManager.getImage(item.getId(), amount, amount > 1), left, top, null);
			drawWords(graphics, QuantityFormatter.quantityToStackSize(item.getCostOfOne() * amount), WORDS, left, top + ITEM_HEIGHT + LINE_HEIGHT - 4);
			if (differences.containsKey(item.getId()))
			{
				graphics.setColor(DIFFERS);
				graphics.drawRect(left - 2, top - 1, CELL_WIDTH - 8, CELL_HEIGHT - 4);
			}
		}
		return y + heightOf(items);
	}

	private static void drawWords(Graphics2D graphics, String words, Color color, int x, int y)
	{
		graphics.setColor(Color.BLACK);
		graphics.drawString(words, x + 1, y + 1);
		graphics.setColor(color);
		graphics.drawString(words, x, y);
	}
}
