package io.github.bingkkni.skyzh.platform;

import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.FormattedText;

public final class PlatformFixtures {
	public static final boolean SLOT_WIDGETS = true;

	private PlatformFixtures() {}

	public static KeyEvent key(int key, int code) {
		if (!ClientPlatform.repeat(new KeyEvent(key, code, 0, true))) throw new AssertionError("重复按键未过滤");
		return new KeyEvent(key, code, 0, false);
	}
	public static String plain(FormattedText text) { return text.getString(Integer.MAX_VALUE); }
}
