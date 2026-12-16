package io.github.bingkkni.skyzh.mixin;

import io.github.bingkkni.skyzh.SkyZHCommand;
import io.github.bingkkni.skyzh.compat.ChatCompatibility;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Intercept both chat input and clickable commands before transmission, independently of completion. */
@Mixin(value = ClientPacketListener.class, priority = 2000)
public abstract class ClientPacketListenerCommandMixin {
	@Inject(method = "sendCommand", at = @At("HEAD"), cancellable = true, require = 0)
	private void skyzh$runOwnCommand(String command, CallbackInfo info) {
		ChatCompatibility.observeCommand(command);
		if (SkyZHCommand.run(command)) info.cancel();
	}

	@Inject(method = "sendUnattendedCommand", at = @At("HEAD"), cancellable = true, require = 0)
	private void skyzh$runOwnClickedCommand(String command, Screen screen, CallbackInfo info) {
		ChatCompatibility.observeCommand(command);
		if (SkyZHCommand.run(command)) info.cancel();
	}
}
