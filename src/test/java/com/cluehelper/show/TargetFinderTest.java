package com.cluehelper.show;

import static org.junit.Assert.assertEquals;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.Guide;
import com.cluehelper.guide.Guide.Entry;
import com.cluehelper.guide.MoveClicks;
import com.cluehelper.model.SubStep;
import com.cluehelper.model.Target;
import com.cluehelper.show.PartFinder.Part;
import com.google.inject.Guice;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import net.runelite.api.Client;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.VarClientIntChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.ConfigManager;
import org.junit.Test;

/** A spell to cast while the inventory is open, and two emotes to perform. */
public class TargetFinderTest
{
	private static final int INVENTORY = 3;
	private static final int MAGIC = 6;
	private static final int EMOTES = 12;
	private static final int CLAP = 20;
	private static final int SPIN = 14;
	private static final int TAB_OF_THE_SPELLS = InterfaceID.ToplevelOsrsStretch.STONE6;
	private static final SubStep CAST = new SubStep("Falador Teleport", Target.builder().spell("Falador Teleport").option("Cast").build(), null, null);
	private static final Guide.Shown CASTING = shown(CAST, null);
	private static final Guide.Shown TWO_EMOTES = shown(emote("Clap"), emote("Spin"));

	private final TargetFinder targetFinder = Guice.createInjector(binder ->
	{
		binder.bind(Client.class).toProvider(this::client);
		binder.bind(ClueHelperConfig.class).toProvider(() -> new ClueHelperConfig() { });
		binder.bind(ConfigManager.class).toProvider(HeldSettings::empty);
		binder.bind(ScheduledExecutorService.class).toInstance(new ScheduledThreadPoolExecutor(0));
		binder.bind(Guide.class).toProvider(() -> new Guide()
		{
			@Override
			public Shown getShown()
			{
				return shown;
			}
		});
		binder.bind(MoveClicks.class).toProvider(MoveClicks::new);
	}).getInstance(TargetFinder.class);
	private Guide.Shown shown = CASTING;
	private int openTab = INVENTORY;
	private int tick;
	private boolean isTheSpellbookHidden = true;

	@Test
	public void theSpellIsMarkedInTheFrameThatShowsItsTabAndNotAtTheNextTick()
	{
		targetFinder.onGameTick(new GameTick());
		assertEquals(List.of(TAB_OF_THE_SPELLS), marked());

		openTab = MAGIC;
		targetFinder.onVarClientIntChanged(new VarClientIntChanged(VarClientID.TOPLEVEL_PANEL));
		isTheSpellbookHidden = false;
		targetFinder.onBeforeRender(new BeforeRender());
		assertEquals(List.of(InterfaceID.MagicSpellbook.FALADOR_TELEPORT), marked());
	}

	@Test
	public void anEmoteLosesItsMarkAtTheClickAndHasItBackWhereItDidNotCount()
	{
		shown = TWO_EMOTES;
		openTab = EMOTES;
		targetFinder.onGameTick(new GameTick());
		assertEquals(List.of(CLAP, SPIN), marked());

		targetFinder.onMenuOptionClicked(new MenuOptionClicked(clickOn("Clap")));
		targetFinder.onBeforeRender(new BeforeRender());
		assertEquals(List.of(SPIN), marked());

		tick = 6;
		targetFinder.onGameTick(new GameTick());
		assertEquals("it may still count", List.of(SPIN), marked());

		tick = 7;
		targetFinder.onGameTick(new GameTick());
		assertEquals(List.of(CLAP, SPIN), marked());
	}

	private static MenuEntry clickOn(String emote)
	{
		Map<String, Object> answers = Map.of("getOption", "Perform", "getTarget", "<col=ff9040>" + emote + "</col>", "getParam1", InterfaceID.Emote.CONTENTS);
		return (MenuEntry) Proxy.newProxyInstance(MenuEntry.class.getClassLoader(), new Class<?>[]{MenuEntry.class}, (proxy, asked, arguments) ->
			answers.get(asked.getName()));
	}

	private List<Integer> marked()
	{
		return targetFinder.getParts().stream().map(Part::getWidget).map(Widget::getId).collect(Collectors.toList());
	}

	private Client client()
	{
		Widget spell = widget(InterfaceID.MagicSpellbook.FALADOR_TELEPORT, "Falador Teleport");
		return (Client) Proxy.newProxyInstance(Client.class.getClassLoader(), new Class<?>[]{Client.class}, (proxy, asked, arguments) ->
		{
			if (asked.getName().equals("getVarcIntValue"))
			{
				return openTab;
			}
			if (asked.getName().equals("getTickCount"))
			{
				return tick;
			}
			int component = asked.getName().equals("getWidget") ? (int) arguments[0] : 0;
			return component == TAB_OF_THE_SPELLS ? widget(component, "")
				: component == InterfaceID.MagicSpellbook.SPELLLAYER && !isTheSpellbookHidden ? widget(component, "", spell)
				: component == InterfaceID.Emote.CONTENTS ? widget(component, "", widget(CLAP, "Clap"), widget(SPIN, "Spin"))
				: null;
		});
	}

	private static Widget widget(int id, String name, Widget... inside)
	{
		Map<String, Object> answers = Map.of("getId", id, "getParentId", -1, "getRelativeY", 0, "getName", name, "getText", "", "getItemId", -1, "isHidden", false, "isSelfHidden", false,
			"getStaticChildren", inside, "getDynamicChildren", new Widget[0]);
		return (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class}, (proxy, asked, arguments) ->
			asked.getName().equals("hashCode") ? (Object) id
				: asked.getName().equals("equals") ? (Object) (((Widget) arguments[0]).getId() == id)
				: answers.get(asked.getName()));
	}

	private static SubStep emote(String name)
	{
		return new SubStep("Perform [" + name + "]", Target.builder().emote(name).option("Perform").build(), null, null);
	}

	private static Guide.Shown shown(SubStep now, SubStep after)
	{
		return new Guide.Shown(new Entry(now, List.of(), null), null, List.of(), null, after, null, null, List.of());
	}
}
