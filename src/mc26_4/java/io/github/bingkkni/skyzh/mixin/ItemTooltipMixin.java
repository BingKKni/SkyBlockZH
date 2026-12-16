package io.github.bingkkni.skyzh.mixin;

import io.github.bingkkni.skyzh.platform.ClientTooltip;
import java.util.List;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** SlotWidget creates a Tooltip directly. Leave its narration, item image and style untouched. */
@Mixin(Tooltip.class)
public abstract class ItemTooltipMixin {
	@ModifyVariable(method = "createForItem(Ljava/util/List;Lnet/minecraft/network/chat/Component;Lnet/minecraft/world/item/ItemStack;)Lnet/minecraft/client/gui/components/Tooltip;",
		at = @At("HEAD"), argsOnly = true, index = 0, require = 0)
	private static List<Component> skyzh$translateSlotTooltip(List<Component> lines) {
		return ClientTooltip.display(lines);
	}
}
