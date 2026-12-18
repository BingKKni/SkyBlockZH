package io.github.bingkkni.skyzh.text;

import io.github.bingkkni.skyzh.CurrencyName;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * One record from {@code original_text/}, compiled into something that can be matched against live
 * text and rendered back out in Chinese.
 *
 * <p>A record is a list of <em>fragments</em>. A line with no {@code segments} array is one
 * fragment; a line that changes colour mid-sentence is one fragment per colour run, which is what
 * the {@code segments} array in the data files describes. Each fragment carries its own Chinese and,
 * where the two languages disagree about order, its own position in the finished sentence — so a
 * sentence whose word order is reversed still ends up with the right words in the right colours. The
 * fragment is the unit that keeps a colour, a placeholder and the words between them tied together.
 *
 * <p>Placeholders ({@code %s}, {@code %1$s}) become capture groups. Whatever they capture is copied
 * from the live text verbatim, with its own colours: player names, ordinary {@code item_name}s and
 * numbers are never translated. Opt-in {@code guide_item_name} and {@code loot_item_name} types are exceptions:
 * SkyBlock Guide task sentences may reuse an exact item translation already present in the corpus.
 */
public final class TranslationEntry {
	/** One source segment and its target; null target means omit, null order means source order. */
	public record Segment(String source, String target, Integer order) {
		public Segment(String source, String target) {
			this(source, target, null);
		}
	}

	/** The declared type and optional example belong to the same placeholder number. */
	public record Argument(String type, String example, boolean item, boolean mob) {
		public static final Argument UNSPECIFIED = new Argument("", "", false, true);

		public Argument(String type, String example) { this(type, example, false, true); }

		public Argument {
			type = Objects.requireNonNullElse(type, "");
			example = Objects.requireNonNullElse(example, "");
		}
	}

	/** Authored source/target ranges of an item reference, resolved only within an accepted match. */
	public enum ReferenceKind { ITEM, MOB, MAP, CURRENCY }

	public record ItemReference(String text, String zh, int sourceOccurrence, int targetOccurrence,
		int targetSegment, List<String> sourceRecords, String sourceTemplate, boolean emit, ReferenceKind kind, CurrencyName currency) {
		public ItemReference(String text, String zh) { this(text, zh, -1, -1, -1, List.of(), "", true, ReferenceKind.ITEM, null); }
		public ItemReference { sourceRecords = List.copyOf(sourceRecords); }
	}

	private record SourceBoundary(int precedingArgument, Pattern literalPrefix) {}
	private record SourceSpan(SourceBoundary start, SourceBoundary end) {}
	private record ReferenceRange(ItemReference reference, List<SourceSpan> sources, int occurrence, int start, int end) {}
	private record ItemRange(ReferenceRange range, boolean first, List<Piece> fallback) implements Piece {}

	public record Options(boolean continuation, String layout, Set<String> excludedTexts, String chatJoinNext,
		List<ItemReference> itemReferences, boolean itemName) {
		public static final Options DEFAULT = new Options(false, "", Set.of(), "");

		public Options(boolean continuation, String layout, Set<String> excludedTexts, String chatJoinNext) {
			this(continuation, layout, excludedTexts, chatJoinNext, List.of(), false);
		}

		public Options(boolean continuation, String layout, Set<String> excludedTexts, String chatJoinNext,
			List<ItemReference> references) {
			this(continuation, layout, excludedTexts, chatJoinNext, references, false);
		}

		public Options {
			itemReferences = List.copyOf(itemReferences);
			layout = Objects.requireNonNullElse(layout, "");
			excludedTexts = Set.copyOf(excludedTexts);
			chatJoinNext = Objects.requireNonNullElse(chatJoinNext, "");
		}
	}

	/** Compiler input grouped by segment, placeholder and rendering policy. */
	public record Definition(
		String id, String sourceFile, List<Segment> segments, Map<Integer, Argument> arguments, Options options
	) {
		public Definition {
			segments = List.copyOf(segments);
			arguments = Map.copyOf(arguments);
			Objects.requireNonNull(options);
		}
	}

	/**
	 * A run of the source line that shares one colour, together with the Chinese for that run.
	 *
	 * @param group     the capture group covering the whole run
	 * @param argGroups the capture groups of this run's own placeholders, whose contents are the
	 *                  server's values rather than the record's words
	 */
	private record Fragment(
		List<Piece> pieces, List<Piece> originalPieces, boolean translated, boolean omitted, int group, int[] argGroups, int order,
		boolean explicitOrder
	) {}

	/** One matched line whose fragments should be drawn together with another matched line. */
	public record Matched(TranslationEntry entry, StyledText source, MatchResult match) {}

	private sealed interface Piece {}

	private record Literal(String text) implements Piece {}

	private record Arg(int index) implements Piece {}


	private static final Pattern PLACEHOLDER = Pattern.compile("%(?:(\\d+)\\$)?[sd]|%%");
	private static final Pattern LEADING_COUNT = Pattern.compile("^[0-9][0-9,.]*(?:[kKmMbB])?\\s+");

	private final String id;
	private final String sourceFile;
	/** Shared per definition; unused templates never allocate a compiled regex graph. */
	private static final class LazyPattern {
		private final String expression;
		private volatile Pattern compiled;

		LazyPattern(String expression) { this.expression = expression; }

		Pattern get() {
			Pattern result = this.compiled;
			if (result == null) synchronized (this) {
				result = this.compiled;
				if (result == null) this.compiled = result = Pattern.compile(this.expression, Pattern.DOTALL);
			}
			return result;
		}
	}

	/** Exact records already know every fragment boundary; neither Pattern nor Matcher is needed. */
	private record ExactMatch(String text, int[] ends) implements MatchResult {
		@Override public int start() { return 0; }
		@Override public int end() { return this.text.length(); }
		@Override public String group() { return this.text; }
		@Override public int groupCount() { return this.ends.length - 1; }
		@Override public int start(int group) { return group == 0 ? 0 : this.ends[group - 1]; }
		@Override public int end(int group) { return group == 0 ? end() : this.ends[group]; }
		@Override public String group(int group) { return this.text.substring(start(group), end(group)); }
	}

	// The old fixed table supported slots 0..63; never size an array from unbounded pack input.
	private static final int MAX_ARGUMENT = 63;
	private static final int[] NO_GROUPS = new int[0];
	private final LazyPattern pattern;
	private final ExactMatch exact;
	private final boolean requiresLetter;
	private final List<Fragment> fragments;
	private final int[] argGroups;
	/** What each capture group is allowed to hold, so a value cannot swallow a sentence. */
	private final Map<Integer, Capture> captures;
	/** The declared {@code placeholders[].type} of each argument, for {@link TermTable}. */
	private final Map<Integer, String> argTypes;
	private final Set<Integer> itemArguments;
	/** {@code mob_name} placeholders that hold a pet or a rabbit, which the mob switch leaves alone. */
	private final Set<Integer> notMobArguments;
	private final List<ItemReference> itemReferences;
	private final boolean itemName;
	private final boolean checkItemCatalog;
	/**
	 * The character families of each group's declared {@code example}, so a value cannot swallow a
	 * value of another kind. Absent for groups whose record wrote no example. @see ValueShape
	 */
	private final Map<Integer, Integer> shapes;
	private final boolean continuation;
	private final String layout;
	/** The exact next line that may join this record inside one chat component, or empty. */
	private final String chatJoinNext;
	private final int specificity;
	/** The record's English with its fragments joined and its placeholders still in it. */
	private final String template;
	/** Exact canonical inputs this template must decline; not a global no-translation rule. */
	private final Set<String> excludedTexts;
	/** A literal substring every successful match contains, including singular variants. */
	private final String anchor;

	private TranslationEntry(
		Definition definition, LazyPattern pattern, ExactMatch exact, boolean requiresLetter, List<Fragment> fragments, int[] argGroups,
		Map<Integer, Capture> captures, Map<Integer, String> argTypes, Map<Integer, Integer> shapes,
		int specificity, String template, String anchor
	) {
		this.id = definition.id();
		this.sourceFile = definition.sourceFile();
		this.pattern = pattern;
		this.exact = exact;
		this.requiresLetter = requiresLetter;
		this.fragments = fragments;
		this.argGroups = argGroups;
		this.captures = captures;
		this.argTypes = argTypes;
		this.itemArguments = definition.arguments().entrySet().stream().filter(e -> e.getValue().item())
			.map(Map.Entry::getKey).collect(java.util.stream.Collectors.toUnmodifiableSet());
		this.notMobArguments = definition.arguments().entrySet().stream().filter(e -> !e.getValue().mob())
			.map(Map.Entry::getKey).collect(java.util.stream.Collectors.toUnmodifiableSet());
		this.itemReferences = definition.options().itemReferences();
		this.itemName = definition.options().itemName();
		this.checkItemCatalog = this.sourceFile.contains("/GUI_Item/") || this.sourceFile.startsWith("_shared/");
		this.shapes = shapes;
		this.continuation = definition.options().continuation();
		this.layout = definition.options().layout();
		this.chatJoinNext = definition.options().chatJoinNext();
		this.specificity = specificity;
		this.template = template;
		this.excludedTexts = definition.options().excludedTexts();
		this.anchor = anchor;
	}

	/** Shares compiled, immutable structures while retaining this occurrence's diagnostic identity. */
	TranslationEntry identifiedBy(String id, String sourceFile, boolean checkItemCatalog) {
		return new TranslationEntry(this, id, sourceFile, checkItemCatalog);
	}

	private TranslationEntry(TranslationEntry shared, String id, String sourceFile, boolean checkItemCatalog) {
		this.id = id;
		this.sourceFile = sourceFile;
		this.pattern = shared.pattern;
		this.exact = shared.exact;
		this.requiresLetter = shared.requiresLetter;
		this.fragments = shared.fragments;
		this.argGroups = shared.argGroups;
		this.captures = shared.captures;
		this.argTypes = shared.argTypes;
		this.itemArguments = shared.itemArguments;
		this.notMobArguments = shared.notMobArguments;
		this.itemReferences = shared.itemReferences;
		this.itemName = shared.itemName;
		this.checkItemCatalog = checkItemCatalog;
		this.shapes = shared.shapes;
		this.continuation = shared.continuation;
		this.layout = shared.layout;
		this.chatJoinNext = shared.chatJoinNext;
		this.specificity = shared.specificity;
		this.template = shared.template;
		this.excludedTexts = shared.excludedTexts;
		this.anchor = shared.anchor;
	}

	Object compiledIdentity() {
		return this.fragments;
	}

	boolean requiresLetter() { return this.requiresLetter; }

	String anchor() {
		return this.anchor;
	}

	/**
	 * Compiles one record, or returns {@code null} for a record that cannot usefully translate
	 * anything.
	 *
	 * <p>Records are dropped rather than half-applied when nothing has been translated yet — the
	 * corpus is largely unfilled and an empty {@code zh} means "still English", never "erase this
	 * line" — or when the template has no word of its own outside its placeholders.
	 *
	 * <p>A {@code null} target is the corpus's {@code "omit": true} on a segment. English puts the
	 * head of a phrase first and Chinese puts it last, so "Long live the <b>Fallen Star</b>!!!!" is
	 * "<b>陨落之星</b>万岁!!!!" — three colour runs in the English, but the first one has nothing of its
	 * own to say in Chinese; its words moved into the run after it. Without a way to say that, the
	 * choice is to leave the run in English ("Long live the 陨落之星万岁!!!!") or to flatten the line to
	 * one colour and lose the highlight the server put on the name. Both are worse.
	 *
	 * <p>That second rule applies only to records that have a placeholder, and is stricter than it
	 * looks. A template like {@code "%s: %s"} does have literal text, the colon, but it matches
	 * <em>every</em> line on its surface that contains one, so it answers for lines it knows nothing
	 * about and shadows the records that were written for them. Requiring a letter is requiring the
	 * record to be about some particular sentence; punctuation alone is a shape, and shapes belong in
	 * {@link LineShape}. A record with no placeholder cannot shadow anything — it matches its own text
	 * and nothing else — so Dalir's {@code "✆ ..."} is allowed to become {@code "✆ ……"}.
	 *
	 * @param definition segments stay in source order; their optional order controls drawing only.
	 *                   Placeholder types bound captures, and examples further constrain raw values.
	 */
	public static TranslationEntry compile(Definition definition) {
		List<Segment> segments = definition.segments();
		boolean continuation = definition.options().continuation();

		if (segments.isEmpty()) {
			return null;
		}

		// Matching and live text use the same canonical spelling of server font icons.
		List<String> sources = segments.stream().map(segment -> Glyphs.canonical(segment.source())).toList();

		boolean anyTranslated = false;
		boolean anyWordOfItsOwn = false;
		boolean anyPlaceholder = false;
		boolean requiresLetter = false;
		int literals = 0, maxArgument = 0;
		int[] nextSourceArgument = {1};
		List<List<Piece>> sourcePieces = new ArrayList<>();

		for (int i = 0; i < sources.size(); i++) {
			String target = segments.get(i).target();

			if (target != null && !target.isEmpty()) {
				anyTranslated = true;
			}

			List<Piece> pieces = parse(sources.get(i), nextSourceArgument);
			sourcePieces.add(pieces);
			for (Piece piece : pieces) {
				if (piece instanceof Literal literal) {
					literals += literal.text().length();
					anyWordOfItsOwn |= literal.text().chars().anyMatch(TranslationEntry::isWordOfItsOwn);
					requiresLetter |= literal.text().codePoints().anyMatch(Character::isLetter);
				} else if (piece instanceof Arg arg) {
					anyPlaceholder = true;
					maxArgument = Math.max(maxArgument, arg.index());
				}
			}
		}

		// A continuation line has no Chinese of its own by design — its sentence was folded into the
		// line above — so "nothing translated" is exactly what it should look like, and it still has
		// to be compiled so the tooltip can recognise and remove it.
		if ((!anyTranslated && !continuation) || (anyPlaceholder && !anyWordOfItsOwn)) {
			return null;
		}

		StringBuilder regex = anyPlaceholder ? new StringBuilder("^") : null;
		StringBuilder exactText = anyPlaceholder ? null : new StringBuilder();
		int[] exactEnds = anyPlaceholder ? null : new int[sources.size() + 1];
		List<Fragment> fragments = new ArrayList<>();
		int[] targetArg = { 1 };
		int[] argGroups = anyPlaceholder ? new int[maxArgument + 1] : NO_GROUPS;
		Map<Integer, Capture> captures = new HashMap<>();
		Map<Integer, String> typeByGroup = new HashMap<>();
		Map<Integer, Integer> shapeByGroup = new HashMap<>();
		int group = 0;
		String anchor = "";
		List<ReferenceRange> referenceRanges = referenceRanges(definition);
		int targetOffset = 0;

		for (int i = 0; i < sources.size(); i++) {
			group++;
			int fragmentGroup = group;
			List<Integer> fragmentArgs = new ArrayList<>();
			if (regex != null) regex.append('(');

			for (Piece piece : sourcePieces.get(i)) {
				if (piece instanceof Literal literal) {
					if (regex != null) regex.append(eitherNumber(literal.text()));
					else exactText.append(literal.text());
					String required = requiredLiteral(literal.text());
					if (required.length() > anchor.length()) {
						anchor = required;
					}
				} else if (piece instanceof Arg arg) {
					group++;
					fragmentArgs.add(group);

					if (arg.index() < argGroups.length && argGroups[arg.index()] == 0) {
						argGroups[arg.index()] = group;
					}

					// Lazy, so the literals around it decide where the value ends rather than the
					// value swallowing the rest of the line, and bounded to the kind of value the
					// corpus said sits here — see Capture for what went wrong when it was not.
					Argument argument = definition.arguments().getOrDefault(arg.index(), Argument.UNSPECIFIED);
					String type = argument.type();
					Capture capture = Capture.of(type);
					captures.put(group, capture);
					typeByGroup.put(group, type);

					// Only where the type has left the question open. NUMBER, TIER, PLAYER and the rest
					// already say what they hold in their own regex, and an example that disagreed with
					// one of those would be a corpus mistake rather than a bound worth enforcing.
					//
					// And only when the example is a value this placeholder would itself accept. Some
					// examples are written to show a translator the whole of what the server can send —
					// Rhys lists all seven Enchanted materials he takes — which is past what PHRASE
					// allows and so was never matchable anyway. Binding to one of those would leave the
					// record refusing every line including its own, which is worse than not binding: the
					// point of this is to stop a record answering too widely, not to stop it answering.
					String example = argument.example();

					if (capture == Capture.PHRASE && example != null && !example.isEmpty()
						&& capture.accepts(example)) {
						shapeByGroup.put(group, ValueShape.of(example));
					}

					regex.append('(').append(capture.regex()).append(')');
				}
			}

			if (regex != null) regex.append(')');
			else exactEnds[i + 1] = exactText.length();

			Segment segment = segments.get(i);
			String target = segment.target();
			boolean omitted = target == null;
			boolean translated = !omitted && !target.isEmpty();
			boolean ordered = segment.order() != null;
			int targetNextArg = targetArg[0];
			List<Piece> targetPieces = translated ? parse(target, targetArg) : List.of();
			List<Piece> disabledPieces = translated
				? rangePieces(target, new int[] {targetNextArg}, referenceRanges, targetOffset) : List.of();
			targetOffset += target == null ? 0 : target.length();
			fragments.add(new Fragment(
				disabledPieces, targetPieces,
				translated, omitted, fragmentGroup,
				fragmentArgs.isEmpty() ? NO_GROUPS : fragmentArgs.stream().mapToInt(Integer::intValue).toArray(), ordered ? segment.order() : i,
				ordered
			));

			if (!translated) {
				// A run left in English still consumes its placeholders' numbering, so the fragment
				// after it lines up with the right captures.
				parse(sources.get(i), targetArg);
			}
		}

		if (regex != null) regex.append('$');

		return new TranslationEntry(
			definition, regex == null ? null : new LazyPattern(regex.toString()),
			regex == null ? new ExactMatch(exactText.toString(), exactEnds) : null, requiresLetter, List.copyOf(fragments),
			argGroups, Map.copyOf(captures), Map.copyOf(typeByGroup), Map.copyOf(shapeByGroup),
			literals, String.join("", sources), anchor
		);
	}

	/**
	 * Words a plural {@code s} may not be taken off, because it was never a plural.
	 *
	 * <p>Words ending in a doubled {@code s} are handled by the rule itself — Boss, Class, Progress,
	 * Success — so what is left here is the short ones that happen to end in one.
	 */
	private static final Set<String> NOT_PLURAL = Set.of(
		"is", "was", "has", "this", "his", "its", "us", "as", "yes", "gas", "plus", "minus", "versus",
		"bonus", "status", "always", "perhaps", "towards", "upwards", "downwards"
	);

	/**
	 * A template's literal text as a regex that accepts the singular of its plural words too.
	 *
	 * <p>Hypixel writes the count and the noun in agreement: {@code Bits: 53,998} on one profile and
	 * {@code Bit: 1} on a new one, {@code +3,598 items} in one second and {@code +1 item} in the next.
	 * Those are two different strings and a record only ever spells one of them, so the line the count
	 * happens to be 1 on stays English — which is the sort of bug nobody reports because it is gone by
	 * the time you look again.
	 *
	 * <p>Chinese has no plural, so both spellings have the same translation and there is nothing for a
	 * translator to decide: the {@code s} is simply made optional. Only on records that have a
	 * placeholder, because a record without one is found by exact text in a hash map and a looser
	 * pattern could not be reached anyway.
	 *
	 * <p>The loosening is deliberately allowed to be broad rather than only next to the number,
	 * because {@code "Bits: %s"} puts the noun on the far side of a colon and any rule about adjacency
	 * would have to guess how far. What keeps it honest is the corpus check: {@code checkTranslations}
	 * feeds every record its own text back and insists that record still wins, so a pair of records
	 * that differ only by one {@code s} fails the build instead of silently answering for each other.
	 */
	public static String eitherNumber(String literal) {
		StringBuilder regex = new StringBuilder(literal.length() + 8);
		int i = 0;

		while (i < literal.length()) {
			int start = i;

			while (i < literal.length() && isAsciiLetter(literal.charAt(i))) {
				i++;
			}

			if (i > start) {
				String word = literal.substring(start, i);

				if (isPlural(word)) {
					regex.append(Pattern.quote(word.substring(0, word.length() - 1))).append("[sS]?");
				} else {
					regex.append(Pattern.quote(word));
				}

				continue;
			}

			// Not a letter, so it cannot be part of a word: punctuation, a space, an icon.
			int step = Character.isHighSurrogate(literal.charAt(i)) && i + 1 < literal.length() ? 2 : 1;
			regex.append(Pattern.quote(literal.substring(i, i + step)));
			i += step;
		}

		return regex.toString();
	}

	/** Split at every optional plural s: an anchor must be present with or without that letter. */
	private static String requiredLiteral(String literal) {
		String best = "";
		int from = 0;
		int cursor = 0;
		while (cursor < literal.length()) {
			int start = cursor;
			while (cursor < literal.length() && isAsciiLetter(literal.charAt(cursor))) cursor++;
			if (cursor == start) {
				cursor++;
			} else if (isPlural(literal.substring(start, cursor))) {
				if (cursor - 1 - from > best.length()) best = literal.substring(from, cursor - 1);
				from = cursor;
			}
		}
		if (literal.length() - from > best.length()) best = literal.substring(from);
		// Bounded trie depth keeps scanning proportional to input length even for very long lore.
		return best.substring(0, Math.min(best.length(), 24));
	}

	private static boolean isPlural(String word) {
		char last = word.charAt(word.length() - 1);

		return word.length() >= 3
			&& (last == 's' || last == 'S')
			&& Character.toLowerCase(word.charAt(word.length() - 2)) != 's'
			&& !NOT_PLURAL.contains(word.toLowerCase(Locale.ROOT));
	}

	private static boolean isAsciiLetter(char c) {
		return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
	}

	/**
	 * Whether this character makes a template about some particular sentence.
	 *
	 * <p>A letter obviously does. So does a symbol: the sidebar's zone row is {@code "⏣ %s"} and
	 * nothing else on that surface begins with ⏣, which makes the mark every bit as identifying as a
	 * word — and there is no word to be had, since the whole row is the place name. What must not
	 * qualify is ASCII punctuation and spacing, because {@code "%s: %s"} is a shape that fits every
	 * labelled row on a surface and would answer for all of them.
	 *
	 * <p>Public because the runtime capture asks the same question before it generalises two lines
	 * into one template: a merge that leaves nothing but placeholders and ASCII punctuation produces
	 * a record this method would then refuse to compile, which is a capture file nobody can use. One
	 * definition, so the two cannot drift apart.
	 */
	public static boolean isWordOfItsOwn(int c) {
		return Character.isLetter(c) || (c > 0x7F && !Character.isDigit(c) && !Character.isWhitespace(c));
	}

	private static List<Piece> parse(String template, int[] nextArg) {
		List<Piece> pieces = new ArrayList<>();
		Matcher matcher = PLACEHOLDER.matcher(template);
		int cursor = 0;

		while (matcher.find()) {
			if (matcher.start() > cursor) {
				pieces.add(new Literal(template.substring(cursor, matcher.start())));
			}

			if (matcher.group().equals("%%")) {
				pieces.add(new Literal("%"));
			} else {
				String explicit = matcher.group(1);
				int argument = explicit != null ? Integer.parseInt(explicit) : nextArg[0]++;
				if (argument > MAX_ARGUMENT) throw new IllegalArgumentException("占位符编号不能超过 " + MAX_ARGUMENT);
				pieces.add(new Arg(argument));
			}

			cursor = matcher.end();
		}

		if (cursor < template.length()) {
			pieces.add(new Literal(template.substring(cursor)));
		}

		return pieces;
	}

	/** Select ranges in authored templates, before any player value or Chinese is rendered. */
	private static List<ReferenceRange> referenceRanges(Definition definition) {
		List<Segment> segments = definition.segments();
		String target = segments.stream().map(s -> s.target() == null ? "" : s.target()).collect(java.util.stream.Collectors.joining());
		String source = segments.stream().map(Segment::source).collect(java.util.stream.Collectors.joining());
		List<ReferenceRange> candidates = new ArrayList<>();
		for (ItemReference ref : definition.options().itemReferences()) {
			if (ref.text().isBlank() || ref.zh().isBlank()) throw new IllegalArgumentException("空 item_refs: " + ref);
			String sourceTemplate = ref.sourceTemplate().isEmpty() ? source : ref.sourceTemplate();
			List<SourceSpan> patterns = new ArrayList<>();
			int from = 0;
			while (from <= sourceTemplate.length() - ref.text().length()) {
				int at = sourceTemplate.indexOf(ref.text(), from);
				if (at < 0) break;
				from = at + ref.text().length();
				patterns.add(new SourceSpan(sourceBoundary(sourceTemplate, at), sourceBoundary(sourceTemplate, from)));
			}
			if (patterns.isEmpty() || ref.sourceOccurrence() >= patterns.size())
				throw new IllegalArgumentException("无源或越界的 item_refs: " + ref);
			int offset = 0, occurrence = 0, found = 0;
			for (int segmentIndex = 0; segmentIndex < segments.size(); segmentIndex++) {
				String zh = segments.get(segmentIndex).target();
				if (zh == null) continue;
				// A selector may cross adjacent target colour runs, but never starts in an omitted run.
				if (ref.targetSegment() < 0 || ref.targetSegment() == segmentIndex) {
					for (int at = offset; at < offset + zh.length();) {
						at = target.indexOf(ref.zh(), at);
						if (at < 0 || at >= offset + zh.length()) break;
						int current = occurrence++;
						if (ref.targetOccurrence() < 0 || ref.targetOccurrence() == current) {
							sourceBoundary(target, at);
							sourceBoundary(target, at + ref.zh().length());
							candidates.add(new ReferenceRange(ref, List.copyOf(patterns), current, at, at + ref.zh().length()));
							found++;
						}
						at += ref.zh().length();
					}
				}
				offset += zh.length();
			}
			if (found == 0) throw new IllegalArgumentException("无译文或越界的 item_refs: " + ref);
		}
		// Existing long names own their whole target before a shorter root can consume it.
		candidates.sort(java.util.Comparator.comparingInt(ReferenceRange::start)
			.thenComparing(java.util.Comparator.comparingInt(ReferenceRange::end).reversed()));
		List<ReferenceRange> ranges = new ArrayList<>();
		int end = -1;
		for (ReferenceRange range : candidates) {
			if (range.start() >= end) { ranges.add(range); end = range.end(); }
			else if (range.reference().targetOccurrence() >= 0)
				throw new IllegalArgumentException("重叠的精确 item_refs: " + range.reference());
		}
		return List.copyOf(ranges);
	}

	/** Locate a template boundary relative to the preceding existing argument capture. */
	private static SourceBoundary sourceBoundary(String template, int offset) {
		Matcher tokens = PLACEHOLDER.matcher(template);
		int preceding = -1, literalStart = 0;
		while (tokens.find()) {
			if (tokens.start() < offset && offset < tokens.end())
				throw new IllegalArgumentException("item_refs 边界不能拆开占位符: " + template);
			if (tokens.end() > offset) break;
			if (!tokens.group().equals("%%")) { preceding++; literalStart = tokens.end(); }
		}
		String literal = Glyphs.canonical(template.substring(literalStart, offset).replace("%%", "%"));
		return new SourceBoundary(preceding, Pattern.compile(template.contains("%") ? eitherNumber(literal) : Pattern.quote(literal)));
	}

	private static int sourceOffset(SourceBoundary boundary, StyledText source, List<Integer> argumentEnds) {
		int from = boundary.precedingArgument() < 0 ? 0 : argumentEnds.get(boundary.precedingArgument());
		Matcher literal = boundary.literalPrefix().matcher(source.canonical());
		literal.region(from, source.length());
		return literal.lookingAt() ? literal.end() : -1;
	}

	private static List<Piece> rangePieces(String target, int[] nextArg, List<ReferenceRange> ranges, int offset) {
		List<Piece> result = new ArrayList<>();
		int cursor = 0;
		for (ReferenceRange range : ranges) {
			int start = Math.max(0, range.start() - offset), end = Math.min(target.length(), range.end() - offset);
			if (start >= end) continue;
			result.addAll(parse(target.substring(cursor, start), nextArg));
			result.add(new ItemRange(range, range.start() >= offset, parse(target.substring(start, end), nextArg)));
			cursor = end;
		}
		result.addAll(parse(target.substring(cursor), nextArg));
		return List.copyOf(result);
	}

	/** Whether the player's name switches return this range to the server's English. */
	private static boolean restored(ItemRange range) {
		ItemReference ref = range.range().reference();
		return switch (ref.kind()) {
			case ITEM -> !ItemNamePolicy.enabled() || ref.currency() != null && (ref.currency().mask() & ItemNamePolicy.disabledCurrencies()) != 0;
			case MOB -> !ItemNamePolicy.mobNames();
			case MAP -> !ItemNamePolicy.maps() && !ItemNamePolicy.islandException(ref.text());
			case CURRENCY -> ref.currency() == null ? ItemNamePolicy.disabledCurrencies() != 0
				: (ItemNamePolicy.disabledCurrencies() & ref.currency().mask()) != 0;
		};
	}

	private static Component originalRange(List<Matched> matches, Matched owner, ReferenceRange range) {
		ItemReference ref = range.reference();
		MutableComponent joined = Component.empty();
		List<Matched> sources = new ArrayList<>();
		if (ref.sourceRecords().isEmpty()) sources.add(owner);
		else for (String id : ref.sourceRecords()) {
			Matched source = matches.stream().filter(m -> m.entry().id().equals(id)
				&& m.entry().sourceFile().equals(owner.entry().sourceFile())).findFirst().orElse(null);
			if (source == null) return null;
			sources.add(source);
		}
		List<Integer> argumentEnds = new ArrayList<>();
		for (Matched source : sources) {
			if (!joined.getString().isEmpty()) joined.append(Component.literal(" ").setStyle(source.source().styleAt(0)));
			int offset = joined.getString().length();
			for (Fragment fragment : source.entry().fragments) for (int group : fragment.argGroups())
				argumentEnds.add(offset + source.match().end(group));
			joined.append(source.source().slice(0, source.source().length()));
		}
		StyledText source = StyledText.of(joined);
		int occurrence = ref.sourceOccurrence() < 0 ? Math.min(range.occurrence(), range.sources().size() - 1) : ref.sourceOccurrence();
		SourceSpan span = range.sources().get(occurrence);
		int start = sourceOffset(span.start(), source, argumentEnds), end = sourceOffset(span.end(), source, argumentEnds);
		if (start < 0 || end <= start) return null;
		if (ref.kind() == ReferenceKind.CURRENCY && ref.currency() == null) {
			// A "%s Powder"/"%s Essence" range belongs to the currency in the live capture.
			var currency = CurrencyName.of(source.plain().substring(start, end));
			if (currency == null || (currency.mask() & ItemNamePolicy.disabledCurrencies()) == 0) return null;
		}
		return source.slice(start, end);
	}

	public String id() {
		return this.id;
	}

	public String sourceFile() {
		return this.sourceFile;
	}

	/**
	 * The record's English, fragments joined, placeholders still in it — the text this record was
	 * filed under. Reported rather than re-derived so a diagnostic can say which record <em>nearly</em>
	 * answered for a line: a corpus entry that differs from the live text by one invisible character
	 * is the single hardest failure in this project to see, and naming both sides is the whole fix.
	 */
	public String template() {
		return this.template;
	}

	public Set<String> excludedTexts() {
		return this.excludedTexts;
	}

	/** Whether this line is the tail of a sentence that was folded into the line before it. */
	public boolean continuation() {
		return this.continuation;
	}

	/** The exact next record that may join this line inside one server chat component. */
	public String chatJoinNext() {
		return this.chatJoinNext;
	}

	/** {@code "center_chat_banner"} for the handful of announcements the server centres by hand. */
	public String layout() {
		return this.layout;
	}

	/**
	 * How much of this record's template is its own words rather than placeholders, in characters.
	 *
	 * <p>Two records can both match one line — {@code "Remaining: %s"} and
	 * {@code "Remaining: %s goblin(s)"} both fit "Remaining: 3 goblin(s)" — and the one that spelled
	 * more of the line out is the one that was written for it. See {@link TranslationIndex#lookup}.
	 */
	public int specificity() {
		return this.specificity;
	}

	/**
	 * The match for this line, or {@code null} when this record does not answer for it.
	 *
	 * <p>Two conditions, not one. The pattern has to fit, and every value it caught has to look like
	 * the kind of value the record said sits there — see {@link Capture}. A record that fits the
	 * characters but not the meaning is worse than no record at all, because it silently replaces a
	 * sentence with the translation of something else.
	 */
	public MatchResult match(String plain) {
		if (this.exact != null) return this.exact.text().equals(plain) && accepts(this.exact) ? this.exact : null;
		Matcher match = this.pattern.get().matcher(plain);

		return match.matches() && accepts(match) ? match : null;
	}

	/** Whether every placeholder caught something of the kind it was declared to hold. */
	public boolean accepts(MatchResult match) {
		if (this.excludedTexts.contains(match.group())) {
			return false;
		}

		for (Map.Entry<Integer, Capture> capture : this.captures.entrySet()) {
			int group = capture.getKey();

			// A known suffix is not enough: Frozen Blaze Table combines two valid words into an
			// unknown item. Family-name templates may only answer for a complete catalog identity.
			if (capture.getValue() == Capture.ITEM_PART && !ItemNames.isBaseName(match.group())) return false;
			if (match.start(group) >= 0 && !capture.getValue().accepts(match.group(group))) {
				return false;
			}
		}

		for (Map.Entry<Integer, Integer> shape : this.shapes.entrySet()) {
			int group = shape.getKey();

			if (match.start(group) < 0) {
				continue;
			}

			String value = match.group(group);

			// An empty value is Hypixel drawing an unset part or a zero-length prefix, which Capture
			// already allows for; there is no kind to disagree with.
			if (!value.isEmpty() && !ValueShape.agrees(shape.getValue(), ValueShape.of(value))) {
				return false;
			}
		}

		return true;
	}

	/**
	 * Builds the Chinese line, taking its colours from {@code source} at the position each fragment
	 * matched.
	 *
	 * <p>Reading colour off the live text rather than out of the data file is deliberate. Hypixel
	 * recolours things between updates, and a {@code raw} field recorded in July is a guess by
	 * August; the text on screen right now never is.
	 *
	 * <p>Fragments are written out in the order the <em>Chinese</em> reads them, which is the English
	 * order for all but a handful of records — see {@link #renderJoined}. Where each fragment matched, and
	 * therefore what colour it takes, does not depend on that order at all.
	 */
	public MutableComponent render(StyledText source, MatchResult match, TermTable terms) {
		return renderJoined(List.of(new Matched(this, source, match)), terms, null, false);
	}

	/** Display formatting runs while restored item ranges are still known. */
	public MutableComponent renderDisplay(StyledText source, MatchResult match, TermTable terms) {
		return renderJoined(List.of(new Matched(this, source, match)), terms, null, true);
	}

	/** Finds translated item references without adding anything to the rendered text. */
	public boolean hasTranslatedItemReference(StyledText source, MatchResult match, TermTable terms) {
		boolean[] found = {false};
		renderJoined(List.of(new Matched(this, source, match)), terms, () -> found[0] = true, false);
		return found[0];
	}

	/**
	 * Builds one Chinese sentence out of fragments matched on several lore lines.
	 *
	 * <p>The ordinary line renderer is the one-line case of this method. Tooltip lore can hand in the
	 * head plus its {@code continuation} tails, so {@code segments[].order} may refer to the combined
	 * fragment list instead of just the record it was written on. A tail fragment then keeps the colour
	 * it had on the tail line while moving to wherever Chinese needs it.
	 */
	public static MutableComponent renderJoined(List<Matched> matches, TermTable terms) {
		return renderJoined(matches, terms, null, false);
	}

	public static MutableComponent renderJoinedDisplay(List<Matched> matches, TermTable terms) {
		return renderJoined(matches, terms, null, true);
	}

	private static MutableComponent renderJoined(List<Matched> matches, TermTable terms, Runnable translatedItem,
		boolean display) {
		record Part(Matched matched, Fragment fragment) {}

		if (!ItemNamePolicy.enabled() && matches.size() == 1 && matches.getFirst().entry().isItemName(matches.getFirst().source())) {
			StyledText source = matches.getFirst().source();
			return source.slice(0, source.length());
		}
		List<Part> parts = new ArrayList<>();

		for (Matched matched : matches) {
			for (Fragment fragment : matched.entry().fragments) {
				parts.add(new Part(matched, fragment));
			}
		}

		if (parts.stream().anyMatch(part -> part.fragment().explicitOrder())) {
			parts.sort((left, right) -> Integer.compare(left.fragment().order(), right.fragment().order()));
		}

		record RangeUse(Matched matched, ReferenceRange range) {}
		Map<RangeUse, Component> originals = new HashMap<>();
		boolean allNames = ItemNamePolicy.enabled() && ItemNamePolicy.mobNames() && ItemNamePolicy.maps() && ItemNamePolicy.disabledCurrencies() == 0;
		if (!allNames) for (Part part : parts) for (Piece piece : part.fragment().pieces()) {
			if (piece instanceof ItemRange range && restored(range) && !originals.containsKey(new RangeUse(part.matched(), range.range())))
				originals.put(new RangeUse(part.matched(), range.range()), originalRange(matches, part.matched(), range.range()));
		}
		MutableComponent result = Component.empty();
		Style style = Style.EMPTY;
		Seam seam = new Seam(result);

		for (Part part : parts) {
			Matched matched = part.matched();
			TranslationEntry entry = matched.entry();
			StyledText source = matched.source();
			MatchResult match = matched.match();
			Fragment fragment = part.fragment();
			int start = match.start(fragment.group());
			int end = match.end(fragment.group());

			if (start >= 0 && start < source.length()) {
				style = wordStyle(source, match, fragment, start, end);
			}

			if (fragment.omitted()) {
				continue;
			}

			if (!fragment.translated()) {
				if (!entry.continuation()) {
					seam.append(source.slice(start, end), source.plain().substring(start, end), style);
				}
				continue;
			}

			String fragmentItem = translatedItem != null && start >= 0 && end > start
				? termEnglish(source.plain().substring(start, end).trim()) : null;
			MutableComponent frag = Component.empty();
			Seam inner = new Seam(frag);

			List<Piece> pieces = new ArrayList<>();
			for (Piece piece : allNames ? fragment.originalPieces() : fragment.pieces()) {
				if (piece instanceof ItemRange range && originals.get(new RangeUse(matched, range.range())) == null)
					pieces.addAll(range.fallback());
				else pieces.add(piece);
			}
			for (Piece piece : pieces) {
				if (piece instanceof Literal literal) {
					String text = Glyphs.restore(literal.text(), source.plain());

					// The gameplay name is substituted later; keep its animated live styles.
					Component literalSource = preservesName(text, source, start, end)
						? source.slice(start, end) : Component.literal(text).setStyle(style);
					inner.append(literalSource, text, style);
				} else if (piece instanceof ItemRange range) {
					if (range.first() && range.range().reference().emit()) {
						Component original = originals.get(new RangeUse(matched, range.range()));
						inner.appendItem(original, original.getString(), style);
					}

				} else if (piece instanceof Arg arg) {
					int group = entry.argumentGroup(arg);

					if (group > 0 && match.start(group) >= 0) {
						entry.append(inner, source, match, group, terms, style, fragmentItem == null ? translatedItem : null);
					}
				}
			}

			String written = frag.getString();

			if (fragmentItem != null && !written.isBlank()
				&& !written.trim().equals(source.plain().substring(start, end).trim())) {
				translatedItem.run();
			}

			seam.append(frag, written, style, inner.startsWithName, inner.endsWithName, inner.preserved);
		}

		// Search queries are opaque; separate duration captures are distinct readings/options.
		boolean opaque = matches.stream().anyMatch(m -> m.entry().argTypes.containsValue("search_query"));
		long durations = matches.stream().flatMap(m -> m.entry().captures.values().stream())
			.filter(c -> c == Capture.DURATION || c == Capture.DURATION_SPACED || c == Capture.DURATION_WORDS).count();
		boolean normalize = !opaque && durations <= 1;
		if (display && io.github.bingkkni.skyzh.SkyZHConfig.get().translateSkyBlockName && !seam.preserved.isEmpty()) {
			MutableComponent replaced = Translator.index().skyBlockName().apply(StyledText.of(result), seam.preserved);
			if (replaced != null) result = replaced;
			return normalize ? DurationText.normalize(result) : result;
		}
		MutableComponent formatted = normalize ? DurationText.normalize(result) : result;
		return display ? Translator.skyBlockName(formatted, io.github.bingkkni.skyzh.SkyZHConfig.get()) : formatted;
	}


	public List<ItemReference> itemReferences() { return this.itemReferences; }
	public boolean itemName() { return this.itemName; }
	public Set<Integer> itemArguments() { return this.itemArguments; }

	public boolean isItemName(StyledText source) {
		return this.itemName || this.checkItemCatalog && ItemNames.canonical(source.canonical()) != null;
	}

	private boolean notMobArgument(int group) {
		for (int index : this.notMobArguments) if (index < this.argGroups.length && this.argGroups[index] == group) return true;
		return false;
	}

	private boolean itemArgument(int group, String type, String value) {
		for (int index : this.itemArguments) if (index < this.argGroups.length && this.argGroups[index] == group) return true;
		return switch (type == null ? "" : type.toLowerCase(Locale.ROOT)) {
			case "item_name", "guide_item_name", "loot_item_name", "catalog_item_name", "loadout_item_name" -> true;
			case "recipe_target" -> ItemNames.canonical(value) != null;
			default -> false;
		};
	}

	/**
	 * Writes out one placeholder's value: its Chinese if the term table has some, otherwise the
	 * server's own text with the server's own colours.
	 *
	 * <p>Two things can change a value on its way to the screen, and they are asked in this order: the
	 * term table, which knows that {@code Royal Mines} is 皇家矿区; and the kind of value it is, which
	 * knows that the {@code th} of {@code 27th} is English grammar and does not come across — see
	 * {@link Capture#renderValue}. Everything else is copied through untouched, character for
	 * character, because a name is a name; {@code guide_item_name} and {@code loot_item_name} opt into
	 * reusing an already translated corpus item name.
	 */
	private void append(Seam seam, StyledText source, MatchResult match, int group, TermTable terms, Style style,
		Runnable translatedItem) {
		int start = match.start(group);
		int end = match.end(group);
		String value = source.plain().substring(start, end);
		String type = this.argTypes.get(group);
		if ((!ItemNamePolicy.enabled() && itemArgument(group, type, value)) || terms.preserveDisplayName(type, value)) {
			seam.appendItem(source.slice(start, end), value, style);
			return;
		}
		if ("loadout_item_name".equals(type) && ItemNames.isLoadoutReference(value)) {
			Component item = TooltipTranslator.translateItemNameAvailable(source.slice(start, end)).padded();
			seam.append(item, StyledText.of(item).plain(), style, true, true);
			return;
		}
		String translated = notMobArgument(group) ? terms.translateName(type, value) : terms.translate(type, value);
		String written = translated != null ? translated : Capture.of(type).renderValue(value);
		if ("player_or_self".equals(type) && "You".equals(value) && selfReference(source, start, end)) {
			written = "你";
		}

		if (written.equals(value)) {
			boolean name = Capture.of(type).nameShaped();
			seam.append(source.slice(start, end), value, style, name, name);
			return;
		}

		// The value's own colour, not the sentence's: SkyBlock draws the value in a colour of its
		// own far more often than not, and translating the word is no reason to repaint it.
		Style valueStyle = start < source.length() ? source.styleAt(start) : style;

		MutableComponent duration = translated == null ? Capture.of(type).renderDuration(source, start, end) : null;
		MutableComponent rendered = duration != null ? duration : Component.literal(written).setStyle(valueStyle);
		if (translatedItem != null && ("raw".equals(type) || "item_name".equals(type) || "loot_item_name".equals(type)
			|| "catalog_item_name".equals(type) || "recipe_target".equals(type))
			&& ItemNames.canonical(value) != null) {
			translatedItem.run();
		}

		// Translated names can still start/end with a numeral, e.g. 6th Anniversary -> 6 周年.
		boolean name = Capture.of(type).nameShaped();
		seam.append(rendered, rendered.getString(), valueStyle, name, name);
	}

	/**
	 * Dragon announcements write self-reference in the same magenta run as the action. A separately
	 * styled/clickable player called You remains a name. Unstyled logs provide no such evidence.
	 * Opted-in death templates use the same evidence in grey after the skull prefix.
	 * This is opt-in via player_or_self; ordinary player_name captures never change.
	 */
	private static boolean selfReference(StyledText source, int start, int end) {
		Style name = source.styleAt(start);
		String plain = source.canonical();
		boolean deathMessage = start == 2 && plain.startsWith("☠ ")
			&& name.getColor() != null && name.getColor().getValue() == 0xAAAAAA;
		boolean dragonMessage = start == 2 && plain.startsWith("☬ ")
			&& name.getColor() != null && name.getColor().getValue() == 0xFF55FF;
		if ((!deathMessage && !dragonMessage)
			|| name.getHoverEvent() != null || name.getClickEvent() != null) {
			return false;
		}
		int next = end;
		while (next < source.length() && source.plain().charAt(next) == ' ') next++;
		if (next == source.length() || !sameLook(name, source.styleAt(next))) return false;
		for (int i = start + 1; i < end; i++) {
			Style letter = source.styleAt(i);
			if (!sameLook(name, letter) || letter.getHoverEvent() != null || letter.getClickEvent() != null) return false;
		}
		return true;
	}

	/**
	 * The term-table spelling of a colour run, or {@code null} if it is not a name.
	 *
	 * <p>Gemma's "25 Diamond Essence" is one run, not a placeholder plus a name, so the leading
	 * count is stripped before the lookup. A run that is just a number must not become a term.
	 */
	private static String termEnglish(String english) {
		// The catalog also contains an item named X; lowercase x here is the quantity marker.
		if (english.equals("x")) {
			return null;
		}

		String key = ItemNames.canonical(english);

		if (key != null) {
			return key;
		}

		String stripped = LEADING_COUNT.matcher(english).replaceFirst("");

		return stripped.equals(english) ? null : ItemNames.canonical(stripped);
	}

	/**
	 * The joins between the pieces of a rendered line, which is where Chinese meets English.
	 *
	 * <p>Chinese typography puts a space between a Latin word and the characters around it, and the
	 * pieces on either side of a join come from different places — the record's own words on one
	 * side, whatever the server filled a placeholder with on the other — so neither the translator
	 * nor Hypixel is in a position to have written that space. Without it the screen reads
	 * "Amber宝石收集员" and "Royal Mines钛".
	 *
	 * <p>Only joins are considered, never the inside of a piece. A translator who wrote "2倍秘银粉末"
	 * meant exactly that, and a rule clever enough to space out the digit in the middle of it would
	 * be a rule rewriting somebody's finished translation.
	 *
	 * <p>Digits are deliberately not Latin here. "剩余: 3只哥布林" is how Chinese counts, and putting
	 * air around every number the server sends would space out the whole corpus. The exception is a
	 * digit on the edge of a captured <em>name</em>: the 2000 of "HydroCan™ Turbo 2000" or the 34 of a
	 * player's name is part of a word, so it meets Chinese the way that name's letters would.
	 */
	private static final class Seam {
		private final MutableComponent target;
		private char previous;
		private boolean written;
		private boolean startsWithName;
		private boolean endsWithName;
		private int length;
		private List<SkyBlockName.Range> preserved = List.of();

		private Seam(MutableComponent target) {
			this.target = target;
		}

		private void append(Component piece, String plain, Style style) {
			append(piece, plain, style, false, false);
		}

		/** {@code nameStart}/{@code nameEnd}: whether the piece begins or ends inside a captured name. */
		private void append(Component piece, String plain, Style style, boolean nameStart, boolean nameEnd) {
			append(piece, plain, style, nameStart, nameEnd, List.of());
		}

		private void appendItem(Component piece, String plain, Style style) {
			append(piece, plain, style, true, true);
			if (SkyBlockName.containsName(plain)) preserve(this.length - plain.length(), this.length);
		}

		private void preserve(int start, int end) {
			if (this.preserved.isEmpty()) this.preserved = new ArrayList<>();
			this.preserved.add(new SkyBlockName.Range(start, end));
		}

		private void append(Component piece, String plain, Style style, boolean nameStart, boolean nameEnd,
			List<SkyBlockName.Range> preserved) {
			if (plain.isEmpty()) {
				return;
			}

			char first = plain.charAt(0);

			if (needsSpace(this.previous, nameStart && isDigit(first) ? 'a' : first)) {
				this.target.append(Component.literal(" ").setStyle(style));
				this.length++;
			}

			for (SkyBlockName.Range range : preserved) preserve(this.length + range.start(), this.length + range.end());
			this.target.append(piece);
			this.length += plain.length();

			if (!this.written) {
				this.written = true;
				this.startsWithName = nameStart;
			}

			char last = plain.charAt(plain.length() - 1);
			this.previous = nameEnd && isDigit(last) ? 'a' : last;
			this.endsWithName = nameEnd;
		}

		private static boolean needsSpace(char before, char after) {
			return isHan(before) && isLatin(after) || isLatin(before) && isHan(after);
		}

		private static boolean isLatin(char c) {
			return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z';
		}

		private static boolean isDigit(char c) {
			return c >= '0' && c <= '9';
		}

		/**
		 * Han characters only. Full-width punctuation is excluded on purpose: the glyphs for 。and ，
		 * already carry their own trailing space, so a real one after them reads as a double space.
		 */
		private static boolean isHan(char c) {
			return c >= 0x3400 && c <= 0x9FFF || c >= 0xF900 && c <= 0xFAFF;
		}
	}

	/**
	 * The colour this fragment's <em>words</em> are drawn in, which is not always the colour of its
	 * first character.
	 *
	 * <p>SkyBlock colours a value differently from the sentence holding it far more often than not —
	 * {@code §7Fossil Dust: §a1,234}, {@code §bLapis §6CORPSE LOOT!} — and a fragment that begins
	 * with a placeholder begins inside that value. Taking the first character's colour would paint
	 * the Chinese in the number's colour and leave the label's behind, so the search skips whatever
	 * the placeholders captured: those keep their own colours, copied across verbatim, and what is
	 * wanted here is the colour of the record's own text.
	 *
	 * <p>Spaces are skipped for the same reason. A space has no colour anybody can see, and the
	 * server switches colour on the space between two words as readily as on the word itself, so the
	 * space in front of {@code CORPSE LOOT!} is usually still wearing the previous run's colour.
	 */
	private static Style wordStyle(StyledText source, MatchResult match, Fragment fragment, int start, int end) {
		for (int i = start; i < end; i++) {
			if (coloursWords(source, fragment, match, i)) {
				return source.styleAt(i);
			}
		}

		return source.styleAt(start);
	}

	/** Whether this position of the source line says anything about the colour of the record's words. */
	private static boolean coloursWords(StyledText source, Fragment fragment, MatchResult match, int index) {
		if (source.plain().charAt(index) == ' ') {
			return false;
		}

		for (int group : fragment.argGroups()) {
			if (match.start(group) >= 0 && index >= match.start(group) && index < match.end(group)) {
				return false;
			}
		}

		return true;
	}

	/**
	 * What this record leaves in English after it has rendered, and why — the two ways a finished
	 * line can still come out half Chinese.
	 *
	 * <p>Both are fixable in the data, which is the only reason they are worth telling apart from the
	 * English a record deliberately keeps. An item's name, an NPC's name and a player's name are
	 * <em>meant</em> to survive in English (see {@link TermTable}) and are not reported here.
	 *
	 * @param words  fragments whose {@code zh} is still empty, so half the sentence is English while
	 *               the other half is Chinese. The fix is to fill that {@code segments[].zh}
	 * @param values placeholder values the term table was asked about and had no Chinese for — the
	 *               "Royal Mines钛" case. The fix is one line in {@code _shared/Terms.json}
	 */
	public record Mixed(List<String> words, List<String> values) {
		public boolean any() {
			return !this.words.isEmpty() || !this.values.isEmpty();
		}
	}

	/** @see Mixed */
	public Mixed mixed(StyledText source, MatchResult match, TermTable terms) {
		List<String> words = new ArrayList<>();
		List<String> values = new ArrayList<>();
		boolean anyChinese = false;

		for (Fragment fragment : this.fragments) {
			if (fragment.translated()) {
				anyChinese = true;
			}
		}

		if (!anyChinese) {
			// Nothing was translated, so nothing is mixed — the whole line is still English and
			// belongs in the untranslated bucket, not this one.
			return new Mixed(List.of(), List.of());
		}

		for (Fragment fragment : this.fragments) {
			if (fragment.translated() || fragment.omitted()) {
				continue;
			}

			int start = match.start(fragment.group());
			int end = match.end(fragment.group());

			if (start >= 0 && end > start) {
				String english = source.plain().substring(start, end).trim();

				if (hasLetter(english)) {
					words.add(english);
				}
			}
		}

		for (Map.Entry<Integer, String> arg : this.argTypes.entrySet()) {
			int group = arg.getKey();

			if (!terms.applies(arg.getValue()) || match.start(group) < 0) {
				continue;
			}

			String value = source.plain().substring(match.start(group), match.end(group));

			// A value the table already answers for came out Chinese; one it does not is sitting on
			// screen in English next to Chinese, which is exactly what the table exists to remove.
			boolean preservedEnchantment = "enchantment_name".equals(arg.getValue())
				&& io.github.bingkkni.skyzh.capture.PreservedText.enchantmentNames().contains(value);
			if (isWords(value) && !preservedEnchantment && terms.translate(arg.getValue(), value) == null) {
				values.add(value);
			}
		}

		return new Mixed(List.copyOf(words), List.copyOf(values));
	}

	private static boolean hasLetter(String text) {
		for (int i = 0; i < text.length(); i++) {
			if (Character.isLetter(text.charAt(i))) {
				return true;
			}
		}

		return false;
	}

	/**
	 * Whether a captured value is words rather than an identifier.
	 *
	 * <p>Only words can be missing from the term table in any useful sense. A profile UUID, a lobby
	 * number and an item id are all English by the same test that says "Royal Mines" is, and reporting
	 * them as translations somebody forgot to write buries the handful that were.
	 */
	private static boolean isWords(String value) {
		// A single letter is a grade, a class initial or a bracketed marker, and there is no term to write for it.
		if (value.length() < 2 || !hasLetter(value)) {
			return false;
		}

		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);

			if (!Character.isLetter(c) && c != ' ' && c != '\'' && c != '-') {
				return false;
			}
		}

		return true;
	}

	/** A translated placeholder may only refer to a capture in this record, including continuations. */
	public boolean hasUnboundArguments() {
		for (Fragment fragment : this.fragments) {
			for (Piece piece : fragment.originalPieces()) {
				if (piece instanceof Arg arg && argumentGroup(arg) == 0) {
					return true;
				}
			}
		}

		return false;
	}

	private int argumentGroup(Arg arg) {
		return arg.index() < this.argGroups.length ? this.argGroups[arg.index()] : 0;
	}

	/** Problems in argument wiring, before comparing visible numeric values. */
	public List<String> argumentProblems(MatchResult match) {
		List<String> problems = new ArrayList<>();
		Set<Integer> used = new HashSet<>();

		for (Fragment fragment : this.fragments) {
			if (fragment.omitted()) {
				continue;
			}

			if (!fragment.translated()) {
				if (!this.continuation) {
					for (int group : fragment.argGroups()) {
						used.add(group);
					}
				}

				continue;
			}

			for (Piece piece : fragment.originalPieces()) {
				if (piece instanceof Arg arg) {
					int group = argumentGroup(arg);

					if (group == 0) {
						problems.add("译文引用了原文没有的占位符 %" + arg.index() + "$s");
					} else {
						used.add(group);
					}
				}
			}
		}

		for (var arg : this.captures.entrySet()) {
			String value = match.group(arg.getKey());

			if (value != null && value.chars().anyMatch(Character::isDigit) && !used.contains(arg.getKey())) {
				problems.add("数值占位符未输出: " + value);
			}
		}

		return List.copyOf(problems);
	}

	/**
	 * What each placeholder puts on screen: the value after the ordinal, duration and multiplier
	 * conversions of {@link Capture#renderValue}, or nothing for a value the term table translates
	 * whole — that Chinese was written by a person and answers for its own digits.
	 */
	public List<String> renderedValues(MatchResult match, TermTable terms) {
		List<String> values = new ArrayList<>();

		for (Map.Entry<Integer, Capture> capture : this.captures.entrySet()) {
			int group = capture.getKey();

			if (match.start(group) < 0 || match.group(group).isEmpty()) {
				continue;
			}

			String value = match.group(group);
			if (Capture.omittedHourZero(match.group(), match.start(group), match.end(group))) continue;

			if (terms.translate(this.argTypes.get(group), value) == null) {
				values.add(capture.getValue().renderValue(value));
			}
		}

		return List.copyOf(values);
	}

	/**
	 * True when the record's own words change colour partway through a fragment — meaning the data
	 * file recorded one flat line where the game actually draws several colours, and the translation
	 * is about to be painted in the first of them. Reported once per record so the file can gain a
	 * {@code segments} array; harmless enough to keep rendering.
	 *
	 * <p>Placeholders are excluded for the same reason as in {@link #wordStyle}: a value in its own
	 * colour is the normal case, is reproduced exactly, and is not a loss of anything.
	 */
	public boolean losesColour(StyledText source, MatchResult match) {
		for (Fragment fragment : this.fragments) {
			if (!fragment.translated()) {
				continue;
			}

			int start = match.start(fragment.group());
			int end = match.end(fragment.group());
			if (fragment.pieces().size() == 1 && fragment.pieces().getFirst() instanceof Literal literal
				&& preservesName(literal.text(), source, start, end)) continue;
			Style words = null;

			for (int i = start; i < end; i++) {
				if (!coloursWords(source, fragment, match, i)) {
					continue;
				}

				Style look = source.styleAt(i);

				if (words == null) {
					words = look;
				} else if (!sameLook(look, words)) {
					return true;
				}
			}
		}

		return false;
	}

	private static boolean preservesName(String text, StyledText source, int start, int end) {
		return start >= 0 && text.equalsIgnoreCase("SKYBLOCK")
			&& text.equals(source.plain().substring(start, end));
	}

	/**
	 * Everything about a {@link Style} that is visible on screen, and nothing else.
	 *
	 * <p>{@code Style#equals} also compares the hover and click events, and Hypixel splits a line on
	 * those as readily as on a colour: the sacks message sends {@code " items"} and the {@code "."}
	 * after it as two runs of the same yellow, differing only in that the first carries the "Added
	 * items:" tooltip. Judged by whole-style equality that reads as a colour change inside one
	 * fragment, so a record with correct {@code segments} was reported as having flattened its
	 * colours — and the repair the capture file suggests is to split the segments again at a boundary
	 * that has no colour on either side of it. Nothing here draws hover text, so nothing here should
	 * count it as a colour.
	 */
	private static boolean sameLook(Style left, Style right) {
		return left == right || Objects.equals(left.getColor(), right.getColor())
			&& Objects.equals(left.getFont(), right.getFont())
			&& left.isBold() == right.isBold() && left.isItalic() == right.isItalic()
			&& left.isUnderlined() == right.isUnderlined()
			&& left.isStrikethrough() == right.isStrikethrough()
			&& left.isObfuscated() == right.isObfuscated();
	}
}
