package com.cluehelper.show;

import static org.junit.Assert.*;

import com.cluehelper.show.PartFinder.Part;
import com.google.inject.*;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.Menu;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.MenuOpened;
import net.runelite.api.events.PostMenuSort;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.ConfigManager;
import org.junit.Test;

/** What a left click on a teleport item is taken to do once its menu was seen. */
public class MenuMarksTest
{
	private static final int SLOT = 1;
	private static final Part ITEM = new Part(answering(Widget.class, Map.of("getId", SLOT, "getIndex", 0)), 13069, null, false,
		List.of("Varrock", "Teleport"), false);

	private static final int ITEM_OP = 3;

	private final MenuEntry[] menu = {line("Drop"), null};
	private final List<String> colored = new ArrayList<>();
	private final Injector injector = Guice.createInjector(binder ->
	{
		binder.bind(ConfigManager.class).toInstance(HeldSettings.empty());
		binder.bind(Client.class).toInstance(answering(Client.class, Map.of("isMenuOpen", false, "isWidgetSelected", false, "isKeyPressed", false,
			"getMenu", answering(Menu.class, Map.of("getMenuEntries", menu)),
			"getItemDefinition", answering(ItemComposition.class, Map.of("getInventoryActions", new String[]{null, "Wear", "Teleport", null, "Drop"})))));
		binder.bind(TargetFinder.class).toProvider(() -> new TargetFinder()
		{
			@Override
			public List<Part> getParts()
			{
				return List.of(ITEM);
			}
		});
	});
	private final MenuMarks menuMarks = startedAnew();

	@Test
	public void anOptionThatOpensAListIsNoLeftClickWhereTheMenuBesideItHasThePlace()
	{
		assertFalse("the place is in the menu beside", isLeftClickWithOnTop(line("Teleport", line("Ardougne"), line("Varrock"))));
		assertTrue("the option is the place", isLeftClickWithOnTop(line("Varrock")));
		assertTrue("a list is all there is", isLeftClickWithOnTop(line("Teleport")));
		assertFalse("the option does something else", isLeftClickWithOnTop(line("Wear")));
	}

	@Test
	public void anOptionAnotherPluginRenamedIsStillTheOneToPick()
	{
		MenuEntry renamed = itemOption("Go", line("Ardougne"), line("Varrock"));
		assertFalse("the place is in the menu beside", isLeftClickWithOnTop(renamed));
		assertTrue("a list is all there is", isLeftClickWithOnTop(itemOption("Go")));

		MenuOpened opened = new MenuOpened();
		opened.setMenuEntries(new MenuEntry[]{line("Drop"), renamed});
		menuMarks.onMenuOpened(opened);
		assertEquals(List.of("Go", "Varrock"), colored);
	}

	@Test
	public void whatAHoverShowedIsKnownAfterARestart()
	{
		assertTrue(isLeftClickWithOnTop(line("Varrock")));
		assertTrue("reckoned to be none, seen to be one", startedAnew().isLeftClick(ITEM));

		assertFalse(isLeftClickWithOnTop(line("Wear")));
		assertFalse("seen to be as reckoned again", startedAnew().isLeftClick(ITEM));
	}

	private MenuMarks startedAnew()
	{
		MenuMarks started = new MenuMarks();
		injector.injectMembers(started);
		started.start();
		return started;
	}

	private boolean isLeftClickWithOnTop(MenuEntry top)
	{
		menu[1] = top;
		menuMarks.onPostMenuSort(new PostMenuSort());
		return menuMarks.isLeftClick(ITEM);
	}

	private MenuEntry itemOption(String shown, MenuEntry... beside)
	{
		return line(shown, ITEM_OP, beside);
	}

	private MenuEntry line(String option, MenuEntry... beside)
	{
		return line(option, -1, beside);
	}

	private MenuEntry line(String option, int itemOp, MenuEntry... beside)
	{
		Map<String, Object> answers = new HashMap<>(Map.of("getOption", option, "getParam0", 0, "getParam1", SLOT, "getItemId", 13069, "getItemOp", itemOp));
		if (beside.length > 0)
		{
			answers.put("getSubMenu", answering(Menu.class, Map.of("getMenuEntries", beside)));
		}
		return (MenuEntry) Proxy.newProxyInstance(MenuEntry.class.getClassLoader(), new Class<?>[]{MenuEntry.class}, (proxy, asked, arguments) ->
		{
			if (asked.getName().equals("setOption"))
			{
				colored.add(option);
			}
			return answers.get(asked.getName());
		});
	}

	/** Answers null to what it is not told to answer. */
	private static <T> T answering(Class<T> type, Map<String, Object> answers)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, asked, arguments) -> answers.get(asked.getName())));
	}
}
