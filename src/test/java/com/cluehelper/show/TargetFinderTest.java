package com.cluehelper.show;

import static org.junit.Assert.assertEquals;

import com.cluehelper.ClueHelperConfig;
import com.cluehelper.guide.Guide;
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
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.VarClientIntChanged;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.config.ConfigManager;
import org.junit.Test;

/** A spell to cast while the inventory is open. */
public class TargetFinderTest
{
	private static final int INVENTORY = 3;
	private static final int MAGIC = 6;
	private static final int TAB_OF_THE_SPELLS = InterfaceID.ToplevelOsrsStretch.STONE6;
	private static final SubStep CAST = new SubStep("Falador Teleport", Target.builder().spell("Falador Teleport").option("Cast").build(), null, null);

	private final TargetFinder targetFinder = Guice.createInjector(binder ->
	{
		binder.bind(Client.class).toProvider(this::client);
		binder.bind(ClueHelperConfig.class).toProvider(() -> new ClueHelperConfig() { });
		binder.bind(ConfigManager.class).toProvider(HeldSettings::empty);
		binder.bind(ScheduledExecutorService.class).toInstance(new ScheduledThreadPoolExecutor(0));
		binder.bind(Guide.class).toProvider(SayingToCast::new);
		binder.bind(MoveClicks.class).toProvider(MoveClicks::new);
	}).getInstance(TargetFinder.class);
	private int openTab = INVENTORY;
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
			int component = asked.getName().equals("getWidget") ? (int) arguments[0] : 0;
			return component == TAB_OF_THE_SPELLS ? widget(component, "")
				: component == InterfaceID.MagicSpellbook.SPELLLAYER && !isTheSpellbookHidden ? widget(component, "", spell)
				: null;
		});
	}

	private static Widget widget(int id, String name, Widget... inside)
	{
		Map<String, Object> answers = Map.of("getId", id, "getParentId", -1, "getName", name, "getText", "", "getItemId", -1, "isHidden", false, "isSelfHidden", false,
			"getStaticChildren", inside, "getDynamicChildren", new Widget[0]);
		return (Widget) Proxy.newProxyInstance(Widget.class.getClassLoader(), new Class<?>[]{Widget.class}, (proxy, asked, arguments) ->
			answers.get(asked.getName()));
	}

	private static class SayingToCast extends Guide
	{
		@Override
		public Shown getShown()
		{
			return new Shown(new Entry(CAST, List.of(), null), null, List.of(), null, null, null, null, List.of());
		}
	}
}
