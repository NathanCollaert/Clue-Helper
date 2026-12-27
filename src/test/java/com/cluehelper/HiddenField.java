package com.cluehelper;

import java.lang.reflect.Field;

/** Reads a field of the plugin that nothing gives out, and puts in one what only the development panels hold. */
public final class HiddenField
{
	private HiddenField()
	{
	}

	public static Object get(Object holder, String name)
	{
		try
		{
			Field field = holder.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return field.get(holder);
		}
		catch (ReflectiveOperationException e)
		{
			throw new IllegalStateException(holder.getClass().getSimpleName() + " has no field " + name, e);
		}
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
