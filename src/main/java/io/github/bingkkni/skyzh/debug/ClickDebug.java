package io.github.bingkkni.skyzh.debug;

import io.github.bingkkni.skyzh.HypixelServer;
import io.github.bingkkni.skyzh.SkyZHConfig;
import io.github.bingkkni.skyzh.compat.LunarClient;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Temporary, opt-in 26.3 trace. Never print arbitrary entity names. */
public final class ClickDebug {
	public static final boolean ENABLED = ClickDebug.class.getResource("/skyzh-click-debug.marker") != null;
	private static final Logger LOGGER = LoggerFactory.getLogger("SkyZH");
	private static final Set<String> SEEN = new HashSet<>();

	private ClickDebug() {}

	public static void start() {
		if (ENABLED) LOGGER.info("[SkyZH-CLICK] enabled lunar={}", LunarClient.present());
	}

	public static boolean target(Component text) {
		if (text == null || !HypixelServer.isSkyBlock()) return false;
		String value = label(text);
		return value.equals("CLICK") || value.equals("右键点击");
	}

	private static String label(Component text) {
		if (text == null) return "null";
		return switch (ChatFormatting.stripFormatting(text.getString()).strip()) {
			case "CLICK" -> "CLICK";
			case "右键点击" -> "右键点击";
			default -> "other";
		};
	}

	public static synchronized void record(String stage, Component source, Component result, String detail) {
		if (SEEN.size() >= 80) return;
		String message = stage + " priority=" + SkyZHConfig.get().displayPriority + " lunar=" + LunarClient.present()
			+ " canTranslate=" + HypixelServer.canTranslate() + " source=" + label(source) + " result=" + label(result) + " " + detail;
		if (SEEN.add(message)) LOGGER.info("[SkyZH-CLICK] {}", message);
	}
}
