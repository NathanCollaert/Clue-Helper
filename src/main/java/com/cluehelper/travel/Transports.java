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

/** The baked catalog of teleports and rides, and which of them a player can use. */
@Singleton
public class Transports
{
	private static final String TRANSPORTS_FILE = "transports";

	@Inject
	BakedFile bakedFile;

	@Inject
	Evaluator evaluator;

	@Inject
	ScheduledExecutorService executor;

	volatile List<Transport> all = List.of();

	public void load()
	{
		executor.execute(() -> all = bakedFile.load(TRANSPORTS_FILE, Transport.class));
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
