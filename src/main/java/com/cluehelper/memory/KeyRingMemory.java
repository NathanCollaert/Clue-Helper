package com.cluehelper.memory;

import java.util.*;
import java.util.regex.*;
import javax.inject.*;
import net.runelite.api.ChatMessageType;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.gameval.ItemID;
import net.runelite.client.util.Text;

/**
 * Client thread. Which keys hang on the steel key ring is in no var the client gets, so the Metal key's place is learned
 * from the game's line when it is added to or removed from the ring. Until either is seen the key counts as on the ring,
 * as it was put there before the plugin was installed. A ring without it doesn't open the gate the key is for.
 */
@Singleton
public class KeyRingMemory
{
	static final String KEY = "keyRing";
	private static final Pattern METAL_KEY_MOVED = Pattern.compile("You (add|remove) the metal key (?:to|from) your key ring\\.");
	private static final String REMOVED = "remove";

	MemorySlot<Ring> remembered;

	@Inject
	void init(MemoryStore memory)
	{
		remembered = memory.slot(KEY, Ring.class, Ring::new);
	}

	/** Items owned but known not to do what their id promises: a steel key ring the Metal key was taken off. */
	public Set<Integer> uncounted()
	{
		return remembered.get().metalKeyOff ? Set.of(ItemID.FAVOUR_KEY_RING) : Set.of();
	}

	public void onChatMessage(ChatMessage event)
	{
		Matcher moved = METAL_KEY_MOVED.matcher(Text.removeTags(event.getMessage()));
		if (event.getType() == ChatMessageType.GAMEMESSAGE && moved.matches())
		{
			remember(REMOVED.equals(moved.group(1)));
		}
	}

	private void remember(boolean metalKeyOff)
	{
		if (remembered.get().metalKeyOff == metalKeyOff)
		{
			return;
		}
		Ring ring = new Ring();
		ring.metalKeyOff = metalKeyOff;
		remembered.set(ring);
	}

	static final class Ring
	{
		boolean metalKeyOff;
	}
}
