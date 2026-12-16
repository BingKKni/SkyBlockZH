package io.github.bingkkni.skyzh.mixin;

import io.github.bingkkni.skyzh.DisplayPriority;
import io.github.bingkkni.skyzh.SkyZHConfig;
import io.github.bingkkni.skyzh.hook.PriorityTooltip;
import io.github.bingkkni.skyzh.platform.ClientTooltip;
import io.github.bingkkni.skyzh.text.TooltipTranslator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The opt-in tooltip hook executes after ordinary HEAD list modifiers. */
@Mixin(value = GuiGraphicsExtractor.class, priority = 1)
public abstract class PriorityTooltipMixin {
	@ModifyVariable(
		method = ClientTooltip.COMPONENT_METHOD,
		at = @At("HEAD"), argsOnly = true, index = 2, require = 0
	)
	private List<Component> skyzh$lateTooltip(List<Component> lines) {
		DisplayPriority priority = SkyZHConfig.get().displayPriority;
		if (priority == DisplayPriority.DEFAULT) return lines;
		List<Component> input = priority == DisplayPriority.HIGH ? PriorityTooltip.reconcile(lines) : lines;
		return TooltipTranslator.translateAndProtect(Minecraft.getInstance().font, input);
	}
}
