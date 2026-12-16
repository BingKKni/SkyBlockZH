package io.github.bingkkni.skyzh.platform;

import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.FormattedText;

public final class PlatformFixtures {
	public static final boolean SLOT_WIDGETS = false;

	private PlatformFixtures() {}

	public static KeyEvent key(int key, int code) { return new KeyEvent(key, code, 0); }
	public static String plain(FormattedText text) { return text.getString(); }
}
