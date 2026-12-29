package com.cluehelper.campaign;

import com.cluehelper.ClueHelperPlugin;
import com.cluehelper.data.BakedFile;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.util.List;
import java.util.stream.*;
import java.util.zip.CRC32;

/** Tells one build of the plugin from another, also where neither is committed. */
final class ThePluginAsBuilt
{
	private ThePluginAsBuilt()
	{
	}

	/** Another once a class or a baked file of the plugin is. */
	static String fingerprint()
	{
		CRC32 sum = new CRC32();
		try
		{
			Path classes = Path.of(ClueHelperPlugin.class.getProtectionDomain().getCodeSource().getLocation().toURI());
			Path bakedFiles = Path.of(BakedFile.class.getResource("steps.json").toURI()).getParent();
			for (Path file : filesIn(classes, bakedFiles))
			{
				sum.update(file.getFileName().toString().getBytes());
				sum.update(Files.readAllBytes(file));
			}
		}
		catch (IOException | URISyntaxException e)
		{
			throw new IllegalStateException("The plugin's own files cannot be read", e);
		}
		return Long.toHexString(sum.getValue());
	}

	private static List<Path> filesIn(Path classes, Path bakedFiles) throws IOException
	{
		try (Stream<Path> ofTheClasses = Files.walk(classes); Stream<Path> ofTheData = Files.walk(bakedFiles))
		{
			return Stream.concat(ofTheClasses, ofTheData).filter(Files::isRegularFile).sorted().collect(Collectors.toList());
		}
	}
}
