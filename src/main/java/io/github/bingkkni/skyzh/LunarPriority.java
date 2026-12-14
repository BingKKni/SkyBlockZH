package io.github.bingkkni.skyzh;

import io.github.bingkkni.skyzh.compat.LunarClient;
import io.github.bingkkni.skyzh.platform.ClientGui;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;

/** One-time Lunar setup, independent of whether this installation has seen the welcome message. */
public final class LunarPriority {
	private static boolean checked;
	private static String undoToken;

	private LunarPriority() {}

	public static void onJoin(Minecraft minecraft) {
		if (checked) return;
		checked = true;
		SkyZHConfig config = SkyZHConfig.get();
		if (!eligible(config, LunarClient.present()) || !savePriority(config, DisplayPriority.HIGH)) return;
		undoToken = UUID.randomUUID().toString();
		ClientGui.chat(minecraft, message(undoToken));
	}

	static boolean eligible(SkyZHConfig config, boolean lunar) {
		return lunar && !config.lunarPriorityApplied && config.displayPriority == DisplayPriority.DEFAULT;
	}

	static boolean savePriority(SkyZHConfig config, DisplayPriority priority) {
		DisplayPriority previous = config.displayPriority;
		boolean applied = config.lunarPriorityApplied;
		config.displayPriority = priority;
		config.lunarPriorityApplied = true;
		try {
			config.saveChecked();
			return true;
		} catch (Exception failure) {
			config.displayPriority = previous;
			config.lunarPriorityApplied = applied;
			Feedback.send("§c保存显示优先级失败，请检查配置目录是否可写。");
			return false;
		}
	}

	static void undo(String token) {
		if (undoToken == null || !undoToken.equals(token)) return;
		if (!savePriority(SkyZHConfig.get(), DisplayPriority.DEFAULT)) return;
		undoToken = null;
		HoldOriginal.playToggleSound(Minecraft.getInstance());
		Feedback.send("§f已将翻译显示优先级设置回 §6默认§f!");
	}

	static Component message(String token) {
		return Component.empty()
			.append(Component.literal(Feedback.PREFIX).withStyle(ChatFormatting.AQUA))
			.append(Component.literal("检测到您正在游玩 ").withStyle(ChatFormatting.WHITE))
			.append(Component.literal("Lunar ").withStyle(ChatFormatting.GREEN))
			.append(Component.literal("客户端，为了保证翻译体验，已帮您将翻译优先级设置为 ").withStyle(ChatFormatting.WHITE))
			.append(Component.literal("高").withStyle(ChatFormatting.GREEN))
			.append(Component.literal("! ").withStyle(ChatFormatting.WHITE))
			.append(button("[调整回默认]", ChatFormatting.RED, "/skyzh lunarundo " + token,
				"点击将优先级调整回默认优先级，部分翻译在 Lunar 客户端上可能不会工作"))
			.append(" ")
			.append(button("[打开 SkyZH 设置菜单]", ChatFormatting.YELLOW, "/skyzh", "点击打开 SkyZH 设置菜单!"));
	}

	private static Component button(String label, ChatFormatting color, String command, String hint) {
		return Component.literal(label).withStyle(style -> style.withColor(color).withBold(true)
			.withClickEvent(new ClickEvent.RunCommand(command))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(hint).withStyle(color))));
	}
}
