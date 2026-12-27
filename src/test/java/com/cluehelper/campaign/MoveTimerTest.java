package com.cluehelper.campaign;

import static org.junit.Assert.assertEquals;

import com.cluehelper.campaign.Measured.*;
import com.cluehelper.campaign.MoveTimer.*;
import com.cluehelper.model.*;
import com.cluehelper.player.Remembered;
import com.cluehelper.route.Route;
import com.cluehelper.travel.Course.*;
import java.util.*;
import java.util.stream.*;
import net.runelite.api.coords.WorldPoint;
import org.junit.Test;

/** A wrong measure looks like any other number, and would become the price of a move. */
public class MoveTimerTest
{
	private static final int BRACELET = 11118;
	private static final Transport TELEPORT = row("Bracelet", null, 100, 2, 4, null);
	private static final Transport GATE = row("Gate", 106, 107, 0, 2, null);
	private static final Transport RING = row("Ring", 114, 200, 1, 2, null);
	private static final Transport LADDER = row("Ladder", 204, 210, 0, 1, null);
	private static final SubStep PUSH = new SubStep("Push", null, null, null);
	private static final SubStep PULL = new SubStep("Pull", null, null, null);
	private static final Transport TOMB = row("Tomb", 304, 400, 0, 3, List.of(PUSH, PULL));

	private static final Transport CLOAK = row("Cloak", null, 500, 0, 3, null);
	private static final Route TO_THE_LADDER = new Route(
		List.of(walk(10, 16), move(16, TELEPORT), walk(100, 114, GATE), move(114, RING), walk(200, 220, LADDER)), Map.of(TELEPORT, List.of(BRACELET)),
		new Route.BankStop(1, new Bank("Bank", Area.of(tile(16)), null, false, null), tile(16), List.of(new Route.Withdrawal(BRACELET, 1, Remembered.Storage.BANK)), Map.of()), List.of());
	private static final Route PAST_THE_RING = new Route(List.of(walk(200, 220, LADDER)), Map.of(), null, List.of());
	private static final Route BY_THE_TOMB = new Route(List.of(walk(300, 304), move(304, TOMB), move(400, CLOAK), walk(500, 502)), Map.of(), null, List.of());

	private final MoveTimer timer = new MoveTimer(Area.of(tile(502)), (near, far) -> near.equals(tile(110)) && far.equals(tile(111)));
	private Moment now = Moment.builder().route(TO_THE_LADDER).build();

	@Test
	public void aPlayIsCutIntoItsPieces()
	{
		tick(10);
		tick(12);
		tick(14);
		tick(14);
		tick(16, Click.on(On.BANK));
		tick(16, Stall.BANK_PIN);
		now = now.toBuilder().bankOpen(true).build();
		tick(16);
		now = now.toBuilder().carried(Map.of(BRACELET, 1)).build();
		tick(16);
		now = now.toBuilder().bankOpen(false).carried(Map.of()).worn(Set.of(BRACELET)).build();
		tick(16, new Click(On.ITEM_TO_PUT_ON, null, BRACELET, "Bracelet"));
		tick(16, Click.on(On.THING, TELEPORT));
		tick(16);
		tick(16, Click.on(On.PICK, TELEPORT));
		tick(16, Stall.ANIMATION);
		tick(16, Stall.ANIMATION);
		tick(100, Stall.ANIMATION);
		tick(100, Stall.ANIMATION, Click.on(On.GROUND));
		tick(100, Click.on(On.GROUND));
		tick(102, Click.on(On.GROUND));
		tick(104, Click.on(On.CROSSING, GATE));
		tick(106);
		tick(106, Click.on(On.CROSSING, GATE));
		tick(107, Stall.ANIMATION);
		tick(107);
		tick(109);
		tick(111);
		tick(113);
		tick(114, Click.on(On.THING, RING));
		tick(114);
		tick(114, Stall.ANIMATION);
		tick(200);
		now = now.toBuilder().route(PAST_THE_RING).build();
		tick(202);
		tick(203);
		now = now.toBuilder().route(BY_THE_TOMB).line(PUSH).build();
		tick(300);
		tick(302);
		tick(304);
		tick(304, Click.on(On.WHOLE_THING, TOMB));
		now = now.toBuilder().line(PULL).build();
		tick(304);
		tick(304, Click.on(On.WHOLE_THING, TOMB));
		tick(400, Stall.ANIMATION);
		tick(400, Stall.ANIMATION, Click.on(On.WHOLE_THING, CLOAK));
		tick(400, Stall.ANIMATION);
		tick(500);
		tick(502);

		assertEquals(String.join("\n",
			"WALK 6 priced 6 STANDING_STILL [3]",
			"BANK_STOP 4 priced 4 BANK_PIN [1] {11118=3}",
			"PUT_ON Bracelet 2 priced 2",
			"WALK 0 priced 0 STANDING_STILL [1]",
			"OPENING Bracelet 4 priced 4",
			"MOVE Bracelet 12 priced 8 landed 4 clicked through ANIMATION [2, 3, 4, 5]",
			"WALK 6 priced 6",
			"CROSSING Gate 6 priced 4 landed 2 corrects nothing ANIMATION [2]",
			"WALK 3 priced 3",
			"DOORWAY 1 priced 3",
			"WALK 4 priced 3",
			"WHOLE_MOVE Ring 6 priced 6 landed 3 clicked through ANIMATION [2]",
			"WALK 4 priced 3",
			"CROSSING Ladder not measured: you went another way",
			"WALK 4 priced 4",
			"ACT_OF_A_MOVE Push 4",
			"ACT_OF_A_MOVE Pull 4 ANIMATION [2]",
			"WHOLE_MOVE Tomb 8 priced 6 landed 4 corrects nothing ANIMATION [4]",
			"MOVE Cloak 6 priced 6 landed 3 clicked through ANIMATION [1, 2]",
			"WALK 2 priced 2",
			"WHOLE_ROUTE 78 priced " + 2 * TO_THE_LADDER.ticks()), timer.pieces(true).stream().map(MoveTimerTest::inWords).collect(Collectors.joining("\n")));
	}

	private static String inWords(Measured piece)
	{
		String name = piece.getKind() + (piece.getWhat() == null ? "" : " " + piece.getWhat());
		return piece.getNotMeasured() != null ? name + " not measured: " + piece.getNotMeasured()
			: name + " " + piece.getHalfTicks()
				+ (piece.getPricedAt() == null ? "" : " priced " + piece.getPricedAt())
				+ (piece.getTicksToTheLanding() == null ? "" : " landed " + piece.getTicksToTheLanding())
				+ (piece.isClickedThrough() ? " clicked through" : piece.getPricedAt() != null && !piece.correctsAPrice() ? " corrects nothing" : "")
				+ piece.getStalls().entrySet().stream().map(stall -> " " + stall.getKey() + " " + stall.getValue()).collect(Collectors.joining())
				+ (piece.getTickByItem().isEmpty() ? "" : " " + piece.getTickByItem());
	}

	private void tick(int x, Click... clicks)
	{
		timer.see(now.toBuilder().tile(tile(x)).place(tile(x)).clicks(List.of(clicks)).build());
	}

	private void tick(int x, Stall stall, Click... clicks)
	{
		timer.see(now.toBuilder().tile(tile(x)).place(tile(x)).stalls(Set.of(stall)).clicks(List.of(clicks)).build());
	}

	private static WorldPoint tile(int x)
	{
		return new WorldPoint(x, 10, 0);
	}

	private static Transport row(String name, Integer start, int landing, int ticksBefore, int ticks, List<SubStep> program)
	{
		return new Transport(name, null, null, start == null ? null : Area.of(tile(start)), Area.of(tile(landing)), null, null, null, 0, ticksBefore, ticks,
			null, null, 0, program, null);
	}

	private static Stretch walk(int from, int to, Transport... crossed)
	{
		return new Stretch(IntStream.rangeClosed(from, to).mapToObj(MoveTimerTest::tile).collect(Collectors.toList()), to - from, null,
			Stream.of(crossed).map(row -> new Crossing(row, row.getStart().aTile())).collect(Collectors.toList()));
	}

	private static Stretch move(int from, Transport row)
	{
		return new Stretch(List.of(tile(from), row.getLanding().aTile()), 2 * (row.getTicksBefore() + row.getTicks()), row, List.of());
	}
}
