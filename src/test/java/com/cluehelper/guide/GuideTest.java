package com.cluehelper.guide;

import static org.junit.Assert.assertEquals;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Area;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Step;
import com.cluehelper.model.SubStep;
import com.cluehelper.model.Transport;
import com.cluehelper.player.ClueInHand;
import com.cluehelper.player.PlayerReader;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.cluehelper.route.Route;
import com.cluehelper.route.Routes;
import com.cluehelper.travel.Course;
import com.google.inject.Guice;
import java.lang.reflect.Proxy;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import net.runelite.api.Client;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/** A dig with a bank on the way, a tick a line: what the box is to show for each player and answer. */
public class GuideTest
{
	private static final WorldPoint BY_THE_BANK = new WorldPoint(3200, 3200, 0);
	private static final WorldPoint LANDING = new WorldPoint(2900, 3500, 0);
	private static final WorldPoint LANDED = new WorldPoint(2903, 3498, 0);
	private static final WorldPoint DIG_SPOT = new WorldPoint(2950, 3500, 0);
	private static final int NECKLACE = ItemID.NECKLACE_OF_MINIGAMES_8;
	private static final int SPADE = ItemID.SPADE;
	private static final Map<Integer, Integer> NOTHING = Map.of();
	private static final Map<Integer, Integer> THE_NECKLACE = Map.of(NECKLACE, 1);
	private static final Map<Integer, Integer> BOTH = Map.of(NECKLACE, 1, SPADE, 1);

	private static final Course.Stretch WALK = new Course.Stretch(List.of(BY_THE_BANK), 1, null, List.of());
	private static final Course.Stretch TELEPORT = new Course.Stretch(List.of(BY_THE_BANK, LANDING), 1,
		new Transport("Games necklace", "Burthorpe", "1", null, Area.of(LANDING), null, null, null, 0, 0, 1, null, null, 0, null), List.of());
	private static final Routes.Answer BY_THE_BANK_FOR_BOTH = route(new Route.BankStop(1, null, BY_THE_BANK,
		List.of(withdrawal(NECKLACE), withdrawal(SPADE)), Map.of()), WALK, TELEPORT, WALK);
	private static final Routes.Answer NO_STOP_LEFT = route(null, TELEPORT, WALK);
	private static final Routes.Answer ONLY_THE_WALK = route(null, WALK);
	private static final Routes.Answer NO_CLUE = new Routes.Answer(null, Routes.NoRoute.NO_CLUE, List.of(), null, null);

	private static final Step DIG = new Step("a dig", null, Step.Kind.COORDINATE, DIG_SPOT, null, null, null, List.of(
		new SubStep("Walk to the dig spot", null, Condition.builder().place(new Condition.Place(Area.of(DIG_SPOT), null, false)).build(), null),
		new SubStep("Dig", null, null, null)));

	private final Guide guide = guide();

	@Test
	public void aCountWantedIsNeverShownAsLessThanItIsNorACountHadAsMore()
	{
		assertEquals("1.3K", Guide.Picture.inShort(1_250, RoundingMode.UP));
		assertEquals("1.2K", Guide.Picture.inShort(1_250, RoundingMode.DOWN));
		assertEquals("999", Guide.Picture.inShort(999, RoundingMode.UP));
		assertEquals("20K", Guide.Picture.inShort(20_000, RoundingMode.UP));
	}

	@Test
	public void theCursorFollowsThePlayerThroughADigAndBackWhenTheyWalkOff()
	{
		assertShown("the bank is ahead", "Withdraw: N 0/1, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, closed(BY_THE_BANK, NOTHING), BY_THE_BANK_FOR_BOTH);
		assertShown("the bank is open", "Withdraw: N 0/1, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, open(NOTHING), BY_THE_BANK_FOR_BOTH);
		assertShown("one is taken, the route lags", "Withdraw: N 1/1 taken, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, open(THE_NECKLACE), BY_THE_BANK_FOR_BOTH);
		assertShown("all is taken, the route has no stop", "Withdraw: N 1/1 taken, S 1/1 taken | then: Games necklace: [Burthorpe] - {1}", DIG, open(BOTH), NO_STOP_LEFT);
		assertShown("the spade is put back", "Withdraw: N 1/1 taken, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, open(THE_NECKLACE), BY_THE_BANK_FOR_BOTH);
		assertShown("closed before the spade came", "Withdraw: N 1/1 taken, S 0/1 | then: Games necklace: [Burthorpe] - {1}", DIG, closed(BY_THE_BANK, THE_NECKLACE), BY_THE_BANK_FOR_BOTH);
		assertShown("the spade came, the route lags", "Games necklace: [Burthorpe] - {1} | then: Walk to the dig spot", DIG, closed(BY_THE_BANK, BOTH), BY_THE_BANK_FOR_BOTH);
		assertShown("landed, the route lags", "Walk to the dig spot | then: Dig", DIG, closed(LANDED, BOTH), BY_THE_BANK_FOR_BOTH);
		assertShown("walking", "Walk to the dig spot | then: Dig", DIG, closed(LANDED, BOTH), ONLY_THE_WALK);
		assertShown("at the spot", "Dig", DIG, closed(DIG_SPOT, BOTH), ONLY_THE_WALK);
		assertShown("walked off", "Walk to the dig spot | then: Dig", DIG, closed(LANDED, BOTH), ONLY_THE_WALK);
		assertShown("the step is gone", "nothing", null, closed(DIG_SPOT, BOTH), NO_CLUE);
	}

	private void assertShown(String tick, String expected, Step step, PlayerState player, Routes.Answer answer)
	{
		assertEquals(tick, expected, GuideInWords.of(guide.shownFor(step, player, answer), item -> item == SPADE ? "S" : "N", Condition::toString));
	}

	private static PlayerState closed(WorldPoint tile, Map<Integer, Integer> carried)
	{
		return MadeUpAccount.named("new").playerStateAt(tile).toBuilder().carried(carried).worn(Map.of()).seenNow(Set.of()).build();
	}

	private static PlayerState open(Map<Integer, Integer> carried)
	{
		return closed(BY_THE_BANK, carried).toBuilder().seenNow(Set.of(PlayerReader.BANK_OPEN)).build();
	}

	private static Route.Withdrawal withdrawal(int item)
	{
		return new Route.Withdrawal(item, 1, Remembered.Storage.BANK);
	}

	private static Routes.Answer route(Route.BankStop stop, Course.Stretch... stretches)
	{
		return new Routes.Answer(new Route(List.of(stretches), Map.of(), stop, List.of()), null, List.of(), null, null);
	}

	/** Wired as in the client, with the words the plugin ships and an executor that runs at once. */
	private static Guide guide()
	{
		Guide guide = Guice.createInjector(binder ->
		{
			binder.bind(Client.class).toProvider(() -> standInFor(Client.class));
			binder.bind(ScheduledExecutorService.class).toProvider(() -> standInFor(ScheduledExecutorService.class));
			binder.bind(BakedFile.class).toProvider(() -> new BakedFile(RuneLiteAPI.GSON));
			binder.bind(PlayerReader.class).toProvider(PlayerReader::new);
			binder.bind(ClueInHand.class).toProvider(ClueInHand::new);
			binder.bind(Routes.class).toProvider(OutsideTheWilderness::new);
		}).getInstance(Guide.class);
		guide.start();
		return guide;
	}

	private static class OutsideTheWilderness extends Routes
	{
		@Override
		public int wildernessLevelOf(Route route)
		{
			return 0;
		}
	}

	/** Runs a task it is given, and is asked nothing else. */
	private static <T> T standInFor(Class<T> type)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, asked, arguments) ->
		{
			((Runnable) arguments[0]).run();
			return null;
		}));
	}
}
