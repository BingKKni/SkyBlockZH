package io.github.bingkkni.skyzh.hook;

import io.github.bingkkni.skyzh.DisplayPriority;
import io.github.bingkkni.skyzh.SkyZHConfig;
import io.github.bingkkni.skyzh.text.StyledText;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * High-priority item tooltip provenance helper.
 *
 * <p>Preserves third-party tooltip additions (such as SkyBlocker's {@code GridComponent} prices,
 * SkyHanni's AH price comparisons, and {@code TooltipComponent} images) while allowing High
 * priority to recover confirmed server item names and lore if a {@code Screen.getTooltipFromItem}
 * return hook overwrote them.
 */
public final class PriorityTooltip {
	private record Pending(List<Component> rawSnapshot, Set<StyledText> serverLines) {}
	private record Observed(List<Component> returnedList, List<Component> rawSnapshot, Set<StyledText> serverLines) {}

	private static final ThreadLocal<Pending> PENDING = new ThreadLocal<>();
	private static final ThreadLocal<Observed> OBSERVED = new ThreadLocal<>();

	private PriorityTooltip() {}

	public static boolean tracking() {
		Minecraft mc = Minecraft.getInstance();
		return mc != null && mc.isSameThread()
			&& SkyZHConfig.get().displayPriority == DisplayPriority.HIGH
			&& PriorityText.active();
	}

	/** Captures the pre-RETURN list produced by {@code ItemStack.getTooltipLines} for server items. */
	public static void captureRaw(ItemStack stack, List<Component> raw) {
		PENDING.remove();
		if (stack == null || raw == null || raw.isEmpty()) return;
		Component name = stack.get(DataComponents.CUSTOM_NAME);
		if (name == null) name = stack.get(DataComponents.ITEM_NAME);
		var lore = stack.get(DataComponents.LORE);
		if (name == null || lore == null) return;
		Set<StyledText> serverLines = new HashSet<>(lore.lines().size() * 2 + 4);
		addServerLine(serverLines, stack.getStyledHoverName());
		addServerLine(serverLines, name);
		for (Component line : lore.styledLines()) addServerLine(serverLines, line);
		for (Component line : lore.lines()) addServerLine(serverLines, line);
		List<Component> snapshot = raw.stream().map(StyledText::copyComponent).toList();
		PENDING.set(new Pending(snapshot, serverLines));
	}

	private static void addServerLine(Set<StyledText> target, Component line) {
		if (line == null) return;
		StyledText styled = StyledText.of(line);
		if (styled.length() > 0) target.add(styled);
	}

	/** Associates the exact list returned by {@code Screen.getTooltipFromItem} with the captured raw snapshot. */
	public static void finish(List<Component> returned) {
		Pending pending = PENDING.get();
		PENDING.remove();
		if (pending == null || returned == null) {
			OBSERVED.remove();
			return;
		}
		OBSERVED.set(new Observed(returned, pending.rawSnapshot(), pending.serverLines()));
	}

	/**
	 * Returns {@code lines} untouched unless a {@code Screen.getTooltipFromItem} return hook overwrote
	 * confirmed server item name/lore lines, in which case the pre-return list (retaining all
	 * {@code ItemTooltipCallback} additions) is restored for SkyZH translation.
	 */
	public static List<Component> reconcile(List<Component> lines) {
		Observed observed = OBSERVED.get();
		OBSERVED.remove();
		if (observed == null || lines == null || observed.returnedList() != lines) return lines;
		return reconcileSnapshot(lines, observed.rawSnapshot(), observed.serverLines());
	}

	static List<Component> reconcileSnapshot(List<Component> lines, List<Component> rawSnapshot, Set<StyledText> serverLines) {
		if (rawSnapshot.isEmpty() || serverLines.isEmpty()) return lines;
		Set<StyledText> present = new HashSet<>(lines.size() * 2);
		for (Component line : lines) {
			StyledText styled = StyledText.of(line);
			if (styled.length() > 0) present.add(styled);
		}
		for (Component rawLine : rawSnapshot) {
			StyledText styled = StyledText.of(rawLine);
			if (styled.length() == 0 || !serverLines.contains(styled)) continue;
			if (!present.contains(styled)) {
				// At least one confirmed server name/lore line was overwritten after ItemStack.getTooltipLines.
				return rawSnapshot;
			}
		}
		return lines;
	}

	public static void clear() {
		PENDING.remove();
		OBSERVED.remove();
	}
}
