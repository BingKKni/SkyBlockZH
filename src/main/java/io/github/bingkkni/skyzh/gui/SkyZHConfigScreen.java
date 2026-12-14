package io.github.bingkkni.skyzh.gui;

import io.github.bingkkni.skyzh.ClientPacks;
import io.github.bingkkni.skyzh.DisplayPriority;
import io.github.bingkkni.skyzh.HypixelServer;
import io.github.bingkkni.skyzh.LunarPriority;
import io.github.bingkkni.skyzh.SkyZH;
import io.github.bingkkni.skyzh.CurrencyName;
import io.github.bingkkni.skyzh.SkyZHConfig;
import io.github.bingkkni.skyzh.UpdateChecker;
import io.github.bingkkni.skyzh.SkyZHConfig.UpdateChannel;
import io.github.bingkkni.skyzh.SkyZHConfig.UpdateInstall;
import io.github.bingkkni.skyzh.capture.CaptureAnnouncer;
import io.github.bingkkni.skyzh.capture.TextCapture;
import io.github.bingkkni.skyzh.platform.ClientGui;
import io.github.bingkkni.skyzh.text.StyledText;
import io.github.bingkkni.skyzh.text.TextLayout;
import io.github.notenoughupdates.moulconfig.Config;
import io.github.notenoughupdates.moulconfig.DescriptionRendereringBehaviour;
import io.github.notenoughupdates.moulconfig.Social;
import io.github.notenoughupdates.moulconfig.TitleRenderingBehaviour;
import io.github.notenoughupdates.moulconfig.annotations.SearchTag;
import io.github.notenoughupdates.moulconfig.common.MyResourceLocation;
import io.github.notenoughupdates.moulconfig.common.RenderContext;
import io.github.notenoughupdates.moulconfig.common.text.StructuredText;
import io.github.notenoughupdates.moulconfig.gui.GuiComponent;
import io.github.notenoughupdates.moulconfig.gui.GuiContext;
import io.github.notenoughupdates.moulconfig.gui.GuiImmediateContext;
import io.github.notenoughupdates.moulconfig.gui.GuiElementComponent;
import io.github.notenoughupdates.moulconfig.gui.GuiOptionEditor;
import io.github.notenoughupdates.moulconfig.gui.KeyboardEvent;
import io.github.notenoughupdates.moulconfig.gui.MoulConfigEditor;
import io.github.notenoughupdates.moulconfig.gui.MouseEvent;
import io.github.notenoughupdates.moulconfig.gui.component.CenterComponent;
import io.github.notenoughupdates.moulconfig.gui.editors.ComponentEditor;
import io.github.notenoughupdates.moulconfig.gui.editors.GuiOptionEditorAccordion;
import io.github.notenoughupdates.moulconfig.gui.editors.GuiOptionEditorBoolean;
import io.github.notenoughupdates.moulconfig.gui.editors.GuiOptionEditorButton;
import io.github.notenoughupdates.moulconfig.gui.editors.GuiOptionEditorDropdown;
import io.github.notenoughupdates.moulconfig.gui.editors.GuiOptionEditorInfoText;
import io.github.notenoughupdates.moulconfig.platform.MoulConfigPlatform;
import io.github.notenoughupdates.moulconfig.platform.MoulConfigScreenComponent;
import io.github.notenoughupdates.moulconfig.processor.ProcessedCategory;
import io.github.notenoughupdates.moulconfig.processor.ProcessedOption;
import java.lang.reflect.Type;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.IMEPreeditOverlay;
import net.minecraft.client.gui.screens.ConfirmLinkScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;

/**
 * The settings screen shared by Mod Menu and commands.
 *
 * <p>Drawn by MoulConfig, the editor SkyHanni builds its settings with and Skyblocker uses by default,
 * so it looks and handles like the screens SkyBlock players already know: categories on the left,
 * type-to-search, collapsible groups and one card per option. The options are assembled here rather
 * than from annotated fields, because {@link SkyZHConfig} keeps its hand-editable JSON and several
 * options change more than their own field. The build relocates MoulConfig into this mod, so whatever
 * version those mods bundle never meets this one.
 */
public final class SkyZHConfigScreen {
	private static final URI GITHUB_URI = URI.create("https://github.com/BingKKni/SkyBlockZH");
	private static final URI ISSUES_URI = URI.create("https://github.com/BingKKni/SkyBlockZH/issues");

	/** Consumed on the next tick, after ChatScreen has closed itself. */
	private static boolean commandScreenRequested;
	private static LocalPlayer commandScreenPlayer;

	private SkyZHConfigScreen() {
	}

	/** Builds the screen; closing it returns to {@code parent}. */
	public static Screen create(Screen parent) {
		SkyZHConfig config = SkyZHConfig.get();
		Layout layout = new Layout();
		List<Category> categories = List.of(
			new Category("general", layout,
				welcome(),
				toggle("enabled", () -> config.enabled, value -> config.enabled = value).always(),
				choice("updateCheck", List.of(Update.values()), value -> "skyzh.updateCheck." + value.key,
					() -> !config.updateCheck ? Update.OFF : config.updateChannel == UpdateChannel.BETA ? Update.BETA : Update.RELEASE,
					value -> {
						config.updateCheck = value != Update.OFF;
						if (value != Update.OFF) config.updateChannel = value == Update.BETA ? UpdateChannel.BETA : UpdateChannel.RELEASE;
					}),
				choice("updateInstall", List.of(UpdateInstall.values()), value -> "skyzh.updateInstall." + value.key(),
					() -> config.updateInstall, value -> config.updateInstall = value).shownWhen(() -> config.updateCheck),
				toggle("originalTips", () -> config.originalTips, value -> config.originalTips = value)),
			new Category("translation", layout,
				toggle("translateSkyBlockName", () -> config.translateSkyBlockName, value -> config.translateSkyBlockName = value),
				toggle("translateItemNames", () -> config.translateItemNames, value -> {
					config.translateItemNames = value;
					SkyZHConfig.bumpGeneration();
				}),
				toggle("translateMobNames", () -> config.translateMobNames, value -> {
					config.translateMobNames = value;
					SkyZHConfig.bumpGeneration();
				}),
				toggle("translateMapNames", () -> config.translateMapNames, value -> {
					config.translateMapNames = value;
					SkyZHConfig.bumpGeneration();
				}),
				new Group("currencies", java.util.Arrays.stream(CurrencyName.values())
					.map(currency -> toggle("currency." + currency.key(), () -> config.translates(currency), value -> {
						config.translate(currency, value);
						SkyZHConfig.bumpGeneration();
					})).toArray(Entry[]::new))),
			new Category("advanced", layout,
				choice("legacyFont", List.of(true, false), value -> "skyzh.legacyFont." + (value ? "on" : "off"),
					() -> config.legacyFont, value -> config.legacyFont = value),
				new Group("displayPriority",
					choice("displayPriority", List.of(DisplayPriority.values()), value -> "skyzh.priority." + value.key(),
						() -> config.displayPriority, value -> {
							config.displayPriority = value;
							SkyZHConfig.bumpGeneration();
						})),
				new Group("capture",
					toggle("captureUntranslated", () -> config.captureUntranslated, value -> config.captureUntranslated = value),
					toggle("captureNotifications", () -> config.captureNotifications, value -> {
						config.captureNotifications = value;
						CaptureAnnouncer.clear();
					}),
					toggle("autoClearCapture", () -> config.autoClearCapture, value -> config.autoClearCapture = value))),
			new Category("about", layout,
				info("version", Component.literal("SkyZH " + version())),
				info("build", buildDescription()),
				info("credits", Component.literal("inkkni\nCute_leaf_ovo")),
				new Group("licenses",
					license("MoulConfig", "LGPL-3.0-or-later", "https://github.com/NotEnoughUpdates/MoulConfig"),
					license("LibNinePatch", "MPL-2.0", "https://github.com/Juuxel/LibNinePatch"))));
		return new SettingsScreen(new MoulConfigEditor<>(ProcessedCategory.collect(categories), layout), parent);
	}

	private static String version() {
		String version = FabricLoader.getInstance().getModContainer(SkyZH.MOD_ID)
			.map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("");
		int metadata = version.indexOf('+');
		return metadata < 0 ? version : version.substring(0, metadata);
	}

	/**
	 * Queues the settings screen for the next client tick.
	 *
	 * <p>{@code ChatScreen} closes itself after {@code sendCommand} returns. Opening a screen from the
	 * command injection therefore loses to that close in the same call stack; consuming this request
	 * from the tick hook puts the settings screen up after the chat screen is gone.
	 */
	public static void openFromCommand() {
		Minecraft minecraft = Minecraft.getInstance();
		commandScreenPlayer = minecraft == null ? null : minecraft.player;
		commandScreenRequested = true;
	}

	/** Runs once per client tick after the command input path has completed. */
	public static void tick(Minecraft minecraft) {
		if (commandScreenRequested) {
			LocalPlayer requestedPlayer = commandScreenPlayer;
			clearCommandScreenRequest();
			if (requestedPlayer != null && minecraft.player == requestedPlayer && minecraft.level != null) {
				ClientGui.setScreen(minecraft, create(null));
				return;
			}
		}

		if (minecraft.player == null || minecraft.level == null || !HypixelServer.isHypixel()) return;
		maybeShowFirstRun(minecraft);
		LunarPriority.onJoin(minecraft);
	}

	/** Sends the first-install greeting once, without opening or replacing a screen. */
	private static void maybeShowFirstRun(Minecraft minecraft) {
		SkyZHConfig config = SkyZHConfig.get();
		if (config.welcomeShown) return;

		ClientGui.chat(minecraft, welcomeMessage());
		config.welcomeShown = true;
		config.save();
	}

	/** Only the GitHub label carries interaction; surrounding text remains ordinary chat. */
	public static Component welcomeMessage() {
		return Component.literal("[SkyZH] ").withStyle(ChatFormatting.AQUA)
			.append(Component.literal("感谢您下载 ").withStyle(ChatFormatting.GREEN))
			.append(Component.literal("SkyBlockZH").withStyle(ChatFormatting.AQUA))
			.append(Component.literal("！目前 Mod 的翻译覆盖尚不完全，如有任何建议、反馈（翻译错误，排版异常，对 Mod 功能的建议等），欢迎前往 ").withStyle(ChatFormatting.GREEN))
			.append(welcomeLink("[Github]", GITHUB_URI, "点击前往开发者的项目仓库!", ChatFormatting.AQUA))
			.append(Component.literal(" ").withStyle(ChatFormatting.AQUA))
			.append(Component.literal("向我们提出意见！").withStyle(ChatFormatting.GREEN));
	}

	private static Component welcomeLink(String label, URI uri, String hover, ChatFormatting color) {
		return Component.literal(label).withStyle(style -> style.withColor(color)
			.withClickEvent(new ClickEvent.OpenUrl(uri))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(hover).withStyle(ChatFormatting.YELLOW))));
	}

	/** Whether {@code screen} is this one, where MoulConfig sends every typed character to its search field. */
	public static boolean takesTyping(Screen screen) {
		return screen instanceof SettingsScreen;
	}

	static boolean commandScreenRequested() {
		return commandScreenRequested;
	}

	static void clearCommandScreenRequest() {
		commandScreenRequested = false;
		commandScreenPlayer = null;
	}

	private static Entry toggle(String key, BooleanSupplier value, Consumer<Boolean> sink) {
		return new Entry(key, boolean.class, value::getAsBoolean, set -> sink.accept((Boolean) set),
			entry -> new GuiOptionEditorBoolean(entry, -1, entry.getConfig()) {
				@Override
				protected GuiComponent wrapComponent(GuiComponent control) { return card(this, entry, control); }

				@Override
				public int getHeight() { return getDelegate().getHeight(); }
			});
	}

	/** A dropdown over {@code values}; MoulConfig reads and writes the index of the chosen label. */
	private static <T> Entry choice(String key, List<T> values, Function<T, String> label, Supplier<T> value, Consumer<T> sink) {
		String[] labels = values.stream().map(each -> Component.translatable(label.apply(each)).getString()).toArray(String[]::new);
		return new Entry(key, int.class, () -> values.indexOf(value.get()), index -> sink.accept(values.get((Integer) index)),
			entry -> new GuiOptionEditorDropdown(entry, labels, true) {
				@Override
				protected GuiComponent wrapComponent(GuiComponent control) { return card(this, entry, control); }

				@Override
				public int getHeight() { return getDelegate().getHeight(); }
			});
	}

	/** Read-only cards use the same CJK wrapping as settings, without an interactive control. */
	private static Entry info(String key, Component description) {
		return new Entry(key, Component.translatable("skyzh.about." + key), description,
			Void.class, () -> null, ignored -> {},
			entry -> new GuiOptionEditorInfoText(entry, MoulConfigPlatform.wrap(Component.empty())) {
				@Override
				protected GuiComponent wrapComponent(GuiComponent control) { return card(this, entry, control); }

				@Override
				public int getHeight() { return getDelegate().getHeight(); }
			}).always();
	}

	private static String settingsTitle(String version, String buildChannel) {
		return "SkyZH " + version + ("beta".equals(buildChannel) ? " Beta" : "");
	}

	private static Component buildDescription() {
		var build = UpdateChecker.buildInfo();
		String commits = build.getProperty("commits", "0");
		if (!commits.matches("[1-9][0-9]*")) return Component.translatable("skyzh.about.build.unknown");
		return Component.translatable("skyzh.about.build.number",
			Component.translatable("skyzh.updateCheck." + (build.getProperty("channel", "release").equals("beta") ? "beta" : "release")),
			commits);
	}

	/** The greeting that heads General, with the way to report a problem. */
	private static Entry welcome() {
		Entry entry = link("welcome", Component.translatable("skyzh.welcome.title"), Component.translatable("skyzh.welcome.description"), ISSUES_URI);
		entry.heading = true;
		return entry;
	}

	private static Entry license(String project, String license, String url) {
		return link(project, Component.literal(project), Component.literal(license), URI.create(url));
	}

	private static Entry link(String key, Component title, Component description, URI uri) {
		Runnable report = () -> ConfirmLinkScreen.confirmLinkNow(ClientGui.screen(Minecraft.getInstance()), uri);
		return new Entry(key, title, description,
			Runnable.class, () -> report, ignored -> {},
			self -> new GuiOptionEditorButton(self, -1, MoulConfigPlatform.wrap(Component.literal("GitHub")), self.getConfig()) {
				@Override
				protected GuiComponent wrapComponent(GuiComponent control) { return card(this, self, control); }

				@Override
				public int getHeight() { return getDelegate().getHeight(); }
			}).always();
	}

	/** Keep MoulConfig's cards and controls, but use our existing CJK-aware wrapping for descriptions. */
	private static GuiComponent card(ComponentEditor owner, Entry entry, GuiComponent control) {
		return owner.new EditorComponentWrapper(new CenterComponent(control)) {
			private int descriptionWidth = 156;

			@Override
			protected void renderTitle(GuiImmediateContext context) {
				if (entry.heading) { super.renderTitle(context); return; }
				var render = context.getRenderContext();
				var font = render.getMinecraft().getDefaultFontRenderer();
				// The wrapper places its centered child in the area starting at y=15.
				int controlTop = 15 + Math.max(0, (context.getHeight() - 15) / 2 - control.getHeight() / 2);
				int y = entry.type == Void.class ? (context.getHeight() - 2) / 2
					: Math.max(font.getHeight() / 2, controlTop - (font.getHeight() + 1) / 2 - 2);
				render.drawStringCenteredScaledMaxWidth(entry.getName(), font, context.getWidth() / 6,
					y, true, context.getWidth() / 3 - 10, 0xe0e0e0);
			}

			private List<Component> lines(int width) {
				StyledText text = StyledText.of(entry.description);
				List<Component> lines = new ArrayList<>();
				int start = 0;
				for (String paragraph : text.plain().split("\n", -1)) {
					lines.addAll(TextLayout.wrap(Minecraft.getInstance().font, text.slice(start, start + paragraph.length()), width));
					start += paragraph.length() + 1;
				}
				return lines;
			}

			@Override
			protected int getDescriptionHeight() {
				return Math.max(45, lines(this.descriptionWidth).size() * 10 + 14);
			}

			@Override
			protected void renderDescription(GuiImmediateContext context) {
				this.descriptionWidth = context.getWidth() * 2 / 3 - 10;
				RenderContext render = context.getRenderContext();
				var font = render.getMinecraft().getDefaultFontRenderer();
				List<Component> descriptionLines = lines(this.descriptionWidth);
				int lineHeight = font.getHeight() + 1;
				int top = entry.heading ? font.getHeight() + 13 : 5;
				int textHeight = descriptionLines.size() * lineHeight - 1;
				int y = top + Math.max(0, (context.getHeight() - top - 5 - textHeight) / 2);
				render.pushMatrix();
				render.translate(5 + context.getWidth() / 3, y);
				for (Component line : descriptionLines) {
					render.drawString(font, MoulConfigPlatform.wrap(line), 0, 0, 0xc0c0c0, false);
					render.translate(0, font.getHeight() + 1);
				}
				render.popMatrix();
			}
		};
	}

	private enum Update {
		OFF("off"), RELEASE("release"), BETA("beta");

		private final String key;

		Update(String key) { this.key = key; }
	}

	/** MoulConfig's own close leaves no screen at all; this one returns to whatever opened it, saving on the way. */
	private static final class SettingsScreen extends MoulConfigScreenComponent {
		private final SkyZHConfig config = SkyZHConfig.get();
		private final boolean captureInitiallyEnabled = this.config.captureUntranslated;
		private final boolean legacyFontInitially = this.config.legacyFont;
		private final io.github.bingkkni.skyzh.compat.InputMethodCompat inputMethod = new io.github.bingkkni.skyzh.compat.InputMethodCompat();
		private IMEPreeditOverlay preeditOverlay;
		private int preeditX;
		private int preeditY;

		SettingsScreen(MoulConfigEditor<?> editor, Screen parent) {
			super(Component.literal("SkyZH"), new GuiContext(new GuiElementComponent(editor)), parent);
		}

		/** Also runs when returning from a link confirmation; init() only runs on the first visit. */
		@Override
		public void added() {
			super.added();
			this.minecraft.onTextInputFocusChange(this, true);
		}

		@Override
		public void tick() {
			super.tick();
			this.inputMethod.typing();
		}

		/** MoulConfig receives committed characters, but has no handler for native IME composition. */
		@Override
		public boolean preeditUpdated(PreeditEvent event) {
			if (event == null) {
				this.preeditOverlay = null;
			} else {
				if (this.preeditOverlay == null) {
					var context = createContext();
					this.preeditX = Math.clamp(context.getMouseX(), 0, Math.max(0, this.width - 1));
					this.preeditY = Math.clamp(context.getMouseY(), 0, Math.max(0, this.height - this.font.lineHeight));
				}
				this.preeditOverlay = new IMEPreeditOverlay(event, this.font, this.font.lineHeight + 1);
			}
			return true;
		}

		@Override
		public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
			super.extractRenderState(graphics, mouseX, mouseY, partialTick);
			if (this.preeditOverlay != null) {
				// Keep composition anchored while the pointer moves. Vanilla also positions the OS candidate window.
				this.preeditOverlay.updateInputPosition(this.preeditX, this.preeditY);
				graphics.setPreeditOverlay(this.preeditOverlay);
			}
		}

		@Override
		public void removed() {
			this.inputMethod.removed();
			this.preeditOverlay = null;
			this.minecraft.onTextInputFocusChange(this, false);
			super.removed();
		}

		@Override
		public void onClose() {
			boolean flushCapture = this.captureInitiallyEnabled && !this.config.captureUntranslated;
			this.config.save();
			if (flushCapture) {
				TextCapture.flush();
			}
			ClientGui.setScreen(this.minecraft, getPreviousScreen());
			if (this.config.legacyFont != this.legacyFontInitially) ClientPacks.reload();
		}
	}

	/** What MoulConfig asks the config object about the screen as a whole. */
	private static final class Layout extends Config {
		private final List<Social> socials = List.of(new GitHub());
		private final StructuredText title = MoulConfigPlatform.wrap(Component.literal(settingsTitle(version(),
			UpdateChecker.buildInfo().getProperty("channel"))).withStyle(ChatFormatting.GOLD));

		@Override
		public StructuredText getTitle() {
			return title;
		}

		@Override
		public List<Social> getSocials() {
			return this.socials;
		}

		/** Chinese scaled down to fit a fixed card is unreadable, so a long description grows its card instead. */
		@Override
		public DescriptionRendereringBehaviour getDescriptionBehaviour(ProcessedOption option) {
			return DescriptionRendereringBehaviour.EXPAND_PANEL;
		}

		/** A heading is too long for the left third every other card keeps for its name. */
		@Override
		public TitleRenderingBehaviour getTitleRenderingBehaviour(ProcessedOption option) {
			return ((Entry) option).heading ? TitleRenderingBehaviour.WIDE_CENTERED_UNDERLINED : TitleRenderingBehaviour.LEFT;
		}
	}

	/** The GitHub mark in the title bar, where SkyHanni keeps its links. */
	private static final class GitHub extends Social {
		@Override
		public void onClick() {
			ConfirmLinkScreen.confirmLinkNow(ClientGui.screen(Minecraft.getInstance()), GITHUB_URI);
		}

		@Override
		public List<StructuredText> getTooltip() {
			return List.of(MoulConfigPlatform.wrap(Component.literal("GitHub")));
		}

		@Override
		public MyResourceLocation getIcon() {
			return new MyResourceLocation(SkyZH.MOD_ID, "social/github.png");
		}
	}

	/** A tab on the left: its options in display order, each group followed by the options it folds away. */
	private static final class Category implements ProcessedCategory {
		private final String key;
		private final List<ProcessedOption> options = new ArrayList<>();
		private final Map<Integer, ProcessedOption> groups = new HashMap<>();

		Category(String key, Layout layout, Entry... entries) {
			this.key = key;
			for (Entry entry : entries) add(entry, -1, layout);
		}

		private void add(Entry entry, int group, Layout layout) {
			entry.category = this;
			entry.layout = layout;
			entry.accordionId = group;
			this.options.add(entry);
			if (entry instanceof Group block) {
				block.id = this.groups.size();
				this.groups.put(block.id, block);
				for (Entry child : block.children) add(child, block.id, layout);
			}
		}

		@Override
		public StructuredText getDisplayName() {
			return MoulConfigPlatform.wrap(Component.translatable("skyzh.category." + this.key));
		}

		@Override
		public StructuredText getDescription() {
			return MoulConfigPlatform.wrap(Component.translatable("skyzh.category." + this.key + ".tooltip"));
		}

		@Override
		public String getIdentifier() {
			return this.key;
		}

		@Override
		public String getParentCategoryId() {
			return null;
		}

		@Override
		public List<ProcessedOption> getOptions() {
			return this.options;
		}

		@Override
		public Map<Integer, ProcessedOption> getAccordionAnchors() {
			return this.groups;
		}

		@Override
		public String getDebugDeclarationLocation() {
			return this.key;
		}
	}

	/** One card: a name, a description, the value MoulConfig reads and writes, and the editor that shows it. */
	private static class Entry implements ProcessedOption {
		private final String key;
		private final Component name;
		private final Component description;
		private final Type type;
		private final Supplier<?> value;
		private final Consumer<Object> sink;
		private final Function<Entry, GuiOptionEditor> factory;
		/** A heading spans its card and stays out of search results. */
		boolean heading;
		/** Everything except the master switch waits for the master switch. */
		boolean gated = true;
		BooleanSupplier shown = () -> true;
		int accordionId = -1;
		Category category;
		Layout layout;
		GuiOptionEditor editor;

		Entry(String key, Type type, Supplier<?> value, Consumer<Object> sink, Function<Entry, GuiOptionEditor> factory) {
			this(key, Component.translatable("skyzh.option." + key), Component.translatable("skyzh.option." + key + ".tooltip"),
				type, value, sink, factory);
		}

		Entry(String key, Component name, Component description, Type type, Supplier<?> value, Consumer<Object> sink,
			Function<Entry, GuiOptionEditor> factory) {
			this.key = key;
			this.name = name;
			this.description = description;
			this.type = type;
			this.value = value;
			this.sink = sink;
			this.factory = factory;
		}

		Entry always() {
			this.gated = false;
			return this;
		}

		Entry shownWhen(BooleanSupplier shown) {
			this.shown = shown;
			return this;
		}

		@Override
		public GuiOptionEditor getEditor() {
			if (this.editor == null) this.editor = new Gate(this, this.factory.apply(this));
			return this.editor;
		}

		@Override
		public SearchTag[] getSearchTags() {
			return new SearchTag[0];
		}

		@Override
		public int getAccordionId() {
			return this.accordionId;
		}

		@Override
		public ProcessedCategory getCategory() {
			return this.category;
		}

		@Override
		public StructuredText getName() {
			return MoulConfigPlatform.wrap(this.name);
		}

		@Override
		public StructuredText getDescription() {
			return MoulConfigPlatform.wrap(this.description);
		}

		@Override
		public String getPath() {
			return this.key;
		}

		@Override
		public Config getConfig() {
			return this.layout;
		}

		@Override
		public Object get() {
			return this.value.get();
		}

		@Override
		public Type getType() {
			return this.type;
		}

		@Override
		public boolean set(Object value) {
			this.sink.accept(value);
			return true;
		}

		@Override
		public void explicitNotifyChange() {
		}

		@Override
		public String getDebugDeclarationLocation() {
			return this.key;
		}
	}

	/** A collapsible block, MoulConfig's accordion. */
	private static final class Group extends Entry {
		final List<Entry> children;
		int id;

		Group(String key, Entry... children) {
			super(key, Component.translatable("skyzh.group." + key), Component.empty(), Void.class, () -> null, ignored -> {}, null);
			this.children = List.of(children);
		}

		/** Left unwrapped: MoulConfig recognises an accordion by its editor's class. */
		@Override
		public GuiOptionEditor getEditor() {
			if (this.editor == null) this.editor = new GuiOptionEditorAccordion(this, this.id);
			return this.editor;
		}
	}

	/**
	 * The two rules MoulConfig has no notion of: an option that does not apply takes no room, and one
	 * waiting for the master switch is dimmed and ignores input.
	 */
	private static final class Gate extends GuiOptionEditor {
		private final Entry entry;
		private final GuiOptionEditor editor;

		Gate(Entry entry, GuiOptionEditor editor) {
			super(entry);
			this.entry = entry;
			this.editor = editor;
		}

		private boolean shown() {
			return this.entry.shown.getAsBoolean();
		}

		private boolean usable() {
			return shown() && (!this.entry.gated || SkyZHConfig.get().enabled);
		}

		/** MoulConfig leaves five pixels after every card; a hidden one gives them back. */
		@Override
		public int getHeight() {
			return shown() ? this.editor.getHeight() : -5;
		}

		@Override
		public void render(RenderContext context, int x, int y, int width) {
			if (!shown()) return;
			this.editor.render(context, x, y, width);
			// A card's background stops two pixels short of its height.
			if (!usable()) context.drawColoredRect(x, y, x + width, y + getHeight() - 2, 0x80000000);
		}

		@Override
		public void renderOverlay(RenderContext context, int x, int y, int width) {
			if (shown()) this.editor.renderOverlay(context, x, y, width);
		}

		@Override
		public boolean mouseInput(int x, int y, int width, int mouseX, int mouseY, MouseEvent event) {
			return usable() && this.editor.mouseInput(x, y, width, mouseX, mouseY, event);
		}

		@Override
		public boolean mouseInputOverlay(int x, int y, int width, int mouseX, int mouseY, MouseEvent event) {
			return usable() && this.editor.mouseInputOverlay(x, y, width, mouseX, mouseY, event);
		}

		@Override
		public boolean keyboardInput(KeyboardEvent event) {
			return usable() && this.editor.keyboardInput(event);
		}

		@Override
		public boolean fulfillsSearch(String word) {
			return shown() && !this.entry.heading && this.editor.fulfillsSearch(word);
		}

		@Override
		public void setGuiContext(GuiContext context) {
			this.editor.setGuiContext(context);
		}
	}
}
