package io.github.bingkkni.skyzh.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.bingkkni.skyzh.hook.SidebarText;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Team;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Read {@link SidebarText} for why both hooks are on the source of the text rather than on the
 * call that draws it.
 */
@Mixin(Hud.class)
public abstract class HudScoreboardMixin {
	@WrapOperation(
		method = "displayScoreboardSidebar",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/scores/Objective;getDisplayName()Lnet/minecraft/network/chat/Component;"
		),
		require = 0
	)
	private Component skyzh$translateSidebarTitle(Objective objective, Operation<Component> original) {
		return SidebarText.title(original.call(objective));
	}

	/**
	 * The lambda that builds one row.
	 *
	 * <p>Targeting a lambda by its generated name is the fragile part of this class, which is why it
	 * is {@code require = 0} like the rest: if a future Minecraft renumbers it, sidebar rows stay
	 * English. The build checks the lambda and its call site on every target.
	 */
	@WrapOperation(
		method = "lambda$displayScoreboardSidebar$1",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/world/scores/PlayerTeam;formatNameForTeam(Lnet/minecraft/world/scores/Team;Lnet/minecraft/network/chat/Component;)Lnet/minecraft/network/chat/MutableComponent;"
		),
		require = 0
	)
	private MutableComponent skyzh$translateSidebarLine(Team team, Component name, Operation<MutableComponent> original) {
		return SidebarText.row(original.call(team, name));
	}
}
