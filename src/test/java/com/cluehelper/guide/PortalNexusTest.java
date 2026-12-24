package com.cluehelper.guide;

import static org.junit.Assert.assertEquals;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Condition;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import net.runelite.api.gameval.VarbitID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

/** The keys the baked places get in a full nexus as it was read in the game, an empty slot put in. */
public class PortalNexusTest
{
	private static final List<Integer> PLACES = List.of(29, 16, 15, 19, 27, 0, 31, 1, 7, 9, 18, 14, 17, 2, 3, 4, 5, 6, 8, 11,
		20, 22, 23, 24, 25, 26, 28, 30, 10, 12, 21, 41, 39, 33, 32, 35, 36, 40, 37, 38, 13, 34);
	private static final Map<Integer, Integer> EVERY_REWARD = Map.of(VarbitID.VARROCK_MEDIUM_REWARD, 1,
		VarbitID.KANDARIN_HARD_REWARD, 1, VarbitID.ARDOUGNE_HARD_REWARD, 1);

	private final Map<String, Transport> rowByPlace = new BakedFile(RuneLiteAPI.GSON).load("transports", Transport.class).stream()
		.filter(row -> row.getName().equals(PortalNexus.NAME))
		.collect(Collectors.toMap(Transport::getDestination, row -> row, (one, other) -> one));

	@Test
	public void aKeyFollowsThePlayersOrderAndTheSecondLinesTheyUnlocked()
	{
		assertEquals("as clicked in the game", List.of("A", "I", "N"), keys(EVERY_REWARD, "Kharyrll", "Ardougne", "Arceuus Library"));
		assertEquals("first and second lines", List.of("1", "7", "8", "G", "H", "J", "K"),
			keys(EVERY_REWARD, "Barrows", "Varrock", "Grand Exchange", "Camelot", "Seers' Village", "Watchtower", "Yanille"));
		assertEquals("no key is left", "null", keys(EVERY_REWARD, "Fishing Guild").get(0));
		assertEquals("no reward claimed", List.of("9", "G", "K"), keys(Map.of(), "Kharyrll", "Ardougne", "Arceuus Library"));
	}

	private List<String> keys(Map<Integer, Integer> rewards, String... places)
	{
		PlayerState player = ownerOfTheNexus(rewards);
		return List.of(places).stream().map(place -> String.valueOf(PortalNexus.keyOf(rowByPlace.get(place), player))).collect(Collectors.toList());
	}

	private PlayerState ownerOfTheNexus(Map<Integer, Integer> rewards)
	{
		List<Condition> slots = rowByPlace.get("Barrows").getNeeds().getAll().stream()
			.map(Condition::getAny).filter(Objects::nonNull).findFirst().orElseThrow();
		Map<Integer, Integer> varbits = new HashMap<>(rewards);
		for (int slot = 0; slot < PLACES.size(); slot++)
		{
			varbits.put(slots.get(slot).getVar().getId(), PLACES.get(slot));
		}
		return MadeUpAccount.named("new").playerState().toBuilder().varbits(id -> varbits.getOrDefault(id, 0)).build();
	}
}
