package io.github.bingkkni.skyzh.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.bingkkni.skyzh.HypixelServer;
import io.github.bingkkni.skyzh.compat.LunarClient;
import io.github.bingkkni.skyzh.hook.NameTag;
import io.github.bingkkni.skyzh.debug.ClickDebug;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.ArmorStandRenderState;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Lunar caches names at extraction RETURN and cancels vanilla name submission. Target vanilla only. */
@Mixin(EntityRenderer.class)
public abstract class LunarNameTagMixin {
	@Unique private NameTag.Extraction skyzh$nameExtraction;

	// Lunar reads the tag again when LivingEntityRenderer returns. Keep the display value
	// through the complete virtual call, then restore it before vanilla finalization.
	@WrapOperation(
		method = "createRenderState(Lnet/minecraft/world/entity/Entity;F)Lnet/minecraft/client/renderer/entity/state/EntityRenderState;",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;extractRenderState(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;F)V"),
		require = 0)
	private void skyzh$extractDisplayName(EntityRenderer<?, ?> renderer, Entity entity, EntityRenderState state,
		float partialTicks, Operation<Void> original) {
		boolean trace = ClickDebug.ENABLED && ClickDebug.target(entity.getCustomName());
		if (trace) ClickDebug.record("extract-entry", entity.getCustomName(), null, "");
		if (!LunarClient.present() || !HypixelServer.canTranslate()) {
			original.call(renderer, entity, state, partialTicks);
			if (trace) ClickDebug.record("extract-bypass", entity.getCustomName(), state.nameTag, "");
			return;
		}
		NameTag.Extraction previous = this.skyzh$nameExtraction;
		try (NameTag.Extraction extraction = new NameTag.Extraction(state)) {
			this.skyzh$nameExtraction = extraction;
			original.call(renderer, entity, state, partialTicks);
			if (trace) ClickDebug.record("full-extract", entity.getCustomName(), state.nameTag,
				"attachment=" + (state.nameTagAttachment != null));
		} finally {
			this.skyzh$nameExtraction = previous;
		}
	}

	@Inject(method = "extractNameTags(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/client/renderer/entity/state/EntityRenderState;FDD)V",
		at = @At("RETURN"), require = 0)
	private void skyzh$displayName(Entity entity, EntityRenderState state, float partialTicks,
		double nameDistance, double scoreDistance, CallbackInfo info) {
		NameTag.Extraction extraction = this.skyzh$nameExtraction;
		boolean hologram = state instanceof ArmorStandRenderState && state.isInvisible;
		boolean trace = ClickDebug.ENABLED && (ClickDebug.target(state.nameTag) || ClickDebug.target(entity.getCustomName()));
		if (trace) ClickDebug.record("extract-name", entity.getCustomName(), state.nameTag,
			"scope=" + (extraction != null && extraction.owns(state)) + " stand=" + (state instanceof ArmorStandRenderState)
				+ " invisible=" + state.isInvisible);
		if (extraction == null || !extraction.owns(state) || state.nameTag == null) return;
		boolean mob = state instanceof LivingEntityRenderState
			&& !(state instanceof AvatarRenderState) && !(state instanceof ArmorStandRenderState);
		// Identities (including player NPCs), pets and unknown proper names keep the existing gate.
		if (hologram || mob) {
			var source = state.nameTag;
			extraction.display(NameTag.translate(source, hologram, mob));
			if (trace) ClickDebug.record("display", source, state.nameTag, "hologram=" + hologram);
		}
	}
}
