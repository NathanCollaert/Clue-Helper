package com.cluehelper.show;

import static org.junit.Assert.assertEquals;

import com.google.gson.Gson;
import com.google.inject.Guice;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Stream;
import net.runelite.api.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.ConfigManager;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.*;

/** What is on top of a menu nobody saw yet, with Menu Entry Swapper off, on, and set by the player. */
public class LeftClicksTest
{
	private static final String SWAPPER = "menuentryswapper";
	private static final NPC BRIAN = answering(NPC.class, Map.of("getTransformedComposition", answering(NPCComposition.class,
		Map.of("getId", 8694, "getName", "Brian", "getActions", new String[]{"Talk-to", null, "Trade"}))));

	private final ConfigManager settings = HeldSettings.empty();
	private final Map<String, Object> client = new HashMap<>();
	private final LeftClicks leftClicks = Guice.createInjector(binder ->
	{
		binder.bind(Client.class).toInstance(answering(Client.class, client));
		binder.bind(ConfigManager.class).toInstance(settings);
		binder.bind(Gson.class).toInstance(RuneLiteAPI.GSON);
		binder.bind(ScheduledExecutorService.class).toInstance(new ScheduledThreadPoolExecutor(0)
		{
			@Override
			public void execute(Runnable task)
			{
				task.run();
			}
		});
	}).getInstance(LeftClicks.class);

	@Before
	public void readTheSwitches()
	{
		leftClicks.start();
	}

	@Test
	public void aSwitchCountsWhileTheSwapperIsOnAndNotUnderTheYellowArrow()
	{
		settings.setConfiguration(SWAPPER, "swapTrade", true);
		assertEquals("the swapper is off", "Talk-to", onTopOfBrian());

		turnTheSwapperOn();
		assertEquals("Trade", onTopOfBrian());

		client.put("getHintArrowNpc", BRIAN);
		assertEquals("under the arrow", "Talk-to", onTopOfBrian());

		settings.setConfiguration(SWAPPER, "npc_8694", 2);
		assertEquals("set by the player", "Trade", onTopOfBrian());
	}

	@Test
	public void attackIsOnTopOrBelowWalkingThereByTheGamesOwnSetting()
	{
		client.put("getLocalPlayer", answering(Player.class, Map.of("getCombatLevel", 23)));
		assertEquals("depends on levels, as strong", "Attack", onTopOfAPirate(0, 23));
		assertEquals("depends on levels, stronger", "Talk-to", onTopOfAPirate(0, 24));
		assertEquals("always a right click", "Talk-to", onTopOfAPirate(1, 1));
		assertEquals("a left click where it can be", "Attack", onTopOfAPirate(2, 100));
		assertEquals("hidden", "Talk-to", onTopOfAPirate(3, 1));
	}

	@Test
	public void theRingOfAHousesSpiritualFairyTreeIsPutOnTopByTheSwitchForRings()
	{
		TileObject tree = object(29229, "Spiritual Fairy Tree", Map.of(3, "Ring-last-destination (AKS)"),
			"Tree", "Ring-Zanaris", "Ring-configure", "Ring-last-destination", "Remove");
		turnTheSwapperOn();
		assertEquals("Tree", onTopOf(tree, "Tree", "Ring-configure"));

		settings.setConfiguration(SWAPPER, "swapFairyRing", "LAST_DESTINATION");
		assertEquals("Ring-last-destination (AKS)", onTopOf(tree, "Tree", "Ring-configure", "Ring-last-destination (AKS)"));

		settings.setConfiguration(SWAPPER, "swapFairyRing", "CONFIGURE");
		assertEquals("Ring-configure", onTopOf(tree, "Tree", "Ring-configure", "Ring-last-destination (AKS)"));
	}

	@Test
	public void useIsOnTopOfAnItemWithNothingElseAboveIt()
	{
		assertEquals("Use", onTopOf(carried(ItemID.RAW_HERRING, null, null, null, null, "Drop"), "Use", "Drop"));
		assertEquals("Wear", onTopOf(carried(ItemID.SOS_SKULL_SCEPTRE, null, "Wear", "Invoke", null, "Drop"), "Use", "Wear", "Invoke"));
	}

	@Test
	public void aSwapOfAnItemIsReadCarriedAndWorn()
	{
		turnTheSwapperOn();
		settings.setConfiguration(SWAPPER, "item_" + ItemID.SOS_SKULL_SCEPTRE, 2);
		assertEquals("Invoke", onTopOf(carried(ItemID.SOS_SKULL_SCEPTRE, null, "Wear", "Invoke", null, "Drop"), "Use", "Wear", "Invoke"));

		settings.setConfiguration(SWAPPER, "item_" + ItemID.SOS_SKULL_SCEPTRE, "Varrock".hashCode());
		assertEquals("a line beside an option", "Varrock", onTopOf(carried(ItemID.SOS_SKULL_SCEPTRE, null, "Wear", "Invoke", null, "Drop"), "Wear", "Invoke", "Varrock"));

		Widget slot = answering(Widget.class, Map.of("getActions", new String[]{"Remove", "Invoke", "Divine"}));
		client.put("getWidget", slot);
		Widget worn = answering(Widget.class, Map.of("getId", InterfaceID.Wornitems.SLOT3, "getItemId", ItemID.SOS_SKULL_SCEPTRE));
		assertEquals("Remove", onTopOf(worn, "Remove", "Invoke", "Divine"));
		settings.setConfiguration(SWAPPER, "wornitem_" + ItemID.SOS_SKULL_SCEPTRE, 2);
		assertEquals("Invoke", onTopOf(worn, "Remove", "Invoke", "Divine"));
	}

	@Test
	public void theFirstOptionOfANexusIsThePlaceChosenForItAndIsNotThereWhereNoneIs()
	{
		assertEquals("Teleport Menu", onTopOfANexusFor(null));
		assertEquals("Falador", onTopOfANexusFor("Falador"));

		turnTheSwapperOn();
		settings.setConfiguration(SWAPPER, "swapPortalNexus", true);
		assertEquals("a switch puts the list on top", "Teleport Menu", onTopOfANexusFor("Falador"));
	}

	private void turnTheSwapperOn()
	{
		settings.setConfiguration("runelite", SWAPPER + "plugin", true);
	}

	private String onTopOfBrian()
	{
		return leftClicks.isOnTop(BRIAN, List.of("Trade")) ? "Trade" : leftClicks.isOnTop(BRIAN, List.of("Talk-to")) ? "Talk-to" : "neither";
	}

	private String onTopOfAPirate(int attackSetting, int level)
	{
		client.put("getVarpValue", attackSetting);
		NPC pirate = answering(NPC.class, Map.of("getTransformedComposition", answering(NPCComposition.class,
			Map.of("getId", 522, "getName", "Pirate", "getActions", new String[]{"Talk-to", "Attack"}, "getCombatLevel", level))));
		return Stream.of("Attack", "Talk-to").filter(option -> leftClicks.isOnTop(pirate, List.of(option))).findFirst().orElse("neither");
	}

	private String onTopOf(TileObject object, String... options)
	{
		return Arrays.stream(options).filter(option -> leftClicks.isOnTop(object, List.of(option))).findFirst().orElse("none");
	}

	private TileObject object(int id, String name, Map<Integer, String> renamed, String... options)
	{
		client.put("getObjectDefinition", answering(ObjectComposition.class, Map.of("getId", id, "getName", name, "getActions", options)));
		return (TileObject) Proxy.newProxyInstance(TileObject.class.getClassLoader(), new Class<?>[]{TileObject.class}, (proxy, asked, arguments) ->
			asked.getName().equals("getId") ? id : asked.getName().equals("isOpShown") ? (Object) true : renamed.get(arguments[0]));
	}

	private String onTopOfANexusFor(String chosen)
	{
		client.put("getObjectDefinition", answering(ObjectComposition.class, Map.of("getId", 33410, "getName", "Portal Nexus",
			"getActions", new String[]{"Teleport", "Teleport Menu", "Configuration", null, "Remove"})));
		TileObject nexus = (TileObject) Proxy.newProxyInstance(TileObject.class.getClassLoader(), new Class<?>[]{TileObject.class}, (proxy, asked, arguments) ->
		{
			switch (asked.getName())
			{
				case "getId":
					return 33410;
				case "isOpShown":
					return chosen != null || !arguments[0].equals(0);
				default:
					return arguments[0].equals(0) ? chosen : null;
			}
		});
		return Stream.of("Teleport", "Falador", "Teleport Menu").filter(option -> leftClicks.isOnTop(nexus, List.of(option))).findFirst().orElse("none");
	}

	private String onTopOf(Widget part, String... options)
	{
		return Arrays.stream(options).filter(option -> leftClicks.isOnTop(part, List.of(option))).findFirst().orElse("none");
	}

	private Widget carried(int item, String... options)
	{
		client.put("getItemDefinition", answering(ItemComposition.class, Map.of("getName", "an item", "getInventoryActions", options)));
		return answering(Widget.class, Map.of("getId", InterfaceID.Inventory.ITEMS, "getItemId", item));
	}

	/** Answers null to what it is not told to answer. */
	private static <T> T answering(Class<T> type, Map<String, Object> answers)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, asked, arguments) -> answers.get(asked.getName())));
	}
}
