package com.cluehelper.route;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SceneDoorsTest
{
	@Test
	public void onlyALockedLineMarksTheOpenedDoorLocked()
	{
		assertFalse(SceneDoors.saysLocked("You have unlocked a new music track: <col=ff0000>Newbie Melody</col>"));
		assertTrue(SceneDoors.saysLocked("This door is locked."));
		assertTrue(SceneDoors.saysLocked("The door is locked shut."));
	}
}
