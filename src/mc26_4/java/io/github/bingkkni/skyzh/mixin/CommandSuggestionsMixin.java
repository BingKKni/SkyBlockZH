package io.github.bingkkni.skyzh.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.brigadier.tree.RootCommandNode;
import io.github.bingkkni.skyzh.CommandSuggestions;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.commands.suggestions.SuggestionContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** 26.4 builds the client tree in both configuration and play. Only augment the decoded packet tree. */
@Mixin(SuggestionBox.class)
public abstract class CommandSuggestionsMixin {
	@ModifyExpressionValue(method = "fromPacket", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket;getRoot(Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket$NodeBuilder;)Lcom/mojang/brigadier/tree/RootCommandNode;"), require = 0)
	private static RootCommandNode<SuggestionContext> skyzh$addOwnCommands(RootCommandNode<SuggestionContext> tree) {
		new CommandSuggestions<SuggestionContext>().register(tree);
		return tree;
	}
}
