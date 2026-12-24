package com.cluehelper.data;

import com.google.gson.*;
import com.google.gson.reflect.TypeToken;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import javax.inject.*;
import lombok.*;

// The constructor stays: the bake, which is not wired by Guice, reads its own output back with this class.
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class BakedFile
{
	final Gson gson;

	/** Whether a file could not be read. What the plugin knows then has a hole nobody can see. */
	@Getter
	volatile boolean broken;

	public <T> List<T> load(String name, Class<T> rowType)
	{
		InputStream file = BakedFile.class.getResourceAsStream(name + ".json");
		if (file == null)
		{
			throw failed(name, null);
		}
		try (Reader json = new InputStreamReader(file, StandardCharsets.UTF_8))
		{
			return read(json, rowType);
		}
		catch (IOException | JsonParseException e)
		{
			throw failed(name, e);
		}
	}

	/** Remembers that a baked file could not be read, and gives what to throw for it. */
	public IllegalStateException failed(String name, Exception cause)
	{
		broken = true;
		return new IllegalStateException("Baked file " + name + " is missing or cannot be read", cause);
	}

	public <T> List<T> read(Reader json, Class<T> rowType)
	{
		return gson.fromJson(json, TypeToken.getParameterized(List.class, rowType).getType());
	}
}
