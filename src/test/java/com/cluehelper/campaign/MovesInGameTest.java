package com.cluehelper.campaign;

import static org.junit.Assert.*;

import com.cluehelper.HiddenField;
import com.cluehelper.campaign.MoveTimer.*;
import com.cluehelper.guide.*;
import com.cluehelper.model.*;
import com.cluehelper.route.Routes;
import com.cluehelper.show.TargetFinder;
import com.cluehelper.travel.Walks;
import com.google.inject.*;
import java.lang.reflect.Proxy;
import java.util.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.eventbus.EventBus;
import org.junit.Test;

/** It asks the plugin by a method's name what a click was on, which no compiler checks. */
public class MovesInGameTest
{
	private static final int CAPE = ItemID.SKILLCAPE_CRAFTING;
	private static final Transport TELEPORT = new Transport("Crafting cape", null, null, null, Area.of(new WorldPoint(2931, 3286, 0)), null, null, null, 0,
		0, 4, null, null, 0, null, Target.builder().items(List.of(CAPE)).option("Teleport").build());

	@Test
	public void aClickOnTheMoveIsKept()
	{
		MovesInGame moves = new MovesInGame();
		HiddenField.set(moves, "eventBus", new EventBus());
		moves.start(plugin());
		HiddenField.set(moves, "timer", new MoveTimer(null, (near, far) -> false));

		moves.onMenuOptionClicked(new MenuOptionClicked(answering(MenuEntry.class, Map.of("getOption", "Teleport", "getItemId", CAPE,
			"getItemOp", -1, "getIdentifier", 0, "getParam1", 0, "getType", MenuAction.CC_OP))));

		assertEquals(List.of(Click.on(On.WHOLE_THING, TELEPORT)), HiddenField.get(moves, "clicks"));
	}

	private static Injector plugin()
	{
		return Guice.createInjector(binder ->
		{
			binder.bind(MoveClicks.class).toProvider(MoveClicks::new);
			binder.bind(Guide.class).toProvider(() -> new Guide()
			{
				@Override
				public Shown getShown()
				{
					return new Shown(null, null, List.of(), null, null, null, TELEPORT, List.of());
				}
			});
			binder.bind(Routes.class).toProvider(Routes::new);
			binder.bind(TargetFinder.class).toProvider(TargetFinder::new);
			binder.bind(Recorder.class).toProvider(Recorder::new);
			binder.bind(Walks.class).toProvider(Walks::new);
		});
	}

	/** Answers null to what it is not told to answer. */
	private static <T> T answering(Class<T> type, Map<String, Object> answers)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, asked, arguments) -> answers.get(asked.getName())));
	}
}
