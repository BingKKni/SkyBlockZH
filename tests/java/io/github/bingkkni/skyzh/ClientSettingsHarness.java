package io.github.bingkkni.skyzh;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.serialization.Codec;
import io.github.bingkkni.skyzh.capture.CaptureContext;
import io.github.bingkkni.skyzh.hook.NameTag;
import io.github.bingkkni.skyzh.hook.SidebarText;
import io.github.bingkkni.skyzh.text.ContainerTitle;
import io.github.bingkkni.skyzh.text.ChatDisplayCache;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import io.github.bingkkni.skyzh.platform.InputHarness;
import io.github.bingkkni.skyzh.text.TooltipTranslator;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.client.KeyMapping;
import io.github.bingkkni.skyzh.platform.PlatformFixtures;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.metadata.MetadataSectionType;
import net.minecraft.server.packs.resources.IoSupplier;

/** Config migration, vanilla key registration, the mod's own packs and the fail-closed client boundary, without a window. */
public final class ClientSettingsHarness {
	private static int passed;
	private static int failed;

	private ClientSettingsHarness() {
	}

	public static void main(String[] args) throws Exception {
		inputMethods();
		config();
		packs();
		legacyFont();
		welcome();
		lunarPriority();
		about();
		updates();
		keys();
		originalToggle();
		chatCache();
		servers();

		System.out.printf("通过 %d / 失败 %d%n", passed, failed);
		if (failed > 0) {
			System.exit(1);
		}
	}

	public static final class FocusPreference {
		public boolean value;
		public int changes;
		public boolean getPreferredState() { return value; }
		public void setPreferredState(boolean value) { this.value = value; changes++; }
	}

	private static void inputMethods() throws Exception {
		var missing = new io.github.bingkkni.skyzh.compat.InputMethodCompat();
		missing.typing(); missing.removed();
		for (boolean initial : List.of(false, true)) {
			var preference = new FocusPreference(); preference.value = initial;
			var compat = new io.github.bingkkni.skyzh.compat.InputMethodCompat();
			for (var entry : java.util.Map.of("container", (Object) preference, "resolved", true,
				"getPreferred", FocusPreference.class.getMethod("getPreferredState"),
				"setPreferred", FocusPreference.class.getMethod("setPreferredState", boolean.class)).entrySet()) {
				var field = compat.getClass().getDeclaredField(entry.getKey()); field.setAccessible(true); field.set(compat, entry.getValue());
			}
			compat.typing(); compat.typing();
			check("MoulConfig 搜索期间允许输入法 " + initial, preference.value, true);
			check("每 tick 不重复更改输入法状态 " + initial, preference.changes, initial ? 0 : 1);
			compat.removed();
			check("离开设置恢复此前状态 " + initial, preference.value, initial);
			compat.typing(); compat.removed();
			check("链接确认返回后仍能恢复状态 " + initial, preference.value, initial);
		}
	}

	private static void config() {
		SkyZHConfig defaults = SkyZHConfig.fromJson(new JsonObject());
		check("旧配置不启用代理", defaults.updateProxy.configured(), false);
		defaults.updateProxy = new io.github.bingkkni.skyzh.update.UpdateProxy("https://Proxy.example:8443", "AccountABC", "PasswordXYZ");
		var restoredProxy = SkyZHConfig.fromJson(defaults.toJson()).updateProxy;
		check("代理协议和域名保存读取", restoredProxy.url(), defaults.updateProxy.url());
		check("代理账号保存读取保留大小写", restoredProxy.account(), "AccountABC");
		check("代理密码保存读取保留大小写", restoredProxy.password(), "PasswordXYZ");
		check("错误代理配置不会阻止启动", SkyZHConfig.fromJson(JsonParser.parseString("{\"proxyUrl\":\"bad\"}").getAsJsonObject()).updateProxy.configured(), false);
		check("显示优先级默认兼容", defaults.displayPriority, DisplayPriority.DEFAULT);
		for (DisplayPriority priority : DisplayPriority.values()) {
			defaults.displayPriority = priority;
			check("显示优先级可保存再读取 " + priority, SkyZHConfig.fromJson(defaults.toJson()).displayPriority, priority);
		}
		check("未知显示优先级回退默认", SkyZHConfig.fromJson(JsonParser.parseString(
			"{\"displayPriority\":\"unexpected\"}").getAsJsonObject()).displayPriority, DisplayPriority.DEFAULT);
		check("更新检查默认开", defaults.updateCheck, true);
		check("帮助改进翻译默认开", defaults.helpImproveTranslation, true);
		check("首次引导默认未显示", defaults.welcomeShown, false);
		check("采集提示默认开", defaults.captureNotifications, true);
		check("启动清空默认关", defaults.autoClearCapture, false);
		check("采集总开关仍默认关", defaults.captureUntranslated, false);
		check("生物名默认翻译", defaults.translateMobNames, true);
		check("更新渠道默认正式版", defaults.updateChannel, SkyZHConfig.UpdateChannel.RELEASE);
		check("安装方式默认自动", defaults.updateInstall, SkyZHConfig.UpdateInstall.AUTO);
		check("文本间距默认 1.12.2", defaults.legacyFont, true);
		check("旧配置默认翻译地图", defaults.translateMapNames, true);
		defaults.translateMapNames = false;
		for (CurrencyName currency : CurrencyName.values()) {
			check("旧配置默认翻译 " + currency, defaults.translates(currency), true);
			defaults.translate(currency, false);
			var copy = SkyZHConfig.fromJson(defaults.toJson());
			check("货币独立保存 " + currency, copy.disabledCurrencies() == currency.mask(), true);
			defaults.translate(currency, true);
		}
		defaults.translateMobNames = false;
		defaults.updateChannel = SkyZHConfig.UpdateChannel.BETA;
		defaults.updateInstall = SkyZHConfig.UpdateInstall.NOTIFY;
		defaults.legacyFont = false;
		SkyZHConfig changed = SkyZHConfig.fromJson(defaults.toJson());
		check("地图名关闭可保存再读取", changed.translateMapNames, false);
		check("生物名关闭可保存再读取", changed.translateMobNames, false);
		check("测试版渠道可保存再读取", changed.updateChannel, SkyZHConfig.UpdateChannel.BETA);
		check("仅检查可保存再读取", changed.updateInstall, SkyZHConfig.UpdateInstall.NOTIFY);
		check("原版全角可保存再读取", changed.legacyFont, false);
		check("未知安装方式回退自动", SkyZHConfig.fromJson(JsonParser.parseString(
			"{\"updateInstall\":\"later\",\"updateChannel\":\"nightly\"}").getAsJsonObject()).updateInstall, SkyZHConfig.UpdateInstall.AUTO);

		SkyZHConfig old = SkyZHConfig.fromJson(JsonParser.parseString("""
			{"enabled":false,"showOriginal":false,"captureUntranslated":true,"captureDirectory":"my-captures","captureServer":"example.org"}
			""").getAsJsonObject());
		check("旧配置保留总开关", old.enabled, false);
		check("旧配置缺少更新检查时默认开", old.updateCheck, true);
		check("旧配置缺少帮助改进翻译时默认开", old.helpImproveTranslation, true);
		check("旧配置缺少引导状态时显示引导", old.welcomeShown, false);
		check("旧对比开关不影响新提示默认值", old.originalTips, true);
		check("保存移除旧对比字段", old.toJson().has("showOriginal"), false);
		check("保存移除旧 IP 限制字段", old.toJson().has("captureServer"), false);
		old.originalTips = false;
		check("原文提示关闭可保存再读取", SkyZHConfig.fromJson(old.toJson()).originalTips, false);
		check("旧配置保留采集开关", old.captureUntranslated, true);
		check("旧配置保留目录", old.captureDirectory, "my-captures");
		check("旧配置缺少提示键时默认开", old.captureNotifications, true);
		check("旧配置缺少清空键时不删除数据", old.autoClearCapture, false);

		old.captureNotifications = false;
		old.autoClearCapture = true;
		old.updateCheck = false;
		old.helpImproveTranslation = false;
		old.welcomeShown = true;
		SkyZHConfig restored = SkyZHConfig.fromJson(old.toJson());
		check("提示关闭可保存再读取", restored.captureNotifications, false);
		check("自动清空可保存再读取", restored.autoClearCapture, true);
		check("更新检查关闭可保存再读取", restored.updateCheck, false);
		check("帮助改进翻译状态可保存再读取", restored.helpImproveTranslation, false);
		check("首次引导状态可保存再读取", restored.welcomeShown, true);
		check("保存不修改采集目录", restored.captureDirectory, "my-captures");
		check("文件含提示说明", old.toJson().getAsJsonObject("_说明").has("captureNotifications"), true);
		check("文件含自动清空说明", old.toJson().getAsJsonObject("_说明").has("autoClearCapture"), true);
		check("文件含更新检查说明", old.toJson().getAsJsonObject("_说明").has("updateCheck"), true);
		check("文件含首次引导说明", old.toJson().getAsJsonObject("_说明").has("welcomeShown"), true);
	}

	/**
	 * The mod's packs, read out of a jar the way Fabric Loader hands them over. The assets pack is rooted
	 * at the jar's own root, a path with no file name, and Lunar Client's patch to vanilla's
	 * PathPackResources reads that name on every lookup: no built-in pack may be one, and what stands in
	 * for it has to answer exactly as vanilla does.
	 */
	private static void packs() throws Exception {
		Path work = Files.createTempDirectory("skyzh-packs-harness");
		try {
			Path jar = work.resolve("mod.jar");
			Path folder = work.resolve("mod");
			try (FileSystem zip = FileSystems.newFileSystem(jar, Map.of("create", "true"))) {
				for (String file : List.of("root.txt", "assets/stray.txt", "assets/Not Valid/a.json", "assets/skyzh/icon.png",
					"assets/skyzh/lang/en_us.json", "assets/skyzh/lang/zh_cn.json", "assets/moulconfig/slider/a.png",
					"skyzh_legacy_font/root.txt", "skyzh_legacy_font/assets/minecraft/font/include/unifont.json",
					"skyzh_legacy_font/assets/minecraft/font/minecraft-1.12.2/00_01.zip")) {
					write(zip.getPath(file));
				}
			}
			write(folder.resolve("root.txt"));
			write(folder.resolve("assets").resolve("skyzh").resolve("lang").resolve("zh_cn.json"));
			try (FileSystem zip = FileSystems.newFileSystem(jar)) {
				check("jar 根目录没有文件名", zip.getPath("/").getFileName(), null);
				samePack("jar 根目录", zip.getPath("/"), Set.of("moulconfig", "skyzh"), "skyzh", "lang",
					List.of("skyzh:lang/en_us.json", "skyzh:lang/zh_cn.json"));
				samePack("jar 内字体目录", zip.getPath("/skyzh_legacy_font"), Set.of("minecraft"), "minecraft", "font",
					List.of("minecraft:font/include/unifont.json", "minecraft:font/minecraft-1.12.2/00_01.zip"));
			}
			samePack("开发环境目录", folder, Set.of("skyzh"), "skyzh", "lang", List.of("skyzh:lang/zh_cn.json"));
		} finally {
			try (var paths = Files.walk(work)) {
				for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
			}
		}
	}

	/** Vanilla's own pack over the same directory is the reference; it is never handed anything it would log about. */
	private static void samePack(String name, Path root, Set<String> namespaces, String namespace, String directory, List<String> ids)
		throws IOException {
		PackResources pack = ClientPacks.pack("skyzh", root);
		PackResources vanilla = new PathPackResources(pack.location(), root);
		PackType type = PackType.CLIENT_RESOURCES;
		Identifier present = Identifier.parse(ids.get(0));
		var section = new MetadataSectionType<>("filter", Codec.STRING);
		check(name + "：不是原版路径资源包", pack instanceof PathPackResources, false);
		check(name + "：只认合法的命名空间目录", pack.getNamespaces(type), namespaces);
		check(name + "：递归列出目录内资源", List.copyOf(listed(pack, namespace, directory).keySet()), ids);
		check(name + "：列出的资源及内容与原版一致", listed(pack, namespace, directory), listed(vanilla, namespace, directory));
		check(name + "：不存在的目录列不出资源", listed(pack, namespace, "absent"), Map.of());
		check(name + "：能按标识符读到资源", read(pack.getResource(type, present)) != null, true);
		check(name + "：按标识符读到的内容与原版一致", read(pack.getResource(type, present)), read(vanilla.getResource(type, present)));
		check(name + "：不存在的资源返回空", pack.getResource(type, present.withPath(directory + "/absent.json")), null);
		check(name + "：标识符不能用 .. 绕出目录", pack.getResource(type, present.withPath(directory + "/../" + present.getPath())), null);
		check(name + "：能读到包根目录的文件", read(pack.getRootResource("root.txt")), "root.txt");
		check(name + "：没有 pack.mcmeta", pack.getRootResource("pack.mcmeta"), null);
		check(name + "：包元数据与原版一致", pack.getMetadataSection(section), vanilla.getMetadataSection(section));
	}

	private static Map<String, String> listed(PackResources pack, String namespace, String directory) {
		Map<String, String> files = new TreeMap<>();
		pack.listResources(PackType.CLIENT_RESOURCES, namespace, directory, (id, resource) -> {
			try {
				files.put(id.toString(), read(resource));
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		});
		return files;
	}

	private static String read(IoSupplier<InputStream> resource) throws IOException {
		if (resource == null) return null;
		try (InputStream in = resource.get()) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	/** Each fixture file holds its own name, which is enough to tell one file's content from another's. */
	private static void write(Path file) throws IOException {
		if (file.getParent() != null) Files.createDirectories(file.getParent());
		Files.writeString(file, file.getFileName().toString());
	}

	private static void legacyFont() throws Exception {
		var resource = ClientSettingsHarness.class.getResource("/skyzh_legacy_font/assets/minecraft/font/include/unifont.json");
		check("内置旧版字体清单存在", resource != null, true);
		Path root = Path.of(resource.toURI()).getParent().getParent().getParent().getParent().getParent();
		PackResources pack = ClientPacks.pack("skyzh/legacy_font", root);
		try (var resources = new net.minecraft.server.packs.resources.MultiPackResourceManager(PackType.CLIENT_RESOURCES, List.of(pack))) {
			var unifont = resources.getResource(Identifier.parse("minecraft:font/include/unifont.json")).orElseThrow();
			JsonObject json;
			try (var reader = unifont.openAsReader()) {
				json = JsonParser.parseReader(reader).getAsJsonObject();
			}
			var providers = json.getAsJsonArray("providers");
			check("旧版字体清单非空", providers.size() > 0, true);
			com.mojang.blaze3d.font.GlyphProvider commaProvider = null;
			com.mojang.blaze3d.font.GlyphProvider hyphenProvider = null;
			for (var element : providers) {
				var definition = net.minecraft.client.gui.font.providers.GlyphProviderDefinition.MAP_CODEC.codec()
					.parse(com.mojang.serialization.JsonOps.INSTANCE, element).getOrThrow();
				String hexFile = element.getAsJsonObject().get("hex_file").getAsString();
				if (hexFile.endsWith("/03_04.zip")) {
					commaProvider = definition.unpack().left().orElseThrow().load(resources);
				} else if (hexFile.endsWith("/02_14.zip")) {
					hyphenProvider = definition.unpack().left().orElseThrow().load(resources);
				}
			}
			check("加载 03_04 字体提供器", commaProvider != null, true);
			check("加载 02_14 字体提供器", hyphenProvider != null, true);
			try (var commas = commaProvider; var hyphens = hyphenProvider) {
				check("旧版中文逗号实际显示范围多一个空格（2px + 4px）", commas.getGlyph('\uff0c').info().getAdvance(), 6.0F);
				check("旧版英文逗号保持原宽度", commas.getGlyph(',').info().getAdvance(), 2.0F);
				check("旧版全角句点保持原宽度", commas.getGlyph('\uff0e').info().getAdvance(), 2.0F);
				check("旧版半角中点保持原宽度", commas.getGlyph('\uff65').info().getAdvance(), 2.0F);
				check("03_04 不误收全角连字符", commas.getGlyph('\uff0d'), null);
				check("全角连字符仍由原提供器渲染", hyphens.getGlyph('\uff0d') != null, true);
			}
		}
	}

	private static void lunarPriority() {
		var config = SkyZHConfig.fromJson(JsonParser.parseString("{\"welcomeShown\":true}").getAsJsonObject());
		check("新装 Lunar 可自动调整", LunarPriority.eligible(new SkyZHConfig(), true), true);
		check("旧版已欢迎仍可自动调整", LunarPriority.eligible(config, true), true);
		check("非 Lunar 不修改优先级", LunarPriority.eligible(config, false), false);
		for (var priority : java.util.List.of(DisplayPriority.HIGH, DisplayPriority.FORCE)) {
			config.displayPriority = priority;
			check("保留手动优先级 " + priority, LunarPriority.eligible(config, true), false);
		}
		config.displayPriority = DisplayPriority.DEFAULT;
		check("自动调整可保存", LunarPriority.savePriority(config, DisplayPriority.HIGH), true);
		config = SkyZHConfig.fromJson(config.toJson());
		check("自动调整后使用高", config.displayPriority, DisplayPriority.HIGH);
		check("已触发标记", config.lunarPriorityApplied, true);
		check("恢复默认可保存", LunarPriority.savePriority(config, DisplayPriority.DEFAULT), true);
		config = SkyZHConfig.fromJson(config.toJson());
		check("恢复后保持默认", config.displayPriority, DisplayPriority.DEFAULT);
		check("恢复后重启不再调整", LunarPriority.eligible(config, true), false);
		check("自动调整说明", config.toJson().getAsJsonObject("_说明").get("lunarPriorityApplied").getAsString(),
			"是否已在 Lunar 客户端触发了翻译优先级自动调整逻辑。");
		var message = LunarPriority.message("test");
		check("Lunar 提示文案和颜色", TranslationHarness.legacy(message),
			"§b[SkyZH] §f检测到您正在游玩 §aLunar §f客户端，为了保证翻译体验，已帮您将翻译优先级设置为§a高§f! §c§l[调整回默认] §e§l[打开 SkyZH 设置]");
		var text = io.github.bingkkni.skyzh.text.StyledText.of(message);
		for (String[] button : new String[][] {
			{"[调整回默认]", "/skyzh lunarundo test", "§c点击将优先级调整回默认优先级，部分翻译在 Lunar 客户端上可能不会工作"},
			{"[打开 SkyZH 设置]", "/skyzh", "§e点击打开 SkyZH 设置菜单!"}
		}) {
			int start = text.plain().indexOf(button[0]);
			Style style = text.styleAt(start);
			check("按钮本地命令 " + button[0], style.getClickEvent(), new net.minecraft.network.chat.ClickEvent.RunCommand(button[1]));
			check("按钮悬浮提示 " + button[0], TranslationHarness.legacy(((net.minecraft.network.chat.HoverEvent.ShowText)
				style.getHoverEvent()).value()), button[2]);
			check("按钮外无点击事件 " + button[0], text.styleAt(start - 1).getClickEvent(), null);
		}
	}

	private static void welcome() {
		Component message = io.github.bingkkni.skyzh.gui.SkyZHConfigScreen.welcomeMessage();
		check("首次欢迎消息完整文案及颜色", TranslationHarness.legacy(message),
			"§b[SkyZH] §a感谢您下载 §bSkyBlockZH§a！目前 Mod 的翻译覆盖尚不完全，如有任何建议、反馈（翻译错误，排版异常，对 Mod 功能的建议等），欢迎前往 §b[Github]§b §a向我们提出意见！");
		var text = io.github.bingkkni.skyzh.text.StyledText.of(message);
		{
			String[] link = {"[Github]", "https://github.com/BingKKni/SkyBlockZH", "点击前往开发者的项目仓库!"};
			int start = text.plain().indexOf(link[0]);
			for (int i = start; i < start + link[0].length(); i++) {
				Style style = text.styleAt(i);
				check("欢迎链接完整可点击 " + link[0] + i, style.getClickEvent(),
					new net.minecraft.network.chat.ClickEvent.OpenUrl(java.net.URI.create(link[1])));
				check("欢迎链接悬浮说明 " + link[0] + i,
					TranslationHarness.legacy(((net.minecraft.network.chat.HoverEvent.ShowText) style.getHoverEvent()).value()), "§e" + link[2]);
			}
			for (int i : new int[]{start - 1, start + link[0].length()}) {
				check("欢迎链接不污染邻接文本 " + link[0] + i,
					text.styleAt(i).getClickEvent() == null && text.styleAt(i).getHoverEvent() == null, true);
			}
		}
	}

	private static void about() throws Exception {
		var title = io.github.bingkkni.skyzh.gui.SkyZHConfigScreen.class.getDeclaredMethod("settingsTitle", String.class, String.class);
		title.setAccessible(true);
		check("正式版标题不带 Beta", title.invoke(null, "0.9", "release"), "SkyZH 0.9");
		check("测试版标题带 Beta", title.invoke(null, "0.9", "beta"), "SkyZH 0.9 Beta");
		var info = io.github.bingkkni.skyzh.gui.SkyZHConfigScreen.class
			.getDeclaredMethod("info", String.class, Component.class);
		info.setAccessible(true);
		var entry = (io.github.notenoughupdates.moulconfig.processor.ProcessedOption) info.invoke(null,
			"credits", Component.literal("inkkni\nCute_leaf_ovo"));
		check("关于卡片保留鸣谢 ID 和换行", entry.getDescription().getText(), "inkkni\nCute_leaf_ovo");
		check("关于卡片无配置值", entry.getType(), Void.class);
		entry.set("ignored");
		check("关于卡片不可写入配置值", entry.get(), null);
		var editor = entry.getEditor();
		var usable = editor.getClass().getDeclaredMethod("usable");
		usable.setAccessible(true);
		boolean enabled = SkyZHConfig.get().enabled;
		try {
			SkyZHConfig.get().enabled = false;
			check("关闭 Mod 后仍可阅读关于", usable.invoke(editor), true);
		} finally {
			SkyZHConfig.get().enabled = enabled;
		}
		var build = UpdateChecker.buildInfo();
		check("构建渠道已展开", List.of("release", "beta").contains(build.getProperty("channel")), true);
		check("构建编号已展开", build.getProperty("commits", "").matches("[0-9]+"), true);
		build.setProperty("channel", "changed");
		check("读取构建信息不共享可变状态", UpdateChecker.buildInfo().getProperty("channel").equals("changed"), false);
	}

	private static void updates() {
		check("更高发布版本会提示", UpdateChecker.isNewer("0.5.1", "0.5"), true);
		check("等价的补零版本不重复提示", UpdateChecker.isNewer("0.5.0", "0.5"), false);
		check("发布版本高于同号预发布", UpdateChecker.isNewer("0.5", "0.5-beta.1"), true);
		check("带 v 前缀的发布标签可识别", UpdateChecker.isNewer("v0.6", "0.5+mc26.4"), true);
		check("无效发布标签不提示", UpdateChecker.isNewer("latest", "0.5"), false);
		for (String target : List.of("26.2", "26.3", "26.4")) {
			check("0.5 可发现正式 0.6 - " + target, UpdateChecker.isNewer("0.6", "0.5+mc" + target), true);
			check("0.6 不提示同版本 - " + target, UpdateChecker.isNewer("v0.6", "0.6+mc" + target), false);
			check("0.6 不提示旧发布 - " + target, UpdateChecker.isNewer("0.5", "0.6+mc" + target), false);
		}
		for (int mask = 0; mask < 16; mask++) {
			boolean power = (mask & 1) != 0, updates = (mask & 2) != 0;
			boolean hypixel = (mask & 4) != 0, ready = (mask & 8) != 0;
			check("仅在 Hypixel 且两项开关开启、首次加载结束时检查 " + mask,
				UpdateChecker.eligible(power, updates, hypixel, ready), mask == 15);
		}
	}

	private static void keys() {
		KeyMapping existing = new KeyMapping("key.skyzh.harnessExisting", InputConstants.KEY_X, KeyMapping.Category.MISC);
		KeyMapping[] original = {existing};
		KeyMapping[] registered = HoldOriginal.register(original);
		KeyMapping binding = registered[1];
		check("追加一个原版键位", registered.length, 2);
		check("其他原版/Mod 键位保留", registered[0] == existing, true);
		check("不修改原数组", original.length, 1);
		check("重复 load 不重复注册", HoldOriginal.register(registered) == registered, true);
		check("默认键位为 X", binding.saveString(), "key.keyboard.x");
		check("键位有可本地化名称", binding.getName(), "key.skyzh.holdOriginal");
		check("键位有独立分类", binding.getCategory().id().toString(), "skyzh:main");

		binding.setKey(InputConstants.getKey("key.keyboard.r"));
		KeyMapping.resetMapping();
		check("原版改键后保存新键", binding.saveString(), "key.keyboard.r");
		check("改键后 X 不再匹配", binding.matches(PlatformFixtures.key(InputConstants.KEY_X, 0)), false);
		check("改键后 R 匹配", binding.matches(PlatformFixtures.key(InputConstants.KEY_R, 0)), true);
		check("原版 options 字符串可读回", InputConstants.getKey(binding.saveString()).getValue(), InputConstants.KEY_R);

		binding.setKey(InputConstants.getKey("key.mouse.4"));
		check("可以绑定鼠标侧键", binding.saveString(), "key.mouse.4");
		check("鼠标侧键使用当前版本编号", InputConstants.getKey(binding.saveString()).getValue(), InputConstants.MOUSE_BUTTON_4);
		InputHarness.check(binding);

		binding.setKey(InputConstants.UNKNOWN);
		KeyMapping.resetMapping();
		check("原版 NONE 是未绑定", binding.isUnbound(), true);
		check("解绑后不提示 X", HoldOriginal.keyName(), null);
		check("NONE 不会退回 X", binding.matches(PlatformFixtures.key(InputConstants.KEY_X, 0)), false);
		check("NONE 可持久化", InputConstants.getKey(binding.saveString()), InputConstants.UNKNOWN);

		binding.setKey(binding.getDefaultKey());
		KeyMapping.resetMapping();
		check("原版重置恢复 X", binding.isDefault(), true);
		KeyMapping.set(InputConstants.getKey("key.keyboard.x"), true);
		check("键位在原版事件表内", binding.isDown(), true);
		check("同键的其他映射不被覆盖", existing.isDown(), true);
		KeyMapping.releaseAll();
	}

	private static void originalToggle() throws Exception {
		int generation = SkyZHConfig.generation();
		HoldOriginal.setActive(false);
		HoldOriginal.press(true, true, InputConstants.PRESS);
		check("按一次切换原文", HoldOriginal.active(), true);
		HoldOriginal.press(true, true, InputConstants.REPEAT);
		HoldOriginal.press(true, true, InputConstants.RELEASE);
		check("长按重复及松开不改变模式", HoldOriginal.active(), true);
		HoldOriginal.updateMouse(true, false, false);
		HoldOriginal.press(true, false, InputConstants.PRESS);
		check("打开聊天输入或失焦保留原文且输入不触发", HoldOriginal.active(), true);
		HoldOriginal.press(true, true, InputConstants.PRESS);
		check("再按恢复译文", HoldOriginal.active(), false);
		check("切换不清空译文缓存", SkyZHConfig.generation(), generation);
		HoldOriginal.updateMouse(true, true, true);
		HoldOriginal.updateMouse(true, true, true);
		check("鼠标长按只切换一次", HoldOriginal.active(), true);
		HoldOriginal.updateMouse(true, true, false);
		HoldOriginal.updateMouse(true, true, true);
		check("鼠标再次按下恢复", HoldOriginal.active(), false);
		HoldOriginal.updateMouse(true, false, false);
		HoldOriginal.updateMouse(true, false, true);
		HoldOriginal.updateMouse(true, true, true);
		check("在输入框按下鼠标后离开不误触", HoldOriginal.active(), false);

		check("失焦时鼠标状态未知不触发", HoldOriginal.updateMouse(true, false, null), false);
		check("焦点恢复时仍按住不制造新按下", HoldOriginal.updateMouse(true, true, true), false);
		check("继续按住仍不触发", HoldOriginal.updateMouse(true, true, true), false);
		check("焦点切换保留显示模式", HoldOriginal.active(), false);
		check("焦点恢复后实际松开不切换", HoldOriginal.updateMouse(true, true, false), false);
		check("实际松开后再次按下正常切换", HoldOriginal.updateMouse(true, true, true), true);
		check("恢复后能正常显示原文", HoldOriginal.active(), true);
		check("仅鼠标焦点丢失也不视作松开", HoldOriginal.updateMouse(true, true, null), false);
		check("鼠标回到窗口时持续按住不切换", HoldOriginal.updateMouse(true, true, true), false);
		check("鼠标焦点切换保留原文", HoldOriginal.active(), true);
		check("切服期间未知鼠标状态不触发", HoldOriginal.updateMouse(false, false, null), false);
		check("切服期间保留主动关闭翻译状态", HoldOriginal.active(), true);
		HoldOriginal.updatePolicy(false, true);
		check("失焦时关闭总开关仍清除临时模式", HoldOriginal.active(), false);
		check("恢复后已松开可重新观察按下", HoldOriginal.updateMouse(true, true, false), false);
		check("恢复后新按下仍能切换", HoldOriginal.updateMouse(true, true, true), true);

		HoldOriginal.setActive(true);
		HoldOriginal.updateMouse(false, true, false);
		check("世界切换或离开空岛不恢复翻译", HoldOriginal.active(), true);
		HoldOriginal.updatePolicy(true, true);
		HoldOriginal.updateMouse(true, true, false);
		check("进入新世界后仍保留原文", HoldOriginal.active(), true);
		check("新世界主动按键才能恢复翻译", HoldOriginal.press(true, true, InputConstants.PRESS), true);
		check("主动恢复后显示译文", HoldOriginal.active(), false);
		HoldOriginal.setActive(true);
		HoldOriginal.updatePolicy(true, false);
		check("解绑清除临时原文状态", HoldOriginal.active(), false);
		check("非空岛不触发声音消息", HoldOriginal.press(false, true, InputConstants.PRESS), false);
		check("非空岛不响应", HoldOriginal.active(), false);
		check("重复按键不触发声音消息", HoldOriginal.press(true, true, InputConstants.REPEAT), false);
		check("输入框不触发声音消息", HoldOriginal.press(true, false, InputConstants.PRESS), false);
		check("实际切换才触发一次声音消息", HoldOriginal.press(true, true, InputConstants.PRESS), true);
		check("切服保留模式不播放提示", HoldOriginal.updateMouse(false, true, false), false);
		HoldOriginal.setActive(false);
		check("热键测试结束恢复默认显示模式", HoldOriginal.active(), false);
		check("关闭提示全文", HoldOriginal.toggleMessage(true).getString(), "§b[SkyZH] §c已关闭翻译!");
		check("开启提示全文", HoldOriginal.toggleMessage(false).getString(), "§b[SkyZH] §a已开启翻译!");
		net.minecraft.SharedConstants.tryDetectVersion();
		net.minecraft.server.Bootstrap.bootStrap();
		var sound = HoldOriginal.toggleSound(1, 2, 3);
		check("按键音效 ID", sound.getIdentifier().toString(), "minecraft:ui.button.click");
		check("按键音效分类为方块", sound.getSource(), net.minecraft.sounds.SoundSource.BLOCKS);
		// getVolume/getPitch also multiply resolved audio-asset samples, absent in this headless test.
		var volume = net.minecraft.client.resources.sounds.AbstractSoundInstance.class.getDeclaredField("volume");
		var pitch = net.minecraft.client.resources.sounds.AbstractSoundInstance.class.getDeclaredField("pitch");
		volume.setAccessible(true);
		pitch.setAccessible(true);
		check("按键音量参数", volume.getFloat(sound), 100.0F);
		check("按键音高参数", pitch.getFloat(sound), 2.0F);
	}

	private static void chatCache() {
		ChatDisplayCache cache = new ChatDisplayCache();
		Object font = new Object(), corpus = new Object();
		check("翻译开启触发历史刷新", cache.needsRefresh(true, true, corpus), true);
		check("相同模式不逐帧重排", cache.needsRefresh(true, true, corpus), false);
		check("关闭总开关或原文模式立即刷新历史", cache.needsRefresh(false, true, corpus), true);
		check("原文期间无关设置不重排", cache.needsRefresh(false, false, corpus), false);
		check("恢复翻译刷新历史", cache.needsRefresh(true, false, corpus), true);
		check("玩法名选项改变刷新历史", cache.needsRefresh(true, true, corpus), true);
		for (DisplayPriority returned : List.of(DisplayPriority.DEFAULT, DisplayPriority.HIGH)) {
			for (boolean translated : List.of(false, true)) {
				ChatDisplayCache ordinary = new ChatDisplayCache();
				ordinary.needsRefresh(translated, true, corpus);
				ordinary.invalidatePolicy(); // Force owns display while the ordinary queue keeps receiving messages.
				GuiMessage duringForce = new GuiMessage(2, Component.literal("new server line"), null, null, null);
				ordinary.get(duringForce, font, 320, !translated, true, corpus,
					() -> List.of(FormattedCharSequence.forward("opposite language", Style.EMPTY)));
				check("强制期间切换语言并收新消息后退档刷新 " + returned + translated,
					ordinary.needsRefresh(translated, true, corpus), true);
				check("退档只重建一次 " + returned + translated,
					ordinary.needsRefresh(translated, true, corpus), false);
			}
		}
		int[] splits = {0};
		java.util.function.Supplier<List<FormattedCharSequence>> split = () -> {
			splits[0]++;
			return List.of(FormattedCharSequence.forward("cached", Style.EMPTY));
		};
		GuiMessage message = new GuiMessage(1, Component.literal("[NPC] Trevor: Hi there!"), null, null, null);
		for (int i = 0; i < 100; i++) {
			cache.get(message, font, 320, true, true, corpus, split);
			cache.get(message, font, 320, false, true, corpus, split);
		}
		check("往返切换100次每种语言只折行一次", splits[0], 2);
		check("聊天历史仍是原文", message.content().getString(), "[NPC] Trevor: Hi there!");
		cache.get(message, font, 160, true, true, corpus, split);
		check("聊天宽度变化失效", splits[0], 3);
		cache.clear();
		cache.get(message, font, 160, true, true, corpus, split);
		check("资源重载或历史清空后不复用旧字形", splits[0], 4);
		cache.get(message, font, 160, true, false, corpus, split);
		check("玩法名开关改变重算译文", splits[0], 5);
		Object reloaded = new Object();
		cache.get(message, font, 160, true, false, reloaded, split);
		check("语料重载失效", splits[0], 6);
		message.content().getSiblings().add(Component.literal(" changed by another mod"));
		cache.get(message, font, 160, true, false, reloaded, split);
		check("其他Mod原地改聊天组件后不复用旧译文", splits[0], 7);
		for (int i = 0; i < 300; i++) {
			cache.get(new GuiMessage(i, Component.literal("line " + i), null, null, null),
				font, 160, true, false, reloaded, split);
		}
		cache.get(message, font, 160, true, false, reloaded, split);
		check("缓存容量有界并淘汰旧消息", splits[0], 308);
	}

	private static void servers() throws Exception {
		HoldOriginal.setActive(false);
		SkyZHConfig.get().enabled = true;
		check("只认 Hypixel 官方 hello", HypixelServer.isHypixelHello("hypixel:hello"), true);
		for (String identifier : List.of("", "minecraft:brand", "hyevent:location", "other:hello", "hypixel:ping")) {
			check("其他载荷不能冒充 Hypixel " + identifier, HypixelServer.isHypixelHello(identifier), false);
		}

		for (String brand : List.of("Hypixel BungeeCord", "hypixel", " HYPIXEL Proxy ")) {
			check("接受 Hypixel 服务器品牌 " + brand, HypixelServer.isHypixelBrand(brand), true);
		}
		for (String brand : java.util.Arrays.asList(null, "", "vanilla", "fabric", "Paper", "BungeeCord", "Velocity")) {
			check("其他品牌不能冒充 Hypixel " + brand, HypixelServer.isHypixelBrand(brand), false);
		}

		check("接受 Hypixel SkyBlock 侧边栏 objective SBScoreboard", HypixelServer.isSkyBlockObjective("SBScoreboard"), true);
		for (String name : java.util.Arrays.asList(null, "", "SKYBLOCK", "§6§lSKYBLOCK", "sbscoreboard", "SBScoreboard ", "health", "sidebar")) {
			check("拒绝其他 objective 名 " + name, HypixelServer.isSkyBlockObjective(name), false);
		}
		check("空 objective 不是 SkyBlock", HypixelServer.isSkyBlockObjective((net.minecraft.world.scores.Objective) null), false);

		check("主界面没有 Hypixel 身份", HypixelServer.isHypixel(), false);
		check("主界面不在 SkyBlock", HypixelServer.isSkyBlock(), false);
		for (DisplayPriority priority : DisplayPriority.values()) {
			SkyZHConfig.get().displayPriority = priority;
			check("未验证连接不启用优先级 " + priority, io.github.bingkkni.skyzh.hook.PriorityText.active(), false);
			check("未验证连接不启用强制 " + priority, io.github.bingkkni.skyzh.hook.PriorityText.force(), false);
		}
		SkyZHConfig.get().displayPriority = DisplayPriority.DEFAULT;
		check("没有连接时禁止翻译", HypixelServer.canTranslate(), false);

		Component title = Component.literal("      Select Process");
		ContainerTitle.Rendered rendered = ContainerTitle.of(null, title, 150);
		check("未验证连接的标题原对象返回", rendered.text() == title, true);
		check("未验证连接不重算标题居中", rendered.centered(), false);
		List<Component> lore = List.of(Component.literal("Tusk Fossil"), Component.literal("Health: +100"));
		check("未验证连接的物品与 Lore 不进入缓存/折行", TooltipTranslator.translate(null, lore) == lore, true);
		Component tag = Component.literal("CLICK");
		check("未验证连接的浮空字原样返回", NameTag.translate(tag, true) == tag, true);
		check("非盔甲架名牌原样返回", NameTag.translate(tag, false) == tag, true);
		Component timer = Component.literal("§f1494 §a\uE020");
		check("未验证连接的玩家裂隙秒数仍原样返回", NameTag.translate(timer, false, false) == timer, true);
		Component mob = Component.literal("§cGlacite Mutt §a100§c❤");
		check("未验证连接的活体怪物名也原样返回", NameTag.translate(mob, false, true) == mob, true);
		check("玩家形状不进入怪物通名路径", NameTag.translate(mob, false, false) == mob, true);
		check("未验证连接的侧边栏不翻译", SidebarText.row(Component.literal("SKYBLOCK")).getString(), "SKYBLOCK");

		// A stale SKYBLOCK capture flag must not bypass the live hello + sidebar boundary.
		var skyBlock = CaptureContext.class.getDeclaredField("onSkyBlock");
		skyBlock.setAccessible(true);
		SkyZHConfig config = SkyZHConfig.get();
		boolean previousCapture = config.captureUntranslated;
		try {
			skyBlock.setBoolean(null, true);
			config.captureUntranslated = true;
			check("旧采集状态不能绕过当前连接验证", CaptureContext.active(), false);
		} finally {
			config.captureUntranslated = previousCapture;
			CaptureContext.reset();
		}
	}

	private static void check(String name, Object actual, Object expected) {
		if (java.util.Objects.equals(actual, expected)) {
			passed++;
			System.out.println("  [通过] " + name);
		} else {
			failed++;
			System.out.printf("  [失败] %s — 期望 [%s] 实际 [%s]%n", name, expected, actual);
		}
	}
}
