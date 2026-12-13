package com.cluehelper.data;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.inject.Inject;
import lombok.RequiredArgsConstructor;

// The constructor stays: the bake, which is not wired by Guice, reads its own output back with this class.
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class BakedFile
{
	final Gson gson;

	public <T> List<T> load(String name, Class<T> rowType)
	{
		InputStream file = BakedFile.class.getResourceAsStream(name + ".json");
		if (file == null)
		{
			throw new IllegalStateException("Baked file " + name + " is missing");
		}
		try (Reader json = new InputStreamReader(file, StandardCharsets.UTF_8))
		{
			return read(json, rowType);
		}
		catch (IOException | JsonParseException e)
		{
			throw new IllegalStateException("Baked file " + name + " cannot be read", e);
		}
	}

	public <T> List<T> read(Reader json, Class<T> rowType)
	{
		return gson.fromJson(json, TypeToken.getParameterized(List.class, rowType).getType());
	}
}
