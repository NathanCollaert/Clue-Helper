package com.cluehelper.travel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.cluehelper.ClueHelperConfig.SpellbookChanges;
import com.cluehelper.MadeUpAccount;
import com.cluehelper.TheJudge;
import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.Area;
import com.cluehelper.model.Bank;
import com.cluehelper.model.Fact;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.cluehelper.player.Remembered;
import com.google.gson.Gson;
import com.google.inject.Guice;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import net.runelite.api.Quest;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

public class UsableTransportsTest
{
	/** Every difference with the judge that has been read and explained, in the tools repository. */
	private static final Path READ_DIFFERENCES = Path.of("..", "Clue-Helper-Tools", "hand", "judge-differences-transports.tsv");
	private static final Path FOUND_DIFFERENCES = Path.of("build", "judge-differences-transports.tsv");
	private static final String EVERY_ACCOUNT = "-";
	private static final String MINIGAME_TELEPORT = " minigame teleport";
	private static final String ON_THE_ANCIENT_SPELLBOOK = "maxed, on the Ancient spellbook";
	private static final String ON_THE_LUNAR_SPELLBOOK = "maxed, on the Lunar spellbook";
	private static final String ON_THE_ARCEUUS_SPELLBOOK = "maxed, on the Arceuus spellbook";
	private static final String WITH_A_HOUSE = "maxed, with a house";
	private static final WorldPoint INSIDE_THE_HOUSE = new WorldPoint(1858, 7051, 0);
	private static final String OCCULT_ALTAR = "house occult altar";
	private static final String MAX_CAPE = "house max cape";
	private static final int WALK_NEVER_MEASURED = 5;

	@Test
	public void differsFromTheJudgeOnlyWhereThatHasBeenRead() throws Exception
	{
		Optional<TheJudge> onThisPc = TheJudge.onThisPc();
		assumeTrue("Skipped: the judge is not at " + TheJudge.JAR.toAbsolutePath(), onThisPc.isPresent());
		TheJudge judge = onThisPc.get();
		Transports transports = loadedTransports();
		List<TheJudge.Teleport> everyTeleportOfTheJudge = judge.everyTeleport();
		List<Transport> everyTeleportOfV2 = new BakedFile(RuneLiteAPI.GSON).load("transports", Transport.class).stream()
			.filter(transport -> transport.getStart() == null)
			.collect(Collectors.toList());

		Set<String> found = new TreeSet<>();
		for (MadeUpAccount account : MadeUpAccount.all())
		{
			// The judge's yes leaves the spellbook out, so v2's is taken on any book.
			List<Transport> usableToV2 = transports.usable(account.playerState(), SpellbookChanges.OFF).stream()
				.map(Transports.Usable::getTransport)
				.filter(transport -> transport.getStart() == null)
				.collect(Collectors.toList());
			List<TheJudge.Teleport> usableToTheJudge = judge.usableTeleports(account);

			for (Transport ofV2 : everyTeleportOfV2)
			{
				boolean theJudgeHasIt = everyTeleportOfTheJudge.stream().anyMatch(ofTheJudge -> isTheSame(ofV2, ofTheJudge));
				// Rows of one name and landing are ways to the same teleport, as an amulet of glory and the eternal one: one yes
				// is a yes. Two spellbooks have a spell of one name that lands elsewhere, as the Ape Atoll Teleport.
				boolean v2SaysYes = usableToV2.stream()
					.anyMatch(usable -> nameOf(usable).equals(nameOf(ofV2)) && usable.getLanding().equals(ofV2.getLanding()));
				boolean theJudgeSaysYes = usableToTheJudge.stream().anyMatch(ofTheJudge -> isTheSame(ofV2, ofTheJudge));
				if (!theJudgeHasIt)
				{
					found.add(line(EVERY_ACCOUNT, nameOf(ofV2), "only in v2's catalog"));
				}
				else if (v2SaysYes != theJudgeSaysYes)
				{
					found.add(line(account.getName(), nameOf(ofV2), v2SaysYes ? "v2 yes, the judge no" : "v2 no, the judge yes"));
				}
			}
			for (TheJudge.Teleport ofTheJudge : everyTeleportOfTheJudge)
			{
				if (everyTeleportOfV2.stream().noneMatch(ofV2 -> isTheSame(ofV2, ofTheJudge)))
				{
					found.add(line(EVERY_ACCOUNT, ofTheJudge.getName(), "only in the judge's catalog"));
				}
			}
		}
		Files.createDirectories(FOUND_DIFFERENCES.getParent());
		Files.write(FOUND_DIFFERENCES, found);

		Set<String> notRead = new TreeSet<>(found);
		notRead.removeAll(readDifferences());
		assertEquals("Differences with the judge that are not in " + READ_DIFFERENCES + "; every one found is in "
			+ FOUND_DIFFERENCES.toAbsolutePath(), "", String.join("\n", notRead));
	}

	@Test
	public void whereverThePlayerStandsATeleportIsUsableUpToItsOwnWildernessLevelAndACarriedStaffIsToPutOn() throws InterruptedException
	{
		Transports transports = loadedTransports();
		MadeUpAccount mid = MadeUpAccount.named("mid");
		PlayerState atLevel39 = mid.playerStateAt(new WorldPoint(3200, 3830, 0));

		Map<String, Integer> deepestLevelByName = transports.usable(atLevel39, SpellbookChanges.OFF).stream()
			.filter(usable -> usable.getTransport().getStart() == null)
			.collect(Collectors.toMap(usable -> usable.getTransport().getName(), Transports.Usable::getWildernessAtMost, Math::max));
		assertEquals("the same at level 1 as at level 39", transports.usable(atLevel39, SpellbookChanges.OFF),
			transports.usable(mid.playerStateAt(new WorldPoint(3200, 3525, 0)), SpellbookChanges.OFF));
		assertEquals("the ring of dueling works from level 20", Integer.valueOf(20), deepestLevelByName.get("Ring of dueling"));
		assertEquals("nothing the account has works at level 39", List.of(),
			deepestLevelByName.values().stream().filter(level -> level > 30).collect(Collectors.toList()));

		Map<Transport, List<Integer>> toPutOn = transports.toPutOn(atLevel39);
		List<Transport> rings = toPutOn.keySet().stream().filter(row -> row.getName().equals("Fairy ring")).collect(Collectors.toList());
		assertEquals("every fairy ring asks the staff the account carries", false, rings.isEmpty());
		assertEquals(List.of(ItemID.DRAMEN_STAFF), toPutOn.get(rings.get(0)));
	}

	@Test
	public void noBankLiesInTheWilderness() throws InterruptedException
	{
		Evaluator evaluator = new Evaluator();
		List<String> inside = loadedTransports().openBanks(MadeUpAccount.named("maxed").playerState()).stream()
			.filter(bank -> bank.getTiles().getRectangles().stream().flatMap(Area.Rectangle::tiles).anyMatch(tile -> evaluator.wildernessLevelOf(tile) > 0))
			.map(Bank::getName)
			.collect(Collectors.toList());

		assertEquals("a route stops at one as a player who stands outside", List.of(), inside);
	}

	@Test
	public void onEachSpellbookTheSpellsSaidToBeOfThePlayersAreThatSpellbooksOnly() throws InterruptedException
	{
		Transports transports = loadedTransports();
		Map<String, Transport.Spellbook> spellbookByAccount = Map.of("maxed", Transport.Spellbook.STANDARD,
			ON_THE_ANCIENT_SPELLBOOK, Transport.Spellbook.ANCIENT, ON_THE_LUNAR_SPELLBOOK, Transport.Spellbook.LUNAR,
			ON_THE_ARCEUUS_SPELLBOOK, Transport.Spellbook.ARCEUUS);

		spellbookByAccount.forEach((account, spellbook) ->
		{
			List<Transports.Usable> spells = transports.usable(MadeUpAccount.named(account).playerState(), SpellbookChanges.OFF).stream()
				.filter(usable -> usable.getTransport().getSpellbook() != null)
				.collect(Collectors.toList());
			Set<Transport.Spellbook> saidToBeOfThePlayers = spellbooksOf(spells, true);
			Set<Transport.Spellbook> saidToBeOfAnother = spellbooksOf(spells, false);

			assertEquals(account, Set.of(spellbook), saidToBeOfThePlayers);
			assertEquals(account + " has the runes of a spell of another spellbook", false, saidToBeOfAnother.isEmpty());
			assertEquals(account, false, saidToBeOfAnother.contains(spellbook));
		});
	}

	private static Set<Transport.Spellbook> spellbooksOf(List<Transports.Usable> spells, boolean ofThePlayers)
	{
		return spells.stream()
			.filter(spell -> spell.isOnPlayersSpellbook() == ofThePlayers)
			.map(spell -> spell.getTransport().getSpellbook())
			.collect(Collectors.toSet());
	}

	@Test
	public void aSpellAfterASpellbookChangeIsUsableOnlyWhereTheChangeIsOpenAllowedAndNeeded() throws InterruptedException
	{
		Transports transports = loadedTransports();
		PlayerState onLunar = MadeUpAccount.named(ON_THE_LUNAR_SPELLBOOK).playerState();
		PlayerState withAMagicCape = MadeUpAccount.named(ON_THE_ANCIENT_SPELLBOOK).playerState();
		Set<Integer> withoutDreamMentor = new HashSet<>(onLunar.getFinishedQuests());
		withoutDreamMentor.remove(Quest.DREAM_MENTOR.getId());
		PlayerState fiveCapeChangesUsed = withAMagicCape.toBuilder()
			.varbits(id -> id == VarbitID.SB_SWAP_CHECK ? 5 : id == VarbitID.SPELLBOOK ? 1 : 0)
			.build();
		Map<Integer, Integer> aetherForCosmic = new HashMap<>(onLunar.getCarried());
		aetherForCosmic.put(ItemID.AETHERRUNE, aetherForCosmic.remove(ItemID.COSMICRUNE));
		String swapThenVarrock = "Spellbook Swap: Standard spellbook, then Varrock Teleport";
		String capeThenVarrock = "Magic cape: Standard spellbook, then Varrock Teleport";

		assertEquals("the Swap's runes and Dream Mentor", true, isUsable(transports, onLunar, SpellbookChanges.ALL, swapThenVarrock));
		assertEquals("an aether rune is a cosmic rune", true,
			isUsable(transports, onLunar.toBuilder().carried(aetherForCosmic).build(), SpellbookChanges.ALL, swapThenVarrock));
		assertEquals("the Swap is allowed alone", true, isUsable(transports, onLunar, SpellbookChanges.SPELLBOOK_SWAP, swapThenVarrock));
		assertEquals("the setting is off", false, isUsable(transports, onLunar, SpellbookChanges.OFF, swapThenVarrock));
		assertEquals("without Dream Mentor", false,
			isUsable(transports, onLunar.toBuilder().finishedQuests(withoutDreamMentor).build(), SpellbookChanges.ALL, swapThenVarrock));
		assertEquals("the Swap is cast from the Lunar spellbook", false, isUsable(transports, withAMagicCape, SpellbookChanges.ALL, swapThenVarrock));

		assertEquals("a Magic cape carried", true, isUsable(transports, withAMagicCape, SpellbookChanges.ALL, capeThenVarrock));
		assertEquals("only the Swap is allowed", false, isUsable(transports, withAMagicCape, SpellbookChanges.SPELLBOOK_SWAP, capeThenVarrock));
		assertEquals("five cape changes used today", false, isUsable(transports, fiveCapeChangesUsed, SpellbookChanges.ALL, capeThenVarrock));
		assertEquals("no cape carried", false, isUsable(transports, onLunar, SpellbookChanges.ALL, capeThenVarrock));
		assertEquals("on the spell's own spellbook nothing is changed", false,
			isUsable(transports, withAMagicCape, SpellbookChanges.ALL, "Magic cape: Ancient spellbook, then Paddewwa Teleport"));
		assertEquals("the plain spell is there instead", true, isUsable(transports, withAMagicCape, SpellbookChanges.ALL, "Paddewwa Teleport"));
	}

	@Test
	public void aSpellAfterAChangeAtAPlaceIsARideOpenOnlyOnAllAndOnlyForAnotherSpellbookThanThePlayers() throws InterruptedException
	{
		Transports transports = loadedTransports();
		PlayerState onArceuus = MadeUpAccount.named(ON_THE_ARCEUUS_SPELLBOOK).playerState();
		PlayerState onLunar = MadeUpAccount.named(ON_THE_LUNAR_SPELLBOOK).playerState();

		Set<String> openedOnArceuus = ridesTheSettingOpens(transports, onArceuus, SpellbookChanges.ALL);
		Set<String> openedOnLunar = ridesTheSettingOpens(transports, onLunar, SpellbookChanges.ALL);

		assertEquals("Spellbook Swap opens no ride", Set.of(), ridesTheSettingOpens(transports, onLunar, SpellbookChanges.SPELLBOOK_SWAP));
		assertEquals("Tyss gives back the standard spellbook", true, openedOnArceuus.contains("Tyss (Spellbook): Standard spellbook, then Varrock Teleport"));
		assertEquals("and changes nothing to the Arceuus spellbook the player is on", false,
			openedOnArceuus.contains("Tyss (Spellbook): Arceuus spellbook, then Arceuus Library Teleport"));
		assertEquals("the Astral altar gives the standard spellbook only to a player on the Lunar one", false,
			openedOnArceuus.contains("Astral altar (Pray): Standard spellbook, then Varrock Teleport"));
		assertEquals(true, openedOnLunar.contains("Astral altar (Pray): Standard spellbook, then Varrock Teleport"));
		assertEquals(true, openedOnLunar.contains("Tyss (Spellbook): Arceuus spellbook, then Arceuus Library Teleport"));
		assertEquals(true, openedOnLunar.contains("Ancient Pyramid altar (Pray-at): Ancient spellbook, then Paddewwa Teleport"));
		assertEquals("no spell of the Lunar spellbook after a change", false, openedOnLunar.stream().anyMatch(ride -> ride.contains("Lunar spellbook, then")));
	}

	/** The names of the rides open with the setting at allowed and closed with it off. */
	private static Set<String> ridesTheSettingOpens(Transports transports, PlayerState player, SpellbookChanges allowed)
	{
		OpenRows withTheSetting = transports.openRows(player, transports.usable(player, allowed));
		OpenRows withChangesOff = transports.openRows(player, transports.usable(player, SpellbookChanges.OFF));
		return withTheSetting.openButNotIn(withChangesOff).stream().map(Transport::getName).collect(Collectors.toSet());
	}

	private static boolean isUsable(Transports transports, PlayerState player, SpellbookChanges allowed, String name)
	{
		return transports.usable(player, allowed).stream()
			.anyMatch(usable -> usable.isOnPlayersSpellbook() && usable.getTransport().getName().equals(name));
	}

	@Test
	public void aRideFromTheHouseCountsTheWalkMeasuredToItsPieceElseTheDefault() throws Exception
	{
		Transports transports = loadedTransports();
		CollisionMap map;
		try (InputStream file = BakedFile.class.getResourceAsStream("collision-map.bin"))
		{
			map = CollisionMap.read(file);
		}
		Area lassar = new BakedFile(RuneLiteAPI.GSON).load("transports", Transport.class).stream()
			.filter(spell -> spell.getName().equals("Lassar Teleport"))
			.findFirst().orElseThrow()
			.getLanding();
		OpenRows altarNear = openRows(transports, walksOf(Map.of(OCCULT_ALTAR, 1, MAX_CAPE, 9)));
		OpenRows capeNear = openRows(transports, walksOf(Map.of(OCCULT_ALTAR, 9, MAX_CAPE, 1)));
		OpenRows neverMeasured = openRows(transports, walksOf(Map.of()));

		Course byTheAltar = new Flood(map, altarNear).from(INSIDE_THE_HOUSE, lassar::contains).orElseThrow();
		Course byTheCape = new Flood(map, capeNear).from(INSIDE_THE_HOUSE, lassar::contains).orElseThrow();
		Course byTheDefault = new Flood(map, neverMeasured).from(INSIDE_THE_HOUSE, lassar::contains).orElseThrow();
		assertTrue(firstMoveOf(byTheAltar).startsWith("Occult altar"));
		assertTrue(firstMoveOf(byTheCape).startsWith("Mounted Max cape"));
		assertEquals(byTheAltar.halfTicks() + 2 * (WALK_NEVER_MEASURED - 1), byTheDefault.halfTicks());
		// Walks keeps a flood for equal rows: other walks must be other rows.
		assertNotEquals(altarNear, capeNear);
	}

	@Test
	public void theOneClickToTheLastPlaceIsTakenThereAndOnlyThere() throws Exception
	{
		Transports transports = loadedTransports();
		CollisionMap map;
		try (InputStream file = BakedFile.class.getResourceAsStream("collision-map.bin"))
		{
			map = CollisionMap.read(file);
		}
		PlayerState atTheRingOfZanaris = MadeUpAccount.named("maxed").playerStateAt(new WorldPoint(2412, 4434, 0));
		PlayerState lastAtMudskipperPoint = withAVarbit(atTheRingOfZanaris, VarbitID.FAIRYRING_LASTLOC_OPVIS, 67);
		Area mudskipperPoint = landingOf("Fairy ring", "Mudskipper Point");
		Area southEastOfArdougne = landingOf("Fairy ring", "South-east of Ardougne");

		assertEquals("Last-destination (AIQ)", optionClickedTo(mudskipperPoint, map, transports, lastAtMudskipperPoint));
		assertEquals("Configure", optionClickedTo(southEastOfArdougne, map, transports, lastAtMudskipperPoint));
		assertEquals("Configure", optionClickedTo(mudskipperPoint, map, transports, atTheRingOfZanaris));
	}

	private static Area landingOf(String name, String destination)
	{
		return new BakedFile(RuneLiteAPI.GSON).load("transports", Transport.class).stream()
			.filter(row -> row.getName().equals(name) && destination.equals(row.getDestination()))
			.findFirst().orElseThrow()
			.getLanding();
	}

	private static String optionClickedTo(Area place, CollisionMap map, Transports transports, PlayerState player)
	{
		return new Flood(map, openRows(transports, player)).from(player.getTile(), place::contains).orElseThrow().getStretches().stream()
			.map(Course.Stretch::getMove)
			.filter(Objects::nonNull)
			.findFirst().orElseThrow()
			.getTarget().getOption();
	}

	private static PlayerState withAVarbit(PlayerState player, int varbit, int value)
	{
		return player.toBuilder().varbits(id -> id == varbit ? value : player.varbit(id)).build();
	}

	/**
	 * The account with a house, its nexus left out so a spellbook change in the house is the quickest way out, and with
	 * these walks in place of its own.
	 */
	private static PlayerState walksOf(Map<String, Integer> walkByPiece)
	{
		PlayerState withAHouse = MadeUpAccount.named(WITH_A_HOUSE).playerState();
		Map<String, Remembered.Value> remembered = new HashMap<>(withAHouse.getRemembered());
		remembered.keySet().removeIf(name -> name.startsWith(Fact.walkTo("")));
		remembered.put("house portal nexus", new Remembered.Value(0, Remembered.Life.UNTIL_SEEN_AGAIN, 0));
		walkByPiece.forEach((piece, ticks) ->
			remembered.put(Fact.walkTo(piece), new Remembered.Value(ticks, Remembered.Life.UNTIL_SEEN_AGAIN, 0)));
		return withAHouse.toBuilder().tile(INSIDE_THE_HOUSE).remembered(remembered).build();
	}

	private static OpenRows openRows(Transports transports, PlayerState player)
	{
		return transports.openRows(player, transports.usable(player, SpellbookChanges.ALL));
	}

	private static String firstMoveOf(Course course)
	{
		return course.getStretches().stream()
			.map(Course.Stretch::getMove)
			.filter(Objects::nonNull)
			.findFirst().orElseThrow()
			.getName();
	}

	public static Transports loadedTransports() throws InterruptedException
	{
		ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
		Transports transports = Guice.createInjector(binder ->
		{
			binder.bind(Gson.class).toInstance(RuneLiteAPI.GSON);
			binder.bind(ScheduledExecutorService.class).toInstance(executor);
		}).getInstance(Transports.class);
		transports.load();
		executor.shutdown();
		executor.awaitTermination(1, TimeUnit.MINUTES);
		return transports;
	}

	/**
	 * The judge's names are v1's: "Amulet of glory: Edgeville" for v2's "Amulet of glory" to "Edgeville", and
	 * "Castle Wars Minigame Teleport" for "Minigame Teleport" to "Castle Wars". A teleport is the same when it lands there
	 * and the judge's name is v2's name, starts with it before a colon, or is v2's destination as a minigame's.
	 */
	private static boolean isTheSame(Transport ofV2, TheJudge.Teleport ofTheJudge)
	{
		String nameOfTheJudge = ofTheJudge.getName().toLowerCase();
		return ofV2.getLanding().contains(ofTheJudge.getDestination())
			&& (nameOfTheJudge.equals(ofV2.getName().toLowerCase())
			|| nameOfTheJudge.startsWith(ofV2.getName().toLowerCase() + ":")
			|| ofV2.getDestination() != null
			&& nameOfTheJudge.equals(ofV2.getDestination().toLowerCase() + MINIGAME_TELEPORT));
	}

	private static String nameOf(Transport transport)
	{
		return transport.getDestination() == null ? transport.getName()
			: transport.getName() + " to " + transport.getDestination();
	}

	private static String line(String account, String transport, String difference)
	{
		return account + "\t" + transport + "\t" + difference;
	}

	/** The first three cells of each row: the account, the transport and the difference. The fourth says why. */
	private static Set<String> readDifferences() throws IOException
	{
		return Files.readAllLines(READ_DIFFERENCES).stream()
			.filter(row -> !row.startsWith("#") && row.contains("\t"))
			.map(row -> String.join("\t", List.of(row.split("\t")).subList(0, 3)))
			.collect(Collectors.toSet());
	}
}
