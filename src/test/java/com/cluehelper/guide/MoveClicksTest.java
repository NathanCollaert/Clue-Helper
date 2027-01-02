package com.cluehelper.guide;

import static org.junit.Assert.*;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.model.Area;
import com.cluehelper.model.SubStep;
import com.cluehelper.model.Target;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
import com.cluehelper.route.Routes;
import com.cluehelper.travel.Course;
import com.google.inject.Guice;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.MenuEntry;
import net.runelite.api.Player;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.AnimationChanged;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.widgets.Widget;
import org.junit.Test;

/** A necklace whose list is opened by "Rub" and whose pick takes three ticks: which ways of using it close it. */
public class MoveClicksTest
{
	private static final WorldPoint HERE = new WorldPoint(3200, 3200, 0);
	private static final WorldPoint LANDING = new WorldPoint(2900, 3500, 0);
	private static final int NECKLACE = ItemID.NECKLACE_OF_MINIGAMES_8;
	private static final Transport TELEPORT = new Transport("Games necklace", "Burthorpe", "1", null, Area.of(LANDING), null, null, null, 0, 1, 3,
		null, null, 0, null, Target.builder().items(List.of(NECKLACE)).option("Rub").choice("Burthorpe").build());
	private static final int CAPE = ItemID.SKILLCAPE_MAX;
	private static final SubStep CHANGE = new SubStep("Max cape: [Standard spellbook]",
		Target.builder().items(List.of(CAPE)).option("Spellbook").choice("Standard").build(), null, null);
	private static final SubStep ITS_OWN = new SubStep("Games necklace: [Burthorpe]", TELEPORT.getTarget(), null, null);
	private static final Transport AFTER_A_CHANGE = new Transport("Max cape: Standard spellbook, then Games necklace", "Burthorpe", "1", null,
		Area.of(LANDING), null, null, null, 0, 3, 3, null, null, 0, List.of(CHANGE, ITS_OWN), TELEPORT.getTarget());
	private static final int ZIP_LINE = 57667;
	private static final Player PLAYER = answering(Player.class, Map.of("getAnimation", 714));

	private final List<Transport> refused = new ArrayList<>();
	private final Guide guide = new Guide()
	{
		@Override
		public Shown getShown()
		{
			return shown;
		}
	};
	private final MoveClicks moveClicks = started();
	private Guide.Shown shown = showing(null, TELEPORT);
	private int tick;
	private int heldFor;
	private boolean isCarried;
	private WorldPoint tile = HERE;

	@Test
	public void aPickThatTheGameAnswersWithAMessageAndThatTakesThePlayerNowhereIsRefused()
	{
		pickInTheList();
		say(ChatMessageType.GAMEMESSAGE);
		passTicks(6);
		assertEquals("its time is not over", List.of(), refused);
		passTicks(1);
		assertEquals(List.of(TELEPORT), refused);
	}

	@Test
	public void aPickThatTakesThePlayerAwayIsNotRefusedThoughTheGameSaysSomething()
	{
		pickInTheList();
		say(ChatMessageType.GAMEMESSAGE);
		passTicks(3);
		tile = LANDING;
		passTicks(10);
		assertEquals(List.of(), refused);
	}

	@Test
	public void aListThatIsOpenedAndClosedIsNotRefused()
	{
		click("Rub", NECKLACE);
		assertEquals("the route is held for the list, the pick, and three ticks", 7, heldFor);
		say(ChatMessageType.GAMEMESSAGE);
		passTicks(20);
		assertEquals(List.of(), refused);
	}

	@Test
	public void aPickIsNotRefusedWithoutAMessageOfItsOwnOrWhenThePlayerGoesOnWithSomethingElse()
	{
		pickInTheList();
		say(ChatMessageType.SPAM);
		passTicks(2);
		say(ChatMessageType.GAMEMESSAGE);
		passTicks(10);

		pickInTheList();
		say(ChatMessageType.GAMEMESSAGE);
		click("Walk here", -1);
		passTicks(10);
		assertEquals(List.of(), refused);
	}

	@Test
	public void aTeleportIsUnderWayOverAClickElsewhereUntilItTakesThePlayerOrItsTimeIsOver()
	{
		pickInTheList();
		click("Inventory", -1);
		passTicks(6);
		assertTrue(moveClicks.isUnderWay(TELEPORT));
		passTicks(1);
		assertFalse("its time is over", moveClicks.isUnderWay(TELEPORT));

		pickInTheList();
		tile = LANDING;
		passTicks(1);
		assertFalse("it took the player", moveClicks.isUnderWay(TELEPORT));
	}

	@Test
	public void aLineOfTheListClickedWhereTheMenuOnlySaysContinueIsThePick()
	{
		click("Rub", NECKLACE);
		Widget line = answering(Widget.class, Map.of("getText", "<col=735a28>1</col>: Burthorpe"));
		moveClicks.onMenuOptionClicked(new MenuOptionClicked(answering(MenuEntry.class,
			Map.of("getOption", "Continue", "getItemId", -1, "getItemOp", -1, "getIdentifier", 0, "getParam1", 0, "getWidget", line))));
		assertTrue(moveClicks.isUnderWay(TELEPORT));
	}

	@Test
	public void aPickMadeWithAKeyIsSeenByTheAnimationUnlessSomethingElseWasClickedFirst()
	{
		click("Rub", NECKLACE);
		click("Walk here", -1);
		animate();
		assertFalse("the list was left", moveClicks.isUnderWay(TELEPORT));

		click("Rub", NECKLACE);
		animate();
		assertTrue(moveClicks.isUnderWay(TELEPORT));
	}

	@Test
	public void aChangeBeforeATeleportIsUnderWayFromItsPickWhileItIsShownAndWhatItSaysIsNoRefusal()
	{
		shown = showing(CHANGE, AFTER_A_CHANGE);
		click("Spellbook", CAPE);
		click("Standard", -1);
		say(ChatMessageType.GAMEMESSAGE);
		passTicks(6);
		assertTrue("the change plays", moveClicks.isUnderWay(AFTER_A_CHANGE));
		passTicks(1);
		assertFalse("its time is over", moveClicks.isUnderWay(AFTER_A_CHANGE));
		assertEquals(List.of(), refused);

		click("Spellbook", CAPE);
		animate();
		assertTrue("picked with a key", moveClicks.isUnderWay(AFTER_A_CHANGE));
		shown = showing(ITS_OWN, AFTER_A_CHANGE);
		assertFalse("the teleport's own act is to click", moveClicks.isUnderWay(AFTER_A_CHANGE));
	}

	@Test
	public void aClickedShortcutCarriesThePlayerBetweenItsEndsOnEitherFloorUntilTheyLand()
	{
		WorldPoint top = new WorldPoint(3200, 3200, 1);
		WorldPoint onTheWay = new WorldPoint(3200, 3205, 1);
		WorldPoint bottom = new WorldPoint(3200, 3215, 0);
		shown = showingAZipLine(top, bottom);

		clickTheZipLine();
		click("Walk here", -1);
		tile = onTheWay;
		passTicks(1);
		assertNull("walked off before setting out", guide.carriedOver);

		tile = new WorldPoint(3200, 3202, 1);
		clickTheZipLine();
		passTicks(1);
		assertNull("between its ends, but not from where it is taken", guide.carriedOver);

		tile = top;
		clickTheZipLine();
		moveClicks.onMenuOptionClicked(new MenuOptionClicked(answering(MenuEntry.class, Map.of("getOption", "Inventory",
			"getItemId", -1, "getItemOp", -1, "getIdentifier", 0, "getParam1", 0, "getWidget", answering(Widget.class, Map.of())))));
		passTicks(1);
		assertNull("not on the way yet", guide.carriedOver);

		tile = onTheWay;
		passTicks(1);
		click("Walk here", -1);
		passTicks(1);
		assertNotNull("a tab clicked before and a click on the way change nothing", guide.carriedOver);
		assertTrue("no route is asked for from here", isCarried);

		tile = bottom;
		passTicks(1);
		assertNull("landed", guide.carriedOver);

		shown = showingAZipLine(top, new WorldPoint(3200, 9600, 1));
		tile = top;
		clickTheZipLine();
		tile = onTheWay;
		passTicks(1);
		assertNull("ends as far apart as the stairs of a mine are a jump", guide.carriedOver);
	}

	private static Guide.Shown showingAZipLine(WorldPoint top, WorldPoint bottom)
	{
		Transport zipLine = new Transport("Teeth-grip Zip line", null, "1", Area.of(top), Area.of(bottom), null, null, null, 0, 0, 10,
			null, null, 0, null, Target.builder().objects(List.of(ZIP_LINE)).option("Teeth-grip").build());
		return new Guide.Shown(null, null, List.of(), null, null, new Course.Crossing(zipLine, top), TELEPORT, List.of());
	}

	private void clickTheZipLine()
	{
		moveClicks.onMenuOptionClicked(new MenuOptionClicked(answering(MenuEntry.class,
			Map.of("getOption", "Teeth-grip", "getItemId", -1, "getItemOp", -1, "getIdentifier", ZIP_LINE, "getParam1", 0))));
	}

	private static Guide.Shown showing(SubStep now, Transport move)
	{
		return new Guide.Shown(now == null ? null : new Guide.Entry(now, List.of(), null), null, List.of(), null, null, null, move, List.of());
	}

	private void animate()
	{
		AnimationChanged change = new AnimationChanged();
		change.setActor(PLAYER);
		moveClicks.onAnimationChanged(change);
	}

	private void pickInTheList()
	{
		click("Rub", NECKLACE);
		click("<col=735a28>1</col>: Burthorpe", -1);
	}

	private void click(String option, int item)
	{
		moveClicks.onMenuOptionClicked(new MenuOptionClicked(answering(MenuEntry.class,
			Map.of("getOption", option, "getItemId", item, "getItemOp", -1, "getIdentifier", 0, "getParam1", 0))));
	}

	private void say(ChatMessageType type)
	{
		moveClicks.onChatMessage(new ChatMessage(null, type, "", "A message", "", 0));
	}

	private void passTicks(int count)
	{
		for (int passed = 0; passed < count; passed++)
		{
			tick++;
			moveClicks.onGameTick(new GameTick());
		}
	}

	private MoveClicks started()
	{
		return Guice.createInjector(binder ->
		{
			binder.bind(Client.class).toProvider(() -> client());
			binder.bind(Guide.class).toProvider(() -> guide);
			binder.bind(PlayerReader.class).toProvider(() -> new PlayerReader()
			{
				@Override
				public Optional<PlayerState> state()
				{
					return Optional.of(MadeUpAccount.named("new").playerStateAt(tile));
				}
			});
			binder.bind(Routes.class).toProvider(() -> new Routes()
			{
				@Override
				public void hold(Transport move, int ticks)
				{
					isCarried |= move == null;
					heldFor = ticks;
				}

				@Override
				public void refuse(Transport row)
				{
					refused.add(row);
				}
			});
		}).getInstance(MoveClicks.class);
	}

	private Client client()
	{
		return (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class},
			(proxy, asked, arguments) -> asked.getName().equals("getLocalPlayer") ? PLAYER : tick);
	}

	/** Answers null to what it is not told to answer. */
	private static <T> T answering(Class<T> type, Map<String, Object> answers)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, asked, arguments) -> answers.get(asked.getName())));
	}
}
