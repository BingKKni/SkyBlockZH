package io.github.bingkkni.skyzh;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.bingkkni.skyzh.update.UpdateProxy;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The switches, in {@code config/skyzh.json}.
 *
 * <p>Mod Menu is a nicety, not a requirement, so the file is written to be edited by hand: each
 * option is emitted next to a {@code _说明} block explaining what it does, and anything unreadable
 * falls back to defaults rather than refusing to start. A translation mod that will not load because
 * its config file has a stray comma is worse than one that quietly translates with default settings.
 */
public final class SkyZHConfig {
	private static final Logger LOGGER = LoggerFactory.getLogger("SkyZH");
	private static final Path FILE = locate();

	/**
	 * Null when there is no Fabric runtime to ask — which happens when the translation engine is
	 * exercised outside a running game. Defaults apply, and nothing is written.
	 */
	private static Path locate() {
		try {
			return FabricLoader.getInstance().getConfigDir().resolve("skyzh.json");
		} catch (Throwable ignored) {
			return null;
		}
	}

	private static SkyZHConfig instance;

	/**
	 * Bumped whenever the settings change, so anything holding rendered-and-cached text knows to
	 * throw it away. Toggling a switch in Mod Menu should change the screen on the next frame, not
	 * after the tooltip cache happens to evict the line.
	 */
	private static int generation;

	/** Whether the mod translates anything at all. Off means every surface is left in English. */
	public volatile boolean enabled = true;

	/** Whether entering SkyBlock starts automatic Mod and translation updates. */
	public volatile boolean updateCheck = true;

	/** Which Mod builds the automatic check looks for; translations have one channel. */
	public volatile UpdateChannel updateChannel = UpdateChannel.RELEASE;

	/** What happens once a newer Mod build is found. */
	public volatile UpdateInstall updateInstall = UpdateInstall.AUTO;

	/** Used only by update metadata and downloads; absent from the settings menu. */
	public volatile UpdateProxy updateProxy = UpdateProxy.NONE;

	/** Whether the unavailable in-game translation feedback switch is selected for future use. */
	public boolean helpImproveTranslation = true;

	/** Whether the one-time welcome chat message has already been sent after entering Hypixel. */
	public boolean welcomeShown = false;
	public boolean lunarPriorityApplied = false;

	/** Whether "SkyBlock" becomes 空岛生存; also read by the capture worker. */
	public volatile boolean translateSkyBlockName = true;

	/** Whether physical item names and references use the corpus translations. */
	public volatile boolean translateItemNames = true;

	/** Whether mob names on nameplates and their mentions in any text use the corpus translations. */
	public volatile boolean translateMobNames = true;
	public volatile boolean translateMapNames = true;
	private volatile long disabledCurrencies;

	public long disabledCurrencies() { return disabledCurrencies; }
	public boolean translates(CurrencyName currency) { return (disabledCurrencies & currency.mask()) == 0; }
	public void translate(CurrencyName currency, boolean enabled) {
		disabledCurrencies = enabled ? disabledCurrencies & ~currency.mask() : disabledCurrencies | currency.mask();
	}

	/** Additional render protection is opt-in and can be changed without restarting. */
	public DisplayPriority displayPriority = DisplayPriority.DEFAULT;

	/** Whether chat and item tooltips explain the original-text toggle. */
	public boolean originalTips = true;

	/** Whether Unicode text keeps the narrow 1.12.2 glyph widths instead of vanilla full-width spacing. */
	public boolean legacyFont = true;

	/**
	 * Whether text the corpus has no answer for is written to disk as it is seen — off by default,
	 * and off is the only setting an ordinary player should ever want.
	 *
	 * <p>This is a tool for whoever is filling the corpus in, not a feature of the translation. It
	 * writes files to the player's own disk, and it exists because the structured sources the corpus
	 * is built from — the wiki, NEU-REPO, SkyHanni's regexes — have a hole in exactly one shape: the
	 * items inside a menu an NPC opens are in none of them, and the only place that text exists is on
	 * a screen while somebody is playing.
	 *
	 * <p>Nothing about the game changes when it is on. Capture reads packets and writes JSON; it never
	 * touches what is drawn, and turning it off mid-session stops it on the next line.
	 */
	public boolean captureUntranslated = false;

	/** Whether new captures are reported in chat. Read by the capture worker as well as the client. */
	public volatile boolean captureNotifications = true;

	/** Clear the previous capture once on client startup, even if capture itself is off. */
	public boolean autoClearCapture = false;

	/**
	 * Where capture writes, relative to the game directory.
	 *
	 * <p>Six directories distinguish untranslated, mixed, colour, layout, incomplete and value issues.
	 * Inside each,
	 * the layout is {@code original_text/}'s own — gameplay, then surface, then name.
	 */
	public String captureDirectory = "skyzh-capture";

	public static SkyZHConfig get() {
		if (instance == null) {
			instance = read();
		}

		return instance;
	}

	private static SkyZHConfig read() {
		SkyZHConfig config = new SkyZHConfig();

		if (FILE == null) {
			return config;
		}

		if (!Files.exists(FILE)) {
			config.save();
			return config;
		}

		try (Reader reader = Files.newBufferedReader(FILE, StandardCharsets.UTF_8)) {
			JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
			config = fromJson(json);
		} catch (Exception e) {
			LOGGER.warn("读取 {} 失败，本次使用默认设置：{}", FILE, e.toString());
		}

		return config;
	}

	/** Missing keys in an older config retain their defaults. Also used by the config round-trip check. */
	static SkyZHConfig fromJson(JsonObject json) {
		SkyZHConfig config = new SkyZHConfig();
		config.enabled = bool(json, "enabled", true);
		config.updateCheck = bool(json, "updateCheck", true);
		config.updateChannel = UpdateChannel.parse(string(json, "updateChannel", "release"));
		config.updateInstall = UpdateInstall.parse(string(json, "updateInstall", "auto"));
		String proxyUrl = string(json, "proxyUrl", "");
		try {
			if (!proxyUrl.isEmpty()) {
				var uri = java.net.URI.create(proxyUrl);
				if (!"".equals(uri.getRawPath()) || uri.getRawQuery() != null || uri.getRawFragment() != null)
					throw new IllegalArgumentException("无效代理地址");
				proxyUrl = UpdateProxy.address(uri.getScheme(), uri.getRawAuthority());
			}
			config.updateProxy = new UpdateProxy(proxyUrl, string(json, "proxyAccount", ""), string(json, "proxyPassword", ""));
		} catch (IllegalArgumentException ignored) { config.updateProxy = UpdateProxy.NONE; }
		config.helpImproveTranslation = bool(json, "helpImproveTranslation", true);
		config.welcomeShown = bool(json, "welcomeShown", false);
		config.lunarPriorityApplied = bool(json, "lunarPriorityApplied", false);
		config.translateSkyBlockName = bool(json, "translateSkyBlockName", true);
		config.translateItemNames = bool(json, "translateItemNames", true);
		config.translateMobNames = bool(json, "translateMobNames", true);
		config.translateMapNames = bool(json, "translateMapNames", true);
		if (json.get("translateCurrencies") instanceof JsonObject currencies)
			for (CurrencyName currency : CurrencyName.values()) config.translate(currency, bool(currencies, currency.key(), true));
		config.displayPriority = DisplayPriority.parse(string(json, "displayPriority", "default"));
		config.originalTips = bool(json, "originalTips", true);
		config.legacyFont = bool(json, "legacyFont", true);
		config.captureUntranslated = bool(json, "captureUntranslated", false);
		config.captureNotifications = bool(json, "captureNotifications", true);
		config.autoClearCapture = bool(json, "autoClearCapture", false);
		config.captureDirectory = string(json, "captureDirectory", "skyzh-capture");
		return config;
	}

	private static boolean bool(JsonObject json, String key, boolean fallback) {
		return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsBoolean() : fallback;
	}

	private static String string(JsonObject json, String key, String fallback) {
		return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : fallback;
	}

	/** @see #generation */
	public static int generation() {
		return generation;
	}

	/**
	 * Invalidates render caches without writing the config file.
	 *
	 * <p>For changes to translated content or layout, not a temporary original-text bypass.
	 * Render gates precede caches, so switching to English leaves cached Chinese reusable.
	 */
	public static void bumpGeneration() {
		generation++;
	}

	/**
	 * Saves a user-facing change and reports write failures to the caller.
	 *
	 * <p>The generation advances only after the file has been written. Runtime caches use it as their
	 * invalidation signal, so a failed write must not make this session and the next one disagree about
	 * which settings are current.
	 */
	public void saveChecked() throws IOException {
		JsonObject json = toJson();

		if (FILE != null) {
			Files.createDirectories(FILE.getParent());
			Path temporary = FILE.resolveSibling(FILE.getFileName() + ".tmp");

			try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
				new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json, writer);
			}

			try {
				Files.move(temporary, FILE, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(temporary, FILE, StandardCopyOption.REPLACE_EXISTING);
			}
		}

		generation++;
	}

	JsonObject toJson() {
		JsonObject help = new JsonObject();
		help.addProperty("enabled", "是否启用 Mod 功能。关闭将不翻译任何文本。");
		help.addProperty("updateCheck", "是否在进入 Hypixel 后自动检查并下载 Mod 和翻译更新；每次启动客户端后的首次检查不受冷却限制。");
		help.addProperty("updateChannel", "更新渠道：release 为正式版；beta 为测试版。");
		help.addProperty("updateInstall", "发现新版 Mod 后：auto 自动下载并在下次重启时安装；manual 自动下载，点击聊天提示后才安装；notify 仅提示，点击后再下载并安装。");
		help.addProperty("proxyUrl", "更新检查和下载优先使用的代理（http/https/socks5://域名或IP:端口）。失败时静默直连重试。可用 /skyzh proxy 设置。");
		help.addProperty("proxyAccount", "代理验证账号，无验证留空。");
		help.addProperty("proxyPassword", "代理验证密码，无验证留空。此值以明文保存在本地，请勿分享配置文件。");
		help.addProperty("helpImproveTranslation", "在游戏内发现文本未翻译或翻译格式错误时，是否上传到开发者服务器报告（暂不可用）。");
		help.addProperty("welcomeShown", "是否已经发送首次安装欢迎消息。改为 false 后，下次进入 Hypixel 时会再次发送。");
		help.addProperty("translateSkyBlockName", "是否翻译 SkyBlock 玩法名。翻译后的文本为「空岛生存」。");
		help.addProperty("translateItemNames", "是否翻译物品名称。关闭后，物品名及其在对话、系统消息、悬浮文字和菜单说明中的引用保留英文，其他内容继续翻译。");
		help.addProperty("translateMapNames", "是否翻译地图名称。你的岛屿和玩家的岛屿不受影响。");
		help.addProperty("translateCurrencies", "每种货币可独立选择是否翻译，未设置的货币默认翻译。");
		help.addProperty("translateMobNames", "是否翻译生物名。关闭后，实体头顶名牌、悬浮文字和物品、计分板、BossBar 等文本里提及的生物名保留英文，其他内容继续翻译。");
		help.addProperty("lunarPriorityApplied", "是否已在 Lunar 客户端触发了翻译优先级自动调整逻辑。");
		help.addProperty("displayPriority", "显示优先级：default 保留原有兼容行为；high 使用服务器原文保护译文，检测并保留已启用的 CustomScoreboard、SkyHanni 或 NoammAddons 面板；force 进一步通过原版绘制入口替代这些自定义计分板，按服务器原文重新绘制。高和强制可能恢复被过滤的服务器聊天或隐藏额外物品提示。不修改第三方配置或类，未知或完全独立的渲染方式不保证接管。");
		help.addProperty("originalTips", "在看到服务器发出的消息中包含物品时，提示按热键切换原文，再按恢复译文。关闭后将不再提示。");
		help.addProperty("legacyFont", "文本间距：true 按 Minecraft 1.12.2 的非全角方式渲染中文（逗号、句号等较窄）；false 使用原版全角渲染。");
		help.addProperty("captureUntranslated", "【给翻译者用，普通玩家请保持关闭】把游戏里还没翻译、以及翻译了但仍中英混杂的文本写到硬盘上，供补全语料用。只采集服务器发来的原文，不会采集其他 Mod 的文本，也不会改变游戏里显示的任何内容。打开它时，如果装了 hypixel-mod-api，会向服务器订阅一次位置事件（用来判断采到的文本属于哪个玩法）——这是本 Mod 唯一一处会向 Hypixel 发包的地方，关掉就不发。");
		help.addProperty("captureNotifications", "采集到未翻译、颜色、中英混杂、排版、跨行或数值问题时，是否在聊天栏里输出报告");
		help.addProperty("autoClearCapture", "每次启动游戏时，是否自动清空上一轮已采集的文本。启动时执行一次，与采集总开关和是否进入 Hypixel 无关；断线重连不清空。");
		help.addProperty("captureDirectory", "采集输出目录，相对于游戏目录。包含 untranslated/、mixed/、colour/、layout/、incomplete/、value/ 六类，各自再按玩法/来源/名字分目录。");

		JsonObject json = new JsonObject();
		json.add("_说明", help);
		json.addProperty("enabled", this.enabled);
		json.addProperty("updateCheck", this.updateCheck);
		json.addProperty("updateChannel", this.updateChannel.key());
		json.addProperty("updateInstall", this.updateInstall.key());
		UpdateProxy proxy = this.updateProxy;
		json.addProperty("proxyUrl", proxy.url());
		json.addProperty("proxyAccount", proxy.account());
		json.addProperty("proxyPassword", proxy.password());
		json.addProperty("helpImproveTranslation", this.helpImproveTranslation);
		json.addProperty("welcomeShown", this.welcomeShown);
		json.addProperty("translateSkyBlockName", this.translateSkyBlockName);
		json.addProperty("translateItemNames", this.translateItemNames);
		json.addProperty("translateMobNames", this.translateMobNames);
		json.addProperty("translateMapNames", this.translateMapNames);
		JsonObject currencies = new JsonObject();
		for (CurrencyName currency : CurrencyName.values()) currencies.addProperty(currency.key(), translates(currency));
		json.add("translateCurrencies", currencies);
		json.addProperty("lunarPriorityApplied", this.lunarPriorityApplied);
		json.addProperty("displayPriority", this.displayPriority.key());
		json.addProperty("originalTips", this.originalTips);
		json.addProperty("legacyFont", this.legacyFont);
		json.addProperty("captureUntranslated", this.captureUntranslated);
		json.addProperty("captureNotifications", this.captureNotifications);
		json.addProperty("autoClearCapture", this.autoClearCapture);
		json.addProperty("captureDirectory", this.captureDirectory);
		return json;
	}

	public enum UpdateChannel {
		RELEASE("release"), BETA("beta");

		private final String key;

		UpdateChannel(String key) { this.key = key; }
		public String key() { return this.key; }

		public static UpdateChannel parse(String value) {
			for (UpdateChannel channel : values()) if (channel.key.equalsIgnoreCase(value)) return channel;
			return RELEASE;
		}
	}

	public enum UpdateInstall {
		AUTO("auto"), MANUAL("manual"), NOTIFY("notify");

		private final String key;

		UpdateInstall(String key) { this.key = key; }
		public String key() { return this.key; }

		public static UpdateInstall parse(String value) {
			for (UpdateInstall install : values()) if (install.key.equalsIgnoreCase(value)) return install;
			return AUTO;
		}
	}

	/**
	 * Saves without player-facing feedback, as required by the Mod Menu close path.
	 *
	 * <p>The screen has already changed this object by the time it closes. If persistence fails, those
	 * values still govern the current session, so caches must be invalidated even though the next launch
	 * will fall back to the old file. Chat commands use {@link #saveChecked()} directly and roll their
	 * value back instead, which is why that method advances the generation only after a successful write.
	 */
	public void save() {
		try {
			saveChecked();
		} catch (IOException e) {
			generation++;
			LOGGER.warn("写入 {} 失败，本次修改不会被记住：{}", FILE, e.toString());
		}
	}
}
