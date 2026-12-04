package com.cluehelper;

import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Function;

/**
 * A fake of a client interface that answers only the calls it is given, by method name, and throws naming any other:
 * a read nobody expected fails the test where it happens, instead of passing on a default.
 */
public final class StrictFake
{
	private StrictFake()
	{
	}

	public static <T> T of(Class<T> type, Map<String, Function<Object[], Object>> answers)
	{
		return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) ->
		{
			Object[] given = args == null ? new Object[0] : args;
			Function<Object[], Object> answer = answers.get(method.getName());
			if (answer != null)
			{
				return answer.apply(given);
			}
			switch (method.getName())
			{
				case "equals":
					return proxy == given[0];
				case "hashCode":
					return System.identityHashCode(proxy);
				case "toString":
					return "fake " + type.getSimpleName();
				default:
					throw new UnsupportedOperationException("the fake " + type.getSimpleName() + " has no answer for "
						+ method.getName() + Arrays.toString(given));
			}
		}));
	}
}
