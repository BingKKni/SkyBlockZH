package io.github.bingkkni.skyzh.platform;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Common access to the HUD and the screen stack.
 */
public final class ClientGui {
	private ClientGui() {
	}

	/**
	 * Adds a line to the chat box as a <em>client</em> system message, if there is a HUD to add it to.
	 *
	 * <p>Client rather than server because that is what these lines are: they never came from Hypixel
	 * and must not be filed as though they had. Callers are responsible for being on the client thread
	 * — see the {@code execute} in {@code Feedback#raw} and {@code CaptureAnnouncer#send}, which have
	 * their own reasons to be there.
	 *
	 * <p>A null HUD is not an error. It is the state during startup and teardown, and a message that
	 * arrives then is one nobody could have read anyway.
	 */
	public static void chat(Minecraft minecraft, Component message) {
		Gui gui = minecraft.gui;

		if (gui == null) {
			return;
		}

		gui.hud.getChat().addClientSystemMessage(message);
	}

	/**
	 * Rebuilds the wrapped chat lines from the English history.
	 *
	 * <p>For explicit vanilla layout resets such as resizing. Original-text mode and master-switch
	 * changes are observed by ChatComponentMixin before drawing, retaining cached wraps and scroll
	 * position instead of going through this full layout-reset path.
	 */
	public static void rescaleChat(Minecraft minecraft) {
		Gui gui = minecraft.gui;

		if (gui == null) {
			return;
		}

		gui.hud.getChat().rescaleChat();
	}

	public static net.minecraft.client.gui.components.BossHealthOverlay bossOverlay(Minecraft minecraft) {
		return minecraft.gui.hud.getBossOverlay();
	}

	public static int guiTicks(Minecraft minecraft) { return minecraft.gui.hud.getGuiTicks(); }

	public static boolean hudVisible(Minecraft minecraft) {
		return !minecraft.gui.hud.isHidden() && minecraft.gui.overlay() == null;
	}

	/** Shows a screen, or closes the current one when handed {@code null}. */
	public static void setScreen(Minecraft minecraft, Screen screen) {
		minecraft.gui.setScreen(screen);
	}

	/** The screen currently covering the world, or {@code null} when none is. */
	public static Screen screen(Minecraft minecraft) {
		Gui gui = minecraft.gui;

		return gui == null ? null : gui.screen();
	}
}
