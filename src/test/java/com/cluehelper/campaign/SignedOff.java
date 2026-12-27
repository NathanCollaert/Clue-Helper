package com.cluehelper.campaign;

import java.util.List;
import lombok.Value;

/** What the plugin's first version showed at a step's clue, as its own campaign signed it off. */
@Value
class SignedOff
{
	/** The first version's own key of the step. */
	String key;
	/** Empty where it had no route then. */
	List<Line> lines;

	@Value
	static class Line
	{
		/** The first version's own word: WALK, EXIT, ENTER, WALK_TO_CLUE or ACT. */
		String kind;
		String words;
		/** What it pointed at, as it was recorded. Empty for nothing. */
		String target;
	}
}
