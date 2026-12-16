package io.github.bingkkni.skyzh.mixin;

import io.github.bingkkni.skyzh.platform.ClientTooltip;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Both direct ItemStack overloads and the component-list overload converge here in 26.4. */
@Mixin(GuiGraphicsExtractor.class)
public abstract class GuiGraphicsExtractorMixin {
	@ModifyVariable(method = "createTooltipComponents(Ljava/util/List;Ljava/util/Optional;)Ljava/util/List;",
		at = @At("HEAD"), argsOnly = true, index = 0, require = 0)
	private static List<Component> skyzh$translateTooltip(List<Component> lines) {
		return ClientTooltip.display(lines);
	}
}
