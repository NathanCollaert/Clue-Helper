package com.cluehelper.guide;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.cluehelper.player.FairyCode;
import java.lang.reflect.Field;
import net.runelite.api.gameval.InterfaceID;
import org.junit.Test;

public class FairyDialsTest
{
	/** Pairs from the fairy ring's cache definition: "Last-destination (XYZ)" shown at FAIRYRING_LASTLOC_OPVIS 64 + value. */
	@Test
	public void namesTheCodeTheRingsLastDestinationOptionShows()
	{
		assertEquals("AIP", FairyCode.of(0));
		assertEquals("AKS", FairyCode.of(9));
		assertEquals("DIQ", FairyCode.of(19));
		assertEquals("CLR", FairyCode.of(38));
		assertEquals("BKS", FairyCode.of(57));
		assertEquals("BJQ", FairyCode.of(63));
	}

	/** Every code the travel log has a row for, as the client names its components: fails once a game update moves them. */
	@Test
	public void findsEachCodesRowInTheTravelLog() throws IllegalAccessException
	{
		int checked = 0;
		for (Field row : InterfaceID.FairyringsLog.class.getFields())
		{
			if (row.getName().matches("[A-D][I-L][P-S]"))
			{
				assertEquals(row.getName(), row.getInt(null), FairyDials.logRow(row.getName()));
				checked++;
			}
		}
		assertTrue("codes checked: " + checked, checked > 40);
	}
}
