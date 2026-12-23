package com.cluehelper.route;

import static org.junit.Assert.assertEquals;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.data.BakedFile;
import com.cluehelper.player.PlayerState;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Before;
import org.junit.Test;

/**
 * What a death to another player takes, on the baked costs, against the game's own screen "Items Kept on Death" for the
 * same items, with the client's prices of that day.
 */
public class DeathCostsTest
{
	private static final int CLAWS = ItemID.DRAGON_CLAWS;
	private static final int ETERNAL_RING = ItemID.SLAYER_RING_ETERNAL;
	private static final int SCEPTRE = 26950;
	private static final int UNCHARGED_SCEPTRE = 26945;
	private static final int MAX_CAPE = ItemID.SKILLCAPE_MAX;
	private static final int BLOWPIPE = 12926;
	private static final int GLOVES = ItemID.HUNDRED_GAUNTLETS_LEVEL_10;
	private static final int SCROLL_BOOK = ItemID.BOOKOFSCROLLS_CHARGED;
	private static final int EMPTY_SCROLL_BOOK = 21387;
	private static final int BODY = 2503;
	private static final int SPADE = ItemID.SPADE;
	private static final int DIARY_CAPE = 19476;
	private static final int QUEST_CAPE = 13068;
	private static final int TOME = 20714;
	private static final int RING_OF_THE_ELEMENTS = 26818;
	private static final int CRYSTAL_PICKAXE = 23680;
	private static final int LOCKED_INFERNAL_MAX_CAPE = 24133;
	private static final int POTION = 12695;
	private static final int REVENANT_SCROLL = 21802;
	private static final int HELM = ItemID.INQUISITORS_HELM;
	private static final int HAUBERK = ItemID.INQUISITORS_BODY;
	private static final int PLATESKIRT = ItemID.INQUISITORS_SKIRT;
	private static final int RING_OF_SHADOWS = 28327;
	private static final int CHRONICLE = 13660;
	private static final int BOND = ItemID.OSRS_BOND;
	private static final int CLUE_BOX = ItemID.BH_CLUE_BOX;
	private static final int POUCH_NOTE = 24587;
	private static final int EMBLEM = ItemID.WILD_CAVE_ARTIFACT_500;
	private static final int QUIVER = ItemID.DIZANAS_QUIVER_CHARGED;
	private static final int LOCKED_QUIVER = ItemID.DIZANAS_QUIVER_CHARGED_TROUVER;
	private static final int THREE_LEFT = 3;
	private static final int FOUR_LEFT = 4;

	private static final Map<Integer, Integer> CLIENT_PRICES = Map.ofEntries(Map.entry(CLAWS, 30_504_065), Map.entry(UNCHARGED_SCEPTRE, 8_670_797),
		Map.entry(ItemID.SLAYER_ETERNAL_GEM, 8_582_357), Map.entry(BLOWPIPE, 7_258_394), Map.entry(BODY, 7_418), Map.entry(SPADE, 208),
		Map.entry(TOME, 1_092_270), Map.entry(RING_OF_THE_ELEMENTS, 970_803), Map.entry(26815, 970_803), Map.entry(CRYSTAL_PICKAXE, 18_787_242),
		Map.entry(POTION, 11_095), Map.entry(EMPTY_SCROLL_BOOK, 41_674), Map.entry(REVENANT_SCROLL, 600),
		Map.entry(HELM, 77_235_184), Map.entry(HAUBERK, 110_124_929), Map.entry(PLATESKIRT, 102_479_500), Map.entry(BOND, 11_681_971), Map.entry(CLUE_BOX, 183_580), Map.entry(EMBLEM, 500_000), Map.entry(POUCH_NOTE, 5_000_000));
	private static final Map<Integer, Integer> ALCHEMY_VALUES = Map.of(ETERNAL_RING, 21_180, MAX_CAPE, 59_400, DIARY_CAPE, 59_400,
		QUEST_CAPE, 59_400, LOCKED_INFERNAL_MAX_CAPE, 59_400, GLOVES, 60_000, SCROLL_BOOK, 3_000, SCEPTRE, 50_000);

	private final DeathCosts deathCosts = new DeathCosts()
	{
		@Override
		long clientPriceOf(int item)
		{
			return CLIENT_PRICES.getOrDefault(item, 0);
		}

		@Override
		long alchemyValueOf(int item)
		{
			return ALCHEMY_VALUES.getOrDefault(item, 0);
		}
	};

	@Before
	public void readTheCosts()
	{
		deathCosts.init(new BakedFile(RuneLiteAPI.GSON));
	}

	@Test
	public void aDeathTakesWhatTheGamesOwnScreenListsAsLost()
	{
		assertEquals(Set.of(BLOWPIPE, GLOVES, SCROLL_BOOK, BODY, SPADE),
			lost(THREE_LEFT, CLAWS, ETERNAL_RING, SCEPTRE, MAX_CAPE, DIARY_CAPE, BLOWPIPE, GLOVES, SCROLL_BOOK, BODY, SPADE));
		assertEquals(Set.of(SCROLL_BOOK, POTION, SPADE),
			lost(THREE_LEFT, ETERNAL_RING, TOME, RING_OF_THE_ELEMENTS, MAX_CAPE, DIARY_CAPE, QUEST_CAPE, SCROLL_BOOK, POTION, SPADE));
		assertEquals(Set.of(SCROLL_BOOK, POTION, SPADE), lost(THREE_LEFT, RING_OF_THE_ELEMENTS, MAX_CAPE, QUEST_CAPE, DIARY_CAPE, SCROLL_BOOK, POTION, SPADE));
		assertEquals("the ring goes to the gravestone", Set.of(SCROLL_BOOK, POTION, SPADE),
			lost(THREE_LEFT, CLAWS, CRYSTAL_PICKAXE, SCEPTRE, MAX_CAPE, RING_OF_THE_ELEMENTS, QUEST_CAPE, DIARY_CAPE, SCROLL_BOOK, POTION, SPADE));
		assertEquals("the gloves are left last, whatever they alch for", Set.of(GLOVES, BODY, POTION, SPADE),
			lost(THREE_LEFT, ETERNAL_RING, BLOWPIPE, MAX_CAPE, QUEST_CAPE, DIARY_CAPE, GLOVES, BODY, POTION, SPADE));
		assertEquals("beyond level 20 with Protect Item", Set.of(GLOVES, BODY, SPADE),
			lost(FOUR_LEFT, ETERNAL_RING, BLOWPIPE, LOCKED_INFERNAL_MAX_CAPE, MAX_CAPE, GLOVES, BODY, SPADE));
		assertEquals("the game deletes a chronicle", Set.of(RING_OF_SHADOWS, SCROLL_BOOK, CHRONICLE),
			lost(THREE_LEFT, HELM, HAUBERK, PLATESKIRT, MAX_CAPE, ETERNAL_RING, RING_OF_THE_ELEMENTS, RING_OF_SHADOWS, SCROLL_BOOK, CHRONICLE));
		assertEquals("the sceptre goes to the gravestone", Set.of(BODY, SPADE),
			lost(THREE_LEFT, HELM, HAUBERK, PLATESKIRT, SCEPTRE, BODY, SPADE));
	}

	@Test
	public void whatAlwaysStaysOrAlwaysGoesTakesNoPlaceOfThePiecesLeft()
	{
		assertEquals("a bond stays beside the three", Set.of(SPADE), lost(THREE_LEFT, BLOWPIPE, SCEPTRE, BODY, BOND, SPADE));
		assertEquals("an ancient emblem goes where nothing else does", Set.of(EMBLEM), lost(THREE_LEFT, BODY, EMBLEM, SPADE));
	}

	@Test
	public void aClueBoxIsNeverHeldAgainstThePlayerItSavesAClueFor()
	{
		assertEquals(Set.of(), lost(THREE_LEFT, BLOWPIPE, SCEPTRE, BODY, CLUE_BOX));
	}

	@Test
	public void whatIsLockedCostsNothingButTheRunesInAPouch()
	{
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder().pouchRunes(Map.of(POTION, 10)).build();
		Map<Integer, DeathCosts.Price> prices = deathCosts.pricesOf(Stream.of(LOCKED_INFERNAL_MAX_CAPE, ItemID.INFERNAL_CAPE,
			ItemID.DIVINE_RUNE_POUCH_TROUVER, ItemID.DIVINE_RUNE_POUCH), player);

		assertEquals(0, prices.get(LOCKED_INFERNAL_MAX_CAPE).getLost());
		assertEquals("without a lock", 500_000, prices.get(ItemID.INFERNAL_CAPE).getLost());
		assertEquals("its runes", 110_950, prices.get(ItemID.DIVINE_RUNE_POUCH_TROUVER).getLost());
		assertEquals("its runes and another pouch", 110_950 + 5_000_000, prices.get(ItemID.DIVINE_RUNE_POUCH).getLost());
	}

	@Test
	public void aScrollBookCostsEveryScrollInIt()
	{
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder()
			.varbits(varbit -> varbit == VarbitID.BOOKOFSCROLLS_REVENANTS ? 48 : 0).build();

		assertEquals(41_674 + 48 * 600, deathCosts.pricesOf(Stream.of(SCROLL_BOOK), player).get(SCROLL_BOOK).getLost());
	}

	@Test
	public void aQuiverCostsItsAmmunitionTooAndALockedOneNothingElse()
	{
		int[] varps = new int[MadeUpAccount.MORE_THAN_ANY_VARP];
		varps[VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO] = BODY;
		varps[VarPlayerID.DIZANAS_QUIVER_TEMP_AMMO_AMOUNT] = 40;
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder().varps(varps).build();

		Map<Integer, DeathCosts.Price> prices = deathCosts.pricesOf(Stream.of(QUIVER, LOCKED_QUIVER), player);

		assertEquals(500_000 + 40 * 7_418, prices.get(QUIVER).getLost());
		assertEquals(40 * 7_418, prices.get(LOCKED_QUIVER).getLost());
	}

	/** The items a death takes that cost the player something. */
	private Set<Integer> lost(int left, Integer... items)
	{
		Map<Integer, Integer> held = Stream.of(items).collect(Collectors.toMap(Function.identity(), item -> 1));
		PlayerState player = MadeUpAccount.all().get(0).playerState().toBuilder().carried(held).worn(Map.of()).pouchRunes(Map.of())
			.varbits(varbit -> 0).build();
		Map<Integer, DeathCosts.Price> prices = deathCosts.pricesOf(held.keySet().stream(), player);
		Map<Integer, Integer> lost = Risk.of(player, prices, null, left, 0).lostOf(held);
		return List.of(items).stream().filter(item -> lost.get(item) > 0 && prices.get(item).getLost() > 0).collect(Collectors.toSet());
	}
}
