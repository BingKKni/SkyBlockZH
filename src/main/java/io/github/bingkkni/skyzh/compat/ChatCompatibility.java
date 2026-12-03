package io.github.bingkkni.skyzh.compat;

import io.github.bingkkni.skyzh.capture.ChatShape;
import io.github.bingkkni.skyzh.hook.PriorityText;
import io.github.bingkkni.skyzh.text.StyledText;
import io.github.bingkkni.skyzh.text.Translator;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.Font;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.contents.PlainTextContents;

/** Display-only chat adapters. Packet contents, history and third-party classes remain untouched. */
public final class ChatCompatibility {
	private static final Pattern COUNTER = Pattern.compile("(?: \\((?:×)?(?:[2-9]|[1-9][0-9]{1,9})\\)){1,3}");
	private static final Pattern CHAT_PATCHES_EPOCH = Pattern.compile("^[0-9]{12,15}$");
	private static final Pattern ALLINONE_TOGGLE = Pattern.compile(
		"^/translate_allinone\\s+translatechatline\\s+([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})\\s+(translate|restore)$",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern ALLINONE_COMMAND = Pattern.compile(
		"^/?translate_allinone\\s+translatechatline\\s+([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})(?:\\s+(translate|restore))?$",
		Pattern.CASE_INSENSITIVE
	);
	private static final int MANUAL_OVERRIDE_LIMIT = 256;
	private static final int MAX_PEEL_DEPTH = 4;
	private static final ThreadLocal<Component> SERVER = new ThreadLocal<>();
	private static final ThreadLocal<View> VIEW = new ThreadLocal<>();
	private static final Map<String, Boolean> MANUAL_AI_OVERRIDE = new LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
			return size() > MANUAL_OVERRIDE_LIMIT;
		}
	};
	private static final long RESTORE_WINDOW_NANOS = 1_500_000_000L;
	private static volatile String pendingRestoreUuid;
	private static volatile long pendingRestoreUntilNanos;

	private record View(Component source, Supplier<Component> translation) {}
	private record ToggleButton(String uuid, String action) {}
	private record Peeled(
		Component body,
		List<Component> prefixes,
		List<Component> suffixes,
		String allinOneUuid,
		String allinOneAction,
		boolean chatPatches,
		boolean allinOne,
		boolean counter
	) {
		boolean any() { return this.chatPatches || this.allinOne || this.counter; }
	}

	/** Explicit toggle set so unit tests can exercise every Mod combination without FabricLoader. */
	public record Decorators(boolean counters, boolean chatPatches, boolean allinOne) {
		public static Decorators installed() {
			return new Decorators(Mods.COUNTERS, Mods.CHAT_PATCHES, Mods.ALLINONE);
		}
		public boolean any() { return this.counters || this.chatPatches || this.allinOne; }
	}

	/** Implemented on vanilla GuiMessage; the sidecar is shared by messages from one packet. */
	public interface Origin {
		Component skyzh$serverOriginal();
		void skyzh$setServerOriginal(Component original);
	}

	private static final class Mods {
		static final boolean BETTER_CHAT = FabricLoader.getInstance().isModLoaded("better_hypixel_chat");
		static final boolean RELAYS = FabricLoader.getInstance().isModLoaded("skyhanni")
			|| FabricLoader.getInstance().isModLoaded("skyblocker")
			|| FabricLoader.getInstance().isModLoaded("skyblock-api");
		static final boolean COUNTERS = FabricLoader.getInstance().isModLoaded("compacting")
			|| FabricLoader.getInstance().isModLoaded("enhanced_chat")
			|| FabricLoader.getInstance().isModLoaded("stfu");
		static final boolean CHAT_PATCHES = FabricLoader.getInstance().isModLoaded("chatpatches");
		static final boolean ALLINONE = FabricLoader.getInstance().isModLoaded("translate_allinone");
	}

	private static final class BetterChat {
		static final Method ACTIVE;
		static final Style FONT;
		static {
			Method active = null;
			Style font = null;
			if (Mods.BETTER_CHAT) {
				try {
					active = Class.forName("io.github.viciscat.bhc.BetterHypixelChatMod").getMethod("isOnHypixel");
					font = (Style) Class.forName("io.github.viciscat.bhc.ChatConstants").getField("VANILLA_FONT_STYLE").get(null);
				} catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { active = null; }
			}
			ACTIVE = active;
			FONT = font;
		}
	}

	private ChatCompatibility() {}
	public static boolean usesVisualChat() {
		if (BetterChat.ACTIVE == null) return false;
		try { return Boolean.TRUE.equals(BetterChat.ACTIVE.invoke(null)); }
		catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return false; }
	}

	/** BHC detects server alignment using its vanilla font at 320px, then lays out at actual width. */
	public static Component translateVisual(Component text, Font font) {
		return translateVisual(text, font, 320);
	}

	public static Component translateVisual(Component text, Font font, int width) {
		return Translator.translateChatBlock(text, width, component -> PriorityText.measureWidth(
			() -> font.width(Component.empty().setStyle(BetterChat.FONT).append(component))));
	}
	public static boolean hasCounters() { return Mods.COUNTERS; }
	public static boolean hasChatPatches() { return Mods.CHAT_PATCHES; }
	public static boolean hasAllinOne() { return Mods.ALLINONE; }
	public static boolean needsPacketSource() {
		return Mods.COUNTERS || Mods.RELAYS || Mods.CHAT_PATCHES || Mods.ALLINONE
			|| io.github.bingkkni.skyzh.SkyZHConfig.get().displayPriority == io.github.bingkkni.skyzh.DisplayPriority.HIGH;
	}
	public static Component serverOriginal() { return SERVER.get(); }

	/** Called only for verified Hypixel packets on the client thread. No event is cancelled. */
	public static void server(Component text, Runnable dispatch) {
		Component previous = SERVER.get();
		StyledText styled = StyledText.of(text);
		Component snapshot = styled.length() <= 8192 ? styled.slice(0, styled.length()) : null;
		if (snapshot == null) SERVER.remove(); else SERVER.set(snapshot);
		try { dispatch.run(); }
		finally { if (previous == null) SERVER.remove(); else SERVER.set(previous); }
	}

	/** Preserve the actual GuiMessage and line parents while a custom splitter reads visual text. */
	public static void display(Component source, Supplier<Component> translation, Runnable split) {
		View previous = VIEW.get();
		VIEW.set(new View(source, translation));
		try { split.run(); }
		finally { if (previous == null) VIEW.remove(); else VIEW.set(previous); }
	}

	/** Only this exact component's visual read is adapted, and only within the display queue call. */
	public static Component visual(Component source) {
		View view = VIEW.get();
		if (view == null || view.source() != source) return null;
		VIEW.remove();
		try { return view.translation().get(); }
		finally { VIEW.set(view); }
	}

	/** Observe explicit manual [T] clicks without cancelling AllinOne's client command. */
	public static void observeCommand(String command) {
		if (command == null || command.isEmpty()) return;
		Matcher matcher = ALLINONE_COMMAND.matcher(command.trim());
		if (!matcher.matches()) return;
		String uuid = matcher.group(1).toLowerCase(Locale.ROOT);
		String action = matcher.group(2);
		synchronized (MANUAL_AI_OVERRIDE) {
			if ("restore".equalsIgnoreCase(action)) {
				MANUAL_AI_OVERRIDE.remove(uuid);
				pendingRestoreUuid = uuid;
				pendingRestoreUntilNanos = System.nanoTime() + RESTORE_WINDOW_NANOS;
			} else {
				MANUAL_AI_OVERRIDE.put(uuid, Boolean.TRUE);
			}
		}
	}

	public static boolean hasPendingRestore() {
		long until = pendingRestoreUntilNanos;
		if (until == 0L) return false;
		if (System.nanoTime() >= until) {
			pendingRestoreUuid = null;
			pendingRestoreUntilNanos = 0L;
			return false;
		}
		return true;
	}

	public static void tickPendingRestore(boolean resolved) {
		if (resolved || System.nanoTime() >= pendingRestoreUntilNanos) {
			pendingRestoreUuid = null;
			pendingRestoreUntilNanos = 0L;
		}
	}

	public static String pendingRestoreUuid() {
		return pendingRestoreUuid;
	}

	public static boolean isManualAiOverride(String uuid) {
		if (uuid == null) return false;
		synchronized (MANUAL_AI_OVERRIDE) {
			return MANUAL_AI_OVERRIDE.containsKey(uuid.toLowerCase(Locale.ROOT));
		}
	}

	public static void clearManualOverrides() {
		synchronized (MANUAL_AI_OVERRIDE) {
			MANUAL_AI_OVERRIDE.clear();
		}
		pendingRestoreUuid = null;
		pendingRestoreUntilNanos = 0L;
	}

	/** Extracts the AllinOne message UUID from a known toggle wrapper, or null if absent. */
	public static String allinOneUuid(Component component) {
		Peeled peeled = peel(component, null, new Decorators(false, true, true));
		return peeled.allinOneUuid();
	}

	/** Whether this component carries an AllinOne toggle in its original ("translate") state. */
	public static boolean isAllinOneOriginalToggle(Component component) {
		Peeled peeled = peel(component, null, new Decorators(false, true, true));
		return "translate".equalsIgnoreCase(peeled.allinOneAction());
	}

	/** Extracts ChatPatches prefix/dupe components from a message before async replacement flattens it. */
	public static List<Component> chatPatchesPrefixes(Component component, Component server) {
		Peeled peeled = peel(component, server, new Decorators(false, true, true));
		return peeled.chatPatches() ? peeled.prefixes() : List.of();
	}

	/** A client-labelled re-emission needs an exact packet body; unrelated local notices stay local. */
	public static Component matchingServer(Component displayed) {
		return matchingServer(displayed, SERVER.get(), Decorators.installed());
	}

	public static Component matchingServer(Component displayed, Component server, Decorators decorators) {
		if (server == null || displayed == null) return null;
		StyledText body = StyledText.of(server), visible = StyledText.of(displayed);
		if (body.equals(visible)) return server;
		if (decorators == null || !decorators.any()) return null;
		Peeled peeled = peel(displayed, server, decorators);
		if (!peeled.any() || "restore".equalsIgnoreCase(peeled.allinOneAction())) return null;
		return body.equals(StyledText.of(peeled.body())) ? server : null;
	}

	private static boolean isPlainEmptyRoot(Component component) {
		return component != null
			&& component.getContents() == PlainTextContents.EMPTY
			&& Style.EMPTY.equals(component.getStyle());
	}

	private static ToggleButton parseAllinOneToggle(Component button) {
		if (button == null || !button.getSiblings().isEmpty() || !" [T]".equals(button.getString())) return null;
		ClickEvent click = button.getStyle().getClickEvent();
		if (!(click instanceof ClickEvent.RunCommand(String command))) return null;
		Matcher matcher = ALLINONE_TOGGLE.matcher(command);
		if (!matcher.matches()) return null;
		return new ToggleButton(matcher.group(1).toLowerCase(Locale.ROOT), matcher.group(2).toLowerCase(Locale.ROOT));
	}

	private static boolean isChatPatchesWrapper(Component component, Component server, StyledText serverStyled) {
		if (!isPlainEmptyRoot(component) || component.getSiblings().size() != 3) return false;
		Component timestamp = component.getSiblings().get(0);
		String insertion = timestamp.getStyle().getInsertion();
		if (insertion != null && CHAT_PATCHES_EPOCH.matcher(insertion).matches()) return true;
		// ChatPatches' modifyMessage catch-fallback can leave timestamp empty without insertion while still keeping dupe.
		// Never treat an unmodified server component as a ChatPatches wrapper.
		if (serverStyled == null || !timestamp.getString().isEmpty() || component.getSiblings().get(2).getString().isEmpty()) {
			return false;
		}
		Component body = component.getSiblings().get(1);
		return !StyledText.of(component).equals(serverStyled) && StyledText.of(body).equals(serverStyled);
	}

	private static Peeled peel(Component displayed, Component server, Decorators decorators) {
		if (displayed == null || decorators == null || !decorators.any()) {
			return new Peeled(displayed, List.of(), List.of(), null, null, false, false, false);
		}
		List<Component> prefixes = new ArrayList<>(2);
		List<Component> suffixes = new ArrayList<>(3);
		Component current = displayed;
		String allinOneUuid = null;
		String allinOneAction = null;
		boolean peeledChatPatches = false;
		boolean peeledAllinOne = false;
		boolean peeledCounter = false;
		StyledText serverStyled = server == null ? null : StyledText.of(server);

		for (int depth = 0; depth < MAX_PEEL_DEPTH; depth++) {
			if (decorators.allinOne() && !peeledAllinOne && isPlainEmptyRoot(current) && current.getSiblings().size() == 2) {
				ToggleButton toggle = parseAllinOneToggle(current.getSiblings().get(1));
				if (toggle != null) {
					suffixes.add(current.getSiblings().get(1));
					allinOneUuid = toggle.uuid();
					allinOneAction = toggle.action();
					peeledAllinOne = true;
					current = current.getSiblings().get(0);
					continue;
				}
			}
			if (decorators.chatPatches() && !peeledChatPatches && isChatPatchesWrapper(current, server, serverStyled)) {
				Component timestamp = current.getSiblings().get(0);
				Component body = current.getSiblings().get(1);
				Component dupe = current.getSiblings().get(2);
				if (!timestamp.getString().isEmpty()) prefixes.add(timestamp);
				if (!dupe.getString().isEmpty()) suffixes.add(dupe);
				peeledChatPatches = true;
				current = body;
				continue;
			}
			if (decorators.counters() && !peeledCounter && serverStyled != null) {
				StyledText visible = StyledText.of(current);
				int boundary = counterBoundary(serverStyled, visible);
				if (boundary >= 0) {
					suffixes.add(visible.slice(boundary, visible.length()));
					current = visible.slice(0, boundary);
					peeledCounter = true;
					continue;
				}
			}
			break;
		}
		return new Peeled(current, prefixes, suffixes, allinOneUuid, allinOneAction,
			peeledChatPatches, peeledAllinOne, peeledCounter);
	}

	private static int counterBoundary(StyledText body, StyledText visible) {
		int boundary = body.length();
		if (boundary == 0 || boundary >= visible.length()
			|| !body.equals(StyledText.of(visible.slice(0, boundary)))) return -1;
		if (!COUNTER.matcher(visible.plain().substring(boundary)).matches()) return -1;
		Style gray = Style.EMPTY.withColor(ChatFormatting.GRAY);
		Style legacyGray = Style.EMPTY.applyLegacyFormat(ChatFormatting.GRAY);
		for (int i = boundary; i < visible.length(); i++) {
			Style style = visible.styleAt(i);
			if (!gray.equals(style) && !legacyGray.equals(style)) return -1;
		}
		return boundary;
	}

	/**
	 * Recognize an appended counter only with a byte-for-style match to the packet's entire body.
	 * Server-authored parentheses, unknown decorations and altered prose are never stripped.
	 */
	public static Component translate(Component displayed, Component server, boolean counters,
		UnaryOperator<Component> translate) {
		return translate(displayed, server, new Decorators(counters, false, false), false, false,
			null, List.of(), 0, null, (text, availableWidth) -> translate.apply(text));
	}

	/**
	 * Display-only translation with structural decorator preservation (ChatPatches, AllinOne [T], counters)
	 * and opt-in High-priority recovery for verified SkyBlock game/NPC messages.
	 */
	public static Component translate(
		Component displayed,
		Component server,
		Decorators decorators,
		boolean allowVerifiedWithoutPacket,
		boolean highPriority,
		String knownAllinOneUuid,
		List<Component> fallbackPrefixes,
		int width,
		ToIntFunction<Component> measure,
		BiFunction<Component, Integer, Component> translate
	) {
		StyledText serverStyled = server == null ? null : StyledText.of(server);
		// Unmodified server message: never peel server-authored siblings as client decorators.
		if (serverStyled != null && StyledText.of(displayed).equals(serverStyled)) {
			return translate.apply(displayed, width);
		}
		Peeled peeled = peel(displayed, server, decorators);
		StyledText bodyStyled = StyledText.of(peeled.body());
		String uuid = peeled.allinOneUuid() != null ? peeled.allinOneUuid() : knownAllinOneUuid;
		boolean restoreAction = "restore".equalsIgnoreCase(peeled.allinOneAction());

		if (serverStyled != null && bodyStyled.equals(serverStyled)) {
			if (restoreAction && isManualAiOverride(uuid)) return displayed;
			int bodyWidth = availableWidth(width, peeled.prefixes(), peeled.suffixes(), measure);
			Component translated = translate.apply(peeled.body(), bodyWidth);
			return peeled.any() ? assemble(peeled.prefixes(), translated, peeled.suffixes()) : translated;
		}

		if (serverStyled == null) {
			if (!peeled.any()) return translate.apply(displayed, width);
			if (restoreAction || !allowVerifiedWithoutPacket || (!peeled.chatPatches() && !peeled.allinOne())) {
				return displayed;
			}
			if (ChatShape.isPlayerChat(bodyStyled.plain())) return displayed;
			int bodyWidth = availableWidth(width, peeled.prefixes(), peeled.suffixes(), measure);
			Component translated = translate.apply(peeled.body(), bodyWidth);
			if (StyledText.of(translated).equals(bodyStyled)) return displayed;
			return assemble(peeled.prefixes(), translated, peeled.suffixes());
		}

		// Verified packet provenance exists, but an upstream mod altered the body text.
		if (!highPriority) {
			if (restoreAction) return displayed;
			return translate.apply(displayed, width);
		}
		if (ChatShape.isPlayerChat(serverStyled.plain()) || isManualAiOverride(uuid)) {
			return displayed;
		}
		List<Component> prefixes = !peeled.prefixes().isEmpty() ? peeled.prefixes()
			: (fallbackPrefixes == null ? List.of() : fallbackPrefixes);
		int bodyWidth = availableWidth(width, prefixes, peeled.suffixes(), measure);
		Component translated = translate.apply(server, bodyWidth);
		if (StyledText.of(translated).equals(serverStyled)) return displayed;
		return !prefixes.isEmpty() || !peeled.suffixes().isEmpty()
			? assemble(prefixes, translated, peeled.suffixes()) : translated;
	}

	private static int availableWidth(int width, List<Component> prefixes, List<Component> suffixes,
		ToIntFunction<Component> measure) {
		if (width <= 0 || measure == null || (prefixes.isEmpty() && suffixes.isEmpty())) return width;
		int used = 0;
		for (Component prefix : prefixes) used += Math.max(0, measure.applyAsInt(prefix));
		for (Component suffix : suffixes) used += Math.max(0, measure.applyAsInt(suffix));
		return Math.max(1, width - used);
	}

	private static Component assemble(List<Component> prefixes, Component body, List<Component> suffixes) {
		MutableComponent result = Component.empty();
		for (Component prefix : prefixes) result.append(prefix);
		result.append(body);
		for (int i = suffixes.size() - 1; i >= 0; i--) result.append(suffixes.get(i));
		return result;
	}

	/**
	 * Bounded per-ChatComponent provenance tracker for asynchronous in-place GuiMessage swaps
	 * (such as Translate_AllinOne's loading animation, streaming, final AI translation, and restore).
	 */
	public static final class Tracker {
		private static final int SCAN_LIMIT = 128;

		private record Entry(
			GuiMessage message,
			Component serverOriginal,
			String allinOneUuid,
			List<Component> prefixes,
			int addedTime,
			GuiMessageSource source,
			MessageSignature signature,
			GuiMessageTag tag,
			int lastIndex
		) {}

		private final Map<GuiMessage, Entry> entries = new IdentityHashMap<>();
		private final ArrayDeque<GuiMessage> order = new ArrayDeque<>();
		private GuiMessage[] snapshot = new GuiMessage[0];
		private int lastAllSize = -1;
		private int lastTrimmedSize = -1;

		public void clear() {
			this.entries.clear();
			this.order.clear();
			this.snapshot = new GuiMessage[0];
			this.lastAllSize = -1;
			this.lastTrimmedSize = -1;
		}

		public String uuidOf(GuiMessage message) {
			Entry entry = this.entries.get(message);
			return entry == null ? null : entry.allinOneUuid();
		}

		public List<Component> prefixesOf(GuiMessage message) {
			Entry entry = this.entries.get(message);
			return entry == null ? List.of() : entry.prefixes();
		}

		public void observe(GuiMessage message, Component serverOriginal) {
			if (message == null || serverOriginal == null) return;
			Entry existing = this.entries.get(message);
			String uuid = allinOneUuid(message.content());
			if (uuid == null && existing != null) uuid = existing.allinOneUuid();
			List<Component> prefixes = chatPatchesPrefixes(message.content(), serverOriginal);
			if (prefixes.isEmpty() && existing != null) prefixes = existing.prefixes();
			put(new Entry(message, serverOriginal, uuid, prefixes,
				message.addedTime(), message.source(), message.signature(), message.tag(),
				existing == null ? -1 : existing.lastIndex()));
		}

		/**
		 * Detects GuiMessages replaced in-place in {@code allMessages}, propagates verified packet
		 * provenance to the replacement, and returns the messages whose trimmed lines should be refreshed.
		 */
		public List<GuiMessage> reconcile(List<GuiMessage> allMessages, int trimmedSize, String restoreUuid) {
			int count = Math.min(SCAN_LIMIT, allMessages.size());
			if (restoreUuid == null && allMessages.size() == this.lastAllSize
				&& trimmedSize == this.lastTrimmedSize && this.snapshot.length == count) {
				boolean identical = true;
				for (int i = 0; i < count; i++) {
					if (this.snapshot[i] != allMessages.get(i)) { identical = false; break; }
				}
				if (identical) return List.of();
			}

			Map<GuiMessage, Integer> current = new IdentityHashMap<>(count * 2 + 1);
			for (int i = 0; i < count; i++) current.put(allMessages.get(i), i);

			List<Entry> missing = new ArrayList<>();
			for (Entry entry : this.entries.values()) {
				if (!current.containsKey(entry.message())) missing.add(entry);
			}

			List<GuiMessage> refresh = new ArrayList<>();
			boolean sameLength = allMessages.size() == this.lastAllSize;

			for (int i = 0; i < count; i++) {
				GuiMessage msg = allMessages.get(i);
				Entry existing = this.entries.get(msg);
				if (existing != null) {
					if (existing.lastIndex() != i) {
						this.entries.put(msg, new Entry(existing.message(), existing.serverOriginal(),
							existing.allinOneUuid(), existing.prefixes(), existing.addedTime(),
							existing.source(), existing.signature(), existing.tag(), i));
					}
					continue;
				}

				Component origin = (Object) msg instanceof Origin carrier ? carrier.skyzh$serverOriginal() : null;
				if (origin != null) {
					put(new Entry(msg, origin, allinOneUuid(msg.content()),
						chatPatchesPrefixes(msg.content(), origin),
						msg.addedTime(), msg.source(), msg.signature(), msg.tag(), i));
					continue;
				}

				Entry matched = missing.isEmpty() ? null : matchMissing(msg, i, sameLength, missing);
				if (matched != null) {
					missing.remove(matched);
					GuiMessage old = matched.message();
					this.entries.remove(old);
					this.order.removeIf(item -> item == old);
					if ((Object) msg instanceof Origin carrier) carrier.skyzh$setServerOriginal(matched.serverOriginal());
					String uuid = allinOneUuid(msg.content());
					if (uuid == null) uuid = matched.allinOneUuid();
					List<Component> prefixes = chatPatchesPrefixes(msg.content(), matched.serverOriginal());
					if (prefixes.isEmpty()) prefixes = matched.prefixes();
					put(new Entry(msg, matched.serverOriginal(), uuid, prefixes,
						msg.addedTime(), msg.source(), msg.signature(), msg.tag(), i));
					refresh.add(msg);
				} else if (restoreUuid != null && msg.source() == GuiMessageSource.SYSTEM_SERVER
					&& restoreUuid.equals(allinOneUuid(msg.content())) && isAllinOneOriginalToggle(msg.content())) {
					refresh.add(msg);
				}
			}

			for (Entry stale : missing) {
				GuiMessage old = stale.message();
				this.entries.remove(old);
				this.order.removeIf(item -> item == old);
			}

			GuiMessage[] next = new GuiMessage[count];
			for (int i = 0; i < count; i++) next[i] = allMessages.get(i);
			this.snapshot = next;
			this.lastAllSize = allMessages.size();
			this.lastTrimmedSize = trimmedSize;
			return refresh;
		}

		private Entry matchMissing(GuiMessage replacement, int index, boolean sameLength, List<Entry> missing) {
			String uuid = allinOneUuid(replacement.content());
			if (uuid != null) {
				for (Entry candidate : missing) {
					if (uuid.equals(candidate.allinOneUuid())) return candidate;
				}
			}
			Entry unique = null;
			int matches = 0;
			for (Entry candidate : missing) {
				if (candidate.addedTime() != replacement.addedTime()
					|| candidate.source() != replacement.source()
					|| !Objects.equals(candidate.signature(), replacement.signature())
					|| !Objects.equals(candidate.tag(), replacement.tag())) {
					continue;
				}
				if (sameLength && candidate.lastIndex() == index) return candidate;
				unique = candidate;
				matches++;
			}
			return matches == 1 ? unique : null;
		}

		private void put(Entry entry) {
			if (!this.entries.containsKey(entry.message())) {
				if (this.entries.size() >= SCAN_LIMIT) {
					GuiMessage oldest = this.order.pollFirst();
					if (oldest != null) this.entries.remove(oldest);
				}
				this.order.addLast(entry.message());
			}
			this.entries.put(entry.message(), entry);
		}
	}
}
