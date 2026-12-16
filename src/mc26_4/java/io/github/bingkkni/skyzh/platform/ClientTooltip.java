package io.github.bingkkni.skyzh.platform;

import io.github.bingkkni.skyzh.SkyZHConfig;
import io.github.bingkkni.skyzh.hook.PriorityTooltip;
import io.github.bingkkni.skyzh.text.TooltipTranslator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.DefaultTooltipPositioner;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public final class ClientTooltip {
	private ClientTooltip() {}

	/** Shared by slot widgets and direct tooltip draws, before vanilla converts lines to glyphs. */
	public static List<Component> display(List<Component> lines) {
		Font font = Minecraft.getInstance().font;
		return switch (SkyZHConfig.get().displayPriority) {
			case DEFAULT -> TooltipTranslator.translate(font, lines);
			case HIGH -> TooltipTranslator.translateAndProtect(font, PriorityTooltip.reconcile(lines));
			case FORCE -> TooltipTranslator.translateAndProtect(font, lines);
		};
	}

	public static void draw(GuiGraphicsExtractor graphics, Font font, List<ClientTooltipComponent> lines,
		int x, int y, Identifier style) {
		// Vanilla item tooltips leave extra space after one title line.
		graphics.tooltip(font, lines, x, y, DefaultTooltipPositioner.INSTANCE, style, 1);
	}
}
