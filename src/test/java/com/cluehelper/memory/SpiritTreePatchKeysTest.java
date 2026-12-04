package com.cluehelper.memory;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.Test;
import net.runelite.client.plugins.timetracking.farming.PatchImplementation;

/**
 * Time Tracking saves a patch under its farming region's own id, not every region the patch is seen from: a key that
 * differs from core's is never written, and the tree then only counts once a spirit tree menu lists it.
 */
public class SpiritTreePatchKeysTest
{
	@Test
	public void readsEachSpiritTreeUnderCoresKey() throws ReflectiveOperationException
	{
		assertEquals(coreSpiritTreeKeys(), new HashSet<>(GrownPatches.SPIRIT_TREE_PATCHES.values()));
	}

	private static Set<String> coreSpiritTreeKeys() throws ReflectiveOperationException
	{
		Class<?> worldClass = Class.forName("net.runelite.client.plugins.timetracking.farming.FarmingWorld");
		Constructor<?> constructor = worldClass.getDeclaredConstructor();
		constructor.setAccessible(true);
		Method getTabs = worldClass.getDeclaredMethod("getTabs");
		getTabs.setAccessible(true);
		Map<?, ? extends Collection<?>> tabs = (Map<?, ? extends Collection<?>>) getTabs.invoke(constructor.newInstance());
		Set<String> keys = new HashSet<>();
		for (Collection<?> patches : tabs.values())
		{
			for (Object patch : patches)
			{
				if (implementation(patch) == PatchImplementation.SPIRIT_TREE)
				{
					keys.add(configKey(patch));
				}
			}
		}
		return keys;
	}

	private static Object implementation(Object patch) throws ReflectiveOperationException
	{
		Method method = patch.getClass().getDeclaredMethod("getImplementation");
		method.setAccessible(true);
		return method.invoke(patch);
	}

	private static String configKey(Object patch) throws ReflectiveOperationException
	{
		Method method = patch.getClass().getDeclaredMethod("configKey");
		method.setAccessible(true);
		return (String) method.invoke(patch);
	}
}
