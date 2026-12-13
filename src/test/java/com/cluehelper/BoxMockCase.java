package com.cluehelper;

import java.util.List;
import lombok.Builder;
import lombok.Value;
import net.runelite.api.gameval.ItemID;

/**
 * One example box as fixed text, for looking at the box's layout in the game. The names are examples
 * to judge a layout by, not facts about the game.
 *
 * <p>In a line, {@code [square brackets]} mark a name (an item, an NPC, or what to click in an item or object) and
 * {@code {curly brackets}} mark the key that picks it.
 */
@Value
@Builder
class BoxMockCase
{
	String name;
	String headline;
	String line;
	@Builder.Default
	List<Item> items = List.of();
	@Builder.Default
	List<List<Item>> missingNeeds = List.of();
	@Builder.Default
	List<Reason> reasons = List.of();
	String danger;
	@Builder.Default
	List<String> notes = List.of();
	String after;
	boolean underClueScrollLines;

	@Override
	public String toString()
	{
		return name;
	}

	enum ItemState
	{
		WANTED, TAKEN, MISSING
	}

	@Value
	static class Item
	{
		int id;
		String count;
		ItemState state;
	}

	@Value
	static class Reason
	{
		String group;
		List<String> lines;
	}

	private static final String NO_ROUTE = "No route";
	private static final String NECKLACE_TO_BURTHORPE = "Games necklace: [Burthorpe] - {1}";
	private static final String WALK_TO_DIG = "Walk to the dig spot";
	private static final String CLOSE_BANK = "Close the bank";

	static final BoxMockCase NO_BOX = builder().build();

	static final List<Item> WITHDRAW_LIST = List.of(
		wanted(ItemID.SPADE, "0/1"),
		wanted(ItemID.NECKLACE_OF_MINIGAMES_8, "0/1"),
		wanted(ItemID.NATURERUNE, "0/3"));

	private static final List<Item> WITHDRAW_LIST_PARTLY_TAKEN = List.of(
		new Item(ItemID.SPADE, "1/1", ItemState.TAKEN),
		wanted(ItemID.NECKLACE_OF_MINIGAMES_8, "0/1"),
		wanted(ItemID.NATURERUNE, "0/3"));

	static final List<Item> OUTFIT = List.of(
		wanted(ItemID.RUNE_FULL_HELM, null),
		wanted(ItemID.BLUE_DRAGONHIDE_CHAPS, null),
		wanted(ItemID.FIRE_BATTLESTAFF, null));

	private static final List<Item> DEPOSIT_LIST = List.of(
		wanted(ItemID.DRAGON_SCIMITAR, null),
		wanted(ItemID.DRAGON_PARRYINGDAGGER, null),
		wanted(ItemID.FRIS_KINGLY_HELM, null),
		wanted(ItemID.FIRE_BATTLESTAFF, null),
		wanted(ItemID.TZHAAR_CAPE_FIRE, null),
		wanted(ItemID.RUNE_PLATEBODY, null),
		wanted(ItemID.RUNE_PLATELEGS, null),
		wanted(ItemID.DRAGON_BOOTS, null),
		wanted(ItemID.HUNDRED_GAUNTLETS_LEVEL_10, null),
		wanted(ItemID.RING_OF_WEALTH, null),
		wanted(ItemID.BOOKOFSCROLLS_CHARGED, null),
		wanted(ItemID._4DOSEPRAYERRESTORE, "3"),
		wanted(ItemID.SHARK, "8"),
		wanted(ItemID.COINS, "250K"));

	private static final List<List<Item>> SPADE_AND_ROPE_OR_GRAPPLE = List.of(
		List.of(missing(ItemID.SPADE)),
		List.of(missing(ItemID.ROPE), missing(ItemID.XBOWS_GRAPPLE_TIP_BOLT_MITHRIL_ROPE)));

	static final BoxMockCase[] ALL = {
		builder().name("1 Go: a move").line(NECKLACE_TO_BURTHORPE).after(WALK_TO_DIG).build(),
		builder().name("1 Go: the walk to a dig").line(WALK_TO_DIG).after("Dig").build(),
		builder().name("2 Bank: nothing taken").line("Withdraw:").items(WITHDRAW_LIST).after(CLOSE_BANK).build(),
		builder().name("2 Bank: one taken").line("Withdraw:").items(WITHDRAW_LIST_PARTLY_TAKEN).after(CLOSE_BANK)
			.build(),
		builder().name("3 Do: with a list").line("Put on:").items(OUTFIT).after("Perform Clap").build(),
		builder().name("3 Do: no list").line("Talk to [Hans]").build(),
		builder().name("4 Longest: a move").line("Ornate jewellery box: [Fountain of Rune] - {J}").after(WALK_TO_DIG)
			.build(),
		builder().name("4 Longest: an act").line("Use [Greenman's ale(m)] on [Charlie the Tramp]").build(),
		builder().name("5 Most items").line("Deposit:").items(DEPOSIT_LIST).after(CLOSE_BANK).build(),
		builder().name("6 Nothing: the last act").line("Dig").build(),
		builder().name("6 Nothing: loading").line("Loading...").build(),
		builder().name("7 No route: the player").notes(List.of(NO_ROUTE,
			"Nothing you carry, wear or have banked gets you to this step.")).build(),
		builder().name("7 No route: the plugin").notes(List.of(
			"Clue Helper knows no way to this spot yet. That is a gap in the plugin, not in what you own.")).build(),
		builder().name("8 Something missing").line("Missing:")
			.missingNeeds(SPADE_AND_ROPE_OR_GRAPPLE)
			.reasons(List.of(new Reason("Level", List.of("[Agility] 59", "[Thieving] 50")),
				new Reason("Quest", List.of("Lost City")))).build(),
		builder().name("9 Warning: a risk").line(WALK_TO_DIG).danger("Wilderness level 34").after("Dig").build(),
		builder().name("9 Bank not seen yet").notes(List.of("Open your bank",
			"Clue Helper plans a route once it has seen what is in it.")).build(),
		builder().name("10 Combined").line("Lumbridge Teleport").after("Talk to Hans").underClueScrollLines(true)
			.build(),
	};

	static Item wanted(int id, String count)
	{
		return new Item(id, count, ItemState.WANTED);
	}

	private static Item missing(int id)
	{
		return new Item(id, null, ItemState.MISSING);
	}
}
