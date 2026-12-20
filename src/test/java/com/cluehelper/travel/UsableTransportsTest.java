package com.cluehelper.travel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeTrue;

import com.cluehelper.MadeUpAccount;
import com.cluehelper.TheJudge;
import com.cluehelper.data.BakedFile;
import com.cluehelper.model.Transport;
import com.cluehelper.player.PlayerState;
import com.google.gson.Gson;
import com.google.inject.Guice;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.ItemID;
import net.runelite.http.api.RuneLiteAPI;
import org.junit.Test;

public class UsableTransportsTest
{
	/** Every difference with the judge that has been read and explained, in the tools repository. */
	private static final Path READ_DIFFERENCES = Path.of("..", "Clue-Helper-Tools", "hand", "judge-differences-transports.tsv");
	private static final Path FOUND_DIFFERENCES = Path.of("build", "judge-differences-transports.tsv");
	private static final String EVERY_ACCOUNT = "-";
	private static final String MINIGAME_TELEPORT = " minigame teleport";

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
			List<Transport> usableToV2 = transports.usable(account.playerState()).stream()
				.map(Transports.Usable::getTransport)
				.filter(transport -> transport.getStart() == null)
				.collect(Collectors.toList());
			List<TheJudge.Teleport> usableToTheJudge = judge.usableTeleports(account);

			for (Transport ofV2 : everyTeleportOfV2)
			{
				boolean theJudgeHasIt = everyTeleportOfTheJudge.stream().anyMatch(ofTheJudge -> isTheSame(ofV2, ofTheJudge));
				// Rows of one name are ways to the same teleport, as an amulet of glory and the eternal one: one yes is a yes.
				boolean v2SaysYes = usableToV2.stream().anyMatch(usable -> nameOf(usable).equals(nameOf(ofV2)));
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
	public void deepInTheWildernessATeleportIsUsableAtItsLevelAndACarriedStaffIsToPutOn() throws InterruptedException
	{
		Transports transports = loadedTransports();
		PlayerState atLevel39 = MadeUpAccount.all().stream()
			.filter(account -> account.getName().equals("mid"))
			.findFirst().orElseThrow()
			.playerStateAt(new WorldPoint(3200, 3830, 0));

		Map<String, Integer> deepestLevelByName = transports.usable(atLevel39).stream()
			.filter(usable -> usable.getTransport().getStart() == null)
			.collect(Collectors.toMap(usable -> usable.getTransport().getName(), Transports.Usable::getWildernessAtMost, Math::max));
		assertEquals("the ring of dueling works from level 20", Integer.valueOf(20), deepestLevelByName.get("Ring of dueling"));
		assertEquals("nothing the account has works at level 39", List.of(),
			deepestLevelByName.values().stream().filter(level -> level > 30).collect(Collectors.toList()));

		Map<Transport, List<Integer>> toPutOn = transports.toPutOn(atLevel39);
		List<Transport> rings = toPutOn.keySet().stream().filter(row -> row.getName().equals("Fairy ring")).collect(Collectors.toList());
		assertEquals("every fairy ring asks the staff the account carries", false, rings.isEmpty());
		assertEquals(List.of(ItemID.DRAMEN_STAFF), toPutOn.get(rings.get(0)));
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
	 * "Castle Wars Minigame Teleport" for "Grouping" to "Castle Wars". A teleport is the same when it lands there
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
