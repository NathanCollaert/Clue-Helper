package com.cluehelper;

import java.lang.reflect.Field;

/** Puts what only the development panels hold in a field of the plugin, which has no hook for it. */
public final class HiddenField
{
	private HiddenField()
	{
	}

	public static void set(Object holder, String name, Object value)
	{
		try
		{
			Field field = holder.getClass().getDeclaredField(name);
			field.setAccessible(true);
			field.set(holder, value);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException(holder.getClass().getSimpleName() + " has no field " + name + " to set", e);
		}
	}
}
