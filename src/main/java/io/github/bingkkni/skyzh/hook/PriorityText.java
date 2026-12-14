package io.github.bingkkni.skyzh.hook;

import io.github.bingkkni.skyzh.DisplayPriority;
import io.github.bingkkni.skyzh.HypixelServer;
import io.github.bingkkni.skyzh.HoldOriginal;
import io.github.bingkkni.skyzh.SkyZHConfig;
import io.github.bingkkni.skyzh.compat.LunarClient;
import io.github.bingkkni.skyzh.platform.ClientGui;
import io.github.bingkkni.skyzh.text.Glyphs;
import io.github.bingkkni.skyzh.text.StyledText;
import io.github.bingkkni.skyzh.text.Surface;
import io.github.bingkkni.skyzh.text.Translator;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.LerpingBossEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.FormattedCharSink;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.PlayerTeam;

/** Late display fallback, limited to text observed in server packets or server-owned HUD state. */
public final class PriorityText {
	private static final int LIMIT = 2048;
	private static final Map<String, Source> PACKETS = new LinkedHashMap<>();
	private static final Map<String, Source> HUD = new LinkedHashMap<>();
	private static final Map<String, Boolean> OUTPUT = new LinkedHashMap<>();
	// A fixed-size, conservative filter for enhanced display paths.
	// Collisions only cause an extra full lookup; they can never authorize a translation.
	private static final BitSet SOURCE_PREFIXES = new BitSet(65536);
	private static final PrefixProbe PREFIX_PROBE = new PrefixProbe();
	private static Object level;
	private static int generation = -1;
	private static int outputGeneration;
	private static boolean resolving;
	private static boolean inFrame, frameVerified;
	private static boolean customSidebar;
	private static boolean sidebarDirty;
	private static int tick;
	private static DisplayPriority observedPriority = DisplayPriority.DEFAULT;
	// Both supported renderers cache their rows between updates. Retain exact server spellings
	// briefly so a newer packet does not make the still-visible previous value flicker to English.
	private static final int SIDEBAR_RETENTION_TICKS = 20;

	private record Source(Component text, Surface surface, int seen) {}

	/** A display-only sequence. Never stored back in a packet, item, scoreboard or chat history. */
	public record ProtectedText(FormattedCharSequence text) implements FormattedCharSequence {
		@Override public boolean accept(FormattedCharSink sink) { return this.text.accept(sink); }
	}

	private PriorityText() {}

	public static boolean active() {
		if (SkyZHConfig.get().displayPriority == DisplayPriority.DEFAULT && !SidebarCompatibility.inDisplay()) return false;
		return displayEnabled(inFrame ? frameVerified : HypixelServer.isSkyBlock());
	}

	/** The scope covers both extraction and final font preparation, and restores nested callers. */
	public static void withFrame(Runnable render) {
		withFrame(HypixelServer.isSkyBlock(), render);
	}

	private static void withFrame(boolean verified, Runnable render) {
		boolean previousFrame = inFrame, previousVerified = frameVerified;
		inFrame = true;
		frameVerified = verified;
		try { render.run(); }
		finally {
			if (!previousFrame) PriorityTooltip.clear();
			inFrame = previousFrame;
			frameVerified = previousVerified;
		}
	}

	public static boolean force() {
		return SkyZHConfig.get().displayPriority == DisplayPriority.FORCE
			&& active();
	}

	private static boolean displayEnabled(boolean verifiedSkyBlock) {
		return verifiedSkyBlock && SkyZHConfig.get().enabled && !HoldOriginal.active();
	}

	private static DisplayPriority effective(boolean verifiedSkyBlock) {
		return displayEnabled(verifiedSkyBlock) ? SkyZHConfig.get().displayPriority : DisplayPriority.DEFAULT;
	}

	private static boolean collecting(boolean verifiedSkyBlock) {
		SkyZHConfig config = SkyZHConfig.get();
		return verifiedSkyBlock && config.enabled && (config.displayPriority != DisplayPriority.DEFAULT
			|| customSidebar && SidebarCompatibility.defaultAdapterInstalled());
	}

	/** Lunar can cancel vanilla drawing and read the active server bars directly. */
	public interface BossBars {
		Iterable<LerpingBossEvent> skyzh$activeBossBars();
	}

	private static void captureBossBars(BossBars bars) {
		for (var bar : bars.skyzh$activeBossBars()) put(HUD, bar.getName(), Surface.BOSS_BAR);
	}

	public static void tick() {
		Minecraft minecraft = Minecraft.getInstance();
		boolean verified = HypixelServer.isSkyBlock();
		boolean custom = verified && SkyZHConfig.get().enabled && switch (SkyZHConfig.get().displayPriority) {
			case DEFAULT -> SidebarCompatibility.defaultAdapterEnabled();
			case HIGH -> SidebarCompatibility.hasCustomSidebar();
			case FORCE -> LunarClient.present();
		};
		updateSession(minecraft.level, verified, custom);
		if (!collecting(verified) || minecraft.level == null) return;
		advanceHud();
		captureSidebar(minecraft);
		if (SkyZHConfig.get().displayPriority != DisplayPriority.DEFAULT && LunarClient.present()
			&& ClientGui.bossOverlay(minecraft) instanceof BossBars bars) captureBossBars(bars);
		if (SkyZHConfig.get().displayPriority != DisplayPriority.DEFAULT && minecraft.getConnection() != null) {
			for (var info : minecraft.getConnection().getListedOnlinePlayers()) {
				if (info.getTabListDisplayName() != null) put(HUD, info.getTabListDisplayName(), Surface.TABLIST);
			}
		}
	}

	/** Defer packet batches to their first display read; never scan every team packet separately. */
	public static void sidebarChanged() {
		if (!collecting(true)) return;
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft != null && minecraft.isSameThread() && HypixelServer.isSkyBlock()) sidebarDirty = true;
	}

	/** A scoreboard event may rebuild widgets before our next tick sees its new numeric values. */
	public static void refreshSidebar() {
		Minecraft minecraft = Minecraft.getInstance();
		if (HypixelServer.canTranslate() && minecraft.level != null && minecraft.level == level)
			captureSidebar(minecraft);
	}

	private static void captureSidebar(Minecraft minecraft) {
		sidebarDirty = false;
		var scoreboard = minecraft.level.getScoreboard();
		var objective = scoreboard.getDisplayObjective(DisplaySlot.SIDEBAR);
		if (HypixelServer.isSkyBlockObjective(objective)) {
			put(HUD, objective.getDisplayName(), Surface.SCOREBOARD);
			for (var entry : scoreboard.listPlayerScores(objective)) {
				if (!entry.isHidden()) put(HUD,
					PlayerTeam.formatNameForTeam(scoreboard.getPlayersTeam(entry.owner()), entry.ownerName()), Surface.SCOREBOARD);
			}
		}
	}

	private static void updateSession(Object currentLevel, boolean verified, boolean custom) {
		DisplayPriority priority = SkyZHConfig.get().displayPriority;
		boolean changed = level != currentLevel || customSidebar != custom || observedPriority != priority;
		customSidebar = custom;
		observedPriority = priority;
		if (changed || !collecting(verified)) {
			PACKETS.clear();
			HUD.clear();
			SOURCE_PREFIXES.clear();
			OUTPUT.clear();
			outputGeneration++;
			tick = 0;
			sidebarDirty = false;
			level = currentLevel;
		}
		if (generation != SkyZHConfig.generation()) {
			generation = SkyZHConfig.generation();
			OUTPUT.clear();
			outputGeneration++;
		}
	}

	/** New corpus, same server provenance; discard only remembered translated spellings. */
	public static void translationsChanged() {
		generation = SkyZHConfig.generation();
		OUTPUT.clear();
		outputGeneration++;
		SOURCE_PREFIXES.clear();
		HUD.keySet().forEach(PriorityText::indexPrefix);
		PACKETS.keySet().forEach(PriorityText::indexPrefix);
	}

	public static int outputGeneration() {
		return outputGeneration;
	}

	private static void advanceHud() {
		tick++;
		HUD.values().removeIf(source -> !customSidebar || source.surface() != Surface.SCOREBOARD
			|| tick - source.seen() > SIDEBAR_RETENTION_TICKS);
		SOURCE_PREFIXES.clear();
		HUD.keySet().forEach(PriorityText::indexPrefix);
		PACKETS.keySet().forEach(PriorityText::indexPrefix);
		OUTPUT.keySet().forEach(PriorityText::indexPrefix);
	}

	/** Packet HEAD hooks can also run on the network thread, before vanilla schedules the packet. */
	public static void observe(Component source, Surface surface) {
		Minecraft minecraft = Minecraft.getInstance();
		if (minecraft == null || !minecraft.isSameThread()
			|| SkyZHConfig.get().displayPriority == DisplayPriority.DEFAULT || !collecting(HypixelServer.isSkyBlock())) return;
		if (level != minecraft.level) {
			PACKETS.clear();
			HUD.clear();
			SOURCE_PREFIXES.clear();
			OUTPUT.clear();
			outputGeneration++;
			sidebarDirty = false;
			level = minecraft.level;
		}
		put(PACKETS, source, surface);
	}

	private static void put(Map<String, Source> map, Component source, Surface surface) {
		StyledText styled = StyledText.of(source);
		if (styled.length() > 8192) return;
		int start = 0;
		for (int end = 0; end <= styled.length(); end++) {
			if (end < styled.length() && styled.plain().charAt(end) != '\n') continue;
			if (end > start) {
				Component line = styled.slice(start, end);
				String key = Glyphs.canonical(line.getString().strip());
				if (!key.isEmpty()) {
					Source previous = map.get(key);
					map.put(key, new Source(line, previous != null && previous.surface() != surface ? null : surface, tick));
					if (map.size() > LIMIT) map.remove(map.keySet().iterator().next());
					indexPrefix(key);
				}
			}
			start = end + 1;
		}
	}

	private static void indexPrefix(String key) {
		int hash = 0;
		for (int i = 0; i < Math.min(4, key.length()); i++) {
			char c = key.charAt(i);
			if (c >= 128) break;
			hash = 31 * hash + c;
			if (!Character.isWhitespace(c)) SOURCE_PREFIXES.set(hash & 0xFFFF);
		}
	}

	/** Raw String gate: never build an ICU/bidi visual sequence for an ordinary prefix miss. */
	public static boolean mayResolve(String input) {
		if (input == null || resolving || !active()) return false;
		if (sidebarDirty) {
			resolving = true;
			try { refreshPendingSidebar(PriorityText::refreshSidebar); }
			finally { resolving = false; }
		}
		return SidebarCompatibility.inDisplay() && SkyZHConfig.get().displayPriority != DisplayPriority.FORCE
			|| prefixMatches(input);
	}

	private static boolean prefixMatches(String input) {
		int length = 0, hash = 0;
		for (int i = 0; i < input.length() && length < 4;) {
			int c = input.codePointAt(i);
			i += Character.charCount(c);
			if (c == '§') { if (i < input.length()) i++; continue; }
			if (length == 0 && Character.isWhitespace(c)) continue;
			if (c >= 128) return true;
			hash = 31 * hash + c;
			length++;
			if (!Character.isWhitespace(c) && !SOURCE_PREFIXES.get(hash & 0xFFFF)) {
				// A later non-ASCII run could reorder the visual prefix. Conservatively defer it.
				for (; i < input.length(); i++) if (input.charAt(i) >= 128 && input.charAt(i) != '§') return true;
				return false;
			}
		}
		return true;
	}

	private static void refreshPendingSidebar(Runnable refresh) {
		if (sidebarDirty) {
			sidebarDirty = false;
			refresh.run();
		}
	}

	/** Reused only under resolveActive's render-thread reentry guard; no miss-path allocations. */
	private static final class PrefixProbe implements FormattedCharSink {
		private int visited, length, hash;
		private boolean candidate;

		boolean matches(FormattedCharSequence input) {
			visited = length = hash = 0;
			candidate = true;
			return visit(input, this) && candidate;
		}

		@Override public boolean accept(int index, net.minecraft.network.chat.Style style, int codePoint) {
			if (++visited > 8192) { candidate = false; return false; }
			if (length == 0 && Character.isWhitespace(codePoint)) return true;
			// Non-ASCII prefixes need glyph normalization; leave them to the exact full lookup.
			if (codePoint >= 128) return false;
			hash = 31 * hash + codePoint;
			length++;
			// Trailing padding must not reject a short complete key such as "X".
			if (!Character.isWhitespace(codePoint) && !SOURCE_PREFIXES.get(hash & 0xFFFF)) {
				candidate = false;
				return false;
			}
			return length < 4;
		}
	}

	/** Null means this is not a known, translatable server line. No all-surfaces corpus guessing. */
	public static FormattedCharSequence resolve(FormattedCharSequence input) {
		if (resolving || !active()) return null;
		return resolveActive(input, SkyZHConfig.get().displayPriority != DisplayPriority.DEFAULT);
	}

	private static FormattedCharSequence resolveActive(FormattedCharSequence input, boolean forced) {
		return resolveActive(input, forced, PriorityText::refreshSidebar);
	}

	private static FormattedCharSequence resolveActive(FormattedCharSequence input, boolean forced, Runnable refreshSidebar) {
		if (resolving) return null;
		if (input instanceof ProtectedText) return input;
		resolving = true;
		try {
			// Packets can arrive after the tick snapshot. Refresh before even the prefix filter,
			// so a new value or a newly added row is translated on its first width/draw call.
			refreshPendingSidebar(refreshSidebar);
			return resolveKnown(input, forced, true,
				customSidebar && (SkyZHConfig.get().displayPriority == DisplayPriority.HIGH || LunarClient.present()));
		} finally {
			resolving = false;
		}
	}

	private static FormattedCharSequence resolveKnown(FormattedCharSequence input, boolean forced,
		boolean filterCandidates, boolean preserveSidebarStyle) {
		boolean scopedSidebar = SidebarCompatibility.inDisplay()
			&& SkyZHConfig.get().displayPriority != DisplayPriority.FORCE;
		if (!scopedSidebar && filterCandidates && !PREFIX_PROBE.matches(input)) return null;
		// Most GUI labels are not server text. Do not allocate components/styles for those misses.
		StringBuilder plain = new StringBuilder();
		if (!visit(input, (index, style, codePoint) -> {
			if (plain.length() > 8192) return false;
			plain.appendCodePoint(codePoint);
			return true;
		})) return null;
		if (plain.length() > 8192) return null;
		String key = Glyphs.canonical(plain.toString().strip());
		if (scopedSidebar) {
			boolean allowed = SidebarCompatibility.allows(key, () -> {
				Source row = HUD.get(key);
				return row != null && row.surface() == Surface.SCOREBOARD
					|| io.github.bingkkni.skyzh.text.ScoreboardClock.matches(key);
			});
			return allowed ? translateKnown(component(input), Surface.SCOREBOARD) : null;
		}
		if (forced && OUTPUT.containsKey(key)) return new ProtectedText(input);
		Source source = HUD.get(key);
		Source packet = PACKETS.get(key);
		if (source != null && packet != null && source.surface() != packet.surface()) return null;
		if (source == null) source = packet;
		if (source == null || source.surface() == null) return null;
		// High lets a custom sidebar keep its colours, icons, whitespace and interactions.
		// Force restores server styling and replaces supported custom panels through vanilla GUI hooks.
		Component original = forced && !(preserveSidebarStyle && source.surface() == Surface.SCOREBOARD)
			? source.text() : component(input);
		return translateKnown(original, source.surface());
	}

	private static FormattedCharSequence translateKnown(Component original, Surface surface) {
		if (original == null) return null;
		Component translated = switch (surface) {
			case TABLIST -> Translator.translateRow(original, Surface.TABLIST);
			case ACTION_BAR -> Translator.translateWidgets(original, Surface.ACTION_BAR);
			default -> Translator.translateLine(original, surface);
		};
		if (StyledText.of(original).equals(StyledText.of(translated))) return null;
		return new ProtectedText(translated.getVisualOrderText());
	}

	/** Preserve style runs and Unicode code points when a custom HUD submits ordered text. */
	public static Component component(FormattedCharSequence input) {
		MutableComponent result = Component.empty();
		StringBuilder run = new StringBuilder();
		net.minecraft.network.chat.Style[] previous = {null};
		int[] count = {0};
		if (!visit(input, (index, style, codePoint) -> {
			if (++count[0] > 8192) return false;
			if (!style.equals(previous[0]) && !run.isEmpty()) {
				result.append(Component.literal(run.toString()).setStyle(previous[0]));
				run.setLength(0);
			}
			previous[0] = style;
			run.appendCodePoint(codePoint);
			return true;
		})) return null;
		// Language's fallback sequence and client bidi sequences disagree on the completion return value.
		if (count[0] > 8192) return null;
		if (!run.isEmpty()) result.append(Component.literal(run.toString()).setStyle(previous[0]));
		return result;
	}

	/** False means unreadable, not early sink termination (vanilla/bidi return values differ). */
	private static boolean visit(FormattedCharSequence input, FormattedCharSink sink) {
		try {
			input.accept(sink);
			return true;
		} catch (UnsupportedOperationException opaque) {
			// Caxton's pre-shaped render carriers intentionally forbid traversal. Leave them intact
			// for their owning renderer; never translate a partial read or cache a class-wide refusal.
			return false;
		}
	}

	/** Engine layout must measure original English as English, even when a custom HUD uses late translation. */
	public static int originalWidth(net.minecraft.client.gui.Font font, Component text) {
		return measureWidth(() -> font.width(text));
	}

	/** Keep the guard through Font.width: other mods may wrap and erase ProtectedText's type. */
	public static int measureWidth(java.util.function.IntSupplier measurement) {
		boolean previous = resolving;
		resolving = true;
		try { return measurement.getAsInt(); }
		finally { resolving = previous; }
	}

	/** {@code plain} is the text's stripped plain spelling, which the display cache keeps beside it. */
	public static Component remember(Component text, String plain) {
		if (active()) {
			String key = Glyphs.canonical(plain);
			OUTPUT.put(key, true);
			indexPrefix(key);
			if (OUTPUT.size() > LIMIT) OUTPUT.remove(OUTPUT.keySet().iterator().next());
		}
		return text;
	}

	public static FormattedCharSequence protect(Component text) {
		return active() ? new ProtectedText(text.getVisualOrderText()) : text.getVisualOrderText();
	}
}
