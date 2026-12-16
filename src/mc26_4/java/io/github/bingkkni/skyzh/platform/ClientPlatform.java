package io.github.bingkkni.skyzh.platform;

import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.Unit;

/** Enable adapters independently after validating their hooks in skyzh.platform.mixins.json. */
public final class ClientPlatform {
	private ClientPlatform() {}

	public static final boolean LUNAR = false;
	public static final boolean CHAT_ADAPTERS = false;
	public static final boolean SIDEBAR_ADAPTERS = false;

	public static final String TAB_CONTENTS = "extractContents";

	public static boolean repeat(net.minecraft.client.input.KeyEvent event) {
		return event.repeat();
	}

	public static void visit(FormattedText source, FormattedText.StyledContentConsumer<Unit> visitor) {
		source.visitWithoutResult(visitor, Style.EMPTY);
	}
}
