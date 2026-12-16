package io.github.bingkkni.skyzh.platform;

import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.util.Unit;

/** Client APIs shared by 26.2 and 26.3. */
public final class ClientPlatform {
	private ClientPlatform() {}

	public static final boolean LUNAR = true;
	public static final boolean CHAT_ADAPTERS = true;
	public static final boolean SIDEBAR_ADAPTERS = true;

	public static final String TAB_CONTENTS = "extractRenderState";

	public static boolean repeat(net.minecraft.client.input.KeyEvent event) {
		// Earlier versions report repeat exclusively through the action code.
		return false;
	}

	public static void visit(FormattedText source, FormattedText.StyledContentConsumer<Unit> visitor) {
		source.visit(visitor, Style.EMPTY);
	}
}
