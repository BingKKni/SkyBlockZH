package io.github.bingkkni.skyzh.platform;

import io.github.notenoughupdates.moulconfig.gui.GuiContext;
import io.github.notenoughupdates.moulconfig.platform.MoulConfigScreenComponent;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public abstract class ConfigScreenBase extends MoulConfigScreenComponent {
	protected ConfigScreenBase(Component title, GuiContext context, Screen parent) {
		super(title, context, parent);
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		extractPreedit(graphics);
	}

	protected abstract void extractPreedit(GuiGraphicsExtractor graphics);
}
