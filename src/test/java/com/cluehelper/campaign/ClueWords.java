package com.cluehelper.campaign;

import com.cluehelper.MockClue;
import com.cluehelper.player.ClueKeys;
import java.lang.reflect.Method;
import java.util.*;
import java.util.stream.Stream;
import net.runelite.client.plugins.cluescrolls.clues.ClueScroll;

/** What each clue of the Clue Scroll plugin says. Each of its classes has a getter of its own for that. */
final class ClueWords
{
	private static final List<String> GETTERS = List.of("getText", "getSong", "getChallenge", "getDescription");

	private ClueWords()
	{
	}

	/** By the key of its step, without the clues that are a tile alone. */
	static Map<String, String> byKey(Set<String> stepKeys)
	{
		Map<String, String> wordsByKey = new HashMap<>();
		for (ClueScroll clue : MockClue.everyEntry())
		{
			ClueKeys.keyOf(clue, stepKeys::contains).ifPresent(key -> wordsOf(clue).ifPresent(words -> wordsByKey.put(key, words)));
		}
		return wordsByKey;
	}

	private static Optional<String> wordsOf(ClueScroll clue)
	{
		return GETTERS.stream()
			.flatMap(getter -> Stream.of(clue.getClass().getMethods()).filter(method -> method.getName().equals(getter) && method.getParameterCount() == 0))
			.map(getter -> said(getter, clue))
			.filter(String.class::isInstance)
			.map(String.class::cast)
			.filter(words -> !words.isBlank())
			.findFirst();
	}

	private static Object said(Method getter, ClueScroll clue)
	{
		try
		{
			return getter.invoke(clue);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException("The words of " + clue + " cannot be read", e);
		}
	}
}
