package com.cluehelper.travel;

import com.cluehelper.data.BakedFile;
import com.cluehelper.judge.Evaluator;
import com.cluehelper.model.*;
import com.cluehelper.player.PlayerState;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.stream.Collectors;
import javax.inject.*;
import lombok.Value;
import net.runelite.api.gameval.VarbitID;

/** The baked catalog of teleports, rides and crossings, and which of them a player can use. */
@Singleton
public class Transports
{
	private static final String TRANSPORTS_FILE = "transports";
	private static final String CROSSINGS_FILE = "crossings";

	@Inject
	BakedFile bakedFile;

	@Inject
	Evaluator evaluator;

	@Inject
	ScheduledExecutorService executor;

	volatile List<Transport> all = List.of();

	/** What a walk can follow besides the map: the rides, which have a start, and the crossings. */
	volatile List<Transport> rides = List.of();
	volatile List<Transport> crossings = List.of();

	public void load()
	{
		executor.execute(() ->
		{
			all = bakedFile.load(TRANSPORTS_FILE, Transport.class);
			rides = all.stream().filter(transport -> transport.getStart() != null).collect(Collectors.toList());
			crossings = bakedFile.load(CROSSINGS_FILE, Transport.class);
		});
	}

	/**
	 * Which rides and crossings the player can use, each judged once. Asked on the client thread, where a var is read;
	 * the flood that follows them asks no condition.
	 */
	public OpenRows openRows(PlayerState player)
	{
		return OpenRows.of(rides, crossings, row -> row.getNeeds() == null || evaluator.holds(row.getNeeds(), player));
	}

	/** Every transport whose needs hold, wherever it starts. None until the catalog is loaded. */
	public List<Usable> usable(PlayerState player)
	{
		return all.stream()
			.filter(transport -> transport.getNeeds() == null || evaluator.holds(transport.getNeeds(), player))
			.map(transport -> new Usable(transport, isOnPlayersSpellbook(transport, player)))
			.collect(Collectors.toList());
	}

	private boolean isOnPlayersSpellbook(Transport transport, PlayerState player)
	{
		Transport.Spellbook book = transport.getSpellbook();
		// The varbit numbers the books in the order of the enum.
		return book == null || evaluator.holds(Condition.builder()
			.var(new Condition.Var(false, VarbitID.SPELLBOOK, Condition.Var.Test.IS, book.ordinal()))
			.build(), player);
	}

	@Value
	public static class Usable
	{
		Transport transport;
		/** False for a spell of another book than the player's: its other needs hold, the book has to be changed. */
		boolean onPlayersSpellbook;
	}
}
