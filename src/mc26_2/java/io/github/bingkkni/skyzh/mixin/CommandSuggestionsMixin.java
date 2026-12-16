package io.github.bingkkni.skyzh.mixin;

import io.github.bingkkni.skyzh.CommandSuggestions;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import net.minecraft.network.protocol.game.ClientboundCommandsPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientPacketListener.class, priority = 2000)
public abstract class CommandSuggestionsMixin {
	@Inject(method = "handleCommands", at = @At("TAIL"), require = 0)
	private void skyzh$addOwnCommands(ClientboundCommandsPacket packet, CallbackInfo info) {
		new CommandSuggestions<ClientSuggestionProvider>().register(((ClientPacketListener) (Object) this).getCommands().getRoot());
	}
}
