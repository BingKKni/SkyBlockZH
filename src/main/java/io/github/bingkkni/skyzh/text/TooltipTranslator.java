package io.github.bingkkni.skyzh.text;

import io.github.bingkkni.skyzh.HypixelServer;
import io.github.bingkkni.skyzh.HoldOriginal;
import io.github.bingkkni.skyzh.OriginalTips;
import io.github.bingkkni.skyzh.SkyZHConfig;
import io.github.bingkkni.skyzh.hook.PriorityText;
import io.github.bingkkni.skyzh.platform.ClientGui;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.PlainTextContents;
import net.minecraft.network.chat.contents.TranslatableContents;

/**
 * Item name and lore, translated as a block rather than line by line.
 *
 * <p>Lore needs the whole list at once for two reasons. A sentence Hypixel broke across two lore
 * lines is stored in the corpus as one record on the first of those lines, with the second marked
 * {@code continuation} — so translating the first line means <em>removing</em> the second, which
 * only makes sense with both in hand. And once a sentence is whole again it has to be re-broken to
 * fit, which needs to know how wide the tooltip was going to be, which is a property of the list.
 *
 * <p>Tooltips re-render every frame, so the finished list is cached against the text that produced
 * it. Hovering an item costs one pass and then map lookups until the pointer moves.
 */
public final class TooltipTranslator {
	private static final int CACHE_SIZE = 64;
	// ✦ marks an upgraded item, and is kept with the original style like dungeon stars.
	private static final Pattern DUNGEON_STARS = Pattern.compile("( [✪★☆➊➋➌➍➎✦]+)$");
	private static final Pattern STACK_COUNT = Pattern.compile(" x[0-9][0-9,]*$");
	private static final Pattern ICON_TOKEN = Pattern.compile(Capture.of("icon").regex());
	private static final Pattern TERMINAL_TITLE = Pattern.compile("What starts with: '[A-Z]'\\?");
	private static final Pattern SHARD_MENU_PAGE = Pattern.compile("^\\(\\d+/\\d+\\)\\s+");
	private static final Pattern SHARD_RARITY_LINE = Pattern.compile(
		"^(?:COMMON|UNCOMMON|RARE|EPIC|LEGENDARY|MYTHIC|DIVINE|SPECIAL|VERY SPECIAL) (?:[A-Z]+ )?SHARD \\(ID [A-Z0-9]+\\)$");
	private static final Set<String> SHARD_MENUS = Set.of(
		"Oddities ➜ Shards", "Hunting Box", "Fusion Box", "Shard Fusion", "Confirm Fusion",
		"Black Hole Shards", "Fishing Net Shards", "Lasso Shards", "Salvage Safari Shards", "Shard Trap"
	);
	// Reforge prefixes and their Chinese live in _shared/Terms.json under type "reforge". Only names
	// written there count; a broader first-word heuristic would turn an ordinary item's first word
	// into a reforge prefix.

	/**
	 * A floor under the width lines are re-broken at, in pixels — about ten Chinese characters.
	 *
	 * <p>The width normally comes from the English tooltip, which is the right answer: a translation
	 * should not make a box wider than the one the game drew. But a tooltip whose lines are all blank
	 * or a couple of characters long would set that width near zero and chop the Chinese into a
	 * column one character wide. Below this floor the box is allowed to grow instead.
	 */
	private static final int MIN_WRAP_WIDTH = 96;

	/**
	 * Custom {@link net.minecraft.network.chat.ComponentContents} (e.g. SkyBlocker's GridComponent)
	 * may visit as empty text while carrying distinct rendered payloads; include them in cache keys.
	 */
	private record LineKey(StyledText text, Object customContents) {
		static LineKey of(Component line) {
			var contents = line.getContents();
			Object custom = contents instanceof PlainTextContents || contents instanceof TranslatableContents
				? null : contents;
			return new LineKey(StyledText.of(line), custom);
		}
	}

	private record CacheKey(List<LineKey> lines, String hintKey, boolean terminalNames, boolean shardMenu, boolean original,
		boolean skyBlockName, Font font, TranslationIndex index) {}

	private static final Map<CacheKey, List<Component>> CACHE = new LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<CacheKey, List<Component>> eldest) {
			return size() > CACHE_SIZE;
		}
	};

	/**
	 * The tooltips presented last, most recent first, matched line by line by {@link TextShape}.
	 *
	 * <p>Vanilla rebuilds a hovered item's lines every frame from the same strings and styles, so from
	 * the second frame on the finished list is found without flattening a line to build the key above.
	 * A few are kept for screens that draw two tooltips a frame.
	 */
	private record Recent(TextShape[] lines, String hintKey, boolean terminalNames, boolean shardMenu, boolean original,
		boolean skyBlockName, Font font, TranslationIndex index, List<Component> presented) {
		boolean matches(List<Component> lines, String hintKey, boolean terminalNames, boolean shardMenu, boolean original,
			boolean skyBlockName, Font font, TranslationIndex index) {
			if (this.lines.length != lines.size() || this.terminalNames != terminalNames || this.shardMenu != shardMenu
				|| this.original != original || this.skyBlockName != skyBlockName || this.font != font
				|| this.index != index || !Objects.equals(this.hintKey, hintKey)) return false;
			for (int i = 0; i < this.lines.length; i++) {
				if (!this.lines[i].matches(lines.get(i))) return false;
			}
			return true;
		}
	}

	private static final Recent[] RECENT = new Recent[4];

	private static int cachedGeneration = -1;
	private static long cachedNames;
	private static List<Component> lastProtected;
	private static int lastProtectedGeneration = -1;

	private TooltipTranslator() {
	}

	/**
	 * Translates a tooltip's first-line item name, including the known reforge prefix shape.
	 *
	 * <p>The retry is deliberately here rather than in {@link Translator}: lore uses the same
	 * {@link Surface#ITEM} surface, while only a tooltip's first line is an item name. The remainder
	 * must match as one complete line; stripping a word must not make an ordinary item name match a
	 * looser line shape.
	 */
	public static Translator.Result translateItemName(Component source) {
		if (!SkyZHConfig.get().enabled || HoldOriginal.active()) {
			return new Translator.Result(source.copy(), null, null, null);
		}
		return translateItemNameAvailable(source);
	}

	/** Coverage for hints/capture is independent of the currently selected display language. */
	public static Translator.Result translateItemNameAvailable(Component source) {
		if (!ItemNamePolicy.enabled()) {
			String name = STACK_COUNT.matcher(StyledText.of(source).canonical()).replaceFirst("");
			if (ItemNames.isLoadoutReference(name)) return new Translator.Result(source.copy(), null, null, null);
		}
		Translator.Result whole = Translator.translateAvailable(source, Surface.ITEM);

		if (whole.matched()) {
			return whole;
		}

		StyledText styled = StyledText.of(source);
		String plain = styled.canonical();
		NameParts parts = nameParts(plain);
		int contentStart = parts.contentStart();
		int itemStart = parts.itemStart();
		int starStart = parts.suffixStart();
		String translatedPrefix = parts.translatedPrefix();
		int prefixLength = parts.prefixLength();

		if (!parts.decorated() || itemStart >= starStart) return whole;
		Translator.Result remainder = Translator.translateAvailable(styled.slice(itemStart, starStart), Surface.ITEM);
		boolean preserved = Translator.index().preserved(Surface.ITEM, plain.substring(itemStart, starStart));
		if ((!remainder.matched() && !preserved) || remainder.head() != null || remainder.tail() != null) return whole;

		MutableComponent result = Component.empty();
		if (contentStart > 0) result.append(styled.slice(0, contentStart));
		if (translatedPrefix != null) {
			result.append(Component.literal(translatedPrefix).setStyle(styled.styleAt(contentStart)))
				.append(styled.slice(contentStart + prefixLength, itemStart));
		}
		result.append(remainder.padded());
		if (starStart < plain.length()) result.append(styled.slice(starStart, plain.length()));
		return new Translator.Result(result, null, null, remainder.entry(), remainder.matchedCore(), remainder.match());
	}

	/** Capture checks the same undecorated name that the renderer translates, only on first lines. */
	public static StyledText itemNameCore(StyledText styled) {
		Translator.Located whole = Translator.locate(styled, Surface.ITEM);
		if (whole.matched() && whole.core().length() == styled.length()) return styled;
		NameParts parts = nameParts(styled.canonical());
		if (!parts.decorated() || parts.itemStart() >= parts.suffixStart()) return styled;
		StyledText core = styled.sub(parts.itemStart(), parts.suffixStart());
		Translator.Located found = Translator.locate(core, Surface.ITEM);
		boolean complete = found.matched() && found.core().length() == core.length();
		return complete || Translator.index().preserved(Surface.ITEM, core.canonical()) ? core : styled;
	}

	private record NameParts(int contentStart, int itemStart, int suffixStart,
		String translatedPrefix, int prefixLength, boolean decorated) {}

	private static NameParts nameParts(String plain) {
		int contentStart = leadingIconEnd(plain);
		int suffixStart = plain.length();
		var count = STACK_COUNT.matcher(plain);

		if (count.find()) {
			suffixStart = count.start();
		}

		int starStart = suffixStart;
		var stars = DUNGEON_STARS.matcher(plain.substring(0, suffixStart));

		if (stars.find() && stars.start() >= contentStart) {
			starStart = stars.start();
		}

		String translatedPrefix = null;
		int prefixLength = 0;

		// A catalog item whose own name starts with a reforge word (Hyper Catalyst, Heavy Helmet) is not
		// reforged: splitting it would draw the adjective as a reforge in front of some other item.
		if (!ItemNames.isBaseName(plain.substring(contentStart, starStart))) {
			// Longest prefix first: "Deep Fried" must win over any one-word reforge that "Deep" could be.
			for (Map.Entry<String, String> reforge : Translator.index().terms().typed("reforge").entrySet()) {
				String prefix = reforge.getKey();
				int end = contentStart + prefix.length();

				if (plain.length() > end + 1 && plain.startsWith(prefix, contentStart)
					&& plain.charAt(end) == ' ' && prefix.length() > prefixLength) {
					translatedPrefix = reforge.getValue();
					prefixLength = prefix.length();
				}
			}
		}

		int itemStart = translatedPrefix == null ? contentStart : contentStart + prefixLength + 1;

		if (starStart < itemStart) {
			starStart = suffixStart;
		}

		boolean hasStars = starStart < suffixStart;
		boolean hasCount = suffixStart < plain.length();

		return new NameParts(contentStart, itemStart, starStart, translatedPrefix, prefixLength,
			translatedPrefix != null || contentStart > 0 || hasStars || hasCount);
	}

	/** Skips only leading single-glyph tokens, preserving them outside a translated reforge/item name. */
	private static int leadingIconEnd(String plain) {
		int start = 0;

		while (start < plain.length()) {
			int end = plain.indexOf(' ', start);

			if (end < 0) {
				break;
			}

			String token = plain.substring(start, end);

			if (token.codePointCount(0, token.length()) != 1 || !ICON_TOKEN.matcher(token).matches()) {
				break;
			}

			start = end + 1;
		}

		return start;
	}

	/** The terminal tests English initials; hiding the original names would hide the question's data. */
	public static boolean requiresOriginalName(Component title) {
		return title != null && TERMINAL_TITLE.matcher(StyledText.of(title).plain().trim()).matches();
	}

	/** Menus that list Attribute Shards by their base name without the trailing "Shard" suffix. */
	public static boolean isShardMenu(Component title) {
		if (title == null) return false;
		String plain = SHARD_MENU_PAGE.matcher(StyledText.of(title).plain().trim()).replaceFirst("");
		return SHARD_MENUS.contains(plain) || plain.endsWith("➜ Shards") || plain.startsWith("Shards ➜ ");
	}

	private static boolean hasShardRarityLine(List<Component> lines) {
		for (int i = 1; i < lines.size(); i++) {
			if (SHARD_RARITY_LINE.matcher(StyledText.of(lines.get(i)).canonical().trim()).matches()) return true;
		}
		return false;
	}

	/**
	 * Whether this tooltip's first line names an Attribute Shard item (rather than a Bestiary mob or a
	 * menu button). Shard entries omit "Shard" in Hunting Box / Fusion Box / Oddities -> Shards and
	 * therefore collide with mob-name records if judged by the first line alone.
	 */
	public static boolean isShardItemName(boolean shardMenu, List<Component> lines) {
		if (lines.isEmpty()) return false;
		boolean shardLore = hasShardRarityLine(lines);
		if (!shardMenu && !shardLore) return false;
		String plain = STACK_COUNT.matcher(StyledText.of(lines.getFirst()).canonical()).replaceFirst("").trim();
		int start = leadingIconEnd(plain);
		String name = start > 0 ? plain.substring(start).trim() : plain;
		if (name.isEmpty()) return false;
		return ItemNames.isBaseName(name + " Shard") || (name.endsWith(" Shard") && ItemNames.isBaseName(name));
	}

	/**
	 * Translates a tooltip's first line while keeping Shard item names strictly governed by the
	 * item-name toggle rather than the mob-name toggle.
	 */
	public static Translator.Result translateTooltipNameAvailable(Component itemName, boolean shardItem) {
		if (shardItem) {
			if (!ItemNamePolicy.enabled()) return new Translator.Result(itemName.copy(), null, null, null);
			return ItemNamePolicy.asItemName(() -> translateItemNameAvailable(itemName));
		}
		return translateItemNameAvailable(itemName);
	}

	public static List<Component> translate(Font font, List<Component> lines) {
		SkyZHConfig config = SkyZHConfig.get();

		if (!HypixelServer.isSkyBlock() || !config.enabled || lines.isEmpty()) {
			return lines;
		}

		Minecraft minecraft = Minecraft.getInstance();
		Screen screen = minecraft == null ? null : ClientGui.screen(minecraft);
		Component title = screen instanceof AbstractContainerScreen<?> ? screen.getTitle() : null;
		boolean terminalNames = requiresOriginalName(title);
		boolean shardMenu = isShardMenu(title);
		String hintKey = config.originalTips && screen != null ? HoldOriginal.keyName() : null;
		return present(font, lines, terminalNames, shardMenu, hintKey, HoldOriginal.active());
	}

	/** High/Force tooltip entry: translate and remember changed lines so late font hooks protect them. */
	public static List<Component> translateAndProtect(Font font, List<Component> lines) {
		List<Component> translated = translate(font, lines);
		if (translated != lines && PriorityText.active()) {
			int generation = PriorityText.outputGeneration();
			if (translated == lastProtected && generation == lastProtectedGeneration) {
				return translated;
			}
			Set<String> unchanged = new HashSet<>(lines.size() * 2);
			for (Component source : lines) {
				String plain = StyledText.of(source).plain().strip();
				if (!plain.isEmpty()) unchanged.add(plain);
			}
			for (Component line : translated) {
				String plain = StyledText.of(line).plain().strip();
				if (!plain.isEmpty() && !unchanged.contains(plain)) {
					PriorityText.remember(line, plain);
				}
			}
			lastProtected = translated;
			lastProtectedGeneration = generation;
		}
		return translated;
	}

	/** Layout after the runtime boundary; kept separate for original-mode regression checks. */
	private static List<Component> present(Font font, List<Component> lines, boolean terminalNames,
		String hintKey, boolean original) {
		return present(font, lines, terminalNames, false, hintKey, original);
	}

	private static List<Component> present(Font font, List<Component> lines, boolean terminalNames, boolean shardMenu,
		String hintKey, boolean original) {
		// Original lore needs no snapshot, matching or layout work; only an optional name hint does.
		if (original && (hintKey == null || terminalNames)) return lines;
		boolean skyBlockName = SkyZHConfig.get().translateSkyBlockName;
		TranslationIndex index = Translator.index();

		synchronized (CACHE) {
			if (cachedGeneration != SkyZHConfig.generation() || cachedNames != ItemNamePolicy.state()) {
				CACHE.clear();
				Arrays.fill(RECENT, null);
				cachedGeneration = SkyZHConfig.generation();
				cachedNames = ItemNamePolicy.state();
			}

			List<Component> recent = recent(lines, hintKey, terminalNames, shardMenu, original, skyBlockName, font, index);

			if (recent != null) {
				return recent;
			}
		}

		// Complete style equality prevents hash collisions and colour-only updates from reusing pixels.
		CacheKey cacheKey = new CacheKey(lines.stream().map(LineKey::of).toList(), hintKey,
			terminalNames, shardMenu, original, skyBlockName, font, index);

		synchronized (CACHE) {
			List<Component> cached = CACHE.get(cacheKey);

			if (cached != null) {
				recent(lines, hintKey, terminalNames, shardMenu, original, skyBlockName, font, index, cached);
				return cached;
			}
		}

		// The width the tooltip would have had in English, floored so a tooltip of blank or one-word
		// lines cannot squeeze the Chinese into a column. Chinese is usually the narrower of the two,
		// so this is mostly a ceiling nothing reaches — it matters for the merged sentences, which
		// are now one line where the game had two and would otherwise stretch the box.
		int width = MIN_WRAP_WIDTH;

		if (!original) {
			for (Component line : lines) width = Math.max(width, io.github.bingkkni.skyzh.hook.PriorityText.originalWidth(font, line));
		}

		List<Component> result = new ArrayList<>(lines.size());
		Component itemName = lines.getFirst();
		Translator.Result translatedName = translateTooltipNameAvailable(itemName, isShardItemName(shardMenu, lines));
		boolean hint = hintKey != null && !terminalNames && OriginalTips.eligibleName(itemName, translatedName);

		if (original) {
			result.addAll(lines);
		} else {
			if (terminalNames) result.add(itemName);
			else result.addAll(TextLayout.wrap(font, translatedName.padded(), width));

			for (LoreTranslation.Unit unit : LoreTranslation.plan(lines.subList(1, lines.size()))) {
				if (unit.translated()) result.addAll(TextLayout.wrap(font, unit.rendered(), width));
				else result.add(unit.rendered());
			}
		}

		if (hint) {
			result.add(OriginalTips.loreHint(hintKey, original));
		}
		List<Component> immutable = result.stream().map(StyledText::copyComponent).toList();

		synchronized (CACHE) {
			CACHE.put(cacheKey, immutable);
			recent(lines, hintKey, terminalNames, shardMenu, original, skyBlockName, font, index, immutable);
		}

		return immutable;
	}

	private static List<Component> recent(List<Component> lines, String hintKey, boolean terminalNames, boolean shardMenu,
		boolean original, boolean skyBlockName, Font font, TranslationIndex index) {
		for (int i = 0; i < RECENT.length && RECENT[i] != null; i++) {
			Recent recent = RECENT[i];

			if (recent.matches(lines, hintKey, terminalNames, shardMenu, original, skyBlockName, font, index)) {
				System.arraycopy(RECENT, 0, RECENT, 1, i);
				RECENT[0] = recent;
				return recent.presented();
			}
		}

		return null;
	}

	/** Remembers a presented list unless a line is not literal text, which only the key can match. */
	private static void recent(List<Component> lines, String hintKey, boolean terminalNames, boolean shardMenu,
		boolean original, boolean skyBlockName, Font font, TranslationIndex index, List<Component> presented) {
		TextShape[] shapes = new TextShape[lines.size()];

		for (int i = 0; i < shapes.length; i++) {
			Component line = lines.get(i);
			shapes[i] = TextShape.of(line, TextShape.hash(line));

			if (shapes[i] == null) {
				return;
			}
		}

		System.arraycopy(RECENT, 0, RECENT, 1, RECENT.length - 1);
		RECENT[0] = new Recent(shapes, hintKey, terminalNames, shardMenu, original, skyBlockName, font, index, presented);
	}
}
