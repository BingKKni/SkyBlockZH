package io.github.bingkkni.skyzh.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.bingkkni.skyzh.hook.PriorityTooltip;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Observes pre-RETURN item tooltips in High priority so overwritten server name/lore lines can be
 * recovered without discarding ItemTooltipCallback additions (such as AH/BIN prices).
 */
@Mixin(value = Screen.class, priority = 2000)
public abstract class PriorityScreenTooltipMixin {
	@WrapOperation(
		method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/item/ItemStack;getTooltipLines(Lnet/minecraft/world/item/Item$TooltipContext;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/item/TooltipFlag;)Ljava/util/List;"
		),
		require = 0
	)
	private static List<Component> skyzh$captureRawTooltip(
		ItemStack stack, Item.TooltipContext context, Player player, TooltipFlag flag,
		Operation<List<Component>> original
	) {
		List<Component> lines = original.call(stack, context, player, flag);
		if (PriorityTooltip.tracking()) PriorityTooltip.captureRaw(stack, lines);
		return lines;
	}

	@Inject(
		method = "getTooltipFromItem(Lnet/minecraft/client/Minecraft;Lnet/minecraft/world/item/ItemStack;)Ljava/util/List;",
		at = @At("RETURN"),
		require = 0
	)
	private static void skyzh$finishTooltip(Minecraft client, ItemStack stack, CallbackInfoReturnable<List<Component>> info) {
		if (PriorityTooltip.tracking()) PriorityTooltip.finish(info.getReturnValue());
	}
}
