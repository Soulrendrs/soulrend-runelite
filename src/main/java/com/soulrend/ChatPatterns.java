package com.soulrend;

import static java.util.Collections.*;
import com.google.gson.Gson;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import lombok.extern.slf4j.Slf4j;

/** Fixed bundled chat patterns; parser changes require a reviewed plugin release. */
@Slf4j
final class ChatPatterns {
	static final class Sample {
		String line;
		Map<String, String> expect;
	}

	static final class Entry {
		String key;
		String description;
		List<String> types;
		String input;
		String match;
		String regex;
		List<String> groups;
		List<String> flags;
		/** Cheap substring the DEFAULT line always carries — checked before the regex runs. */
		String hint;
		List<Sample> samples;
	}

	static final class Catalog {
		int version;
		List<Entry> patterns;
	}

	static final Pattern NEVER = Pattern.compile("(?!)");

	static volatile Map<String, Entry> entries = emptyMap();
	static volatile Map<String, Pattern> defaults = emptyMap();
	/** Read the bundled catalog. Idempotent; a broken resource leaves every key matching nothing. */
	static synchronized void loadDefaults(Gson gson) {
		if (!defaults.isEmpty()) return;
		try (var in = ChatPatterns.class.getResourceAsStream("chat-patterns.json");
			var r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
			var c = gson.fromJson(r, Catalog.class);
			var e = new HashMap<String, Entry>();
			var d = new HashMap<String, Pattern>();
			for (var p : c.patterns) {
				e.put(p.key, p);
				d.put(p.key, Pattern.compile(p.regex, flagsOf(p)));
			}
			entries = unmodifiableMap(e);
			defaults = unmodifiableMap(d);
		} catch (Exception ex) {
			log.warn("Chat patterns failed to load", ex);
		}
	}

	static Pattern get(String key) {
		return defaults.getOrDefault(key, NEVER);
	}

	/** A matcher that found {@code key} somewhere in {@code text}, or null. */
	static Matcher find(String key, String text) {
		return match(key, text, false);
	}

	/** A matcher for which {@code key} matched the whole of {@code text}, or null. */
	static Matcher full(String key, String text) {
		return match(key, text, true);
	}

	static Matcher match(String key, String text, boolean whole) {
		var p = defaults.get(key);
		return p == null ? null : hit(p.matcher(text), whole);
	}

	static Matcher hit(Matcher m, boolean whole) {
		return (whole ? m.matches() : m.find()) ? m : null;
	}

	static boolean mayMatch(String key, String text) {
		var e = entries.get(key);
		return e != null && (e.hint == null || text.contains(e.hint));
	}

	static int flagsOf(Entry e) {
		int f = 0;
		if (e.flags != null) {
			for (var s : e.flags) {
				if ("CASE_INSENSITIVE".equals(s)) f |= Pattern.CASE_INSENSITIVE;
				else if
 ("DOTALL".equals(s)) f |= Pattern.DOTALL;
			}
		}
		return f;
	}

	static Map<String, Entry> entries() {
		return entries;
	}

}
