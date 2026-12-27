package com.cluehelper.campaign;

import java.util.List;
import lombok.*;

/** How the plugin and its first version go to one step, as the panel shows them under each other. */
@Value
@Builder
class Ways
{
	Way thePlugins;
	Way theFirstVersions;
	/** What to know of the first version's way. Null while there is none. */
	String about;
	/** Null where the first version could not say which step it is. */
	List<SignedOff.Line> signedOff;

	@Value
	static class Way
	{
		/** Empty where there is no route. */
		List<Leg> legs;
		int halfTicks;
		/** What is moved at the bank, or why there is no route. Null for nothing to say. */
		String words;

		static Way none(String why)
		{
			return new Way(List.of(), 0, why);
		}

		boolean isThere()
		{
			return !legs.isEmpty();
		}
	}

	@Value
	static class Leg
	{
		String words;
		int halfTicks;
	}
}
