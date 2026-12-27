package com.cluehelper.step;

import static org.junit.Assert.assertEquals;

import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Fact;
import com.cluehelper.player.ClueInHand;
import com.cluehelper.player.FactWatcher;
import com.cluehelper.player.Remembered;
import com.google.inject.Guice;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.stream.Collectors;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.MenuEntry;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.WidgetLoaded;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.ObjectID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

public class StepWatcherTest
{
	private static final int UNIT = 28987;
	private static final int ANOTHER_UNIT = 29000;
	private static final String PUT_IN = "You deposit your items into the STASH unit.";
	private static final String TAKEN_OUT = "You withdraw your items from the STASH unit.";

	private static final String CRYPT = "no tunnel ";
	private static final int DHAROK = ObjectID.BARROW_DHAROK_SARCOPHAGUS;
	private static final int VERAC = ObjectID.BARROW_VERAC_SARCOPHAGUS;

	private final Map<String, Integer> learned = new HashMap<>();
	private final StepWatcher watcher = Guice.createInjector(binder ->
	{
		// Each from a provider: Guice would fill the injected fields of an instance.
		binder.bind(Client.class).toProvider(() -> standingFor(Client.class, Map.of()));
		binder.bind(ClueInHand.class).toProvider(ClueInHand::new);
		binder.bind(SceneFinder.class).toProvider(SceneFinder::new);
		binder.bind(Remembered.class).toProvider(this::keepingWhatIsLearned);
		binder.bind(FactWatcher.class).toProvider(StepWatcherTest::knowingTheBakedFacts);
	}).getInstance(StepWatcher.class);

	@Test
	public void whatAStashUnitSaysIsRememberedOfTheUnitSearchedAndOfNoOther()
	{
		say(PUT_IN);
		assertEquals("nothing was searched", Map.of(), learned);

		click("Search", UNIT);
		say(PUT_IN);
		click("Search", ANOTHER_UNIT);
		say("You search the crate but find nothing.");
		assertEquals(Map.of("stash unit 28987", 1), learned);

		say(TAKEN_OUT);
		assertEquals(Map.of("stash unit 28987", 1, "stash unit 29000", 0), learned);

		click("Search", UNIT);
		click("Walk here", ANOTHER_UNIT);
		say(TAKEN_OUT);
		assertEquals(Map.of("stash unit 28987", 0, "stash unit 29000", 0), learned);
	}

	@Test
	public void whatASarcophagusSaysTellsWhichCryptHasTheTunnelUntilTheChestIsLooted()
	{
		click("Search", DHAROK);
		say("You don't find anything.");
		assertEquals("only the crypt searched is ruled out", Map.of(CRYPT + DHAROK, 1), learned);

		click("Search", VERAC);
		say("You've found a hidden tunnel, do you want to enter?");
		assertEquals("every other crypt is ruled out", Set.of(CRYPT + VERAC), cryptsNotRuledOut());

		click("Search", VERAC);
		say("You don't find anything.");
		assertEquals("the chest was looted while the plugin was off: what was known is stale", 5, cryptsNotRuledOut().size());

		WidgetLoaded reward = new WidgetLoaded();
		reward.setGroupId(InterfaceID.BARROWS_REWARD);
		watcher.onWidgetLoaded(reward);
		assertEquals(6, cryptsNotRuledOut().size());
	}

	private Set<String> cryptsNotRuledOut()
	{
		return learned.keySet().stream().filter(name -> learned.get(name) == 0).collect(Collectors.toSet());
	}

	private void click(String option, int object)
	{
		watcher.onMenuOptionClicked(new MenuOptionClicked(standingFor(MenuEntry.class, Map.of("getOption", option, "getIdentifier", object))));
	}

	private void say(String line)
	{
		watcher.onChatMessage(new ChatMessage(null, ChatMessageType.GAMEMESSAGE, "", line, "", 0));
	}

	private Remembered keepingWhatIsLearned()
	{
		return new Remembered()
		{
			@Override
			public void learn(String name, int value, Life life)
			{
				learned.put(name, value);
			}

			@Override
			public Map<String, Value> values()
			{
				return learned.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, fact -> new Value(fact.getValue(), Life.UNTIL_SEEN_AGAIN, 0)));
			}
		};
	}

	private static FactWatcher knowingTheBakedFacts()
	{
		List<Fact> baked = new BakedFile(RuneLiteAPI.GSON).load("facts", Fact.class);
		return new FactWatcher()
		{
			@Override
			public List<Fact> getFacts()
			{
				return baked;
			}
		};
	}

	private static <T> T standingFor(Class<T> type, Map<String, Object> answers)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, asked, arguments) -> answers.get(asked.getName())));
	}
}
