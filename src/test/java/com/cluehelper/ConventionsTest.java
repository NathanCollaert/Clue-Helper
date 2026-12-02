package com.cluehelper;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.Test;

/**
 * Checks source, class and test resource files without loading any plugin class: what a hub reviewer would flag,
 * and nested config enums, which crash the config panel.
 */
public class ConventionsTest
{
	private static final Path MAIN_SOURCES = Paths.get("src/main/java");
	private static final String CONFIG_CLASS = "com/cluehelper/ClueHelperConfig.class";
	/** Wherever Gradle or an IDE compiled main to, found without loading the class. */
	private static final Path MAIN_CLASSES = mainClasses();
	private static final Path CONFIG_SOURCE = MAIN_SOURCES.resolve("com/cluehelper/ClueHelperConfig.java");

	private static final Map<String, Pattern> BANNED = new LinkedHashMap<>();

	static
	{
		BANNED.put("java.io file APIs (load data with getResourceAsStream)",
			Pattern.compile("\\bjava\\.io\\.(File|RandomAccessFile)\\w*|\\bnew\\s+File(InputStream|OutputStream|Reader|Writer)?\\s*\\("));
		BANNED.put("java.nio.file", Pattern.compile("\\bjava\\.nio\\.file\\b"));
		BANNED.put("getResource (use getResourceAsStream)", Pattern.compile("\\.getResource\\s*\\("));
		BANNED.put("Thread.sleep", Pattern.compile("\\bThread\\.sleep\\b"));
		BANNED.put("Thread interrupt", Pattern.compile("\\.interrupt\\s*\\("));
		BANNED.put("new Gson (inject the client's Gson)", Pattern.compile("\\bnew\\s+Gson(Builder)?\\s*\\("));
		BANNED.put("reflection",
			Pattern.compile("\\bjava\\.lang\\.reflect\\b|\\.getDeclared(Field|Method|Constructor)s?\\s*\\(|\\.setAccessible\\s*\\("));
	}

	private static final Set<String> CONFIG_KEYS = new TreeSet<>(Arrays.asList(
		"avoidWilderness", "scrollBookOutOfWilderness",
		"highlightItems", "withdrawTab", "highlightSpells", "highlightMenus",
		"pathLine", "guideBox", "showNextStep",
		"spellbookChanges", "useBank", "saveConsumables", "threeStepSwaps", "threeStepKeep"));

	private static final Set<String> PLAIN_CONFIG_TYPES = new TreeSet<>(Arrays.asList("int", "boolean", "String", "double", "long"));

	@Test
	public void mainSourcesUseNoBannedApis() throws IOException
	{
		List<String> hits = new ArrayList<>();
		for (Path file : javaFiles(MAIN_SOURCES))
		{
			List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
			for (int i = 0; i < lines.size(); i++)
			{
				for (Map.Entry<String, Pattern> rule : BANNED.entrySet())
				{
					if (rule.getValue().matcher(lines.get(i)).find())
					{
						hits.add(MAIN_SOURCES.relativize(file) + ":" + (i + 1) + " " + rule.getKey() + ": " + lines.get(i).trim());
					}
				}
			}
		}
		assertEquals("banned APIs in src/main:\n" + String.join("\n", hits), 0, hits.size());
	}

	/**
	 * These change core's shared state, which every overlay of core reads. Safe only offline. Core's hot/cold set is
	 * live, so it is only ever copied; a solver of our own over it would share the set. {@code makeOverlayHint} is
	 * allowed: the combined box calls it in place of core's box, which calls it every frame.
	 */
	private static final Pattern MUTATING_CORE_CALL = Pattern.compile(
		"\\.(forText|forChatboxText|update|reset|resetClue|setChallengeCompleted|makeWorldOverlayHint|makeSTASHOverlay|signal)\\s*\\("
			+ "|getPossibleLocations\\(\\)\\s*\\.\\s*(add|addAll|remove|removeIf|removeAll|retainAll|clear|iterator)\\s*\\("
			+ "|new\\s+HotColdSolver\\s*\\(");
	private static final String CORE_CLUE_PACKAGE = "import net.runelite.client.plugins.cluescrolls";

	@Test
	public void mainSourcesNeverCallMutatingCoreClueMethods() throws IOException
	{
		List<String> hits = new ArrayList<>();
		for (Path file : javaFiles(MAIN_SOURCES))
		{
			List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
			if (lines.stream().noneMatch(line -> line.startsWith(CORE_CLUE_PACKAGE)))
			{
				continue;
			}
			for (int i = 0; i < lines.size(); i++)
			{
				if (MUTATING_CORE_CALL.matcher(lines.get(i)).find())
				{
					hits.add(MAIN_SOURCES.relativize(file) + ":" + (i + 1) + ": " + lines.get(i).trim());
				}
			}
		}
		assertEquals("calls that change the Clue Scroll plugin's state:\n" + String.join("\n", hits), 0, hits.size());
	}

	/** The planner runs on a background thread from snapshots: a client read there races the game. */
	private static final List<String> PURE_ROUTE_CLASSES = List.of("Planner", "LabelSearch", "PlanContext", "LowerBound");
	private static final Pattern CLIENT_TYPE = Pattern.compile("\\b(Client|ClientThread)\\b");

	@Test
	public void plannerClassesNeverNameTheClient() throws IOException
	{
		List<String> hits = new ArrayList<>();
		for (String name : PURE_ROUTE_CLASSES)
		{
			Path file = MAIN_SOURCES.resolve("com/cluehelper/route/" + name + ".java");
			List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
			for (int i = 0; i < lines.size(); i++)
			{
				if (CLIENT_TYPE.matcher(lines.get(i)).find())
				{
					hits.add(name + ".java:" + (i + 1) + ": " + lines.get(i).trim());
				}
			}
		}
		assertEquals("the client in a planner class:\n" + String.join("\n", hits), 0, hits.size());
	}

	/**
	 * The layering, the only place it is written down. From the bottom: the root package's shared data and config
	 * ({@code Tables}, {@code BundledData}, the config enums), which every package may import; the data ({@code step},
	 * {@code transport}); the player state ({@code player}, {@code memory}, {@code poh}, one layer that reads itself,
	 * whose value types the data also holds); planning ({@code route}, then {@code hotcold}); guidance ({@code guide});
	 * drawing ({@code ui}); and the plugin in the root package, which wires everything. {@code link} reads core's clue
	 * and is read by planning; its three-step swap plans with {@code route}. A new edge is a design change: move the
	 * type instead, or add the edge here on purpose.
	 */
	private static final Map<String, Set<String>> ALLOWED_IMPORTS = Map.ofEntries(
		Map.entry("step", Set.of("player", "transport")),
		Map.entry("transport", Set.of("player", "memory")),
		Map.entry("player", Set.of("memory")),
		Map.entry("memory", Set.of("player", "step", "transport")),
		Map.entry("poh", Set.of("memory", "player", "route", "transport")),
		Map.entry("link", Set.of("memory", "player", "route", "step", "transport")),
		Map.entry("route", Set.of("link", "memory", "player", "poh", "step", "transport")),
		Map.entry("hotcold", Set.of("link", "memory", "player", "route", "step", "transport")),
		Map.entry("guide", Set.of("memory", "player", "poh", "route", "step", "transport")),
		Map.entry("ui", Set.of("guide", "hotcold", "link", "memory", "player", "poh", "route", "step", "transport")));
	private static final Pattern PLUGIN_IMPORT = Pattern.compile("^import (?:static )?com\\.cluehelper\\.(?:([a-z]\\w*)\\.)?", Pattern.MULTILINE);

	@Test
	public void packagesImportOnlyTheLayersBelowThem() throws IOException
	{
		Path root = MAIN_SOURCES.resolve("com/cluehelper");
		List<String> hits = new ArrayList<>();
		for (Path file : javaFiles(root))
		{
			Path dir = root.relativize(file).getParent();
			if (dir == null)
			{
				continue;
			}
			String from = dir.toString();
			Matcher imported = PLUGIN_IMPORT.matcher(Files.readString(file));
			while (imported.find())
			{
				String to = imported.group(1);
				if (to != null && !to.equals(from) && !ALLOWED_IMPORTS.getOrDefault(from, Set.of()).contains(to))
				{
					hits.add(root.relativize(file) + " imports " + to);
				}
			}
		}
		assertEquals("imports against the layering:\n" + String.join("\n", hits), 0, hits.size());
	}

	private static final Pattern ENUM_CONSTANT = Pattern.compile("^\\t\\t([A-Z_]+),?$", Pattern.MULTILINE);
	private static final Pattern CASE_LABEL = Pattern.compile("\\bcase ([A-Z_]+):");

	/** Java 11 doesn't check a switch for missing cases: a new kind would only throw at run time, on the tick it is current. */
	@Test
	public void everySubStepKindHasACompletionCase() throws IOException
	{
		String subStep = Files.readString(MAIN_SOURCES.resolve("com/cluehelper/step/SubStep.java"));
		int kinds = subStep.indexOf("public enum Kind");
		Set<String> declared = matches(ENUM_CONSTANT, subStep.substring(kinds, bodyEnd(subStep, subStep.indexOf('{', kinds) + 1)));
		String guide = Files.readString(MAIN_SOURCES.resolve("com/cluehelper/guide/StepGuide.java"));
		int isComplete = guide.indexOf("boolean isComplete(SubStep");
		Set<String> handled = matches(CASE_LABEL, guide.substring(isComplete, bodyEnd(guide, guide.indexOf('{', isComplete) + 1)));
		assertTrue("no kinds read from SubStep.Kind", declared.size() > 1);
		assertEquals("SubStep kinds StepGuide.isComplete has no case for", declared, handled);
	}

	private static Set<String> matches(Pattern pattern, String text)
	{
		Set<String> found = new TreeSet<>();
		Matcher m = pattern.matcher(text);
		while (m.find())
		{
			found.add(m.group(1));
		}
		return found;
	}

	@Test
	public void configHasEveryKey() throws IOException
	{
		Set<String> keys = new TreeSet<>();
		Matcher m = Pattern.compile("keyName\\s*=\\s*\"(\\w+)\"").matcher(configSource());
		while (m.find())
		{
			keys.add(m.group(1));
		}
		assertEquals(CONFIG_KEYS, keys);
	}

	/** The hub reads the properties file and the build names the jar from build.gradle: a release bumps both. */
	@Test
	public void bothVersionStringsAgree() throws IOException
	{
		String gradle = versionIn("build.gradle", "^version\\s*=\\s*'([^']+)'");
		String properties = versionIn("runelite-plugin.properties", "^version=(\\S+)");
		assertEquals("build.gradle and runelite-plugin.properties", gradle, properties);
	}

	private static String versionIn(String file, String regex) throws IOException
	{
		Matcher m = Pattern.compile(regex, Pattern.MULTILINE).matcher(Files.readString(Paths.get(file)));
		assertTrue(file + " names a version", m.find());
		return m.group(1);
	}

	@Test
	public void configEnumsArePublicTopLevelTypes() throws IOException
	{
		String config = configSource();
		Matcher m = Pattern.compile("default\\s+(\\w+)\\s+\\w+\\s*\\(\\)").matcher(config);
		int enums = 0;
		while (m.find())
		{
			String type = m.group(1);
			if (PLAIN_CONFIG_TYPES.contains(type))
			{
				continue;
			}
			Path source = CONFIG_SOURCE.resolveSibling(type + ".java");
			assertTrue(type + " has its own source file next to the config", Files.exists(source));
			assertTrue(type + " is declared 'public enum'", Files.readString(source).contains("public enum " + type));
			enums++;
		}
		assertEquals("avoidWilderness, saveConsumables, spellbookChanges, guideBox and threeStepKeep", 5, enums);
	}

	@Test
	public void configCompilesToNoNestedClasses() throws IOException
	{
		Path dir = MAIN_CLASSES.resolve("com/cluehelper");
		assertTrue("compiled classes present", Files.isDirectory(dir));
		try (Stream<Path> files = Files.list(dir))
		{
			List<String> nested = files.map(p -> p.getFileName().toString())
				.filter(name -> name.startsWith("ClueHelperConfig$"))
				.collect(Collectors.toList());
			assertEquals(List.of(), nested);
		}
	}

	private static final Path TEST_RESOURCES = Paths.get("src/test/resources");
	/** Larger test data, and recordings above all, goes to Clue-Helper-Recordings, so a plugin update does not carry it. */
	private static final long MAX_TEST_RESOURCE_BYTES = 1_000_000;
	private static final Pattern BINARY = Pattern.compile("\\.(gz|bin|zip|png|jpe?g)$");
	/** The binary test files that may stay: bake inputs, a hot/cold decision log and the route tests' scenes. */
	private static final Pattern BINARY_ALLOWED = Pattern.compile("com/cluehelper/route/walk/\\w+\\.bin|hotcold/decisions\\.jsonl\\.gz|scenes/[\\w.]+");

	@Test
	public void testResourcesStaySmallAndReadable() throws IOException
	{
		List<String> offenders = new ArrayList<>();
		try (Stream<Path> files = Files.walk(TEST_RESOURCES))
		{
			for (Path file : files.filter(Files::isRegularFile).sorted().collect(Collectors.toList()))
			{
				String name = TEST_RESOURCES.relativize(file).toString().replace('\\', '/');
				if (Files.size(file) > MAX_TEST_RESOURCE_BYTES)
				{
					offenders.add(name + " is over " + MAX_TEST_RESOURCE_BYTES + " bytes");
				}
				if (BINARY.matcher(name).find() && !BINARY_ALLOWED.matcher(name).matches())
				{
					offenders.add(name + " is binary");
				}
			}
		}
		assertEquals("move recorded or large test data to Clue-Helper-Recordings", List.of(), offenders);
	}

	private static final Path TEST_SOURCES = Paths.get("src/test/java");
	private static final Pattern TEST_METHOD = Pattern.compile("@Test(\\([^)]*\\))?\\s+public\\s+void\\s+(\\w+)\\s*\\([^)]*\\)[^{]*\\{");
	/** What makes a test able to fail: an assertion, a golden comparison, or an exception it expects. */
	private static final Pattern CAN_FAIL = Pattern.compile("\\bassert\\w*\\s*\\(|\\bfail\\s*\\(|\\bGolden\\.|\\bthrow\\b|expected\\s*=");
	/** The dev client's launcher: named as RuneLite's plugin template names it, and holds no test. */
	private static final String LAUNCHER = "ClueHelperPluginTest.java";

	/** A test that cannot fail passes whatever the code does; a test class with no test is never run. */
	@Test
	public void everyTestCanFail() throws IOException
	{
		List<String> offenders = new ArrayList<>();
		for (Path file : javaFiles(TEST_SOURCES))
		{
			String name = file.getFileName().toString();
			String source = Files.readString(file, StandardCharsets.UTF_8);
			Matcher test = TEST_METHOD.matcher(source);
			boolean anyTest = false;
			while (test.find())
			{
				anyTest = true;
				String body = test.group() + source.substring(test.end(), bodyEnd(source, test.end()));
				if (!CAN_FAIL.matcher(body).find())
				{
					offenders.add(name + " " + test.group(2) + " asserts nothing");
				}
			}
			if (name.endsWith("Test.java") && !anyTest && !name.equals(LAUNCHER))
			{
				offenders.add(name + " has no test");
			}
		}
		assertEquals(List.of(), offenders);
	}

	/** The index just past the brace that closes the block opened before {@code from}. */
	private static int bodyEnd(String source, int from)
	{
		int depth = 1;
		int i = from;
		while (depth > 0 && i < source.length())
		{
			char c = source.charAt(i++);
			depth += c == '{' ? 1 : c == '}' ? -1 : 0;
		}
		return i;
	}

	private static Path mainClasses()
	{
		try
		{
			URL config = ConventionsTest.class.getClassLoader().getResource(CONFIG_CLASS);
			return Paths.get(config.toURI()).getParent().getParent().getParent();
		}
		catch (URISyntaxException e)
		{
			throw new IllegalStateException("can't locate the compiled main classes", e);
		}
	}

	private static String configSource() throws IOException
	{
		return Files.readString(CONFIG_SOURCE);
	}

	private static List<Path> javaFiles(Path root) throws IOException
	{
		try (Stream<Path> files = Files.walk(root))
		{
			return files.filter(p -> p.toString().endsWith(".java")).sorted().collect(Collectors.toList());
		}
	}
}
