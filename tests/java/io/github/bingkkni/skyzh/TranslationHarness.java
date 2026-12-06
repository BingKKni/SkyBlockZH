package io.github.bingkkni.skyzh;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.bingkkni.skyzh.text.Capture;
import io.github.bingkkni.skyzh.text.Glyphs;
import io.github.bingkkni.skyzh.text.LineShape;
import io.github.bingkkni.skyzh.text.LoreMatcher;
import io.github.bingkkni.skyzh.text.StyledText;
import io.github.bingkkni.skyzh.text.Surface;
import io.github.bingkkni.skyzh.text.TermTable;
import io.github.bingkkni.skyzh.text.TranslationEntry;
import io.github.bingkkni.skyzh.text.TranslationIndex;
import io.github.bingkkni.skyzh.text.TranslationLoader;
import io.github.bingkkni.skyzh.text.Translator;
import io.github.bingkkni.skyzh.text.TooltipTranslator;
import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;

/**
 * Runs the matching engine over the real corpus with no game around it, and fails the build if any
 * expected line comes out wrong.
 *
 * <p>Worth having because the corpus is the part of this project that will keep changing: records
 * get translated, Hypixel recolours a line, someone adds a {@code segments} array. None of that can
 * be checked by launching the game and squinting at a tooltip, and all of it can be checked here in
 * a second. Run with {@code ./gradlew checkTranslations}.
 *
 * <p>What it cannot cover is anything that needs a {@code Font} — line wrapping and centring both
 * measure pixels, and pixels need a loaded font atlas. Those are exercised in game.
 */
public final class TranslationHarness {
	private static int passed;
	private static int failed;

	public static void main(String[] args) throws Exception {
		Path root = Path.of(args.length > 0 ? args[0] : "original_text");
		Map<String, JsonObject> files = readCorpus(root);

		System.out.println("语料文件: " + files.size());
		TranslationIndex index = TranslationLoader.compile(files);
		System.out.println("可用记录总数: " + index.size());

		for (Surface surface : Surface.values()) {
			System.out.printf("  %-12s %d%n", surface, index.size(surface));
		}

		System.out.println();
		installIndex(index);
		checkNovemberCaptureFixes();
		checkDecemberFeedbackFixes();
		for (String tier : List.of("I", "IV", "V")) {
			String name = "Bloodfiend " + tier;
			report("已知怪物阶数复用基础词表 " + tier,
				("血魔 " + tier).equals(index.terms().translateWhole("mob_name", name)), name);
			Component bar = Component.literal("§4" + name + " §a2,999§f/§a3,000§c❤ §b✯");
			String drawn = legacy(io.github.bingkkni.skyzh.hook.NameTag.mobName(bar));
			report("头顶阶数血条保留数值、颜色与星标 " + tier,
				drawn.equals(legacy(Component.literal("§4血魔 " + tier + " §a2,999§f/§a3,000§c❤ §b✯"))), drawn);
		}
		for (String mark : List.of("", " ᛤ")) {
			for (int hits : List.of(1, 99)) {
				Component source = Component.literal("§8[§7Lv655§8] §5 Voidgloom Seraph IV" + mark
					+ " §f§l" + hits + (hits == 1 ? " Hit" : " Hits"));
				String shield = legacy(io.github.bingkkni.skyzh.hook.NameTag.mobName(source));
				report("活体与盔甲架共用命中护盾路径 " + mark + hits,
					shield.equals(legacy(Component.literal("§8[§7Lv655§8] §5 Voidgloom Seraph IV" + mark
						+ " §f§l" + hits + " 次命中"))), shield);
			}
		}
		report("普通宠物标签仍不进入语料翻译",
			!io.github.bingkkni.skyzh.hook.NameTag.eligible(Component.literal("[Lv90] Rock")), "没有放宽所有等级名牌");
		Component unknownShield = Component.literal("[Lv90]  Unknown Creature I 99 Hits");
		report("未知怪物护盾不进入例外",
			io.github.bingkkni.skyzh.hook.NameTag.mobName(unknownShield) == unknownShield, "闭合首领边界");
		report("未知怪物阶数不制造译名",
			index.terms().translateWhole("mob_name", "Unknown Creature IV") == null, "必须命中基础怪物名");
		report("多重阶数不递归匹配",
			index.terms().translateWhole("mob_name", "Bloodfiend I V") == null, "只允许一个阶数");
		report("玩家名不复用怪物阶数词表",
			index.terms().translate("player_name", "Bloodfiend") == null, "仅 mob_name 生效");
		check("社交五级解锁岛屿NPC并保留商品高亮", "§fAbility to purchase §dIsland NPCs §ffrom Amelia", Surface.CHAT,
			"§f可向 Amelia 购买§d岛屿 NPC");
		check("社交奖励同句也覆盖技能菜单", "§fAbility to purchase §dIsland NPCs §ffrom Amelia", Surface.ITEM,
			"§f可向 Amelia 购买§d岛屿 NPC");
		checkTooltipName("烈焰护甲部件不会被图鉴等级模板替代", "Blaze Helmet", "烈焰头盔");
		checkTooltipName("僵尸护甲部件仍使用物品部位", "Zombie Chestplate", "僵尸胸甲");
		checkTooltipName("僵尸领主护甲部件仍使用物品部位", "Zombie Lord Helmet", "僵尸领主头盔");
		checkTooltipName("鲑鱼护甲部件仍使用物品部位", "Salmon Boots", "鲑鱼靴子");
		check("同名烈焰人图鉴等级仍可翻译", "Blaze XII", Surface.ITEM, "烈焰人 XII");
		check("同名鲑鱼图鉴等级仍可翻译", "Salmon XII", Surface.ITEM, "鲑鱼 XII");
		for (String[] established : List.of(
			new String[] {"Arcane Fortune", "奥术寻宝"}, new String[] {"Critter Fortune", "小动物寻宝"},
			new String[] {"Cubic Fortune", "方块寻宝"}, new String[] {"Elusive Fortune", "行踪不定寻宝"},
			new String[] {"Flying Fortune", "飞行寻宝"}, new String[] {"Frozen Fortune", "冰冻寻宝"},
			new String[] {"Subterranean Fortune", "地底寻宝"}, new String[] {"Woodland Fortune", "林地寻宝"})) {
			check("既有 Galatea 技能名不被新增词批量改写 " + established[0], established[0] + " I",
				Surface.ITEM, established[1] + " I");
		}
		check("重量数值和磅单位均保持绿色", "§7Current weight: §a12 lb", Surface.ITEM, "§7当前重量: §a12 磅");
		check("倍率标签的数值和单位均保持绿色", "§7Speed multiplier: §a20x", Surface.ITEM, "§7速度倍率: §a20 倍");
		check("每日抽奖保留新日及天赋名高亮", "§bNew day! §eYour §2Lottery §ebuff changed!", Surface.CHAT,
			"§b新的一天! §e你的§2抽奖§e加成已改变!");
		check("暗黑拍卖会通知沿用术语且保留活动颜色",
			"§fThe next §5Dark Auction §fwill be taking place very soon. Same time, same place as usual.", Surface.CHAT,
			"§f下一场§5暗黑拍卖会§f马上就要开始了。老时间，老地方。");
		check("时间膨胀先写生效区域，区域和减速数值保持绿色",
			"§a§lTIME DILATION! §eGoes down §a2x §eslower while in the §aColosseum§e!", Surface.CHAT,
			"§a§l时间膨胀! §e在§a竞技场§e内，时间流逝的速度降低§a一半§e!");
		check("预设引用染色装备时保留标记、重铸和星级各段颜色",
			"§7Helmet: §4✿ §dAncient Mineral Helmet §6✪✪", Surface.ITEM,
			"§7头盔: §4✿ §d远古 矿物头盔 §6✪✪");
		Component familyList = Probe.draw(Component.literal("§7Mob Types: §9 Aquatic§7, §2 Animal"), Surface.ITEM);
		report("生物图鉴按类别分别翻译，不被动物菜单模板吞掉",
			legacy(familyList).equals(legacy(Component.literal("§7生物类型: §9 水生§7, §2 动物"))), legacy(familyList));
		check("小写开头的gorF专名可用于图鉴加成", "§6gorF Bonuses", Surface.ITEM, "§6gorF 加成");
		check("图鉴掉落数量和百分比均保留原色", "§8 ■ §fPoisonous Potato §8x2 (§a2%§8)", Surface.ITEM,
			"§8 ■ §f毒马铃薯 §8x2 (§a2%§8)");
		check("挖掘奖励实心圆项目符号复用已有标签", "§8 ● §6Coins", Surface.ITEM, "§8 ● §6硬币");
		checkNoMatch("未知名字不因掉落百分比而被识别为真实物品", "Unverified Special Helmet x2 (2%)", Surface.ITEM);
		report("分类名不接受单个图标", !Capture.of("category_name").accepts(""), "图标不能被当作动物类别或名称");
		report("属性名不会吞掉条件从句", !Capture.of("stat_name").accepts("Overbloom on Pests"), "on Pests 是效果条件");
		report("预设引用拒绝未确认的装备名", !Capture.of("loadout_item_name").accepts("Unverified Special Helmet"),
			"只有真实目录物品可以使用预设引用翻译");
		check("整小时固定单位旧模板同样省零", "Status: ACTIVE 1h0m0s", Surface.ITEM, "状态: 生效中 1 小时");
		check("搜索词中的中文时间原样保留", "Filtered: 1 秒", Surface.ITEM, "搜索内容: 1 秒");
		check("配方搜索中的中文时间原样保留", "\"1 秒\" Recipes", Surface.GUI_TITLE, "“1 秒”的配方");
		check("本轮退款入口实际原文", "No Bids to Claim", Surface.ITEM, "暂无可领取的退款");
		check("黏糊怪头顶复用指南译名", "The Gooey", Surface.HOLOGRAM, "黏糊怪");
		var clockDiagnostics = io.github.bingkkni.skyzh.capture.Classifier.all(
			io.github.bingkkni.skyzh.capture.CaptureSurface.GUI_ITEM,
			StyledText.of(Component.literal("Status: ACTIVE 1h0m0s")));
		report("省略整小时零分秒不报数值缺失", clockDiagnostics.isEmpty(), clockDiagnostics.toString());
		boolean keepSkyBlock = SkyZHConfig.get().translateSkyBlockName;
		try {
			SkyZHConfig.get().translateSkyBlockName = false;
			check("本轮传送消息服从玩法名开关", "Please wait 5 seconds between SkyBlock warps!",
				Surface.CHAT, "两次 SkyBlock 传送之间需间隔 5 秒!");
			check("本轮配方说明服从玩法名开关", "Could not find any SkyBlock recipes matching the query 'sample'.",
				Surface.LORE, "未找到符合“sample”的 SkyBlock 配方。");
		} finally {
			SkyZHConfig.get().translateSkyBlockName = keepSkyBlock;
		}
		checkGuideItemNameCatalog(files, index);
		report("审计承认精确保留的聊天行", LogAudit.covered(" +Drain IV"), "translate:false 的聊天行不应再次报告");
		report("审计不豁免未知聊天行", !LogAudit.covered(" +Unverified IV"), "保留规则必须是精确行");
		report("审计逐行检查保留与未知文本", !LogAudit.covered(" +Drain IV\\n +Unverified IV"),
			"已保留首行不能掩盖同一消息中的未知次行");
		SkyZHConfig auditConfig = SkyZHConfig.get();
		boolean auditEnabled = auditConfig.enabled;
		try {
			auditConfig.enabled = false;
			report("审计不受显示总开关影响", LogAudit.covered("This experiment is on cooldown!"),
				"离线审计应检查语料覆盖，不检查当前是否显示译文");
		} finally {
			auditConfig.enabled = auditEnabled;
		}

		// ---- every finished record still answers for its own text ----
		checkNoRecordIsShadowed(index, files);
		checkNoRivalRecords(files);
		checkNoDuplicateIds(files);
		checkPhrasePlaceholdersHaveExamples(files);
		List<String> unbound = new ArrayList<>();
		for (Surface surface : Surface.values()) {
			for (TranslationEntry entry : index.entries(surface)) {
				if (entry.hasUnboundArguments()) {
					unbound.add(entry.sourceFile() + "#" + entry.id());
				}
			}
		}
		report("译文占位符必须由本记录捕获", unbound.isEmpty(), unbound.toString());

		// ---- a segments array has to be a faithful split of the record's own text ----
		checkSegmentsSpellTheText(files);
		checkNoHalfTranslatedSegments(files);
		checkSegmentOrderIsAPermutation(files);
		checkOrderedSegmentsSpellTheTranslation(files);
		checkBangSpacing(files);

		// ---- the two places an event's name is written have to agree ----
		checkEventNamesAgree(files);

		// ---- no sentence is left half Chinese and half English ----
		checkNoBrokenContinuation(files);
		checkContinuationOnlyInLore(files);
		checkChatJoins(files);
		// ---- ...and no sentence is drawn twice, which is the same edit gone the other way ----
		checkNoDuplicatedSentence(files);
		JsonObject numberedTail = JsonParser.parseString("""
			{"placeholders":[{"token":"%2$s","type":"ordinal","example":"7th"}]}
			""").getAsJsonObject();
		report("自检按 token 读取非连续编号的占位符",
			"your 27th slot.".equals(fillPlaceholders("your %2$s slot.", numberedTail)),
			"独立尾行的 %2$s 应按 ordinal 取样，不能退回数字");

		// ---- colour reconstruction, the known-issue-3 cases ----
		check("Lore 两段色 + 占位符", "§7Mining Speed: §6+450", Surface.ITEM, "§7挖掘速度: §6+450");
		check("收藏品金锭术语", "§eGold Ingot VII", Surface.ITEM, "§e金锭 VII");
		check("收藏品熔岩桶交易不误吞其他名称", "§fLava Bucket §7Trade", Surface.ITEM,
			"§f熔岩桶§7兑换");
		check("收藏品奶桶交易", "§fMilk Bucket §7Trade", Surface.ITEM, "§f奶桶§7兑换");
		checkNoMatch("其他 Trade 名称不被泛模板误翻", "§aAccept Trade", Surface.ITEM);
		check("背包槽位标题译为整名", "Small Backpack (Slot #4)", Surface.GUI_TITLE,
			"小型背包(4 号槽)");
		check("小人升级菜单子项复用已有名词", "Minion Upgrades ➜ Free Will", Surface.GUI_TITLE,
			"小人升级 ➜ 自由意志");
		check("小人缺材料人数进度按两个数字捕获", "§cYou don't have enough items to craft that tier! "
			+ "You need §65 §cmore. §7(3/8)", Surface.CHAT,
			"§c材料不足,无法制作该等级! 还缺 §65 §c个。§7(3/8)");
		check("小人缺材料数量变化仍匹配", "§cYou don't have enough items to craft that tier! "
			+ "You need §6256 §cmore. §7(0/256)", Surface.CHAT,
			"§c材料不足,无法制作该等级! 还缺 §6256 §c个。§7(0/256)");
		check("自由意志实测尾行截断版", "§a50% §7at Minion Tier I, §a+4% §7per minion",
			Surface.LORE, "§7I 级小人的留任概率为 §a50%§7,之后每升 1 级,概率再 §a+4%");
		check("自由意志截断版动态数值", "§a64% §7at Minion Tier I, §a+5% §7per minion",
			Surface.LORE, "§7I 级小人的留任概率为 §a64%§7,之后每升 1 级,概率再 §a+5%");
		check("收藏品铁锭术语", "§eIron Ingot I", Surface.ITEM, "§e铁锭 I");
		check("小人升级缺少附魔煤炭", "§cYou need §68 §cmore Enchanted Coal.", Surface.ITEM,
			"§c你还需要 §68 §c个附魔煤炭。");
		check("圆石墙后缀术语", "§fCobblestone Wall", Surface.ITEM, "§f圆石墙");
		check("圆石台阶后缀术语", "§fCobblestone Slab", Surface.ITEM, "§f圆石台阶");
		check("附魔秘银数量与颜色", "§9Enchanted Mithril §8x64", Surface.ITEM, "§9附魔秘银 §8x64");
		check("极冰宝珠数量与颜色", "§9Glacite Jewel §8x2", Surface.ITEM, "§9极冰宝珠 §8x2");
		check("完整区域委托的数字不染到动词", "§7Mine §a250 §7Mithril Ore in §bLava Springs§7.",
			Surface.ITEM, "§7在§b熔岩泉§7开采 §a250 §7个秘银矿石。");
		checkJoined("折行区域委托保留蓝色地名", List.of(
			"§7Mine §a10 §7Titanium Ore in §bRampart's", "§bQuarry§7."),
			"§7在§b壁垒采石场§7开采 §a10 §7个钛矿石。");
		checkJoined("小人槽位序数尾行参与整句", List.of(
			"§7Craft §b2 §7more §aunique §7minions to unlock", "§7your §b7th §7slot."),
			"§7再制作 §b2 §7种§a独特§7小人,即可解锁你的§b第 7 个§7槽位。");
		checkJoined("小人上限说明保留跨行高亮", List.of(
			"§7Craft minions §ayou have never crafted", "§abefore §7to increase the minions limit on",
			"§7your Private Island! You can also unlock", "§75 bonus slots via the §bCommunity Shop §7in"),
			"§7制作§a从未制作过的§7小人,可以提升私人岛屿上的小人上限! 你还可以在大厅的§b社区商店§7解锁 5 个额外槽位。");
		checkRow("Tab 曲奇未激活提示首行", "§7Not active! Obtain booster cookies from the community",
			"§7未激活! 可前往大厅的社区商店");
		checkRow("Tab 曲奇未激活提示尾行不被丢弃", "§7shop in the hub.", "§7获取增益曲奇。");
		check("Kat 照料提示保留宠物和叹号颜色", "I'm currently taking care of your §fRock!", Surface.CHAT,
			"我正在照顾你的§f石头!");
		checkHandoffIntegration();
		checkFixedMenus(root);
		checkNovemberDualCapture();
		check("Lore 复合挖掘速度值", "§7Mining Speed: §6+3,135 §9[+500] [+50] §d(+75) (+100)", Surface.ITEM,
			"§7挖掘速度: §6+3,135 §9[+500] [+50] §d(+75) (+100)");
		check("Lore 复合挖掘时运值", "§7Mining Fortune: §6+340 §9[+5] (+20) §d(+50)", Surface.ITEM,
			"§7挖掘时运: §6+340 §9[+5] (+20) §d(+50)");
		check("Lore 伤害行", "§7Damage: §c+65", Surface.ITEM, "§7伤害: §c+65");
		check("Lore 三段色 + 百分号", "§7Grants §2+20% Mithril Powder§7.", Surface.ITEM, "§7额外获得 §2+20% 秘银粉末§7。");
		check("Lore 双占位符", "§7Fuel: §23,000§8/3k", Surface.ITEM, "§7燃料: §23,000§8/3k");
		check("稀有度 + 类型标签", "§9§lRARE DRILL", Surface.ITEM, "§9§l稀有钻头");
		check("整行单色", "§8This item can be reforged!", Surface.ITEM, "§8该物品可以重铸!");
		check("跨行句首行", "§7Increases fuel capacity with part", Surface.ITEM, "§7装上配件后增加燃料容量。");
		check("Compact 效果首行合并完整句",
			"§7Gain §3+1☯ Mining Wisdom §7and a §a0.25%", Surface.ITEM,
			"§7获得 §3+1☯ 挖掘智慧§7,并有 §a0.25% 的概率额外掉落附魔物品。");
		check("宾果蓝染料颜色尾行不含 to", "§7to §1#002FA7§7!", Surface.ITEM, "§1#002FA7§7!");
		check("山峦之心限制行", "§4❣ §cRequires §5Heart of the Mountain Tier 2§c.", Surface.ITEM,
			"§4❣ §c需要§5山峦之心2级§c。");
		// NEU gives the exact empty-slot line, so it is a record of its own rather than a value caught
		// by the looser "Fuel Tank: %s" template — which still covers the state with a part in it.
		check("配件槽空位状态", "§7Fuel Tank: §cNot Installed", Surface.ITEM, "§7燃料箱: §c未安装");
		check("物品名整名翻译", "§9Mithril Drill SX-R226", Surface.ITEM, "§9秘银钻头 SX-R226");
		checkTooltipName("重铸前缀保留样式并翻译整名", "§6Fleet §dTitanium Drill DR-X655",
			"§6迅捷 §d钛钻头 DR-X655");
		checkTooltipName("升级标记不阻止已知物品名翻译", "§dRenowned Crown of Avarice §4✦",
			"§d著名 贪婪之冠 §4✦");
		checkTooltipName("未知升级物品不因装饰剥离而误翻", "§dRenowned Unknown Crown §4✦",
			"§dRenowned Unknown Crown §4✦");
		checkTooltipName("升级物品保留独立数量样式", "§dRenowned Crown of Avarice §4✦ §8x2",
			"§d著名 贪婪之冠 §4✦ §8x2");
		checkTooltipName("截图面具袋优先精确整名而非 Bag 模板", "§fCarnival Mask Bag", "§f嘉年华面具袋");
		checkTooltipName("染色图标重铸星级复用护甲家族名称", "§5✿ §dFestive Magma Lord Boots §6✪✪✪✪✪",
			"§5✿ §d节庆 岩浆领主靴子 §6✪✪✪✪✪");
		checkTooltipName("Midas物品图标与大师星保留", "§d Gilded Midas\' Sword §6✪✪✪✪✪§c➎",
			"§d 镀金 Midas 之剑 §6✪✪✪✪✪§c➎");
		check("染色名称不借用材料Bone译名", "§f✿ Bone Dyed", Surface.ITEM, "§f✿ Bone 染色");
		check("染色动态名称来自专用词表", "§6✿ Mango Dyed", Surface.ITEM, "§6✿ Mango 染色");
		check("染料专名保留英文搜索名", "§5✿ Byzantium Dyed", Surface.ITEM, "§5✿ Byzantium 染色");
		check("技能伤害动态加成括号与颜色保留", "§7Ability Damage: §c+10% §9(+10%) §8(+15.4%)", Surface.ITEM,
			"§7技能伤害: §c+10% §9(+10%) §8(+15.4%)");
		check("采集符文名复用类别词表", "§6◆ Flowery Carpet Rune III", Surface.ITEM,
			"§6◆ 繁花地毯符文 III");
		check("装备提示复用目录中已翻译物品名", "§aYou equipped a §9Disinfestor Gloves§a!", Surface.CHAT,
			"§a你装备了§9除虫师手套§a!");
		check("装备提示不猜测未知物品译名", "§aYou equipped a §9Unknown Gloves§a!", Surface.CHAT,
			"§a你装备了§9 Unknown Gloves§a!");
		checkTooltipName("无前置图标的地牢星级物品名", "§6Giant's Sword §6✪✪✪✪✪",
			"§6巨人之剑 ✪✪✪✪✪");
		checkTooltipName("带图标的重铸物品名保留图标及星级", "§5 Strengthened Bone Necklace §6✪✪✪✪✪",
			"§5 强化 骨制项链 §6✪✪✪✪✪");
		checkTooltipName("重铸巨人之剑保留地牢星级", "§dFabled Giant's Sword §6✪✪✪✪✪",
			"§d虚幻 巨人之剑 §6✪✪✪✪✪");
		checkTooltipName("拍卖列表中带数量的重铸名保留星级与数量",
			"§dFabled Giant's Sword §6✪✪✪✪✪ §8x1", "§d虚幻 巨人之剑 §6✪✪✪✪✪ §8x1");
		// Hyper is a reforge word, but Hyper Catalyst is a whole catalog name with its own record.
		checkTooltipName("以重铸词开头的目录物品名不拆成重铸前缀", "§5Hyper Catalyst", "§5超级催化剂");
		checkTooltipName("目录物品名带星级也不拆成重铸前缀", "§9Heavy Helmet §6✪✪", "§9沉重头盔 §6✪✪");
		checkTooltipName("重铸物品名不再追加原文", "§6Fleet §dTitanium Drill DR-X655",
			"§6迅捷 §d钛钻头 DR-X655");
		checkTooltipName("重铸前缀不猜测未收录物品", "§6Fleet Unknown Drill", "§6Fleet Unknown Drill");
		checkTooltipName("两把拾获锤的物品名跨容器复用", "§cScavenged Golden Hammer", "§c翻找到的金锤");
		checkTooltipName("另一把拾获锤", "§cScavenged Emerald Hammer", "§c翻找到的绿宝石锤");
		checkTooltipName("宝石品质整名与图标", "§5 Flawless Aquamarine Gemstone", "§5 无瑕 Aquamarine 宝石");
		checkTooltipName("宝石品质及深灰数量", "§a Flawed Peridot Gemstone §8x40", "§a 有瑕 Peridot 宝石 §8x40");
		checkTooltipName("未知宝石品种不猜译", "§5 Flawless Mystery Gemstone", "§5 Flawless Mystery Gemstone");
		check("稀有度+类型标签", "§6§lLEGENDARY HELMET", Surface.ITEM, "§6§l传说头盔");
		checkNoMatch("宽泛 Requires 模板不再误吃普通 Lore", "§7Requires dirt or soil nearby so", Surface.ITEM);

		// ---- the colour a translation is painted in is the colour of the words, not of the value ----
		// SkyBlock colours a value differently from the sentence around it constantly, and a record
		// whose template opens with a placeholder opens inside that value.
		check("片段以占位符开头时用词本身的颜色", "§b§lLapis §6§lCORPSE LOOT!", Surface.CHAT,
			"§b§l青金石§6§l尸体战利品!");
		check("标签与数值各自保留颜色", "§7Fossil Dust: §a1,234", Surface.SCOREBOARD, "§7化石粉尘: §a1,234");

		checkColourLoss("数值自带颜色不算颜色丢失", "Fossil Dust: 1,234", "§7Fossil Dust: §a1,234",
			Surface.SCOREBOARD, false);
		checkColourLoss("词句本身中途变色才算颜色丢失", "This item can be reforged!",
			"§8This item can be §creforged!", Surface.ITEM, true);

		// Hypixel splits a line on a tooltip as readily as on a colour: the sacks message sends
		// " items" and the "." after it as two runs of the same yellow, the first of which carries
		// the "Added items:" hover. Judged by whole-Style equality that reads as a colour change
		// inside one fragment, and the capture then files a record whose segments are already right
		// into the colour pile — with advice to split them again at a boundary that has no colour on
		// either side of it. Only what is drawn counts as a colour.
		checkColourLossComponent("同色但只有一半带悬浮提示,不算颜色丢失", "This item can be reforged!",
			Component.empty()
				.append(Component.literal("This item can be ")
					.setStyle(Style.EMPTY.withColor(ChatFormatting.GRAY).withInsertion("hover")))
				.append(Component.literal("reforged!").setStyle(Style.EMPTY.withColor(ChatFormatting.GRAY))),
			Surface.ITEM, false);

		// ---- placeholders carry proper nouns through untouched ----
		check("NPC 台词占位符", "Today the King is Brammor.", Surface.CHAT, "今天当值的国王是 Brammor。");
		check("NPC 台词纯文本", "Hello Adventurer!", Surface.CHAT, "你好,冒险者!");

		// ---- padding: indentation is kept, the sentence still matches ----
		check("带缩进的台词", "   Hello Adventurer!", Surface.CHAT, "   你好,冒险者!");

		// ---- the speaker tag in front of dialogue: peeled off to match, put back to draw ----
		// This is the shape every NPC line actually reaches the screen in. Matching whole lines
		// against a corpus of bare sentences missed all of them, which is why dialogue stayed
		// English in game while its records sat there translated.
		check("台词带 [NPC] 前缀", "[NPC] King: Hello Adventurer!", Surface.CHAT,
			"[NPC] King: 你好,冒险者!");
		check("NPC 名字有空格", "[NPC] Banker Broadjaw: You're a long way from home!", Surface.CHAT,
			"[NPC] Banker Broadjaw: 你在离家很远的地方啊!");
		check("Boss 台词带 [BOSS] 前缀", "[BOSS] Bonzo: I don't even need to fight, this is the life!", Surface.CHAT,
			"[BOSS] Bonzo: 我甚至不用战斗，这才叫生活!");
		// Thorn's arena crowd. Sixty-three of these were in the corpus, written as the sentence
		// alone, and not one could match until [CROWD] was peeled the way [NPC] is.
		check("哥布林卫兵台词带 [GUARD] 前缀", "[GUARD] Goblak: GET BACK HERE!", Surface.CHAT,
			"[GUARD] Goblak: 给我站住!");
		check("观众台词带 [CROWD] 前缀", "[CROWD] Zombie Soldier: Go Thorn! Gooooo!!!", Surface.CHAT,
			"[CROWD] Zombie Soldier: Thorn，上啊! 冲——!!!");
		check("石像台词带 [STATUE] 前缀",
			"[STATUE] Oruo the Omniscient: One more question!", Surface.CHAT,
			"[STATUE] Oruo the Omniscient: 还剩最后一道题!");
		check("前缀 + 占位符", "[NPC] King: Today the King is Brammor.", Surface.CHAT,
			"[NPC] King: 今天当值的国王是 Brammor。");
		check("前缀保留自己的颜色", "§e[NPC] §eKing§f: §fHello Adventurer!", Surface.CHAT,
			"§e[NPC] King§f: 你好,冒险者!");
		check("前缀 + 缩进", "  [NPC] King:  Hello Adventurer!", Surface.CHAT,
			"  [NPC] King:  你好,冒险者!");
		checkNoMatch("玩家发言不当作台词", "[MVP+] Someone: Hello Adventurer!", Surface.CHAT);
		checkNoMatch("只有前缀没有台词时不匹配", "[NPC] King: ", Surface.CHAT);

		// ---- tab list rows: "<label>: <value>", where the corpus only has the label ----
		check("Tab 标签整行", "Commissions:", Surface.TABLIST, "委托:");
		check("Tab 标签带数值", " Commissions: 3/5", Surface.TABLIST, " 委托: 3/5");
		check("Tab 标签在语料里不带冒号", "Mining Speed: 450", Surface.TABLIST, "挖掘速度: 450");
		check("Tab 数值保留自己的颜色", "§9Mining Speed: §a450", Surface.TABLIST, "§9挖掘速度: §a450");
		checkNoMatch("Tab 行里的玩家名不匹配", "[MVP+] Someone", Surface.TABLIST);

		// A tab row is a label and a value, and both halves go through the term table when no record
		// answers for them — which is how the twenty-odd commission rows are Chinese without a
		// TabList record each saying what _shared/Terms.json already says.
		checkRow("Tab 行的数值也翻译", " §fCorpse Looter: §aDONE", " §f尸体搜刮者: §a已完成");
		// The commission rows from the 2026-08-27 session, which the capture filed as untranslated:
		// it decides that bucket by whether a *record* answered, and these are answered by the term
		// table's commission names through translateRow instead. Pinned here because they are on
		// screen the entire time a player is in the Dwarven Mines — between them the rows below were
		// seen some 40,000 times in two hours — and nothing else would notice if that path regressed.
		checkRow("Tab 委托行:区域 + 矿物", " §fRoyal Mines Titanium: §640%", " §f皇家矿区 - 钛: §640%");
		checkRow("Tab 委托行:两词区域名", " §fCliffside Veins Mithril: §c0%", " §f崖壁矿脉 - 秘银: §c0%");
		checkRow("Tab 委托行:收集员", " §fGlacite Collector: §c14.9%", " §f极冰收集员: §c14.9%");
		checkRow("Tab 委托行:宝石收集员保留宝石名", " §fCitrine Gemstone Collector: §cDONE",
			" §fCitrine 宝石收集员: §c已完成");
		checkRow("Tab 委托行:猎手", " §fGoblin Raid Slayer: §c0%", " §f哥布林突袭猎手: §c0%");
		checkRow("记录管标签、词表管数值", " §7Lapis§f: §c§lNOT LOOTED", " §7青金石§f: §c§l未搜刮");
		checkRow("词表里没有的标签保持英文", " §fOpal: §a✔ Found", " §fOpal: §a✔ 已找到");
		checkRow("熔炉状态含感叹号", " 2) §6 Perfect Onyx Gemstone§7: §aReady!",
			" 2) §6 完美 Onyx 宝石§7: §a就绪!");
		checkRow("数字数值原样留着", " §fCorpse Looter: §c0%", " §f尸体搜刮者: §c0%");
		checkRow("两半都查不到就原样不动", " §fSomething Nobody Wrote: §a42", " §fSomething Nobody Wrote: §a42");
		checkRow("没有冒号的行照常走记录", "§e§lSkills:", "§e§l技能:");

		// Two raw placeholders side by side split at the first space they can, so a two-word minion
		// type came out scrambled rather than merely untranslated. Saying the second half is a Roman
		// numeral is what makes the first half stop in the right place.
		checkRow("小人行:单词种类名", " 18x Snow XI §7[§aACTIVE§7]", " 18x 雪小人 XI §7[§a运行中§7]");
		checkRow("小人行:两个词的种类名", " 19x Hard Stone XII §7[§aACTIVE§7]",
			" 19x 硬石小人 XII §7[§a运行中§7]");
		checkRow("小人行:末影人沿用生物译名", " 2x Enderman XII §7[§cFULL§7]",
			" 2x 末影人小人 XII §7[§c已满§7]");
		checkRow("小人行:词表里没有的种类保持英文", " 2x Unknown Minion XII §7[§cFULL§7]",
			" 2x Unknown Minion 小人 XII §7[§c已满§7]");

		// A place named after its owner cannot be listed — the owner is a player name — so the table
		// holds what kind of place it is and the engine takes the possessive apart.
		check("某人的博物馆", "§7⏣ §3inkkni's Museum", Surface.ACTION_BAR, "§7⏣ §3inkkni 的博物馆");
		check("表里写全了的所有格不拆开", "§7⏣ §bRampart's Quarry", Surface.ACTION_BAR, "§7⏣ §b壁垒采石场");
		check("大厅地点按 location_name 翻译", "§7⏣ §eFarm", Surface.ACTION_BAR, "§7⏣ §e农场");
		check("欢迎语中的地点按 location_name 翻译", "Welcome to the §bElection Room§f!", Surface.CHAT,
			"欢迎来到§b选举室§f!");
		check("Mining 全图活动无时长写法", "§e§lPASSIVE EVENT §9§lGONE WITH THE WIND", Surface.BOSS_BAR,
			"§e§l活动 §9§l随风而逝");
		check("Hub 任务 BossBar", "§fObjective: §eGive Rose Red Dye to Marco", Surface.BOSS_BAR,
			"§f目标: §e把 Rose Red 染料交给 Marco");
		checkRow("私人岛小人数量", "§b§lMinions: §f19§7/§r19", "§b§l小人: §f19§7/19");

		// A decimal point is not the end of a sentence. Before this the action bar's skill readout was
		// English for exactly the players who had reached max level.
		check("满级后括号里是小数百分比", "§3+10.9 Combat (20.34%)", Surface.ACTION_BAR,
			"§3+10.9 战斗 (20.34%)");
		check("满级前括号里是进度", "§3+112 Combat (138,556,517/0)", Surface.ACTION_BAR,
			"§3+112 战斗 (138,556,517/0)");

		// Hypixel marks the entry the cursor is on, and the text after the mark is the text the corpus
		// already has under the item's own name.
		check("行首的项目符号被剥掉再查", "§8 ■ §7Gain §a+15% §7more Powder while mining.", Surface.ITEM,
			"§8 ■ §7挖矿时§a多获得 +15% §7的粉末。");

		// ---- the action bar is a row of widgets, translated one at a time ----
		// SkyBlock lays five spaces between them. Looked up whole the line matches nothing, because
		// every number in it changes as the player walks; and the gaps have to come back untouched,
		// or the widgets stop lining up where SkyBlock put them.
		// The ⏣ goes back out as the server's own icon glyph, not as the symbol the record was
		// written with — see Glyphs. That is the point of writing records with the plain symbol.
		checkWidgets("动作栏逐部件翻译",
			"§62,610/2,235\uE010     §7\uE067 §bDwarven Base Camp     §265,321/100k Drill Fuel",
			"§62,610/2,235\uE010     §7\uE067 §b矮人营地     §265,321/100k 钻头燃料");
		checkWidgets("没有记录的部件原样留着",
			"§62,610/2,235\uE010     §2Something Nobody Wrote Down",
			"§62,610/2,235\uE010     §2Something Nobody Wrote Down");
		checkWidgets("单条动作栏消息不受切分影响", "§cPICK IT UP!", "§c捡起来!");
		// A record that spells the whole padded line out still wins over the shape.
		checkWidgets("整行有记录时不切开", "   §cPICK IT UP!   ", "   §c捡起来!   ");
		for (String[] time : List.of(new String[] {"9m00s", "9分00秒"},
			new String[] {"8m16s", "8分16秒"}, new String[] {"56s", "56 秒"})) {
			checkWidgets("裂隙倒计时与法力互不吞并 " + time[0],
				"§a" + time[0] + " Left     §b100/100✎ Mana",
				"§a剩余 " + time[1] + "      §b100/100✎ 法力");
		}
		checkWidgets("裂隙扣时与法力保留分段颜色", "§a4m09s Left §2-60s!     §b75/100✎ Mana",
			"§a剩余 4分09秒  §2-60 秒!     §b75/100✎ 法力");
		checkWidgets("裂隙实测大额扣时支持不同数值", "§a5m07s Left §2-240s!     §b100/100✎ Mana",
			"§a剩余 5分07秒  §2-240 秒!     §b100/100✎ 法力");
		checkNoMatch("法力规则拒绝吞入其他动作栏部件", "9m00s Left     100/100✎ Mana", Surface.ACTION_BAR);
		checkNoMatch("谜魂任务名拒绝吞入普通句子", "Enigma: Find it in the tower", Surface.ITEM);
		checkNoMatch("裂隙战斗技能拒绝普通句子",
			"Shy removed 60s from you using Find it in the tower!", Surface.CHAT);
		for (String ability : List.of("Lazer", "Don't look at me", "Slime Pound")) {
			report("已核实裂隙技能名可匹配 " + ability,
				ability.matches(Capture.RIFT_ABILITY.regex()) && Capture.RIFT_ABILITY.accepts(ability), "不扩大普通名称边界");
		}
		for (String invalid : List.of("", "3:99.123", "00:01.1234", "00:38.870 next")) {
			report("竞速时钟拒绝非法取值 " + invalid,
				!invalid.matches(Capture.RACE_TIME.regex()) && !Capture.RACE_TIME.accepts(invalid), "有界分秒毫秒");
		}

		// ---- exact live event strings whose decoration or value shape changes the match ----
		check("新年庆典横幅保留完整装饰",
			"§b§k§lA§r §e§lEvent§r: §aNew Year's Celebration! §r§b§k§lA", Surface.CHAT,
			"§b§l§kA §e§l活动: §a新年庆典! §b§l§kA");
		check("新年庆典村庄行带装饰前缀",
			"§b§k§lA§r §aEveryone is having a party in the §bVillage§a!", Surface.CHAT,
			"§b§l§kA §a大家都在§b村庄§a里开派对!");
		check("新年庆典点击提示保留完整装饰",
			"§b§k§lA§r §e§lCLICK HERE §eto get your §c§lSPECIAL §enew year cake!", Surface.CHAT,
			"§b§l§kA §e§l点击这里§e领取你的§c§l特殊§e新年蛋糕!");
		check("新年庆典倒计时单数 day", "§aThe §dNew Year's Celebration §aevent is starting in §b1 §aday!",
			Surface.CHAT, "§d新年庆典§a活动将在 §b1§a 天后开始!");
		check("新年庆典倒计时复数 days", "§aThe §dNew Year's Celebration §aevent is starting in §b2§a days!",
			Surface.CHAT, "§d新年庆典§a活动将在 §b2§a 天后开始!");
		check("雪炮装填完成显示鼠标右键", "§e§lRIGHT-CLICK §fto §6§lFIRE", Surface.ACTION_BAR,
			"§e§l按鼠标右键§6§l开炮");
		check("雪炮装填中显示倒计时", "§e§l2.2s §fto §6§lFIRE", Surface.ACTION_BAR,
			"§e§l2.2 秒后§6§l可开炮");
		check("极冰隧道保底宝石数量不是装备槽", "§7Gemstones: §e8-10", Surface.ITEM,
			"§7宝石: §e8-10");
		check("极冰隧道保底标题", "Glacite Tunnels Pity", Surface.GUI_TITLE, "极冰隧道保底进度");
		check("保底总览标题", "Pity", Surface.GUI_TITLE, "保底进度");

		// ---- the rows that are on screen every frame, from the 2026-08-20 session ----
		// The day number gets air on both sides. Written together — 7月20日 — the glyphs and the
		// two digits run into one another on a sidebar that is already the densest text on screen.
		check("侧边栏日期", "§f Early Autumn 20th", Surface.SCOREBOARD, "§f 7 月 20 日");
		check("序数后缀换一种也认得", "§f Late Winter 1st", Surface.SCOREBOARD, "§f 12 月 1 日");
		// The clock keeps SkyBlock's 12-hour time and replaces am/pm with the Chinese time-of-day word,
		// which is how the language actually says a clock time. English 12-hour time is ambiguous at
		// twelve — 12:30am is the middle of the night — and 凌晨/上午/中午/下午/晚上 each cover one stretch,
		// so the ambiguity does not survive the translation. The engine cannot do arithmetic, so the
		// hour and its word are literal in the template, one record per hour; the minute and the
		// day/night icon are placeholders and the icon keeps the colour the server drew it in.
		check("下午", "§e §73:30pm §e☀", Surface.SCOREBOARD, "§e §7下午 3:30 §e☀");
		check("凌晨", "§b §72:50am §b☽", Surface.SCOREBOARD, "§b §7凌晨 2:50 §b☽");
		check("半夜的 12 点是凌晨", "§b §712:20am §b☽", Surface.SCOREBOARD, "§b §7凌晨 12:20 §b☽");
		check("白天的 12 点是中午", "§e §712:00pm §e☀", Surface.SCOREBOARD, "§e §7中午 12:00 §e☀");
		check("傍晚之后是晚上", "§e §77:10pm §e☽", Surface.SCOREBOARD, "§e §7晚上 7:10 §e☽");
		check("天亮之后是上午", "§e §79:20am §e☀", Surface.SCOREBOARD, "§e §7上午 9:20 §e☀");
		// The leading space and the core are both §7, so the legacy string does not repeat the code.
		check("矿井里不带图标的写法", "§7 §72:50am", Surface.SCOREBOARD, "§7 凌晨 2:50");
		// 1: and 11: must not be confused for one another — the pattern is anchored, but this is the
		// kind of thing that only stays true while somebody checks.
		check("11 点不会被 1 点那条抢走", "§b §711:40pm §b☽", Surface.SCOREBOARD, "§b §7晚上 11:40 §b☽");
		check("前导零和逐分钟时钟", "§7 03:51am §e☀", Surface.SCOREBOARD, "§7 凌晨 3:51 §e☀");
		check("跨小时逐分钟时钟", "§7 04:01am", Surface.SCOREBOARD, "§7 凌晨 4:01");
		for (String half : List.of("am", "pm")) for (int hour = 1; hour <= 12; hour++) for (int minute = 0; minute < 60; minute++) {
			String time = String.format(java.util.Locale.ROOT, "%02d:%02d%s", hour, minute, half);
			String period = half.equals("am") ? (hour == 12 || hour < 6 ? "凌晨" : "上午")
				: (hour == 12 ? "中午" : hour < 6 ? "下午" : "晚上");
			String expected = period + " " + hour + String.format(java.util.Locale.ROOT, ":%02d", minute);
			String actual = Translator.translateAvailable(Component.literal(time), Surface.SCOREBOARD).padded().getString();
			if (!actual.equals(expected)) throw new AssertionError(time + " -> " + actual + ", expected " + expected);
			if (!Translator.locate(Component.literal(time), Surface.SCOREBOARD).matched())
				throw new AssertionError("capture cannot locate translated clock " + time);
		}
		report("12 小时时钟覆盖全部 1440 分钟", true, "小时补零、分钟和时段词均正确");
		for (String invalid : List.of("00:51am", "13:51am", "03:60am", "03:51am message", "03:51"))
			report("拒绝非完整12小时时钟 " + invalid, !io.github.bingkkni.skyzh.text.ScoreboardClock.matches(invalid), invalid);
		check("侧边栏硬币", "§fPurse: §67,825,468", Surface.SCOREBOARD, "§f硬币: §67,825,468");
		// The bracket and the plus belong to the gain, not to the label. Recorded as one flat line they
		// were painted in the label's white while the number beside them stayed the server's colour,
		// which is what a white "(+" next to a coloured 5 on the sidebar was.
		// The space between the two moves into the gain's colour, which nobody can see: a space has no
		// glyph. What matters is that the bracket does not stay white.
		check("硬币变动的括号跟着增减量的颜色", "§fPurse: §67,825,468 §a(+5)", Surface.SCOREBOARD,
			"§f硬币: §67,825,468§a (+5)");
		// Same shape, same fix: the snowflake is part of the value and is drawn in the value's colour.
		check("寒冷值的图标和数值同色", "§fCold: §b-20❄", Surface.SCOREBOARD, "§f寒冷: §b-20❄");
		check("炎热值的图标和数值同色", "§fHeat: §cIMMUNE♨", Surface.SCOREBOARD, "§f炎热: §c免疫♨");
		check("侧边栏点券", "§fBits: §b53,998", Surface.SCOREBOARD, "§f点券: §b53,998");
		// Hypixel writes the noun in agreement with the count, so a new profile says "Bit: 1".
		// Chinese has no plural, so one record answers for both spellings — see eitherNumber.
		check("单数写法也认得", "§fBits: §b1", Surface.SCOREBOARD, "§f点券: §b1");
		check("Bit: 1 也认得", "§fBit: §b1", Surface.SCOREBOARD, "§f点券: §b1");
		check("收纳袋只收进一件时", "§6[Sacks] §a+1§e item§e.§8 (Last 1s.)", Surface.CHAT,
			"§6[收纳袋] §a+1§e 件物品。§8(最近 1 秒)");
		check("抽奖只投一张票时", "§eYou registered §a1 ticket §ein the raffle event!", Surface.CHAT,
			"§e你在抽奖箱活动里投了 §a1 张票券§e!");
		// And the loosening must not reach across a word: "Bi" is not "Bit" with the s taken off.
		checkNoMatch("不会把词本身吃掉一截", "§fBi: §b1", Surface.SCOREBOARD);
		check("侧边栏粉末行(行里没有 Powder 这个词)", "§2᠅ §fMithril: §23,661,900", Surface.SCOREBOARD,
			"§2᠅ §f秘银粉末: §23,661,900");
		check("Tab 技能行", " Mining 60: §c§lMAX", Surface.TABLIST, " 挖矿 60 级: §c§lMAX");
		check("Tab 小节标题", "§e§lSkills:", Surface.TABLIST, "§e§l技能:");
		check("Tab Upgrades 标题", "Upgrades", Surface.TABLIST, "升级");
		check("Tab Info 标题", "Info", Surface.TABLIST, "信息");
		check("Tab Gems 保留英文", "Gems:", Surface.TABLIST, "Gems:");
		check("聊天里的收纳袋合并提示",
			"§6[Sacks] §a+3,598§e items§e.§8 (Last 30s.)", Surface.CHAT,
			"§6[收纳袋] §a+3,598§e 件物品。§8(最近 30 秒)");
		// The version number has a full stop in it, which is exactly what a `raw` placeholder refuses.
		// SkyBlock itself is swapped by translateSkyBlockName after the record has done its part.
		check("版本公告里的版本号", "§eLatest update: §bSkyBlock v0.27 §e§lCLICK", Surface.CHAT,
			"§e最新更新: §b空岛生存 v0.27 §e§l点击查看");

		// ---- surface isolation ----
		checkNoMatch("聊天语料不答界面标题", "Hello Adventurer!", Surface.GUI_TITLE);
		checkNoMatch("物品语料不答聊天", "§8This item can be reforged!", Surface.CHAT);
		checkNoMatch("Tab 语料不答聊天", "Mining Speed: 450", Surface.CHAT);
		// Peeling a value off after a colon is a tab-list shape only. The sidebar is full of
		// "Purse: 1,234" lines whose labels would start matching tab-list records otherwise.
		checkNoMatch("计分板不做标签剥离", "Mining Speed: 450", Surface.SCOREBOARD);

		// ---- untranslated text passes through unchanged ----
		check("未翻译的行保持英文", "§7Some Line Nobody Translated", Surface.ITEM, "§7Some Line Nobody Translated");

		// ---- component-supplied colours, not legacy codes ----
		Component nested = Component.empty()
			.append(Component.literal("Mining Speed: ").setStyle(Style.EMPTY.withColor(ChatFormatting.GRAY)))
			.append(Component.literal("+450").setStyle(Style.EMPTY.withColor(ChatFormatting.GOLD)));
		checkComponent("组件式着色(非 §码)", nested, Surface.ITEM, "§7挖掘速度: §6+450");

		// ---- a placeholder holds a value, not a sentence (Capture) ----
		// Hypixel wraps a long lore line, and the commission-name record "%s Mithril" used to fit the
		// first half of "Slay 1 Boss Corleone in the Mithril / Deposits." — drawing a sentence about a
		// boss as "Slay 1 Boss Corleone in the秘银".
		checkNoMatch("委托名模板不吞下半句话", "Slay 1 Boss Corleone in the Mithril", Surface.ITEM);
		checkNoMatch("区域名占位符不接受小句", "Mine 5 blocks in the Titanium", Surface.ITEM);
		check("真正的区域名照常匹配", "Upper Mines Titanium", Surface.ITEM, "上层矿区 - 钛");
		Map<String, String> rabbitEmployees = Map.of(
			"Bro", "兄弟", "Cousin", "表亲", "Sis", "姐妹", "Daddy", "爸爸",
			"Granny", "奶奶", "Uncle", "叔叔", "Dog", "狗狗"
		);
		for (Map.Entry<String, String> employee : rabbitEmployees.entrySet()) {
			check("兔子员工称谓: " + employee.getKey(),
				"Rabbit " + employee.getKey() + " - [220] Board Member", Surface.ITEM,
				"兔子" + employee.getValue() + " - [220] 董事会成员");
			for (String level : List.of("209", "214")) {
				check("兔子升职复用称谓: " + employee.getKey() + level,
					"§dRabbit " + employee.getKey() + " §7has been promoted to [" + level + "] §dExecutive§7!",
					Surface.CHAT, "§d兔子" + employee.getValue() + " §7升职为 [" + level + "] §d高管§7!");
			}
		}
		Map<String, String> scavengedItems = Map.of(
			"Scavenged Lapis Sword", "翻找到的青金石剑", "Scavenged Diamond Axe", "翻找到的钻石斧",
			"Scavenged Golden Hammer", "翻找到的金锤", "Scavenged Emerald Hammer", "翻找到的绿宝石锤"
		);
		for (Map.Entry<String, String> item : scavengedItems.entrySet()) {
			check("探测器战利品复用整名: " + item.getKey(),
				"§aYou found §c" + item.getKey() + " §awith your §cMetal Detector§a!", Surface.CHAT,
				"§a你的§c金属探测器§a找到了 §c" + item.getValue() + "§a!");
		}
		check("未知战利品不猜译", "You found Unverified Item with your Metal Detector!", Surface.CHAT,
			"你的金属探测器找到了 Unverified Item!");
		report("战利品类型不借用菜单译文",
			Translator.index().terms().translate("loot_item_name", "Ways to Level Up") == null, "菜单不能充当物品");
		report("普通物品占位符保持英文",
			Translator.index().terms().translate("item_name", "Scavenged Lapis Sword") == null, "未放宽普通物品翻译");
		check("击杀任务复数标签", "§e▶ Defeat Slayers", Surface.ITEM, "§e▶ 完成猎手任务");
		check("击杀任务单数标签", "§e▶ Defeat Slayer", Surface.ITEM, "§e▶ 完成猎手任务");

		// ---- values the term table knows, and the space around the ones it does not ----
		check("区域名查词表译出", "Royal Mines Mithril", Surface.ITEM, "皇家矿区 - 秘银");
		check("宝石名保持英文并自动补空格", "Amber Gemstone Collector", Surface.ITEM, "Amber 宝石收集员");
		check("数字和汉字之间不补空格", "Remaining: 3 goblin(s)", Surface.SCOREBOARD, "剩余: 3只哥布林");
		// The powder rows write the space by hand, as the corpus format rule for a digit before Chinese asks.
		check("数字后的空格由译者手写", "- 1,000 Glacite Powder", Surface.ITEM, "- 1,000 极冰粉末");
		// A player's name is never translated — the term table is not even consulted for that kind of
		// placeholder — so this is the case the seam rule exists for.
		check("英文值和汉字之间补空格", "inkkni has obtained [Lvl 1] Bal!", Surface.CHAT,
			"inkkni 获得了 [1 级] Bal!");

		// ---- NPC dialogue, the shapes it actually arrives in ----
		// The corpus stores one game line per record. It used to store several lines run together,
		// which matches nothing; these check the split-out versions answer for the real thing.
		check("教团台词按行匹配", "§e[NPC] Dalir§f: Wow there, you found us!", Surface.CHAT,
			"§e[NPC] Dalir§f: 哇哦,你找到我们了!");
		check("语序调换时空出的颜色段不画", "§fLong live the §dFallen Star§f!!!!", Surface.CHAT,
			"§d陨落之星§f万岁!!!!");
		check("同一句里人名保持英文并两边留白", "§fRight, the master plan. §5Thondin§f, care to update us?",
			Surface.CHAT, "§f对了,那个宏伟计划。§5Thondin§f,你来给大家讲讲进展?");

		// ---- the SkyBlock name switch: only where the result cannot come out half-English ----
		// On a line nobody has translated, the word is swapped only when it is the whole of that
		// line's English. Anything looser produced "空岛生存 Level 42" all over the parts of SkyBlock
		// the corpus has not reached, which is the complaint this rule exists to answer.
		check("整行只有它时替换", "§6SKYBLOCK", Surface.CHAT, "§6空岛生存");
		// The sample has to be a line the corpus does *not* cover, or this checks the wrong path.
		check("句中还有别的英文词时保持英文", "§eYour SkyBlock profile was saved", Surface.CHAT,
			"§eYour SkyBlock profile was saved");
		// The same line once the corpus does cover it: the swap runs over the finished Chinese, which
		// is the documented way to make a particular line translate sooner.
		check("已翻译的行照常替换", "§eWelcome to Hypixel SkyBlock!", Surface.CHAT,
			"§e欢迎来到 Hypixel 空岛生存!");
		check("未翻译的标题保持英文", "SkyBlock Warp Menu", Surface.GUI_TITLE, "SkyBlock Warp Menu");
		// And the same title once a record covers it: the swap runs over the finished Chinese.
		check("已翻译的标题照常替换", "SkyBlock Menu", Surface.GUI_TITLE, "空岛菜单");
		check("带英文后缀的标题保持英文", "§6§lSKYBLOCK CO-OP", Surface.SCOREBOARD, "§6§lSKYBLOCK CO-OP");

		// ---- the name substitution itself: spacing and the compound short form ----
		// These lines are all Chinese apart from the word, which is what a finished translation looks
		// like — the translator keeps "SkyBlock" in the zh so the config switch still decides.
		check("复合词用简称并去掉多余空格", "SkyBlock 菜单", Surface.CHAT, "空岛菜单");
		check("两侧汉字的空格都去掉", "你的 SkyBlock 等级", Surface.CHAT, "你的空岛等级");
		check("数字一侧的空格保留", "+150 SkyBlock 经验", Surface.CHAT, "+150 空岛经验");
		check("译者没写空格时同样成立", "SkyBlock菜单", Surface.CHAT, "空岛菜单");
		check("助词不算复合词,仍用全称", "在 SkyBlock 中", Surface.CHAT, "在空岛生存中");
		check("全大写同样替换", "§6SKYBLOCK", Surface.CHAT, "§6空岛生存");
		check("替换继承原颜色", "§6SkyBlock §7等级", Surface.CHAT, "§6空岛§7等级");

		checkJoined("升级途径跨行不重复保留 XP 尾行",
			List.of("§7Learn more about the different ways", "§7to earn SkyBlock XP."),
			"§7了解获得 SkyBlock 经验的各种方式。");
		boolean oldNameSetting = SkyZHConfig.get().translateSkyBlockName;
		try {
			for (boolean enabled : List.of(true, false)) {
				SkyZHConfig.get().translateSkyBlockName = enabled;
				check("升级途径经验与玩法名开关 " + enabled,
					"§7Learn more about the different ways", Surface.ITEM,
					enabled ? "§7了解获得空岛经验的各种方式。" : "§7了解获得 SkyBlock 经验的各种方式。");
				for (String command : List.of("skyblockxp", "skyblock", "SKYBLOCKXP", "skyblockzh")) {
					check("玩法名开关不改命令 " + command + enabled,
						"§8Also accessible via /" + command, Surface.ITEM, "§8也可通过 /" + command + " 打开");
				}
			}
		} finally {
			SkyZHConfig.get().translateSkyBlockName = oldNameSetting;
		}

		// ---- the scoreboard title's shimmer: per-character colour must survive the alphabet change ----
		// Hypixel re-sends the title each tick with the highlight one letter further along. Eight
		// letters become four characters, so each character covers two letters and the highlight is
		// held for two frames rather than dropped on the odd ones.
		check("高光在第 1 个字母", "§e§lS§6§lKYBLOCK", Surface.SCOREBOARD, "§e§l空§6§l岛生存");
		check("高光在第 2 个字母(同一格,构成停留)", "§6§lS§e§lK§6§lYBLOCK", Surface.SCOREBOARD, "§e§l空§6§l岛生存");
		check("高光扫到第 5 个字母", "§6§lSKYB§e§lL§6§lOCK", Surface.SCOREBOARD, "§6§l空岛§e§l生§6§l存");
		check("高光扫到末字母", "§6§lSKYBLOC§e§lK", Surface.SCOREBOARD, "§6§l空岛生§e§l存");
		check("整词同色时不产生多余分段", "§6§lSKYBLOCK", Surface.SCOREBOARD, "§6§l空岛生存");
		for (int i = 0; i < 8; i++) {
			String word = "SKYBLOCK";
			String source = "§6§l" + word.substring(0, i) + "§e§l" + word.charAt(i)
				+ "§6§l" + word.substring(i + 1) + "§a GUEST";
			String name = "空岛生存";
			String expected = (i < 2 ? "" : "§6§l" + name.substring(0, i / 2))
				+ "§e§l" + name.charAt(i / 2)
				+ (i / 2 == 3 ? "" : "§6§l" + name.substring(i / 2 + 1)) + "§a 访客";
			check("访客标题扫光帧 " + i, source, Surface.SCOREBOARD, expected);
		}
		for (String ending : List.of(" fell into the void.", " died.")) {
			String action = ending.equals(" died.") ? "死了。" : "掉入了虚空。";
			check("灰色死亡自称不遗留英文或空格 " + ending, "§c☠ §7You" + ending,
				Surface.CHAT, "§c☠ §7你" + action);
			check("死亡广播同名玩家保留姓名 " + ending, "§c☠ §bYou§7" + ending,
				Surface.CHAT, "§c☠ §bYou§7 " + action);
			check("死亡广播不借用巨龙洋红自称规则 " + ending, "§c☠ §dYou" + ending,
				Surface.CHAT, "§c☠ §dYou " + action);
			check("无样式证据的死亡日志保留姓名 " + ending, "☠ You" + ending,
				Surface.CHAT, "☠ You " + action);
			check("其他灰色玩家死亡不变成自称 " + ending, "§c☠ §7Jeff_Hogleberg" + ending,
				Surface.CHAT, "§c☠ §7Jeff_Hogleberg " + action);
			for (int split : List.of(0, 1)) {
				Style gray = Style.EMPTY.withColor(ChatFormatting.GRAY);
				ClickEvent click = new ClickEvent.RunCommand("/test-you-name");
				HoverEvent hover = new HoverEvent.ShowText(Component.literal("player profile"));
				Component source = Component.empty().append(Component.literal("☠ ").withStyle(ChatFormatting.RED))
					.append(Component.literal("You".substring(0, split)).setStyle(gray))
					.append(Component.literal("You".substring(split)).setStyle(gray.withClickEvent(click).withHoverEvent(hover)))
					.append(Component.literal(ending).setStyle(gray));
				StyledText drawn = StyledText.of(Translator.translateLine(source, Surface.CHAT));
				boolean intact = drawn.plain().equals("☠ You " + action);
				for (int i = 0; i < drawn.length(); i++) {
					boolean linked = i >= 2 + split && i < 5;
					intact &= java.util.Objects.equals(drawn.styleAt(i).getClickEvent(), linked ? click : null)
						&& java.util.Objects.equals(drawn.styleAt(i).getHoverEvent(), linked ? hover : null);
				}
				report("灰色 You 姓名事件完整保留 " + ending + " 分段 " + split,
					intact, legacy(drawn.slice(0, drawn.length())));
			}
		}
		check("未启用自称的玩家模板不受死亡前缀影响", "§c☠ §7You reconnected.",
			Surface.CHAT, "§c☠ §7You 重新连接了。");
		check("用户日志中的死亡提示保留前置空格", "  §c☠ §7You died.",
			Surface.CHAT, "  §c☠ §7你死了。");
		boolean visitorNameSetting = SkyZHConfig.get().translateSkyBlockName;
		try {
			SkyZHConfig.get().translateSkyBlockName = false;
			check("关闭玩法名汉化仍翻译固定访客状态", "§6§lSKYB§e§lL§6§lOCK§a GUEST",
				Surface.SCOREBOARD, "§6§lSKYB§e§lL§6§lOCK§a 访客");
		} finally {
			SkyZHConfig.get().translateSkyBlockName = visitorNameSetting;
		}

		// ---- container titles: the padding is stripped for matching and reported for re-centring ----
		check("界面标题", "Select Process", Surface.GUI_TITLE, "选择工序");
		Translator.Result padded = Translator.translate(Component.literal("      Select Process"), Surface.GUI_TITLE);
		report("服务器居中空格被识别出来(供重算居中)", padded.matched() && padded.centredByServer(),
			"matched=" + padded.matched() + " centred=" + padded.centredByServer());

		Translator.Result flush = Translator.translate(Component.literal("Select Process"), Surface.GUI_TITLE);
		report("没有空格的标题不当作居中", flush.matched() && !flush.centredByServer(),
			"matched=" + flush.matched() + " centred=" + flush.centredByServer());

		// A speaker tag is not centring padding: peeling one must not make chat lines get re-centred
		// the way container titles are.
		Translator.Result tagged = Translator.translate(
			Component.literal("[NPC] King: Hello Adventurer!"), Surface.CHAT
		);
		report("前缀不被误当成居中空格", tagged.matched() && !tagged.centredByServer(),
			"matched=" + tagged.matched() + " centred=" + tagged.centredByServer());

		// ---- multi-line blocks (the tab list header and footer arrive as one component) ----
		String block = legacy(Translator.translateBlock(
			Component.literal("Commissions:\nHello Adventurer!"), Surface.TABLIST
		));
		report("多行整块逐行翻译", "委托:\nHello Adventurer!".equals(block), "实际 [" + block + "]");

		// Each of these pairs reaches the client as two packets (two [CHAT] lines in the log), so no
		// record may join them; both halves translate on their own and keep their own line.
		checkChatLines("独立到达的道场耐力说明", "1. Jump over the walls. Knockback increases as\ntime goes on.",
			"1. 跳过墙壁。随着时间推移，击退效果会", "不断增强。");
		checkChatLines("独立到达的道场移动墙壁", "1. Jump through the open holes in the moving\nwalls.",
			"1. 从移动", "墙壁的开口中跳过。");
		checkChatLines("独立到达的道场注视得分", "2. More accurate staring gives more points\nand time in the arena.",
			"2. 注视越准确,获得的分数和", "竞技场时间越多。");
		checkChatLines("独立到达的道场岩浆规则", "3. Don't look away for too long or fall in the\nlava!",
			"3. 别移开视线太久,也别掉进", "岩浆!");
		checkChatLines("独立到达的随风而逝", "The cavern is windy today! Mining in the direction of the wind\nwill give +600⸕ Mining Speed.",
			"今天洞里风很大! 顺着风向挖矿", "可以获得最高 +600⸕ 挖掘速度。");
		checkChatLines("独立到达的双倍粉末结束", "Powder amount is back to normal, but there will be another\nevent soon!",
			"粉末产量恢复正常,不过很快还会有", "下一场活动!");
		checkChatLines("独立到达的众志成城结束", "The festival has ended, but the Dwarven cooperative spirit\nnever dies.",
			"庆典结束了,但矮人的协作精神", "永远不会消失。");
		Component colouredChatJoin = CaptureReplay.decode("§61. §7Jump through the open holes in the moving\n§7walls.");
		String colouredChatJoinDrawn = legacy(Translator.translateChatBlock(colouredChatJoin, 320, TranslationHarness::chatWidth));
		report("未合并的两行各自保留颜色", "§61. §7从移动\n§7墙壁的开口中跳过。".equals(colouredChatJoinDrawn),
			"实际 [" + colouredChatJoinDrawn + "]");
		String unjoinedTail = legacy(Translator.translateChatBlock(Component.literal(
			"1. Jump through the open holes in the moving\nunknown tail."), 320, TranslationHarness::chatWidth));
		report("指定尾行未命中时不吞行", "1. 从移动\nunknown tail.".equals(unjoinedTail),
			"实际 [" + unjoinedTail + "]");
		Component independentDrawn = Translator.translateChatBlock(Component.literal(
			"You already claimed rewards for this event on another\nserver!"), 320, TranslationHarness::chatWidth);
		String independent = StyledText.of(independentDrawn).plain().replaceAll("(?m)^ +", "");
		report("未标记的独立聊天行不合并", "你已经在另一个房间领过\n这次活动的奖励了！".equals(independent),
			"实际 [" + independent + "]");

		// ---- continuation marker ----
		TranslationEntry tail = index.lookup(Surface.ITEM, "installed.");
		report("续行被识别为 continuation", tail != null && tail.continuation(),
			tail == null ? "未匹配到 installed." : "continuation=" + tail.continuation());
		TranslationEntry compactTail = index.lookup(Surface.ITEM, "chance to drop an enchanted item.");
		report("Compact 英文尾行被识别为 continuation", compactTail != null && compactTail.continuation(),
			compactTail == null ? "未匹配到 Compact 尾行" : "continuation=" + compactTail.continuation());

		// ---- the server's icon font, and the symbols the corpus is written with ----
		// SkyBlock sends private-use codepoints where the wiki (and older NEU dumps) wrote ❤ ☘ ⸕.
		// Both spellings have to find the same record, and the icon has to be drawn back the way the
		// server sent it rather than as the symbol a translator typed. See Glyphs.
		check("私用区图标能匹配上通用符号写的记录",
			"MAYHEM! You received a \uE006 Cold Resistance buff from your Mineshaft Mayhem perk!",
			Surface.CHAT, "矿井狂乱! 你的「矿井狂乱」天赋给了你 \uE006 抗寒增益!");
		check("通用符号写的原文照样匹配",
			"MAYHEM! You received a ❄ Cold Resistance buff from your Mineshaft Mayhem perk!",
			Surface.CHAT, "矿井狂乱! 你的「矿井狂乱」天赋给了你 ❄ 抗寒增益!");

		// ---- a symbol is as identifying as a word, and the sidebar's zone row has nothing else ----
		check("符号开头的模板可以只有占位符", "§7⏣ §2Dwarven Mines", Surface.SCOREBOARD, "§7⏣ §2矮人矿山");

		// ---- Hypixel 藏在词中间的 §q ----
		// 计分板的每一行必须是互不相同的字符串,Hypixel 的办法是往里塞一个 § 加一个字母:位置每行不同,
		// 字母也不是 Minecraft 认得的颜色码。渲染器会把「§ 加任意一个字符」整对吃掉,所以屏幕上看不见;
		// 只按"认得的颜色码"去剥,剥完就成了 W§qind Compass,和语料里的 Wind Compass 对不上——
		// 计分板上这一行一直没被翻译,就是这么来的,和记录、和钩子位置都无关。
		check("藏在词中间的 §q 不算内容", "§9W§qind Compass", Surface.SCOREBOARD, "§9风向罗盘");
		check("藏在行尾的 §q 也不算", "§7⏣ §2Dwarven Mines§q", Surface.SCOREBOARD, "§7⏣ §2矮人矿山");
		check("§q 把地名劈成两半也照样匹配", "§7⏣ §2Dwarven M§qines", Surface.SCOREBOARD, "§7⏣ §2矮人矿山");


		// ---- a sentence whose Chinese says the same things in a different order ----
		// English names the reward first and the kill last; Chinese names the kill first. Each colour
		// run keeps its own placeholder and its own colour on the way past — the gold-bold mob name is
		// still gold and bold after it has moved to the front of the sentence.
		check("语序调换后每段仍带着自己的颜色和占位符",
			"§aYou received §2750 ᠅ Mithril Powder §afrom killing a §6§lGolden Goblin§a!", Surface.CHAT,
			"§a你通过击杀§6§l黄金哥布林§a获得了 §2750 ᠅ 秘银粉末§a!");
		check("矿井狂乱那一句的语序也是调换过的",
			"§d§lMAYHEM! §r§7You received a §b❄ Cold Resistance §7buff from your §dMineshaft Mayhem §7perk!",
			Surface.CHAT,
			"§d§l矿井狂乱! §7你的§d「矿井狂乱」§7天赋给了你 §b❄ 抗寒§7增益!");

		// ---- English ordinals: the number is the value, the two letters after it are grammar ----
		// One record covers all four suffixes, which is why the calendar does not need st/nd/rd/th
		// spelled out four times over the way the sidebar's dates still are.
		check("届数只留数字", "§627th Spooky Festival", Surface.ITEM, "§6第 27 届惊魂节");
		check("st 后缀同一条记录管", "§d1st Hoppity's Hunt", Surface.ITEM, "§d第 1 届 Hoppity 的寻兔行动");
		check("rd 后缀也一样", "§c3rd Season of Jerry", Surface.ITEM, "§c第 3 届 Jerry 季");
		String[] ordinalWords = {"first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth"};
		String[] ordinalChinese = {"一", "二", "三", "四", "五", "六", "七", "八", "九", "十"};
		for (int i = 0; i < ordinalWords.length; i++) {
			String word = ordinalWords[i];
			report("英文序数词有界转换 " + word,
				Capture.of("ordinal_word").accepts(word)
					&& Capture.ORDINAL_WORD.renderValue(word).equals(ordinalChinese[i]), word);
		}
		for (String invalid : List.of("", "first choice", "1st", "eleventh", "first!")) {
			report("序数词不吞任意文本 " + invalid, !Capture.ORDINAL_WORD.accepts(invalid), invalid);
			checkNoMatch("Ubik 拒绝未知箱序数 " + invalid, "You selected the " + invalid + " box.", Surface.CHAT);
		}
		check("Ubik 第一箱保留金色", "§fYou selected the §6first§f box.", Surface.CHAT,
			"§f你选了第§6一§f个箱子。");
		check("Ubik 第三箱及大小写", "§fYou selected the §6THIRD§f box.", Surface.CHAT,
			"§f你选了第§6三§f个箱子。");
		// The same event's name reached through the other road: a value a placeholder caught, which
		// only the term table answers for. Both roads, one name.
		check("活动名走词表那一路", "  §eSPOOKY FESTIVAL STARTED!", Surface.CHAT, "  §e「惊魂节」开始了!");

		// ---- the floating text over an NPC's head, which is a surface of its own ----
		// CLICK above a shopkeeper is an instruction; CLICK at the end of the version announcement is
		// part of a sentence. Same word, two records, and neither may answer for the other's surface.
		check("NPC 头顶的操作提示", "§e§lCLICK", Surface.HOLOGRAM, "§e§l右键点击");
		check("聊天里的 CLICK 还是它自己那条", "§eLatest update: §bSkyBlock v0.27 §e§lCLICK", Surface.CHAT,
			"§e最新更新: §b空岛生存 v0.27 §e§l点击查看");

		// ---- the same value, shouted in one place and written in title case in another ----
		check("词表匹配不分大小写", "  GONE WITH THE WIND STARTED!", Surface.CHAT, "  「随风而逝」开始了!");
		check("词表原样大小写也匹配", "Mining Event: Gone with the Wind", Surface.SCOREBOARD,
			"挖矿活动: 随风而逝");

		// ---- Hub final audit: strict dynamic values and current-capture shapes ----
		check("时光塔刚启用的时分秒", "§7Status: §a§lACTIVE §f1h00m00s", Surface.ITEM,
			"§7状态: §a§l生效中 §f1 小时");
		check("时光塔不足一小时的分秒", "§7Status: §a§lACTIVE §f59m58s", Surface.ITEM,
			"§7状态: §a§l生效中 §f59分58秒");
		check("时光塔下次充能单位", "§7Next Charge: §a7h59m57s", Surface.ITEM,
			"§7下次充能: §a7小时59分57秒");
		check("时光塔说明的一小时", "§6Chocolate Factory §7by §6+1.1x §7for §a1h§7.", Surface.ITEM,
			"§6巧克力工厂§7产量提高 §61.1 倍§7，持续 §a1 小时§7。");
		check("每秒产量按中文语序", "§618,017.74 §8per second", Surface.ITEM,
			"§8每秒 §618,017.74");
		check("员工每秒产出不重复", "§7produce §6+220 Chocolate §7per second!", Surface.ITEM,
			"§7每秒产出 §6+220 巧克力§7!");
		check("金锭不受 Gold 词条影响", "§fGold Ingot §8x3", Surface.ITEM, "§f金锭 §8x3");
		check("已选宠物查询共享词表", "§7Selected pet: §6Glacite Golem", Surface.ITEM,
			"§7已选宠物: §6极冰石魔");
		check("命令占位符不查共享词表", "§8Also accessible via /mining", Surface.ITEM,
			"§8也可通过 /mining 打开");
		check("当前嘉年华及届数", "§7Active Event: §e19th Carnival", Surface.ITEM,
			"§7进行中的活动: §e第19届嘉年华");
		check("当前活动结束倒计时", "§7Ends in: §e1d 16h 22m 14s", Surface.ITEM,
			"§7距结束: §e1天16小时22分14秒");
		check("下一活动固定为 Jerry 季", "§7Next Event: §c477th Season of Jerry", Surface.ITEM,
			"§7下一活动: §c第477届 Jerry 季");
		checkNoMatch("活动名加时间的过宽模板已删除", "19th Something Nobody Named 1d", Surface.ITEM);
		check("巧克力晚餐蛋聊天语序", "§d§lHOPPITY'S HUNT §dYou found a §aChocolate Dinner Egg §dnear the Wheat Minion!",
			Surface.CHAT, "§d§lHoppity 的寻兔行动: §d你在小麦小人附近找到了§a巧克力晚餐蛋§d!");

		// ---- the fifteen items reported from the 2026-08-27 session ----
		// Every one of these is a line a player saw in English or read wrong, so each is pinned to the
		// exact bytes the capture recorded rather than to a tidied-up version of them.
		check("抽奖开奖标题", "                                 Lucky Winners", Surface.CHAT,
			"                                 幸运得主");
		check("抽奖全服票数", "§f            §a§lNICE! §fPlayers pooled a total of §6648 §ftickets!",
			Surface.CHAT, "§f            §a§l不错! §f大家一共投了 §6648 §f张票券!");
		check("抽奖个人票数", "§f             §a§lCOOL! §fYou personally collected §a88 §ftickets!",
			Surface.CHAT, "§f             §a§l厉害! §f你个人收集了 §a88 §f张票券!");
		check("抽奖点券奖励", "§8+§b41 Bits", Surface.CHAT, "§8+§b41 点券");
		check("抽奖挖掘速度奖励", "§8+§6100 Mining Speed", Surface.CHAT, "§8+§6100 挖掘速度");
		check("活动结算的挖矿经验", "+20,000 Mining Experience", Surface.CHAT, "+20,000 挖矿经验");
		check("在别的房间领过奖(第一行)", "You already claimed rewards for this event on another",
			Surface.CHAT, "你已经在另一个房间领过");
		check("在别的房间领过奖(第二行)", "server!", Surface.CHAT, "这次活动的奖励了！");
		// Tab: the durations Hypixel abbreviates, which used to reach the screen as "35d".
		checkRow("Tab 离线天数带缩写", "§ainkkni §7(Offline 35d)", "§ainkkni §7(离线 35 天)");
		checkRow("Tab 离线天数封顶写法", "§ainkkni §7(Offline 35d+)", "§ainkkni §7(离线 35 天以上)");
		check("时长缩写按单位换算", "§7Duration: §a1h30m", Surface.ITEM, "§7持续时间: §a1小时30分");
		check("Alpha 超长曲奇时长保留年份", "§7Duration: §a292471151y 334d 0h 4m 18s", Surface.ITEM,
			"§7持续时间: §a292471151年334天0小时4分18秒");
		check("年份与紧凑时钟兼容", "§7Duration: §a1y 2d", Surface.ITEM, "§7持续时间: §a1年2天");
		checkRow("Alpha 跨年活动倒计时", " Ends In: §a2y 3d", " 距结束: §a2年3天");
		checkRow("截图利息分钟和金额", " Interest: §e23 Minutes§6 (392k)", " 利息: §e23 分钟§6 (392k)");
		checkRow("利息分钟单数", " Interest: §e1 Minute§6 (18k)", " 利息: §e1 分钟§6 (18k)");
		checkRow("利息分钟不带金额", " Interest: §e12 Minutes", " 利息: §e12 分钟");
		check("本人摧毁水晶", "§5☬ §dYou destroyed an §5Ender Crystal§d!", Surface.CHAT,
			"§5☬ §d你摧毁了一枚§5末影水晶§d!");
		check("本人放眼", "§5☬ §dYou placed a Summoning Eye! §7(1/8)", Surface.CHAT,
			"§5☬ §d你放置了一只召唤之眼! §7(1/8)");
		check("本人放置最后一只眼", "§5☬ §dYou placed a Summoning Eye! Brace yourselves! §7(8/8)", Surface.CHAT,
			"§5☬ §d你放置了最后一只召唤之眼! 准备迎战! §7(8/8)");
		check("其他玩家水晶消息不改人名", "§5☬ §bYouToo §ddestroyed an §5Ender Crystal§d!", Surface.CHAT,
			"§5☬ §bYouToo§d 摧毁了一枚§5末影水晶§d!");
		check("用户名恰好为You的放眼", "§5☬ §bYou §dplaced a Summoning Eye! §7(1/8)", Surface.CHAT,
			"§5☬ §bYou§d 放置了一只召唤之眼! §7(1/8)");
		check("用户名恰好为You的最后一只眼", "§5☬ §aYou §dplaced a Summoning Eye! Brace yourselves! §7(8/8)", Surface.CHAT,
			"§5☬ §aYou§d 放置了最后一只召唤之眼! 准备迎战! §7(8/8)");
		check("用户名恰好为You的水晶", "§5☬ §bYou §ddestroyed an §5Ender Crystal§d!", Surface.CHAT,
			"§5☬ §bYou§d 摧毁了一枚§5末影水晶§d!");
		check("无样式证据时保留You", "☬ You destroyed an Ender Crystal!", Surface.CHAT,
			"☬ You 摧毁了一枚末影水晶!");
		check("山心水晶种类白名单", "§dJasper §a✔ Found", Surface.ITEM, "§dJasper §a✔ 已找到");
		checkNoMatch("未知对象不视为山心水晶", "Unverified Object ✖ Not Found", Surface.ITEM);
		checkNoMatch("尾句不独立补造主句", "special zealot by 10➜20%.", Surface.LORE);
		checkSentence("指南蜘蛛巢穴击杀任务的等级标签不混英文",
			List.of("§7Kill §8[§7Lv500§8] §cArachne §7in the §cSpider's", "§cDen§7."),
			"§7在§c蜘蛛巢穴§7击杀 §8[§7500 级§8] §cArachne§7。");
		checkSentence("Carrolyn 地点关系及灰色连接词",
			List.of("§7Bring §63,000 §7of these to §5Carrolyn §7in",
				"§5Scarleton §7on the §cCrimson Isle §7to",
				"§7permanently gain §c+5 Health §7and",
				"§6+12 Wheat Fortune§7."),
			"§7将 §63,000§7 个此物品交给§c绯红岛§7上§5绯红城§7的 §5Carrolyn§7,即可永久获得 §c+5 生命值§7和 §6+12 小麦时运§7。");
		checkSentence("指南博物馆捐赠复用已收录物品译名",
			List.of("§7Donate §fZombie Hat §7to your §3Museum§7."),
			"§7将§f僵尸帽§7捐赠至§3博物馆§7。");
		checkSentence("以型号数字结尾的物品名和中文之间也留空格",
			List.of("§7Donate §aHydroCan™ Turbo 2000 §7to", "§7your §3Museum§7."),
			"§7将§a HydroCan™ Turbo 2000§7 捐赠至§3博物馆§7。");
		checkSentence("狂热之运完整句保留升级颜色",
			List.of("§7Increases the chance to find a", "§7special zealot by §88➜§510%§7."),
			"§7特殊狂热末影人的生成概率提高 §88➜§510%§7。");
		checkSentence("山心宝石挖速条件置前",
			List.of("§7Gain §6+750 Mining Speed§7 when mining", "§7Gemstones."),
			"§7挖掘宝石时,§6挖掘速度 +750§7。");
		checkSentence("山心宝石挖速保留动态数值",
			List.of("§7Gain §6+55 Mining Speed§7 when mining", "§7Gemstones."),
			"§7挖掘宝石时,§6挖掘速度 +55§7。");
		checkRow("Tab 宠物训练剩余时间", " 1: §7[Lvl 99] §5Ghoul §b22d", " 1: §7[99 级] §5食尸鬼 §b22 天");
		check("Tab 小时复数", "§f9 Hours", Surface.TABLIST, "§f9 小时");
		check("Tab 不足一小时", "§fLess than an hour", Surface.TABLIST, "§f不足 1 小时");
		check("Tab 活动小时倒计时不加后", "Starts In: §e3h", Surface.TABLIST, "距开始: §e3 小时");
		checkRow("小写开始标签整点小时", " Starts in: §e20h", " 距开始: §e20 小时");
		checkRow("结束时间换单位与跨日", " Ends In: §a1d 2h 3m 4s", " 距结束: §a1天2小时3分04秒");
		checkRow("小写结束标签保留前导零", " Ends in: §e01m05s", " 距结束: §e01分05秒");
		checkRow("开始倒计时上限", " Starts In: §e35d+", " 距开始: §e35 天以上");
		check("日历年份不是固定515", "SkyBlock Year 515", Surface.GUI_TITLE, "空岛第 515 年");
		check("日历次年继续翻译", "SkyBlock Year 516", Surface.GUI_TITLE, "空岛第 516 年");
		check("日历下划线年份", "Skyblock_Year_516", Surface.GUI_TITLE, "空岛第 516 年");
		check("Tab 活动分钟倒计时不加后", "Starts In: §e26m", Surface.TABLIST, "距开始: §e26 分钟");
		check("宾果活动倒计时不加后", "§7Event Starts: §a43h", Surface.ITEM, "§7距活动开始: §a43 小时");
		check("Tab 只剩一小时", "§f1 Hour", Surface.TABLIST, "§f1 小时");
		// Issue #6: generic Tab timers must distinguish minute m from monetary million M.
		checkRow("Tab 银行百万金额保留缩写", "§fBank: §690.3M", "§f银行: §690.3M");
		checkRow("Tab 银行另一金额及缩进保留", " Bank: §61.25M  ", " 银行: §61.25M  ");
		checkRow("Tab 银行千金额保留缩写", "§fBank: §690.3k", "§f银行: §690.3k");
		checkRow("Tab 银行十亿金额保留缩写", "§fBank: §61.2B", "§f银行: §61.2B");
		checkRow("Tab 未知标签百万金额不误译", "Unknown: §690.3M", "Unknown: §690.3M");
		checkRow("Tab 通用小写分钟仍翻译", "Unknown: §b9m", "Unknown: §b9 分钟");
		checkRow("Tab 通用组合时长保留各单位颜色", "Unknown: §b1h §a2m", "Unknown: §b1小时§a2分");
		checkRow("Tab 显式时长模板兼容大写分钟", "Starts In: §e26M", "距开始: §e26 分钟");
		// The bank widget's interest row. The label record answered and the value went back English for
		// several sessions running: the value half was only ever asked of the term table, never of the
		// records, so "%1$s Hours" sat in the footer file and was never tried. Four server writings.
		checkRow("Tab 银行利息整点小时", " §eInterest: §b47 Hours", " §e利息: §b47 小时");
		checkRow("Tab 银行利息只剩一小时", " §eInterest: §b1 Hour", " §e利息: §b1 小时");
		checkRow("Tab 银行利息紧凑写法", " §eInterest: §b1h 32m", " §e利息: §b1小时32分");
		checkRow("Tab 银行利息只剩分秒", " §eInterest: §b12m 5s", " §e利息: §b12分05秒");
		checkRow("Tab 银行利息不足一小时的整句", " §eInterest: §bLess than an hour", " §e利息: §b不足 1 小时");
		// What the server actually sends (2026-09-02 capture): the interest *amount* follows the hours in
		// gold, so the value half is "6 Hours (46.5k)" and no bare-duration record can answer for it.
		checkRow("Tab 银行利息带结息金额(实测原样)", " Interest: §e6 Hours§6 (46.5k)", " 利息: §e6 小时§6 (46.5k)");
		checkRow("Tab 银行利息带金额只剩一小时", " Interest: §e1 Hour§6 (46.5k)", " 利息: §e1 小时§6 (46.5k)");
		checkRow("Tab 银行利息带金额紧凑写法", " Interest: §e1h 32m§6 (46.5k)", " 利息: §e1小时32分§6 (46.5k)");
		// Same session: the level row's value had an English word in it, and two rows whose values are
		// identifiers (a profile's fruit name, a server id) must stay English without being reported.
		checkRow("Tab 空岛等级整行", " SB Level§f: §8[§2188§8] §b68§3/§b100 XP", " 空岛等级§f: §8[§2188§8] §b68§3/§b100 经验");
		checkRow("Tab 档案名保留英文", "§e§lProfile: §aPapaya", "§e§l档案: §aPapaya");
		checkRow("Tab 服务器编号保留英文", " Server: §8mini95N", " 服务器: §8mini95N");
		check("铁匠精华兑换说明保留精华颜色", "§7Exchange §dUndead Essence §7and", Surface.ITEM, "§7用§d亡灵精华§7和凋零精华兑换物品与特权!");
		check("排序方式取值走词表", "§aSort: §bLargest Group Size", Surface.ITEM, "§a排序: §b队伍人数最多");
		// Dungeon tab rows from the 2026-09-02 session.
		checkRow("Tab 地牢队伍成员的地牢等级", " §ainkkni§f: §cCata 29", " §ainkkni§f: §c地牢 29 级");
		checkRow("Tab 地牢里程碑进度", " §7(61.6% to ❷)", " §7(距 ❷ 还差 61.6%)");
		checkRow("Tab 地牢已用时分秒", " Time: §601m 05s", " 用时: §601分05秒");
		checkRow("Tab 地牢已用时只有秒", " Time: §603s", " 用时: §603 秒");
		checkRow("Tab 地牢用时暂无", " Time: §eN/A", " 用时: §e暂无");
		checkRow("Tab 地牢复活暂无", " Revive: §eN/A", " 复活: §e暂无");
		checkRow("Tab 地牢大厅队伍人数", "§b§lParty: §f(3/5)", "§b§l队伍: §f(3/5)");
		// Dungeon GUI lines from the same session whose colour was flattened or whose value stayed English.
		check("组队查找器成员行保留三种颜色", " §a King_v§f: §eBerserk§b (§e30§b)", Surface.ITEM,
			" §a King_v§f: §e狂战士§b（§e30§b）");
		check("地牢资料最高队友治疗量分段", "§7Most Ally Healing: §a137,053§7 (Top §616.06%§7)", Surface.ITEM,
			"§7最高队友治疗量: §a137,053§7（前 §616.06%§7）");
		check("搜索设置当前选择地牢类型", "§aCurrently Selected: §bThe Catacombs", Surface.ITEM, "§a当前选择: §b地牢");
		// The five class items in Mort's Dungeon Classes menu, as the server actually names them
		// (2026-09-03 capture): the class level in grey, then the class name in green.
		check("地牢职业菜单:带等级的职业名", "§7[Lvl 26] §aHealer", Surface.ITEM, "§7[26 级] §a治疗师");
		check("地牢职业菜单:狂战士", "§7[Lvl 22] §aBerserk", Surface.ITEM, "§7[22 级] §a狂战士");
		check("地牢职业菜单:坦克", "§7[Lvl 21] §aTank", Surface.ITEM, "§7[21 级] §a坦克");
		// The combat stat rows had no generic record while Damage/Strength/Health did, so the archer's
		// two crit lines in the same menu — and half the stats on any piece of gear — stayed English.
		check("暴击率属性行带加成括号", "§7Crit Chance: §9+23% (+7%) §8(+87.17%)", Surface.ITEM,
			"§7暴击率: §9+23% (+7%) §8(+87.17%)");
		check("暴击伤害属性行", "§7Crit Damage: §9+194.5%", Surface.ITEM, "§7暴击伤害: §9+194.5%");
		check("凶暴属性行带加成括号", "§7Ferocity: §c+33 §8(+46.2)", Surface.ITEM, "§7凶暴: §c+33 §8(+46.2)");
		check("生命回复属性行", "§7Health Regen: §c+5 §8(+5.2)", Surface.ITEM, "§7生命回复: §c+5 §8(+5.2)");
		check("职业菜单活力行译名统一", "§7Vitality: §a+15.2", Surface.ITEM, "§7活力: §a+15.2");
		check("职业菜单修补行译名统一", "§7Mending: §a+23", Surface.ITEM, "§7修补: §a+23");
		check("搜索设置当前选择排序", "§aCurrently Selected: §bRecently Created", Surface.ITEM, "§a当前选择: §b最近创建");
		check("Croesus 已开宝箱档位", "§7Opened Chest: §bEmerald", Surface.ITEM, "§7已开宝箱: §b绿宝石");
		check("Croesus 宝箱过期倒计时", "§8Chests expire in 2d 23h!", Surface.ITEM, "§8宝箱将在2天23小时后过期!");
		check("Croesus 完成于几小时前", "§7Completed: §b20 hours ago", Surface.ITEM, "§7完成于: §b20 小时前");
		check("Bonzo 点名要气球", "§f[BOSS] Bonzo§f: Do you want a balloon inkkni?", Surface.CHAT,
			"§f[BOSS] Bonzo: 你想要气球吗，inkkni?");
		check("组队查找器有人加入", "§dParty Finder §f> §bNinji1111 §ejoined the dungeon group! (§bArcher Level 8§e)",
			Surface.CHAT, "§d组队查找 §f> §bNinji1111 §e加入了地牢队伍! (§b弓箭手 8 级§e)");
		check("井字棋谜题失败的彩色 Yikes", "§c§lPUZZLE FAIL! §binkkni §elost Tic Tac Toe! §4Y§ci§6k§ee§as§2!",
			Surface.CHAT, "§c§l谜题失败! §binkkni §e输掉了井字棋! §4哎§c呀§6!");
		// Lore sentences whose Chinese starts with the word the English wrapped onto the tail line.
		// The head and the continuation tail carry one segments[].order across both records
		// (2026-09-03 engine change); this is what the tooltip draws once the two lines are joined.
		checkJoined("跨行 order:修补头盔的 Dungeons 挪到句首",
			List.of("§7Grants §a+50\ue014 Mending §7while in", "§7Dungeons."),
			"§7在地牢中提供 §a+50\ue014 修补。");
		checkJoined("跨行 order:修补+活力的 while in Dungeons 挪到句首",
			List.of("§7Grants §a+65\ue014 Mending §7and §4\ue028 Vitality", "§7while in Dungeons."),
			"§7在地牢中提供 §a+65\ue014 修补§7与 §4\ue028 活力。");
		checkJoined("熔炉纯净跨行不重复地点条件",
			List.of("§7Grants §5+3\ue01c Pristine §7while in the", "§cMagma Fields§7."),
			"§7身处§c岩浆原野§7时，§5\ue01c 纯净 +3§7。");
		checkJoined("熔炉纯净另一组数值保留尾句颜色",
			List.of("§7Grants §5+1.5\ue01c Pristine §7while in the", "§cMagma Fields§7."),
			"§7身处§c岩浆原野§7时，§5\ue01c 纯净 +1.5§7。");
		checkJoined("跨行不排序:坦克光环两行各带自己的占位符",
			List.of("§7While in Dungeons, players within §e10", "§7blocks of you take §c5% §7less damage."),
			"§7在地牢中，你周围 §e10§7格内的玩家受到的伤害降低 §c5%§7。");
		checkJoined("跨行 order:银行利率重排且保留金额原文",
			List.of("§7You will earn §b2% §7interest every season", "§7for your first §610 million §7banked coins."),
			"§7每个季节，你存入的前 §610M §7硬币都能获得 §b2% §7的利息。");
		checkJoined("跨行不排序:生命精华两行各带自己的颜色与占位符",
			List.of("§7Increases your base §c\ue010 Health §7while", "§7in §cThe Catacombs§7 by §a+§825➜§a50§7."),
			"§7你的基础 §c\ue010 生命值§7在§c地牢§7中提高 §a+§825➜§a50§7。");
		checkJoined("治疗师祈愿按条件到效果重排三行",
			List.of("§a20% §7of their maximum health. The", "§7cooldown is reduced by §b10 §7seconds",
				"§7for every player below §a25% §7health."),
			"§a20%§7；每有一名玩家的生命值低于 §a25%§7，该技能冷却时间缩短 §b10§7 秒。");
		check("农业竞赛分秒完整翻译", "§a §e○ §fPotato §a3m19s", Surface.SCOREBOARD,
			"§a §e○ §f马铃薯 §a3分19秒");
		check("Tab 曲奇增益小节", "Cookie Buff", Surface.TABLIST, "曲奇增益");
		check("Tab 魔法寻宝剩余小时", "§eMagic Find V §f7 Hours", Surface.TABLIST, "§e魔法寻宝 V §f7 小时");
		// The unit letter must not be written into a template: the server picks the unit by how much
		// time is left, so a record saying "%sh" is English for every player who looks at it on a day
		// when the answer is in days.
		checkRow("选举倒计时按天", "§e§lElection: §b2d", "§e§l选举: §b2 天");
		checkRow("选举倒计时按小时", "§e§lElection: §b40h", "§e§l选举: §b40 小时");
		// Two Chinese units run together — 2小时24分, not 2小时 24分, which reads as two clocks.
		check("多段时长中间不留空格", "§7Interest in: §b02h 24m 56s", Surface.ITEM,
			"§7距结息: §b02小时24分56秒");
		// Same sentence, three server writings of the remaining time. Only the "hours" one had a
		// record, so the tab footer was English for the whole last hour of every potion.
		for (String[] example : new String[][] {
			{"剩余 8 秒!", "剩余 8 秒!"},
			{"剩余 8 秒 , 然后继续", "剩余 8 秒, 然后继续"},
			{"剩余 12 秒 ，然后继续", "剩余 12 秒，然后继续"},
			{"剩余 8 秒（随后继续）", "剩余 8 秒（随后继续）"},
			{"剩余 8 秒 \"随后继续\"", "剩余 8 秒\"随后继续\""},
			{"剩余 8 秒 ф", "剩余 8 秒 ф"},
			{"剩余 8 秒 ", "剩余 8 秒 "},
			{"剩余 8 秒 后结束", "剩余 8 秒 后结束"},
			{"剩余8 秒", "剩余 8 秒"},
			{"剩余 3天13小时39分", "剩余 3天13小时39分"},
			{"在接下来的 3天13小时39分 内抢购", "在接下来的 3天13小时39分 内抢购"}
		}) {
			String actual = io.github.bingkkni.skyzh.text.DurationText.normalize(Component.literal(example[0])).getString();
			report("剩余时长标点与图标间隔: " + example[0], actual.equals(example[1]), "实际 [" + actual + "]");
		}
		check("Bingo高分目标用地牢简称并保留层数与分数颜色",
			"§7Obtain a score of §6270§7 or higher on §cFloor 1§7 of §cCatacombs§7.",
			Surface.LORE, "§7在§c地牢第 1 层§7取得 §6270§7 分或更高的分数。");
		check("镜像时光符中文倒写保留红色", "§cmrahcemiT esrevrorriM", Surface.ITEM, "§c符光时界世像镜");
		check("镜像铁胸甲中文倒写保留蓝色", "§9etalptsehC norI", Surface.ITEM, "§9甲胸铁");
		check("普通鱼竿复用原版译名", "§fFishing Rod", Surface.ITEM, "§f钓鱼竿");
		check("普通木棍复用已有译名", "§fStick", Surface.ITEM, "§f木棍");
		check("普通线复用已有译名", "§fString", Surface.ITEM, "§f线");
		for (String[] sale : new String[][] {{"3d 13h 39m", "3天13小时39分"}, {"8s", "8 秒"}}) {
			check("特卖时间语序与边界空格 " + sale[0],
				"§c♨ §a§l[WARP] §eTo §dElizabeth§e in the next §c" + sale[0] + " §eto grab yours!",
				Surface.CHAT, "§c♨ §a§l[传送] §e在接下来的 §c" + sale[1] + "§e 内可前往 §dElizabeth§e 处抢购!");
		}
		check("道场剩余时间保留空格", "§aYou have 8s remaining!", Surface.CHAT, "§a剩余 8 秒!");
		check("神药剩余小时", "§7You have a §cGod Potion §7active! §d2 hours", Surface.TABLIST,
			"§c神药§7生效中! 剩余 §d2 小时");
		check("神药剩余分钟", "§7You have a §cGod Potion §7active! §d32 minutes", Surface.TABLIST,
			"§c神药§7生效中! 剩余 §d32 分钟");
		check("神药最后几分钟的紧凑倒计时", "§7You have a §cGod Potion §7active! §d5m 59s",
			Surface.TABLIST, "§c神药§7生效中! 剩余 §d5分59秒");
		// [SECURITY] Sloth wears a tag the shape of a player's line, so the speaker used to be read as
		// dialogue and the sentence never looked up. The tag has to be peeled the same way [NPC] is.
		check("Sloth 的安全提示剥掉 [SECURITY] 前缀", "§c[SECURITY] Sloth§f: Downloading suspicious mods"
			+ " or visiting untrusted discord servers can put your account at risk. It is up to you to"
			+ " keep your account secure!", Surface.CHAT, "§c[SECURITY] Sloth§f: 下载来路不明的 Mod、进不"
			+ "可信的 Discord 群，都可能让你的账号出问题。账号安不安全，得靠你自己把关!");
		check("服务器重启的聊天预告", "§c[Important] §eThis server will restart soon: §bScheduled Reboot",
			Surface.CHAT, "§c[重要] §e本房间即将重启: §b例行重启");
		check("重启大标题", "§e§lSERVER REBOOT!", Surface.MISC, "§e§l房间即将重启!");
		check("重启副标题带倒计时", "§aScheduled Reboot §7(in §e1:00§7)", Surface.MISC,
			"§a例行重启 §7(剩余 §e1:00§7)");
		// One record plus the term table covers all 61 slots of the Crafted Minions menu. Writing a
		// record per minion would be the term table copied a second time, and Hypixel adds minions.
		check("小人名走词表", "§eObsidian Minion", Surface.ITEM, "§e黑曜石小人");
		check("小人名两个词的种类", "§eEnd Stone Minion", Surface.ITEM, "§e末地石小人");
		// Voidling is a coined word and stays English by decision; the seam rule puts the space in.
		check("词表里没有的小人种类保持英文", "§eVoidling Minion", Surface.ITEM, "§eVoidling 小人");
		check("带档位的小人名", "§eInferno Minion XI", Surface.ITEM, "§e炽焰小人 XI");
		// The tier placeholder is what stops "Gingerbread Man Minion Skin" being read as a tiered name.
		check("已收录小人皮肤按整名翻译", "§eGingerbread Man Minion Skin", Surface.ITEM, "§e姜饼人小人皮肤");
		checkNoMatch("未知小人皮肤不算带档位的小人名", "§eUnverified Minion Skin", Surface.ITEM);
		check("已制作的档位", "§a✔ Tier IV", Surface.ITEM, "§a✔ 第 IV 档");
		check("未制作的档位", "§c✖ Tier XII", Surface.ITEM, "§c✖ 第 XII 档");
		// "To Collections" used to be eaten by "%1$s Collections", rendering as "To 收藏品".
		check("返回收藏品不被类别模板吃掉", "§7To Collections", Surface.ITEM, "§7返回收藏品");
		check("返回设置同理", "§7To Settings", Surface.ITEM, "§7返回设置");
		check("银行结息倒计时整段换算", "§7Interest in: §b1h 57m", Surface.ITEM, "§7距结息: §b1小时57分");
		check("银行结息只剩分秒", "§7Until interest: §b4m 48s", Surface.ITEM, "§7距结息: §b4分48秒");
		check("银行结息整点小时", "§7Until interest: §b10 Hours", Surface.ITEM, "§7距结息: §b10 小时");
		// Enchantment names, and the line that lists several of them. Vanilla enchantments use the
		// official Chinese; the September 8 request leaves all SkyBlock-only names in English.
		check("原版附魔名", "§9Efficiency X", Surface.ITEM, "§9效率 X");
		check("原版附魔名两个词", "§9Silk Touch I", Surface.ITEM, "§9精准采集 I");
		checkNoMatch("空岛专属附魔 Ice Cold 不翻名称", "§9Ice Cold V", Surface.ITEM);
		check("抗寒的说明", "§7Grants §b+5❄ Cold Resistance§7.", Surface.ITEM, "§7提供 §b+5❄ 抗寒§7。");
		checkEnchantments("附魔列表逐段翻译", "§9Depth Strider III, Feather Falling V, Growth V",
			"§9深海探索者 III, 摔落缓冲 V, Growth V");
		checkEnchantments("混合列表只翻原版附魔", "§9Power V, Punch II, Snipe III",
			"§9力量 V, 冲击 II, Snipe III");
		checkEnchantments("整列专属附魔原样保留", "§9Critical V, Experience III, First Strike IV", null);
		checkEnchantments("未知附魔仍保留英文", "§9Power V, Unverified Enchant III", "§9力量 V, Unverified Enchant III");
		checkEnchantments("整列未知时仍原样不动", "§9Unknown Enchant A V, Unknown Enchant B III", null);
		// The structural gate. Prose has commas too, and half a sentence looked up on its own is how a
		// line gets scrambled rather than merely left English.
		checkEnchantments("带逗号的散文不按逗号切开", "§7Forge helpful accessories, armor", null);
		checkEnchantments("句子里的逗号不算列表", "§7Deals up to 30% of your damage, dealt back", null);
		// Blast Protection and Projectile Protection have a word-for-word identical first line and
		// differ only on the second. Folding the whole sentence into the first would make one of them
		// read "抵抗爆炸" on an item that protects against arrows — two records, one template, only one
		// of them ever drawn. So the first line stops at 抵抗 and the hazard is the second line's job.
		check("防御说明的共用首行只翻到抵抗", "§7Grants §a+210 ❈ Defense §7against", Surface.ITEM,
			"§7提供 §a+210 ❈ 防御力§7,用于抵抗");
		check("爆炸保护的尾行", "§7explosions.", Surface.ITEM, "§7爆炸。");
		check("弹射物保护的尾行", "§7projectiles.", Surface.ITEM, "§7弹射物。");
		check("单行的保护说明", "§7Grants §a+20 ❈ Defense§7.", Surface.ITEM, "§7提供 §a+20 ❈ 防御力§7。");
		// Number on the second line, so the sentence cannot be merged into the first without losing it.
		check("抢夺说明的前半", "§7Increases the chance of a Monster", Surface.ITEM, "§7怪物掉落物品的概率");
		check("抢夺说明的后半带百分比", "§7dropping an item by §a45%§7.", Surface.ITEM,
			"§7提高 §a45%§7。");
		// The category records used to write the space between value and noun by hand, which is right
		// only while the value stays English. Adding a term for one of them — Fishing, for the minion
		// menu — then produced 「钓鱼 宠物」, a space between two Chinese words. The seam rule decides it
		// per line instead, so both spellings come out right and neither has to be maintained.
		check("类别名有译名时不留空格", "§8Fishing Pet", Surface.ITEM, "§8钓鱼宠物");
		check("技能类别名都有译名", "§8Combat Pet", Surface.ITEM, "§8战斗宠物");
		// A value that stays English on purpose rather than for want of a term: gemstone names are
		// kept in English by policy (GLOSSARY.md), so this is the spelling of the seam rule that
		// cannot be invalidated by somebody filling in one more term.
		check("类别名仍是英文时补空格", "§9Amber Crystal Hunter", Surface.ITEM, "§9Amber 水晶猎人");
		// The seam spans colour runs, and the space it inserts lands at the start of the following run
		// rather than the end of the previous one. Same pixels either way — a space has no colour.
		check("跨颜色段的接缝也补空格", "§7View your §aFarming Collections§7!", Surface.ITEM,
			"§7查看你的§a农业收藏品§7!");
		// Item lore reported as untranslated in the same session.
		checkTooltipName("吉兆前缀的钛钻头", "§dAuspicious §6Titanium Drill DR-X655",
			"§d吉兆 §6钛钻头 DR-X655");
		checkTooltipName("吉兆钻头保留中文译名", "§dAuspicious §6Titanium Drill DR-X655",
			"§d吉兆 §6钛钻头 DR-X655");
		check("钻头配件名", "§aBlue Cheese Goblin Omelette Part", Surface.ITEM,
			"§a蓝纹奶酪哥布林煎蛋卷配件");
		check("动态挖掘速度加成", "§7Grants §6+300%  Mining Speed §7for", Surface.ITEM,
			"§6 挖掘速度 +300%§7，持续");
		check("纯净属性行", "§7Pristine: §5+3", Surface.ITEM, "§7纯净: §5+3");
		check("抗热属性行", "§7Heat Resistance: §c+10", Surface.ITEM, "§7抗热: §c+10");
		check("按最大法力值计的消耗", "§8Mana Cost: §b50% of max", Surface.ITEM,
			"§8法力消耗: §b最大法力值的 50%");
		// The whole sentence, on the head line: Hypixel wraps "Apply Drill Parts to this Drill by
		// talking to a Drill Mechanic!" across two lore lines, and the tail is a continuation the
		// tooltip removes. Both halves once carried their own translation, so the tooltip said the
		// same thing twice — see the continuation pair check below.
		check("配件安装提示整句", "§7Apply Drill Parts to this Drill by", Surface.ITEM,
			"§7找「钻头技师」为这个钻头安装配件!");
		check("凿子挖掘次数", "§7Charges: §e3", Surface.ITEM, "§7挖掘次数: §e3");
		check("宝藏加成是动态值", "§7Bonus Treasure: §a+300%", Surface.ITEM, "§7宝藏加成: §a+300%");
		check("鬼火加成不重复说额外获得", "§6• §7Grants §6+100 Mining Speed§7.", Surface.ITEM,
			"§6•  挖掘速度 +100§7。");
		check("提灯加成同一写法", "§5• §7Grants §6+100 Mining Speed§7.", Surface.ITEM,
			"§5• §6 挖掘速度 +100§7。");
		check("右键使用不是食用", "§eRight-click to consume!", Surface.ITEM, "§e右键点击使用!");
		check("活动预告不说被动活动", "§eThis is a passive event! §bIt's happening everywhere in the §bDwarven Mines!",
			Surface.CHAT, "§b这个活动在整个矮人矿山都会生效!");
		check("秘银老饕折行版本的数量与量词同色",
			"§bVeins§f. Bring §c200§a Tasty Mithril§f to him at the §bDwarven Village§f!", Surface.CHAT,
			"§b矿脉§f的§a美味秘银§f，带 §c200 份§f到§b矮人村庄§f交给他!");
		check("秘银老饕完整地名版本的数量与量词同色",
			"§fBring §c200 §aTasty Mithril §fto him at the §bDwarven Village§f!", Surface.CHAT,
			"§f带 §c200 份§a美味秘银§f到§b矮人村庄§f交给他!");
		check("连杀硬币提示的语序与颜色",
			"§a§l+10 Kill Combo §8+§610 §7coins per kill", Surface.CHAT,
			"§a§l+10 连杀§7 每次击杀§8 +§610 §7硬币");
		checkLayout(files, "Mining/ChatMessage/Mining_Events.json", "mining_raffle_intro_1", "center_chat_banner");
		checkLayout(files, "Mining/ChatMessage/Mining_Events.json", "mining_raffle_intro_2", "center_chat_banner");
		checkLayout(files, "Mining/ChatMessage/Mining_Events.json", "mining_raffle_intro_3", "center_chat_banner");
		check("BossBar 带时长的活动", "PASSIVE EVENT 2X POWDER RUNNING FOR 5m", Surface.BOSS_BAR,
			"活动「双倍粉末」进行中,剩余 5m");
		check("集市创建购买订单", "§aCreate Buy Order", Surface.ITEM, "§a创建购买订单");
		check("集市领取出售报价的成交总额", " §7worth §614.5k coins §7by §b[MVP§9+§b] inkkni",
			Surface.ITEM, "§7 共 §614.5k 硬币,§7由 §b[MVP§9+§b] inkkni 操作");
		check("集市确认购买订单标题", "Confirm Buy Order", Surface.GUI_TITLE, "确认购买订单");
		// The ampersand is a word inside a name, and a category whose own name has one used to fall
		// through the template and leave the whole title in English. Both halves are checked: the name
		// is accepted between two words, and still refused at either end, where it is not a name.
		check("分类名里的 & 不挡匹配", "Bazaar ➜ Woods & Fishes", Surface.GUI_TITLE, "集市 ➜ 木材与鱼类");
		checkNoMatch("& 结尾的残句不算分类名", "Bazaar ➜ Woods &", Surface.GUI_TITLE);
		check("设置页标题按类别名走词表", "Personal Settings", Surface.GUI_TITLE, "个人设置");
		check("查不到的类别名保持英文并补接缝空格", "API Settings", Surface.GUI_TITLE, "API 设置");
		// Same meal, two English names, two Chinese ones — see gui_title_chocolate_dinner_egg.
		check("Dinner 蛋和 Supper 蛋不同名", "Chocolate Supper Egg", Surface.GUI_TITLE, "巧克力晚膳蛋");
		// A setting row is a state mark and a name. The mark must not be swallowed into a capture:
		// "%1$s Collections" out of the collections menu used to match this and render "✔ API:收藏品",
		// because the whole line is offered before the mark is stepped over and ✔ passed for the start
		// of a name. Both marks are checked, since each is a different colour on a different row state.
		// The garden broadcasts carry a rank alongside the name, which player_name refuses, so the
		// placeholder is raw. Both forms are checked: with a rank and without one.
		check("花园广播带称号", "§b[MVP§9+§b] inkkni §cenabled Garden Plot Holograms!", Surface.CHAT,
			"§b[MVP§9+§b] inkkni §c开启了花园的地皮悬浮字!");
		check("花园广播不带称号", "§7Steve123 §cdisabled Garden Plot Holograms!", Surface.CHAT,
			"§7Steve123 §c关闭了花园的地皮悬浮字!");
		check("花园来访广播的取值走词表", "§b[MVP§9+§b] inkkni §aenabled Garden Visits: §2Guild§a!",
			Surface.CHAT, "§b[MVP§9+§b] inkkni §a开启了花园的「来访: §2公会§a」!");
		// A setting's confirmation line: four records carry the state, the term table carries the name.
		// Both numbers are checked because the server picks the verb from the name's own plurality and
		// Chinese does not mark it, so the pair has to come out identical.
		check("开关确认行(单数)", "§cAdvanced Supercraft is now enabled!", Surface.CHAT, "§c高级超级合成已开启!");
		check("开关确认行(复数同译)", "§cRare Drop Sounds are now enabled!", Surface.CHAT, "§c稀有掉落音效已开启!");
		check("开关确认行(关掉)", "§cFishing Timer is now disabled!", Surface.CHAT, "§c钓鱼计时已关闭!");
		// This name is not a name-shaped value — "breaking" and "ungrown" are lowercase words in the
		// middle of it — which is why the placeholder is typed raw rather than category_name.
		check("开关名中间夹小写词也能捕到", "§cConfirm breaking ungrown Mutations are now enabled!",
			Surface.CHAT, "§c打断未成熟变异作物前先确认已开启!");
		// The colours differ between the two menus and each keeps its own: the main menu draws the name
		// grey behind the mark, the sub-menu draws it green-and-yellow, and the record's segments do not
		// repaint a row the server sent differently.
		check("勾号不算类别名的一部分", "§a✔ §7API: Collections", Surface.ITEM, "§a✔ §7API: 收藏品");
		check("叉号同理", "§c✖ §7API: Collections", Surface.ITEM, "§c✖ §7API: 收藏品");
		check("子菜单里同一行没有记号", "§aAPI: §eCollections", Surface.ITEM, "§aAPI: §e收藏品");
		check("化石物品名", "§6Tusk Fossil", Surface.ITEM, "§6象牙化石");
		check("化石物品名(另一种)", "§6Clubbed Fossil", Surface.ITEM, "§6棒状化石");
		checkTooltipName("化石名不追加原文", "§6Tusk Fossil", "§6象牙化石");
		report("Lore 行上的化石名不追加原文",
			"§6象牙化石".equals(legacy(
				Translator.translate(Component.literal("§6Tusk Fossil"), Surface.ITEM).padded())),
			"实际 [" + legacy(Translator.translate(Component.literal("§6Tusk Fossil"), Surface.ITEM).padded()) + "]");
		report("聊天里高亮的钻石精华仍翻译",
			legacy(Translator.translate(Component.literal(
				"§fThe name's §bGemma§f, and I run the §bDiamond Essence Shop§f, where you can trade in §bDiamond Essence§f for useful perks and upgrades!"),
				Surface.CHAT).padded()).contains("钻石精华"),
			"实际 [" + legacy(Translator.translate(Component.literal(
				"§fThe name's §bGemma§f, and I run the §bDiamond Essence Shop§f, where you can trade in §bDiamond Essence§f for useful perks and upgrades!"),
				Surface.CHAT).padded()) + "]");
		checkRow("Tab 序号标签可由物品记录兜底", "§r1) Hot Chocolate: §aReady!",
			"1) 热巧克力: §a就绪!");
		SkyZHConfig settings = SkyZHConfig.get();
		boolean wasEnabled = settings.enabled;

		try {
			settings.enabled = false;
			checkRow("关闭翻译时 Tab 物品记录兜底保持原文", "§r1) Hot Chocolate: §aReady!",
				"1) Hot Chocolate: §aReady!");
		} finally {
			settings.enabled = wasEnabled;
		}

		HoldOriginal.setActive(true);
		checkRow("按住 X 时 Tab 物品记录兜底保持原文", "§r1) Hot Chocolate: §aReady!",
			"1) Hot Chocolate: §aReady!");
		report("按住 X 时化石名回到英文",
			"§6Tusk Fossil".equals(legacy(Translator.translate(Component.literal("§6Tusk Fossil"), Surface.ITEM).padded())),
			"实际 [" + legacy(Translator.translate(Component.literal("§6Tusk Fossil"), Surface.ITEM).padded()) + "]");
		HoldOriginal.setActive(false);
		checkRow("松开 X 后 Tab 物品记录兜底恢复中文", "§r1) Hot Chocolate: §aReady!",
			"1) 热巧克力: §a就绪!");
		report("松开 X 后化石名恢复中文",
			"§6象牙化石".equals(legacy(Translator.translate(Component.literal("§6Tusk Fossil"), Surface.ITEM).padded())),
			"实际 [" + legacy(Translator.translate(Component.literal("§6Tusk Fossil"), Surface.ITEM).padded()) + "]");
		// The date reads as Chinese does: the year first, then the month number and the day.
		check("空岛菜单日期语序", "§7Date: §a10th Autumn 510", Surface.ITEM,
			"§7日期: 第 §a510 年 8 月 10 日");

		// ---- the 2026-08-31 session: an item's stat line once it has a reforge on it ----
		// The bonus brackets are the normal case, not the exception — an item with nothing on it is a
		// freshly crafted one. These placeholders were typed `number`, which stops at the first value,
		// so every real item's stat lines missed their record. The brackets keep the colours the
		// server sent them in because a placeholder's value is copied across verbatim.
		check("属性行带一个加成括号", "§7Damage: §c+285 §9(+165)", Surface.ITEM, "§7伤害: §c+285 §9(+165)");
		check("属性行带四个加成括号", "§7Strength: §c+261 §e(+30) §9(+199) §d(+32) §8(+1,119.69)",
			Surface.ITEM, "§7力量: §c+261 §e(+30) §9(+199) §d(+32) §8(+1,119.69)");
		check("属性行没有加成括号时照旧", "§7Intelligence: §b+110", Surface.ITEM, "§7法力: §b+110");

		// ---- the 2026-08-31 session: one template per upgrade *line*, not per upgrade *name* ----
		// Sixteen account/profile upgrades share four line shapes. Spelling a name into each shape is
		// what left the menu Chinese for whichever upgrade the capturing player happened to be running.
		check("升级状态行的升级名走词表", "§7Profile: §aGuests Limit I §7(§e47 Hours§7)", Surface.ITEM,
			"§7存档: §a访客上限 I §7(§e47 小时§7)");
		check("同一行换一个升级名照样翻", "§7Account: §dHeart of the Mountain I §7(§e5 Days§7)",
			Surface.ITEM, "§7账号: §d山峦之心 I §7(§e5 天§7)");
		check("账号升级不可与合作成员叠加", "§7Does NOT impact co-op partners.", Surface.ITEM,
			"§7不可与合作成员叠加。");
		check("升级历史的时间走 time 占位符", "§82m ago §binkkni §eclaimed §aMinion Slots V", Surface.ITEM,
			"§82 分钟前 §binkkni §e领取了§a小人槽位 V");
		check("刚发生的升级历史写 now", "§8now §binkkni §estarted §aGuests Limit I", Surface.ITEM,
			"§8刚刚 §binkkni §e开始升级§a访客上限 I");
		check("Tab 页脚的升级行", "§eGuests Limit I §f47 Hours", Surface.TABLIST, "§e访客上限 I §f47 小时");
		check("开始升级的聊天广播", "§eYou started the §aGuests Limit I §eupgrade!", Surface.CHAT,
			"§e你开始了§a访客上限 I§e 升级!");
		// Written singular, the template only ever matched the tier that happened to give one slot.
		check("每级槽位数是复数写法", "§7Each tier: §a+2 slots", Surface.ITEM, "§7每级: §a+2 个槽位");
		check("同一条也管单数", "§7Each tier: §a+1 slot", Surface.ITEM, "§7每级: §a+1 个槽位");

		// ---- the 2026-08-31 session: the month in the Bingo menus ----
		// Two paths, one译名: the title's month is a placeholder value out of Terms.json, the item
		// subtitle is a whole line out of _shared/Months.json. Both have to say 2026 年 9 月.
		check("宾果菜单标题的月份", "Bingo - September 2026", Surface.GUI_TITLE, "宾果 - 2026 年 9 月");
		check("宾果格子副标题的月份", "§8September 2026", Surface.ITEM, "§82026 年 9 月");
		check("奖杯鱼名称与品质相邻时不串位",
			"§6 §6§lTROPHY FISH! §fYou caught a §9Volcanic Stonefish §7§lSILVER§f!", Surface.CHAT,
			"§6 §6§l奖杯鱼! §f你钓到了 §9火山石鱼 §7§l银品质§f!");
		check("奖杯鱼 an 冠词变体",
			"§6 §6§lTROPHY FISH! §fYou caught an §fObfuscated-1 §7§lSILVER§f!", Surface.CHAT,
			"§6 §6§l奖杯鱼! §f你钓到了 Obfuscated-1 §7§l银品质§f!");
		checkNoMatch("未知奖杯鱼品质不抢翻译",
			"§6 §6§lTROPHY FISH! §fYou caught a §9Volcanic Stonefish §7§lMYTHIC§f!", Surface.CHAT);
		checkNoMatch("缺失奖杯鱼品质不抢翻译",
			"§6 §6§lTROPHY FISH! §fYou caught a §9Volcanic Stonefish §f!", Surface.CHAT);
		check("矿井开采等级提示保留入口引导与颜色",
			"§cYou need a tool with a §aBreaking Power §cof §69§c to mine Peridot Gemstone Block! Speak to §dFragilis §cby the entrance to the Crystal Hollows to learn more!", Surface.CHAT,
			"§c你需要一把§a开采等级§c达到 §69§c 级的工具才能开采 Peridot 宝石方块! 前往 §dFragilis§c 所在的水晶残核入口了解详情!");
		check("博物馆取回提示保留地点色",
			"§aYou retrieved your §9Heroic Bonzo's Staff §afrom the §3Museum§a!", Surface.CHAT,
			"§a你从§3博物馆§a取回了§9英勇 Bonzo 的法杖§a!");
		check("竖琴提示保留音符与分段文案",
			"§d[Harp] §eTalk to Melody §d♫ §eto select a song!", Surface.CHAT,
			"§d[竖琴] §e与 Melody 交谈 §d♫ §e以选择曲目!");


		checkLogTranslations();
		checkCaptureRound();
		checkEnchantmentGuide(files, root);
		checkRefExclude(files);
		checkPostBuildCapture(root);
		checkCaptureFixes();
		checkOriginalTipsAndScreenshots();
		checkOriginalTooltipPresentation();
		checkSeptemberBoundaries();

		System.out.println();
		System.out.println("通过 " + passed + " / 失败 " + failed);
		System.exit(failed == 0 ? 0 : 1);
	}

	/**
	 * Every continuation line has a translated line above it to belong to.
	 *
	 * <p>{@code continuation: true} means "this line is the tail of the sentence above, delete it and
	 * re-wrap the Chinese". The line above therefore has to be the head of that sentence and has to be
	 * translated. When the middle line of a three-line sentence is left unmarked, the head's Chinese is
	 * drawn, the middle stays in English, and the tail vanishes — half a Chinese sentence with half an
	 * English one wedged into it, which is the worst thing this project can put on screen and which
	 * nothing else here notices: every record involved is well-formed on its own.
	 *
	 * <p>Found exactly that in {@code Suspicious_Scrap.json} and a four-line variant of it in
	 * {@code Beacon_I.json}, where the sentence had been translated as four unrelated fragments spread
	 * across four lore lines.
	 */
	/**
	 * Every {@code continuation} record is on the one surface that can act on it.
	 *
	 * <p>The marker means "this line is the tail of the line above, delete it once the head has been
	 * translated", and only {@link io.github.bingkkni.skyzh.text.TooltipTranslator} can do that: a
	 * lore array arrives as a list and the mod can drop a member of it. Chat messages and sidebar rows
	 * arrive one at a time, so there is nothing to delete the tail from and nothing that knows the
	 * head was translated — the head comes out Chinese and the tail stays English, on screen, forever.
	 *
	 * <p>Found exactly that on the raffle hint in {@code Mining_Sidebar.json}, three sidebar rows that
	 * had been marked up as if they were lore. The fix there was to break the Chinese across the same
	 * three rows, which is what any surface other than lore has to do.
	 */
	private static void checkContinuationOnlyInLore(Map<String, JsonObject> files) {
		List<String> misplaced = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			Surface surface = surfaceOf(relative);

			for (JsonObject record : recordsOf(files.get(relative))) {
				JsonObject source = resolveRef(record, files);

				if (source.has("continuation") && source.get("continuation").getAsBoolean()
					&& surface != Surface.ITEM) {
					misplaced.add(relative + "#" + text(record, "id") + "(" + surface + ")");
				}
			}
		}

		report("continuation 只用在物品 Lore 上", misplaced.isEmpty(),
			"这些面上尾行不会被删掉，会留下半句英文: " + String.join(", ", misplaced));
	}

	private static void checkChatJoins(Map<String, JsonObject> files) {
		List<String> broken = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			Surface surface = surfaceOf(relative);

			for (List<JsonObject> group : groupsOf(files.get(relative))) {
				for (int i = 0; i < group.size(); i++) {
					JsonObject record = group.get(i);
					JsonObject head = resolveRef(record, files);
					String expected = text(head, "chat_join_next");

					if (expected.isEmpty()) {
						continue;
					}

					String address = relative + '#' + id(record);

					if (surface != Surface.CHAT) {
						broken.add(address + " —— chat_join_next 只能用于聊天消息块");
						continue;
					}

					if (truthy(head, "continuation")) {
						broken.add(address + " —— 不能同时使用 continuation 和 chat_join_next");
						continue;
					}

					if (i + 1 >= group.size()) {
						broken.add(address + " —— 指向 " + expected + "，但后面没有紧邻记录");
						continue;
					}

					JsonObject tailRecord = group.get(i + 1);
					JsonObject tail = resolveRef(tailRecord, files);

					if (!expected.equals(id(tailRecord))) {
						broken.add(address + " —— 指向 " + expected + "，紧邻记录实际是 " + id(tailRecord));
						continue;
					}

					String headEnglish = text(head, "text").strip();
					String tailEnglish = text(tail, "text").strip();

					if (!hasTranslation(head) || !hasTranslation(tail) || truthy(tail, "continuation")) {
						broken.add(address + " —— 首尾行必须都已有独立译文，且尾行不能是 continuation");
					} else if (headEnglish.isEmpty() || tailEnglish.isEmpty()
						|| "。！？!?.:：,，、;；".indexOf(headEnglish.charAt(headEnglish.length() - 1)) >= 0
						|| !Character.isLowerCase(tailEnglish.codePointAt(0))) {
						broken.add(address + " —— 原文必须是未句终止的首行接小写尾行");
					}
				}
			}
		}

		report("chat_join_next 只合并同一聊天块内完整的相邻句子", broken.isEmpty(),
			String.join("\n      ", broken));
	}

	private static void checkNoBrokenContinuation(Map<String, JsonObject> files) {
		List<String> broken = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			for (List<JsonObject> group : groupsOf(files.get(relative))) {
				for (int i = 0; i < group.size(); i++) {
					JsonObject record = resolveRef(group.get(i), files);

					if (!record.has("continuation") || !record.get("continuation").getAsBoolean()) {
						continue;
					}

					if (i == 0) {
						broken.add(relative + '#' + id(group.get(i)) + " —— 文件里第一条就是 continuation，没有可归属的首行");
						continue;
					}

					JsonObject above = resolveRef(group.get(i - 1), files);
					boolean aboveIsHead = above.has("continuation") && above.get("continuation").getAsBoolean();

					if (!aboveIsHead && !hasTranslation(above)) {
						broken.add(relative + '#' + id(group.get(i)) + " —— 上一行 " + id(group.get(i - 1))
							+ " 既没译文也没标 continuation，中间这行会留成英文");
					}
				}
			}
		}

		report("没有断头的跨行整句（continuation 上面一定有译好的首行）", broken.isEmpty(),
			String.join("\n      ", broken));
	}

	/**
	 * The other way a wrapped sentence goes wrong: the head was rewritten into a whole sentence and
	 * the tail kept the translation it had when it was half of one, so the tooltip says the same thing
	 * twice.
	 *
	 * <p>{@link #checkNoBrokenContinuation} catches a tail whose head is still English. This catches
	 * the head that no longer needs a tail at all. On screen it reads
	 *
	 * <pre>
	 *   找「钻头技师」为这个钻头安装配件!
	 *   「钻头技师」聊聊吧!
	 * </pre>
	 *
	 * <p>and has now happened twice by hand — the drill parts hint and the carnival ticket — because
	 * the two records are edited at different times and nothing about the head says a tail exists.
	 * The evidence is the English: a head that does not end on sentence punctuation followed by a tail
	 * that begins on a lowercase word is one sentence Hypixel wrapped, so if the head's Chinese has
	 * already closed the sentence, the tail belongs to it and must be a {@code continuation}.
	 */
	private static void checkNoDuplicatedSentence(Map<String, JsonObject> files) {
		List<String> duplicated = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			if (surfaceOf(relative) != Surface.ITEM) {
				continue;
			}

			for (List<JsonObject> group : groupsOf(files.get(relative))) {
				for (int i = 0; i + 1 < group.size(); i++) {
					JsonObject head = resolveRef(group.get(i), files);
					JsonObject tail = resolveRef(group.get(i + 1), files);

					if (falsey(tail, "translate")
						|| (tail.has("continuation") && tail.get("continuation").getAsBoolean())) {
						continue;
					}

					String headEnglish = text(head, "text").strip();
					String tailEnglish = text(tail, "text").strip();

					if (headEnglish.isEmpty() || tailEnglish.isEmpty()) {
						continue;
					}

					// An English head that closed its sentence has no tail; a tail begins mid-sentence,
					// which in English means a lowercase word.
					if ("。！？!?.:：,，、;；".indexOf(headEnglish.charAt(headEnglish.length() - 1)) >= 0
						|| !Character.isLowerCase(tailEnglish.charAt(0))) {
						continue;
					}

					String headChinese = drawnChinese(head).strip();
					String tailChinese = drawnChinese(tail).strip();

					if (headChinese.isEmpty() || tailChinese.isEmpty()) {
						continue;
					}

					// The head claims to be a finished sentence, and the tail still draws something.
					if ("。！？!?.".indexOf(headChinese.charAt(headChinese.length() - 1)) >= 0) {
						duplicated.add(relative + '#' + id(group.get(i)) + " [" + headChinese + "] 之后，"
							+ id(group.get(i + 1)) + " 又画了 [" + tailChinese + "]，同一句说了两遍"
							+ "（尾行应标 continuation 并留空 zh）");
					}
				}
			}
		}

		report("跨行整句不重复画第二遍", duplicated.isEmpty(), String.join("\n      ", duplicated));
	}

	private static List<JsonObject> orderFragments(JsonObject record) {
		if (record.has("segments") && record.get("segments").isJsonArray()) {
			List<JsonObject> fragments = new ArrayList<>();

			for (JsonElement element : record.getAsJsonArray("segments")) {
				fragments.add(element.getAsJsonObject());
			}

			return fragments;
		}

		return List.of(record);
	}

	/** What a record actually draws in Chinese: its own {@code zh}, or its segments joined. */
	private static String drawnChinese(JsonObject record) {
		if (record.has("segments") && record.get("segments").isJsonArray()) {
			StringBuilder joined = new StringBuilder();

			for (JsonElement element : record.getAsJsonArray("segments")) {
				JsonObject segment = element.getAsJsonObject();

				// "omit": true means this run has no Chinese of its own because its words moved into
				// a neighbouring one, so it draws nothing.
				if (!(segment.has("omit") && segment.get("omit").getAsBoolean())) {
					joined.append(text(segment, "zh"));
				}
			}

			return joined.toString();
		}

		return text(record, "zh");
	}

	private static String id(JsonObject record) {
		return record.has("id") ? record.get("id").getAsString() : "(无 id)";
	}

	/** Whether this record puts any Chinese on screen of its own. */
	private static boolean hasTranslation(JsonObject record) {
		if (!text(record, "zh").isEmpty()) {
			return true;
		}

		if (record.has("segments") && record.get("segments").isJsonArray()) {
			for (JsonElement element : record.getAsJsonArray("segments")) {
				if (element.isJsonObject() && !text(element.getAsJsonObject(), "zh").isEmpty()) {
					return true;
				}
			}
		}

		// A blank spacer line and a deliberately-untranslated proper noun both sit between the lines
		// of a lore block quite legitimately, and neither is a broken sentence.
		return text(record, "text").isBlank() || falsey(record, "translate");
	}

	/**
	 * Feeds every finished record its own text back and insists the index returns that record.
	 *
	 * <p>The failure this catches does not look like a failure in the data file: the record is there,
	 * its {@code zh} is filled in, and nothing logs a complaint — but on screen the line stays English
	 * or comes out as somebody else's translation, because a second record on the same surface also
	 * matches it and won. One record with a template of {@code "%s: %s"} is enough to swallow every
	 * "Label: value" line in the sidebar. Nothing else in this harness would notice.
	 */
	private static void checkNoRecordIsShadowed(TranslationIndex index, Map<String, JsonObject> files) {
		Map<Surface, Map<String, Set<String>>> expected = new HashMap<>();
		List<String[]> samples = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			Surface surface = surfaceOf(relative);

			if (surface == null) {
				continue;
			}

			for (JsonObject record : recordsOf(files.get(relative))) {
				JsonObject source = resolveRef(record, files);

				if (!source.has("id") || falsey(source, "translate") || !hasChinese(source)) {
					continue;
				}

				String id = record.get("id").getAsString();
				String template = templateOf(source);

				expected.computeIfAbsent(surface, key -> new HashMap<>())
					.computeIfAbsent(template, key -> new HashSet<>())
					.add(id);
				samples.add(new String[] { surface.name(), template, id, relative,
					fillPlaceholders(template, source) });
			}
		}

		List<String> shadowed = new ArrayList<>();

		for (String[] sample : samples) {
			Surface surface = Surface.valueOf(sample[0]);
			TranslationEntry found = index.lookup(surface, sample[4]);
			Set<String> acceptable = expected.get(surface).get(sample[1]);

			if (found == null) {
				shadowed.add(sample[3] + "#" + sample[2] + " 没有任何记录应答");
			} else if (!acceptable.contains(found.id()) && !spellsOutTheSample(found, sample[4])) {
				shadowed.add(sample[3] + "#" + sample[2] + " 被 " + found.sourceFile() + "#" + found.id() + " 顶掉");
			}
		}

		report("语料自查:每条已翻译记录都能应答自己(" + samples.size() + " 条)", shadowed.isEmpty(),
			String.join("; ", shadowed.subList(0, Math.min(shadowed.size(), 8))));
	}

	/**
	 * Whether the record that won spells the sample out letter for letter, with no placeholder of its
	 * own — the specific record beating the general one, which is the corpus doing what it meant to.
	 *
	 * <p>This became worth saying once {@link #sampleValue} started feeding a record's real
	 * {@code example} instead of {@code 1}. {@code "Fuel Tank: %s"} has {@code example: "Not Installed"}
	 * and is filled in as {@code "Fuel Tank: Not Installed"} — which
	 * {@code Divan's_Drill.json#divan_s_drill_fuel_tank_not_installed} writes out as literal text,
	 * deliberately: an uninstalled part is translated, an installed part's name is a proper noun, and
	 * the gloss on the shared record says so ("两种情况分开处理"). The exact record has to win there, and
	 * the general one is not shadowed by it — every other value still reaches the general record.
	 *
	 * <p>The template is checked for a placeholder rather than just compared for equality, so this
	 * cannot excuse a genuine rival: two templates that both hold a {@code %s} and fit each other's
	 * text are the case {@link #checkNoRivalRecords} exists for and are still reported here.
	 */
	private static boolean spellsOutTheSample(TranslationEntry found, String sample) {
		return found.template().indexOf('%') < 0 && found.template().equals(sample);
	}

	/**
	 * Every placeholder the engine cannot bound by its {@code type} has an {@code example} to be
	 * bounded by instead.
	 *
	 * <p>A {@code type} of {@code raw} — or no {@code placeholders} entry at all — compiles to
	 * {@link Capture#PHRASE}, which accepts any value that is not a whole sentence. That is loose
	 * enough for a record to answer for a line it knows nothing about: {@code "Gemstones: %s"}, written
	 * about the sockets on a drill, matched the Glacite Tunnels pity row {@code "Gemstone: 8-10"} and
	 * drew it as 宝石槽, while the fully-Chinese result told the capture there was nothing to report.
	 * {@link io.github.bingkkni.skyzh.text.ValueShape} closes that by holding the value to the kind of
	 * thing the record's own {@code example} is.
	 *
	 * <p>Which only works while the examples are there. They are, today — every one of the corpus's
	 * {@code raw} placeholders carries one — and a record added tomorrow without one would compile to
	 * the old unbounded {@code PHRASE} and reopen the hole for exactly one line, silently, in the one
	 * failure mode the capture cannot see. So the precondition is a build failure rather than a habit.
	 */
	private static void checkPhrasePlaceholdersHaveExamples(Map<String, JsonObject> files) {
		List<String> unbounded = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			if (surfaceOf(relative) == null) {
				continue;
			}

			for (JsonObject record : recordsOf(files.get(relative))) {
				if (record.has("ref") || !record.has("placeholders")
					|| !record.get("placeholders").isJsonArray()) {
					continue;
				}

				// Only records that become an entry. A `translate: false` proper noun and a template
				// that is nothing but its placeholder are both discarded by TranslationEntry#compile,
				// so neither can match anything and neither has a value to be bounded — demanding an
				// example there would be asking a translator to document a line the engine never reads.
				if (falsey(record, "translate") || !hasChinese(record)) {
					continue;
				}

				JsonArray declared = record.getAsJsonArray("placeholders");

				for (int i = 0; i < declared.size(); i++) {
					if (!declared.get(i).isJsonObject()) {
						continue;
					}

					JsonObject placeholder = declared.get(i).getAsJsonObject();

					if (Capture.of(text(placeholder, "type")) != Capture.PHRASE) {
						continue;
					}

					if (text(placeholder, "example").isEmpty()) {
						unbounded.add(relative + "#" + id(record) + " 的 "
							+ (text(placeholder, "token").isEmpty() ? "%s" : text(placeholder, "token"))
							+ " 是 raw 类型却没写 example,占位符将不受种类约束");
					}
				}
			}
		}

		report("raw 占位符都有 example 可供约束(" + unbounded.size() + " 处缺失)", unbounded.isEmpty(),
			String.join("\n      ", unbounded));
	}

	/**
	 * No two records on one surface are the same sentence split differently.
	 *
	 * <p>Two records with identical templates both fit the same line, and exactly one of them can win.
	 * Which one is decided by specificity, and when the templates are identical so is the specificity,
	 * so the tie falls to whichever file sorts first — meaning the answer changes if somebody renames a
	 * file. The loser is dead weight nothing will ever draw.
	 *
	 * <p>That is a nuisance when the two agree and a bug when they do not, and they usually do not
	 * agree about <em>colour</em>. {@code "- %s Glacite Powder"} was written twice, once in the
	 * commission board's file as one flat run and once in the Heart of the Mountain's with a
	 * {@code segments} array; the flat one sorted first, so the reimbursement list drew "- 5,000 极冰粉末"
	 * entirely in the dark grey of the bullet while the mithril line beside it came out right. Nothing
	 * else here notices: both records are well-formed, both are translated, and
	 * {@link #checkNoRecordIsShadowed} deliberately accepts either of them answering for the other's
	 * text.
	 *
	 * <p>The fix in the corpus is §5.6's: one copy in {@code _shared/} and a {@code ref} from each
	 * place that needs it. Records that reach the same shape by different routes are fine — what is
	 * compared is the finished split, not where it came from.
	 */
	private static void checkNoRivalRecords(Map<String, JsonObject> files) {
		Map<Surface, Map<String, Map<String, List<String>>>> byTemplate = new LinkedHashMap<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			Surface surface = surfaceOf(relative);

			if (surface == null) {
				continue;
			}

			for (JsonObject record : recordsOf(files.get(relative))) {
				JsonObject source = resolveRef(record, files);

				if (!source.has("id") || falsey(source, "translate") || !hasChinese(source)) {
					continue;
				}

				byTemplate
					.computeIfAbsent(surface, key -> new LinkedHashMap<>())
					.computeIfAbsent(templateOf(source), key -> new LinkedHashMap<>())
					.computeIfAbsent(shapeOf(source), key -> new ArrayList<>())
					.add(relative + "#" + id(record));
			}
		}

		List<String> rivals = new ArrayList<>();

		byTemplate.forEach((surface, templates) -> templates.forEach((template, shapes) -> {
			if (shapes.size() > 1) {
				List<String> names = new ArrayList<>();
				shapes.values().forEach(ids -> names.add(ids.getFirst()));
				rivals.add(surface + " 上的「" + template + "」有 " + shapes.size()
					+ " 种写法互相顶掉: " + String.join(" / ", names));
			}
		}));

		report("同一渲染面上没有两条模板相同、分段却不同的记录", rivals.isEmpty(),
			String.join("\n      ", rivals));
	}

	/** IDs only need to be unique within their source file, where refs address them. */
	private static void checkNoDuplicateIds(Map<String, JsonObject> files) {
		List<String> duplicates = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			Set<String> seen = new HashSet<>();

			for (JsonObject record : recordsOf(files.get(relative))) {
				String id = id(record);

				if (!"(无 id)".equals(id) && !seen.add(id)) {
					duplicates.add(relative + '#' + id);
				}
			}
		}

		report("同一语料文件内没有重复 id", duplicates.isEmpty(), String.join(", ", duplicates));
	}

	/**
	 * How a record splits its sentence up: the English of each segment, its Chinese, and where it is
	 * drawn. Two records with this much in common draw the same pixels whichever of them wins.
	 */
	private static String shapeOf(JsonObject source) {
		// A continuation with nothing of its own to say draws nothing, whatever its segments look
		// like: the sentence was folded into the line above and this line is deleted. Two of those
		// are the same record as far as the screen is concerned, so they are not rivals.
		if (!source.has("segments") && !hasChinese(withoutContinuation(source))) {
			return "continuation";
		}

		if (!source.has("segments") || !source.get("segments").isJsonArray()) {
			return "flat\u0000" + text(source, "zh");
		}

		if (!hasChinese(withoutContinuation(source))) {
			return "continuation";
		}

		StringBuilder shape = new StringBuilder();

		for (JsonElement element : source.getAsJsonArray("segments")) {
			JsonObject segment = element.getAsJsonObject();
			shape.append(text(segment, "text")).append('\u0000')
				.append(truthy(segment, "omit") ? "(omit)" : text(segment, "zh")).append('\u0000')
				.append(segment.has("order") ? segment.get("order").getAsInt() : -1).append('\u0001');
		}

		return shape.toString();
	}

	/**
	 * An event's name says the same thing in the term table as it does in the menu.
	 *
	 * <p>An event's name reaches the screen down two roads that share no code. The Events menu draws
	 * it as an <em>item name</em>, which only a record can answer for; the sidebar and the boss bar
	 * draw it as a <em>value</em> a placeholder caught, which only {@code _shared/Terms.json} can
	 * answer for. So the name is written twice, and two copies of a translation drift — which is
	 * exactly how "Cost" ended up as 价格 in one menu and 花费 in another until somebody noticed on
	 * screen.
	 *
	 * <p>Only the record that <em>is</em> that event's name is compared — the name on its own, or the
	 * name behind the ordinal the menu puts in front of it. Matching the term anywhere inside the
	 * record's English would pair {@code Winter Island} with the table's {@code Island}, and complain
	 * that 寒冬岛 does not contain 岛屿. On the Chinese side containment is right, because the record
	 * usually says more than the term does: {@code "%s Spooky Festival"} is 第 %s 届惊魂节 while the
	 * term is 惊魂节. What must not happen is the record saying 万圣节 while the table says 惊魂节.
	 */
	private static void checkEventNamesAgree(Map<String, JsonObject> files) {
		JsonObject terms = files.get("_shared/Terms.json");
		JsonObject events = files.get("_shared/Event_Names.json");

		if (terms == null || events == null) {
			report("活动名在词表和菜单里说的是同一件事", false, "找不到 _shared/Terms.json 或 _shared/Event_Names.json");
			return;
		}

		Map<String, String> byEnglish = new HashMap<>();

		for (JsonElement element : terms.getAsJsonArray("terms")) {
			JsonObject term = element.getAsJsonObject();
			byEnglish.put(text(term, "en"), text(term, "zh"));
		}

		List<String> disagreeing = new ArrayList<>();

		for (JsonObject record : recordsOf(events)) {
			String english = text(record, "text");
			String chinese = text(record, "zh");

			if (chinese.isEmpty()) {
				// Deliberately untranslated — Starlyn Contest and anything else nobody has pinned down.
				continue;
			}

			// The name with the menu's ordinal prefix taken off, which is the name the table files it under.
			String name = english.startsWith("%s ") ? english.substring(3) : english;
			String term = byEnglish.get(name);

			if (term != null && !term.isEmpty() && !chinese.contains(term)) {
				disagreeing.add(id(record) + " 写的是「" + chinese + "」，词表里 "
					+ name + " 却是「" + term + "」");
			}
		}

		report("活动名在词表和菜单里说的是同一件事", disagreeing.isEmpty(),
			String.join("\n      ", disagreeing));
	}

	/** The same record with its {@code continuation} flag off, so {@link #hasChinese} answers about its text. */
	private static JsonObject withoutContinuation(JsonObject source) {
		JsonObject copy = source.deepCopy();
		copy.remove("continuation");

		return copy;
	}

	/**
	 * A {@code segments} array spells out the same English as the record's own {@code text}.
	 *
	 * <p>The two are written by hand, one under the other, and only the segments are matched against
	 * anything — {@code text} is what the file is indexed and searched by, and what a person reads to
	 * see what the record is for. Letting them drift means searching the corpus for a sentence and
	 * finding a record that no longer covers it, or reading a record and being told the wrong thing
	 * about which line it answers for. A dropped word between two segments does not fail anything else
	 * here: the record still compiles and still matches, just not the line anybody meant.
	 */
	private static void checkSegmentsSpellTheText(Map<String, JsonObject> files) {
		List<String> mismatched = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			for (JsonObject record : recordsOf(files.get(relative))) {
				JsonObject source = resolveRef(record, files);

				if (!source.has("segments") || !source.get("segments").isJsonArray()) {
					continue;
				}

				StringBuilder joined = new StringBuilder();

				for (JsonElement element : source.getAsJsonArray("segments")) {
					joined.append(text(element.getAsJsonObject(), "text"));
				}

				if (!joined.toString().equals(text(source, "text"))) {
					mismatched.add(relative + "#" + id(record) + "\n        segments 拼起来 [" + joined
						+ "]\n        text 写的是   [" + text(source, "text") + "]");
				}
			}
		}

		report("segments 拼起来就是 text 本身", mismatched.isEmpty(), String.join("\n      ", mismatched));
	}

	/**
	 * No record has some of its {@code segments} translated and one left blank.
	 *
	 * <p>An empty {@code zh} means "nobody has translated this yet, leave it in English", which is the
	 * right answer for a whole record and the wrong one for a single colour run inside a translated
	 * one: the line reaches the screen as Chinese with an English fragment stuck to it. The drill
	 * part's lore read 「为已解锁的所有山峦之心天赋各提升 +1 级。Heart of」 for exactly this reason —
	 * the last run held the perk tree's name, its meaning had been folded into an earlier run, and
	 * nothing recorded that.
	 *
	 * <p>{@code omit: true} is how a run says it has no Chinese of its own, so it is accepted here.
	 * Runs holding no letters are accepted too: a number, an icon or a bracket carries itself across
	 * unchanged, and making a translator write {@code "zh": "%s"} for every one of those would bury
	 * the cases that matter.
	 *
	 * <p>This is the check the failure above would have needed. Nothing else catches it — the record
	 * compiles, matches its own line, spells out its own {@code text}, and every other segment has a
	 * translation.
	 */
	private static void checkNoHalfTranslatedSegments(Map<String, JsonObject> files) {
		List<String> half = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			for (JsonObject record : recordsOf(files.get(relative))) {
				JsonObject source = resolveRef(record, files);

				if (!source.has("segments") || !source.get("segments").isJsonArray()
					|| source.has("translate") && !source.get("translate").getAsBoolean()) {
					continue;
				}

				JsonArray segments = source.getAsJsonArray("segments");
				boolean anyTranslated = false;

				for (JsonElement element : segments) {
					if (!text(element.getAsJsonObject(), "zh").isBlank()) {
						anyTranslated = true;
						break;
					}
				}

				if (!anyTranslated) {
					// Wholly untranslated: the line stays English, which is a gap and not a bug.
					continue;
				}

				for (int i = 0; i < segments.size(); i++) {
					JsonObject segment = segments.get(i).getAsJsonObject();
					String english = text(segment, "text");

					if (!text(segment, "zh").isBlank()
						|| segment.has("omit") && segment.get("omit").getAsBoolean()
						|| english.chars().noneMatch(Character::isLetter)) {
						continue;
					}

					half.add(relative + "#" + id(record) + " 的第 " + i + " 段 [" + english
						+ "] 没有译文，别的段却翻了；这一段在屏幕上会是英文。"
						+ "意思挪进别的段里了就标 omit: true，否则补上 zh");
				}
			}
		}

		report("没有半中半英的 segments", half.isEmpty(), String.join("\n      ", half));
	}

	/**
	 * Every {@code segments[].order} is a permutation of the array's own positions.
	 *
	 * <p>{@code order} says where a colour run lands in the finished Chinese, which is how a sentence
	 * whose word order differs from the English keeps each run's colour and placeholder attached to
	 * its own words. Two runs claiming the same position means one of them is never drawn — half a
	 * sentence missing from the screen, and the record reads correctly in the file. The engine falls
	 * back to the English order and says so in the log, which nobody reads while translating.
	 */
	private static void checkSegmentOrderIsAPermutation(Map<String, JsonObject> files) {
		List<String> broken = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			for (List<JsonObject> group : groupsOf(files.get(relative))) {
				for (int i = 0; i < group.size(); i++) {
					JsonObject head = resolveRef(group.get(i), files);

					if (truthy(head, "continuation")) {
						continue;
					}

					List<JsonObject> run = new ArrayList<>();
					run.add(head);

					for (int tail = i + 1; tail < group.size(); tail++) {
						JsonObject next = resolveRef(group.get(tail), files);

						if (!truthy(next, "continuation")) {
							break;
						}

						// Old-style empty tails draw nothing and keep backward compatibility; they do not take
						// part in a cross-line order until they actually carry translated fragments.
						if (hasTranslation(next)) {
							run.add(next);
						}
					}

					List<JsonObject> fragments = new ArrayList<>();

					for (JsonObject record : run) {
						fragments.addAll(orderFragments(record));
					}

					Set<Integer> taken = new HashSet<>();
					boolean ordered = false;

					for (int fragment = 0; fragment < fragments.size(); fragment++) {
						JsonObject source = fragments.get(fragment);

						if (!source.has("order")) {
							continue;
						}

						ordered = true;
						int at = source.get("order").getAsInt();

						if (at < 0 || at >= fragments.size() || !taken.add(at)) {
							broken.add(relative + "#" + id(group.get(i)) + " 组的第 " + fragment
								+ " 段写的 order 是 " + at + "，不在 0.." + (fragments.size() - 1)
								+ " 里或者和别的段撞了");
						}
					}

					if (ordered && taken.size() != fragments.size()) {
						broken.add(relative + "#" + id(group.get(i)) + " 组只给一部分 fragments 写了 order，"
							+ "跨首尾行排序时要写就每一段都写");
					}
				}
			}
		}

		report("segments[].order 是首尾行组上的完整排列", broken.isEmpty(), String.join("\n      ", broken));
	}

	/**
	 * Reading the segments in the order they will be drawn spells the record's own {@code zh}.
	 *
	 * <p>A complete permutation is not the same thing as the right permutation. {@code order} can be a
	 * flawless 0..n-1 and still put the words in an order nobody meant: Bingo_Card.json's
	 * {@code bingo_goal_wear_lapis_armor} drew 青金石套装穿戴的 4 件部件。 while its {@code zh} read
	 * 穿戴青金石套装的 4 件部件。, and {@code bingo_goal_kill_endermen} drew 在 8 10 只末影人秒内击杀
	 * and lost its full stop on the way (2026-08-30). Both passed every check there was, because the
	 * flat {@code zh} — the one a translator reads back to see whether the sentence is right — was
	 * never compared against what the segments actually build.
	 *
	 * <p>Only records that write {@code zh} and {@code order} together are compared. An empty
	 * {@code zh} beside a filled {@code segments} array is the ordinary way to say "the segments are
	 * the translation", and a record whose Chinese follows the English order needs no {@code order} at
	 * all, so neither is a disagreement.
	 */
	private static void checkOrderedSegmentsSpellTheTranslation(Map<String, JsonObject> files) {
		List<String> broken = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			for (List<JsonObject> group : groupsOf(files.get(relative))) {
				for (int i = 0; i < group.size(); i++) {
					JsonObject head = resolveRef(group.get(i), files);

					if (truthy(head, "continuation")) {
						continue;
					}

					String zh = text(head, "zh");

					if (zh.isEmpty()) {
						continue;
					}

					List<JsonObject> run = new ArrayList<>();
					run.add(head);

					for (int tail = i + 1; tail < group.size(); tail++) {
						JsonObject next = resolveRef(group.get(tail), files);

						if (!truthy(next, "continuation")) {
							break;
						}

						if (hasTranslation(next)) {
							run.add(next);
						}
					}

					List<JsonObject> segments = new ArrayList<>();

					for (JsonObject record : run) {
						segments.addAll(orderFragments(record));
					}

					if (segments.isEmpty() || !segments.stream().allMatch(s -> s.has("order"))) {
						continue;
					}

					segments.sort((left, right) -> Integer.compare(
						left.get("order").getAsInt(), right.get("order").getAsInt()
					));

					StringBuilder drawn = new StringBuilder();

					for (JsonObject segment : segments) {
						if (truthy(segment, "omit")) {
							continue;
						}

						drawn.append(text(segment, "zh"));
					}

					if (!drawn.toString().equals(zh)) {
						broken.add(relative + '#' + id(group.get(i)) + " 组按 order 画出来是 [" + drawn
							+ "]，但首行 zh 写的是 [" + zh + ']');
					}
				}
			}
		}

		report("按 order 排好的首尾行组拼出来就是 zh", broken.isEmpty(), String.join("\n      ", broken));
	}

	/** A half-width exclamation mark followed by more text has exactly one separating space. */
	private static void checkBangSpacing(Map<String, JsonObject> files) {
		List<String> broken = new ArrayList<>();

		for (String relative : new TreeSet<>(files.keySet())) {
			for (JsonObject record : recordsOf(files.get(relative))) {
				if (record.has("ref")) {
					continue;
				}

				String rendered;

				if (record.has("segments") && record.get("segments").isJsonArray()) {
					List<JsonObject> segments = new ArrayList<>();

					for (JsonElement element : record.getAsJsonArray("segments")) {
						segments.add(element.getAsJsonObject());
					}

					if (!segments.isEmpty() && segments.stream().allMatch(segment -> segment.has("order"))) {
						segments.sort((left, right) -> Integer.compare(
							left.get("order").getAsInt(), right.get("order").getAsInt()
						));
					}

					StringBuilder joined = new StringBuilder();

					for (JsonObject segment : segments) {
						if (truthy(segment, "omit")) {
							continue;
						}

						String zh = text(segment, "zh");
						joined.append(zh.isEmpty() ? text(segment, "text") : zh);
					}

					rendered = joined.toString();
				} else {
					rendered = text(record, "zh");
				}

				if (hasUnspacedBang(rendered)) {
					broken.add(relative + '#' + id(record) + " -> [" + rendered + ']');
				}
			}
		}

		report("感叹号后的正文都有空格", broken.isEmpty(), String.join("\n      ", broken));
	}

	private static boolean hasUnspacedBang(String text) {
		// Closing quotes/brackets are punctuation, not the start of another sentence.
		String tight = "!,.，。、；;：:）)]】」』”’\"'？?…";

		for (int i = 0; i < text.length(); i++) {
			if (text.charAt(i) != '!') {
				continue;
			}

			int end = i + 1;
			while (end < text.length() && text.charAt(end) == '!') {
				end++;
			}

			if (end == i + 1 && end < text.length()
				&& !Character.isWhitespace(text.charAt(end)) && tight.indexOf(text.charAt(end)) < 0) {
				return true;
			}

			i = end - 1;
		}

		return false;
	}

	/**
	 * A record's own text, with placeholders filled in, as the game would send it — and with icons
	 * folded the way {@link io.github.bingkkni.skyzh.text.Translator} folds them before looking a
	 * line up, since a record collected under one icon spelling is filed under the other.
	 */
	static String fillPlaceholders(String template, JsonObject source) {
		Matcher tokens = Pattern.compile("%(?:(\\d+)\\$)?[sd]").matcher(template);
		StringBuilder filled = new StringBuilder();
		int position = 0;

		while (tokens.find()) {
			int index = tokens.group(1) == null ? ++position : Integer.parseInt(tokens.group(1));

			tokens.appendReplacement(filled, Matcher.quoteReplacement(sampleValue(source, index)));
		}

		tokens.appendTail(filled);

		return Glyphs.canonical(filled.toString().replace("%%", "%"));
	}

	/**
	 * Something the placeholder at this position would actually accept.
	 *
	 * <p>{@code 1} used to stand in for every placeholder, which worked only for as long as every
	 * kind of capture happened to take a digit. A tier is spelled {@code XII} and refuses one, so a
	 * record holding one looked to this check like a record nothing answers for — a failure in the
	 * checker reported as a failure in the corpus, which is the worst way for a check to be wrong.
	 * An ordinal is spelled {@code 27th} and refuses a bare digit for the same reason.
	 *
	 * <p>The record's own {@code example} comes first, for that reason taken one step further: a
	 * {@code raw} placeholder is now bound to the kind of value its example is
	 * ({@link io.github.bingkkni.skyzh.text.ValueShape}), so feeding {@code 1} to a record whose
	 * example is {@code "[❥] [❥]"} would make the record refuse its own text and report a corpus that
	 * is perfectly correct as broken. The example is what the corpus says belongs there, so it is what
	 * this check puts there.
	 */
	private static String sampleValue(JsonObject source, int index) {
		String type = "";
		String example = "";

		if (source.has("placeholders") && source.get("placeholders").isJsonArray()) {
			JsonArray declared = source.getAsJsonArray("placeholders");
			int next = 1;

			// Numbered tokens name their argument, not their position in this array.
			for (JsonElement element : declared) {
				JsonObject placeholder = element.getAsJsonObject();
				Matcher token = Pattern.compile("%(\\d+)\\$").matcher(text(placeholder, "token"));
				int argument = token.find() ? Integer.parseInt(token.group(1)) : next++;

				if (argument == index) {
					type = text(placeholder, "type");
					example = text(placeholder, "example");
					break;
				}
			}
		}

		Capture capture = Capture.of(type);

		// Only for the kind that has no shape of its own. A NUMBER whose example reads "1,234" is
		// still matched by "1", and taking the example there would test the corpus's prose rather
		// than the engine's rule.
		if ((capture == Capture.PHRASE || capture == Capture.CATALOG_ITEM || capture == Capture.LOADOUT_ITEM
			|| capture == Capture.ATTRIBUTE_VALUE || capture == Capture.ITEM_PART || capture == Capture.BAIT_KIND || capture == Capture.SHARD_KIND)
			&& !example.isEmpty() && capture.accepts(example)) {
			return example;
		}

		return switch (capture) {
			case RARITY -> "MYTHIC";
			case MOB_FAMILY -> "Aquatic";
			case STAT_NAME -> "Health";
			case PLAYER, PLAYER_DISPLAY -> "PlayerName";
			case YEAR -> "2026";
			case DAY_OF_MONTH -> "28";
			case TRAINING_KIND -> "Turbo!";
			case RIFT_ABILITY -> "Lazer";
			case RIFT_BOSS_STAGE -> "Bac";
			case EXCLAMATIONS -> "!!!";
			case TROPHY_FISH_NAME, TROPHY_CATCH_NAME -> "Blobfish";
			case EQUIPMENT_SLOT -> "Helmet";
			case HUNGRY_HIKER_FOOD -> "grilled meat";
			case TIER -> "XII";
			case TIER_RANGE -> "III-V";
			case ICON -> "✎";
			case TROPHY_QUALITY, CONTEST_RANK -> "SILVER";
			case GEMSTONE_KIND -> "Jade";
			case COMMISSION_AREA -> "Royal Mines";
			case GEMSTONE_QUALITY -> "Flawless";
			case MULTIPLIER_INCREASE -> "1.5";
			case ORDINAL -> "27th";
			case ORDINAL_WORD -> "first";
			case DURATION_WORDS -> "2 hours 3 minutes";
			case CLOCK_DURATION -> "3:00";
			case RACE_TIME -> "00:38.870";
			case PROGRESS -> "7/8";
			case HEALTH_ICONS -> "❤❤❤";
			case PROGRESS_BAR -> "||||||||||";
			case EFFIGY_STATES -> "⧯⧯⧯⧯⧯⧯";
			default -> "1";
		};
	}

	private static String templateOf(JsonObject source) {
		if (source.has("segments") && source.get("segments").isJsonArray()) {
			StringBuilder joined = new StringBuilder();

			for (JsonElement element : source.getAsJsonArray("segments")) {
				joined.append(text(element.getAsJsonObject(), "text"));
			}

			return joined.toString();
		}

		return text(source, "text");
	}

	private static boolean hasChinese(JsonObject source) {
		if (source.has("continuation") && source.get("continuation").getAsBoolean()) {
			return true;
		}

		if (source.has("segments") && source.get("segments").isJsonArray()) {
			for (JsonElement element : source.getAsJsonArray("segments")) {
				if (!text(element.getAsJsonObject(), "zh").isEmpty()) {
					return true;
				}
			}

			return false;
		}

		return !text(source, "zh").isEmpty();
	}

	private static JsonObject resolveRef(JsonObject record, Map<String, JsonObject> files) {
		if (!record.has("ref")) {
			return record;
		}

		String[] parts = record.get("ref").getAsString().split("#", 2);
		JsonObject file = parts.length == 2 ? files.get(parts[0]) : null;

		if (file != null) {
			for (JsonObject candidate : recordsOf(file)) {
				if (candidate.has("id") && candidate.get("id").getAsString().equals(parts[1])) {
					return candidate;
				}
			}
		}

		return record;
	}

	/**
	 * The record arrays of a file, kept apart and in order.
	 *
	 * <p>Unlike {@link #recordsOf}, which flattens everything into one list: "the line above" only
	 * means anything inside one array, and a lore block's order is the order it is drawn in.
	 */
	private static List<List<JsonObject>> groupsOf(JsonObject file) {
		List<List<JsonObject>> groups = new ArrayList<>();

		for (Map.Entry<String, JsonElement> member : file.entrySet()) {
			if (!member.getValue().isJsonArray()) {
				continue;
			}

			List<JsonObject> group = new ArrayList<>();

			for (JsonElement element : member.getValue().getAsJsonArray()) {
				if (element.isJsonObject() && element.getAsJsonObject().has("id")) {
					group.add(element.getAsJsonObject());
				}
			}

			if (!group.isEmpty()) {
				groups.add(group);
			}
		}

		return groups;
	}

	static List<JsonObject> recordsOf(JsonObject file) {
		List<JsonObject> records = new ArrayList<>();

		for (Map.Entry<String, JsonElement> member : file.entrySet()) {
			JsonElement value = member.getValue();

			if (value.isJsonArray()) {
				for (JsonElement element : value.getAsJsonArray()) {
					if (element.isJsonObject() && element.getAsJsonObject().has("id")) {
						records.add(element.getAsJsonObject());
					}
				}
			} else if (value.isJsonObject() && value.getAsJsonObject().has("id")) {
				records.add(value.getAsJsonObject());
			}
		}

		return records;
	}

	private static Surface surfaceOf(String relative) {
		String[] parts = relative.replace('\\', '/').split("/");
		return Surface.fromDirectory(parts.length >= 3 ? parts[parts.length - 2] : parts[0]);
	}

	private static boolean falsey(JsonObject object, String key) {
		return object.has(key) && object.get(key).isJsonPrimitive() && !object.get(key).getAsBoolean();
	}

	/**
	 * The opposite default from {@link #falsey}: the flag is off unless the record says otherwise.
	 *
	 * <p>{@code translate} is on unless a record turns it off, so asking about it wants {@code falsey}.
	 * {@code omit} is the other way round — a segment is drawn unless it says {@code "omit": true} —
	 * and reading it with {@code falsey} inverts the answer: every ordinary segment looks omitted and
	 * every omitted one looks ordinary. That is how {@code 感叹号后的正文都有空格} came to rebuild a
	 * line out of the <em>English</em> of the segment the Chinese drops, and fail a record that renders
	 * correctly in game (Bingo_Card.json#bingo_card_community_diagonal_hint_1, 2026-08-30). The engine
	 * itself has always read the flag the right way round, see {@code TranslationLoader} line 262.
	 */
	private static boolean truthy(JsonObject object, String key) {
		return object.has(key) && object.get(key).isJsonPrimitive() && object.get(key).getAsBoolean();
	}

	private static String text(JsonObject object, String key) {
		return object.has(key) && object.get(key).isJsonPrimitive() ? object.get(key).getAsString() : "";
	}

	/** Every corpus file, keyed the way the mod keys them inside the jar. Shared with {@link LogAudit}. */
	static Map<String, JsonObject> readCorpus(Path root) throws Exception {
		Map<String, JsonObject> files = new HashMap<>();

		try (Stream<Path> walk = Files.walk(root)) {
			for (Path path : walk.filter(Files::isRegularFile).toList()) {
				// Same separator the mod sees inside the jar, so a "ref" written with forward slashes
				// resolves whether the harness is run on Linux or Windows.
				String relative = root.relativize(path).toString().replace('\\', '/');

				if (!relative.endsWith(".json")) {
					continue;
				}

				try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
					JsonElement parsed = JsonParser.parseReader(reader);
					files.put(relative, parsed.getAsJsonObject());
				}
			}
		}

		return files;
	}

	private static void checkGuideItemNameCatalog(Map<String, JsonObject> files, TranslationIndex index) {
		JsonObject file = files.get("Hub_General/GUI_Item/SkyBlock_Guide_Item_Names.json");
		List<String> mismatches = new ArrayList<>();

		if (file == null || !file.has("lines") || !file.get("lines").isJsonArray()) {
			mismatches.add("missing SkyBlock_Guide_Item_Names.json");
		} else {
			for (JsonElement element : file.getAsJsonArray("lines")) {
				JsonObject record = element.getAsJsonObject();
				if (record.has("ref")) {
					String[] ref = record.get("ref").getAsString().split("#", 2);
					record = recordsOf(files.get(ref[0])).stream()
						.filter(candidate -> text(candidate, "id").equals(ref[1])).findFirst().orElseThrow();
				}

				if (record.has("translate") && !record.get("translate").getAsBoolean()) {
					continue;
				}

				String english = text(record, "text");
				String expected = text(record, "zh");
				String actual = index.terms().translate("guide_item_name", english);

				if (!expected.equals(actual)) {
					mismatches.add(english + " => expected " + expected + ", actual " + actual);
				}
			}
		}

		report("指南物品名目录全部复用各自精确译文", mismatches.isEmpty(), String.join("; ", mismatches));
	}

	static void installIndex(TranslationIndex index) throws Exception {
		var publish = Translator.class.getDeclaredMethod("publish", TranslationIndex.class);
		publish.setAccessible(true);
		publish.invoke(null, index);
	}

	private static void checkNovemberCaptureFixes() {
		for (String seconds : List.of("6.9", "8.2")) {
			check("Jax 成绩不是固定数字 " + seconds, "[NPC] Jax: " + seconds + ", really???", Surface.CHAT,
				"[NPC] Jax: " + seconds + ",真的假的???");
		}
		for (String[] sample : List.of(new String[]{"inkkni", "0", "20%", "10"},
			new String[]{"Alex", "300", "35%", "15"})) {
			check("伤害光球名称与增益数值 " + sample[0], "◕ You picked up a Damage Orb from " + sample[0]
				+ " healing you for " + sample[1] + "❤ and granting you +" + sample[2] + " Damage for " + sample[3] + " seconds.",
				Surface.CHAT, "◕ 你捡起了 " + sample[0] + " 放的伤害光球，回复了 " + sample[1]
					+ "❤，并获得 +" + sample[2] + " 伤害，持续 " + sample[3] + " 秒。");
		}
		checkTooltipName("力量龙护甲统一译名", "Strong Dragon Helmet", "力量龙头盔");
		checkTooltipName("力量龙碎片统一译名", "Strong Dragon Fragment", "力量龙碎片");
		check("力量龙首领统一译名", "Strong Dragon", Surface.BOSS_BAR, "力量龙");
		check("Opal 名称保留英文", "Opal", Surface.ITEM, "Opal");
		checkTooltipName("Opal 宝石只翻品质与品类", "❂ Perfect Opal Gemstone", "❂ 完美 Opal 宝石");
		checkTooltipName("Onyx 宝石只翻品质与品类", "☠ Perfect Onyx Gemstone", "☠ 完美 Onyx 宝石");
		for (String value : List.of("+5", "+10")) {
			check("猫头鹰快速学习者不显示被动 " + value, "Passively grants " + value + "☯ Taming Wisdom.",
				Surface.LORE, "获得 " + value + " ☯ 驯养智慧。");
		}
		for (int tier : new int[]{1, 2, 10}) {
			Translator.Result result = Translator.translate(Component.literal("  HEART OF THE MOUNTAIN TIER " + tier), Surface.CHAT);
			report("山心等级标题明确左对齐 " + tier, result.matched() && "left_chat".equals(result.entry().layout())
				&& !Translator.centerChat(result), "只改该标题，不影响其他奖励横幅");
		}
		check("猫头鹰无句号变体同样移除被动", "Passively grants +4.55☯ Taming Wisdom", Surface.LORE,
			"获得 +4.55 ☯ 驯养智慧");
		for (int kings : new int[]{1, 3, 7}) {
			check("国王拜见进度不是人数分数 " + kings, "You have met " + kings + "/7 Kings. A reward may follow.",
				Surface.CHAT, "拜见国王进度: " + kings + "/7。或许能获得奖励。");
		}
		check("安全任务行动目标与颜色", "§fTalk to the §eSecurity Clerk", Surface.CHAT,
			"§f与§e安全办事员§f交谈");
		check("佣兵套装标题沿用既有译名", "Mercenary Armor", Surface.GUI_TITLE, "雇佣兵护甲");
		check("工厂员工等级与职位可变", "Max Employee: [120] Assistant", Surface.ITEM, "员工等级上限: [120] 助理");
		check("工厂员工升级后仍可翻译", "Max Employee: [180] Director", Surface.ITEM, "员工等级上限: [180] 总监");
		for (String count : List.of("1,340,409", "2,000,000")) {
			check("宾果排名玩家总数不会写死 " + count, "You are in the top 16.68% of " + count + " Bingo players!",
				Surface.LORE, "你的排名位于前 16.68%（共 " + count + " 名宾果玩家）。");
		}
		check("矿石燕麦合并续行并保留数值", "The first 5 times you consume this, gain a permanent +2 Ore Fortune.",
			Surface.LORE, "前 5 次食用时，每次永久获得 +2 矿石时运。");
		checkSentence("实测燕麦两行合并并保持颜色", List.of("§7The first §a5 §7times you consume this,",
			"§7gain a permanent §6+2 Ore Fortune§7."), "§7前 §a5§7 次食用时，每次永久获得 §6+2 矿石时运§7。");
		checkSentence("实测宾果排名两行合并且总数保留", List.of("§8You are in the top §616.68%§8 of",
			"§81,340,409 Bingo players!"), "§8你的排名位于前 §616.68%§8（共 1,340,409 名宾果玩家）。");
	}

	private static void check(String name, String input, Surface surface, String expected) {
		checkComponent(name, Component.literal(input), surface, expected);
	}

	/** First-line tooltip names need no Font, so their translation can be checked here. */
	private static void checkTooltipName(String name, String input, String expected) {
		Component source = Component.literal(input);
		Translator.Result translated = TooltipTranslator.translateItemName(source);
		Component actual = translated.padded();
		report(name, expected.equals(legacy(actual)), "期望 [" + expected + "] 实际 [" + legacy(actual) + "]");
	}

	private static void checkOriginalTooltipPresentation() throws Exception {
		var present = TooltipTranslator.class.getDeclaredMethod("present", net.minecraft.client.gui.Font.class,
			List.class, boolean.class, String.class, boolean.class);
		present.setAccessible(true);
		List<Component> source = List.of(Component.literal("§6Tusk Fossil"), Component.literal("§7Some English lore"));
		HoldOriginal.setActive(true);
		try {
			@SuppressWarnings("unchecked")
			List<Component> shown = (List<Component>) present.invoke(null, null, source, false, "R", true);
			report("原文模式不漏掉恢复翻译提示", shown.size() == 3
				&& shown.getLast().getString().equals("§b[SkyZH] §6按下 R 键显示翻译"), shown.toString());
			report("原文Tooltip不翻译也不修改原始组件", shown.getFirst().equals(source.getFirst())
				&& shown.get(1).equals(source.get(1)) && source.size() == 2, source.toString());
			report("原文Tooltip重复渲染复用缓存", present.invoke(null, null, source, false, "R", true) == shown, "same key");
			@SuppressWarnings("unchecked")
			List<Component> rebound = (List<Component>) present.invoke(null, null, source, false, "Mouse 4", true);
			report("原文Tooltip改键不复用过期提示", rebound.getLast().getString().contains("Mouse 4"), rebound.toString());
			for (boolean terminal : List.of(false, true)) {
				@SuppressWarnings("unchecked")
				List<Component> hidden = (List<Component>) present.invoke(null, null, source, terminal, terminal ? "X" : null, true);
				report("解绑或关闭提示、终端不显示原文提示 " + terminal, hidden.size() == source.size(), hidden.toString());
			}
			for (String name : List.of("Back", "Unknown New Item")) {
				List<Component> input = List.of(Component.literal(name));
				List<?> shownUnknown = (List<?>) present.invoke(null, null, input, false, "X", true);
				report("原文模式菜单和未知物品不造提示 " + name, shownUnknown.size() == 1, shownUnknown.toString());
			}
		} finally {
			HoldOriginal.setActive(false);
		}
	}

	private static void checkOriginalTipsAndScreenshots() {
		for (String name : List.of("Back", "Enabled", "Apprentice Necromancer", "Recently Created",
			"Rewards", "Hoppity's Hunt", "Ender Chest (1/5)", "Page 2", "Copper", "Bingo",
			"Hoppity (NPC)", "SkyBlock Menu (Click)", "Unknown New Item")) {
			report("非物品不进入提示目录: " + name,
				io.github.bingkkni.skyzh.text.ItemNames.canonical(name) == null, name);
			Translator.Result result = Translator.translate(Component.literal(name), Surface.ITEM);
			report("非物品 Lore 不加原文: " + name, !result.padded().getString().contains("（"), result.padded().getString());
		}
		for (String name : List.of("Mithril Pickaxe", "Melody's Shoes", "Ditto Blob", "Booster Cookie",
			"Tusk Fossil", "Diamond Essence", "Fleet Titanium Drill DR-X455", "[Lvl 100] Sheep",
			"Ancient Diamond Necron Head ✪✪✪✪✪➎")) {
			String canonical = io.github.bingkkni.skyzh.text.ItemNames.canonical(name);
			report("真实物品含绑定/重铸/星级/宠物仍可识别: " + name, name.equals(canonical),
				"目录必须识别实时完整原名，实际 [" + canonical + "]");
			TranslationEntry item = TranslationEntry.compile(new TranslationEntry.Definition(
				"comparison-test", "test", List.of(new TranslationEntry.Segment(name, "测试物品")),
				Map.of(), TranslationEntry.Options.DEFAULT
			));
			StyledText source = StyledText.of(Component.literal(name));
			report("聊天真实物品译名符合提示条件: " + name,
				item.hasTranslatedItemReference(source, item.match(source.canonical()), TermTable.EMPTY), name);
			report("真实物品不再追加括号原文: " + name,
				"测试物品".equals(item.render(source, item.match(source.canonical()), TermTable.EMPTY).getString()), name);
		}
		checkTooltipName("返回按钮不加原文", "Back", "返回");
		checkTooltipName("真实物品仅显示译名", "§6Ditto Blob", "§6仿制黏团");
		checkTooltipName("物品译名不依赖提示开关", "§6Ditto Blob", "§6仿制黏团");
		for (String input : List.of("Back", "Page 2", "Unknown New Item", "Bazaar")) {
			Component source = Component.literal(input);
			report("菜单或未知名称不加 Lore 提示: " + input,
				!OriginalTips.eligibleName(source, TooltipTranslator.translateItemName(source)), input);
		}
		for (String invalid : List.of(" ", "                                ", "Mithril ", " Bob")) {
			report("名称不能吞掉服务器排版空格", !io.github.bingkkni.skyzh.text.Capture.NAME.accepts(invalid), invalid);
		}
		for (String valid : List.of("L.A.S.R.'s Eye", "Gauss Carrot Shovel Mk. III", "Newton Nether Wart Cutter Mk. II")) {
			for (String type : List.of("item_name", "guide_item_name")) {
				report(type + " 允许已知缩写及六词型号", Capture.of(type).accepts(valid), valid);
			}
		}
		for (String invalid : List.of("Deposits. Next", "Mk. blah", "Slay 1 Boss Corleone in the", " Eye", "Eye ", "A B C D E F G", "Sword!")) {
			for (String type : List.of("item_name", "guide_item_name")) {
				report(type + " 仍拒绝句子和越界值", !Capture.of(type).accepts(invalid), invalid);
			}
		}
		for (String valid : List.of("Madame Eleanor Q. Goldsworth III", "John A. Smith")) {
			report("姓名中间缩写保留句点: " + valid, Capture.of("npc_name").accepts(valid), valid);
		}
		for (String invalid : List.of("Q. Goldsworth", "Eleanor Q.", "John AB. Smith", "John q. Smith", "Talk to A. Smith", "Talk To A. Smith", "Speak with Q. Goldsworth", "Speak With Q. Goldsworth", "Slay A. Boss Now Please Today")) {
			report("姓名缩写不放宽句末标点或词数: " + invalid, !Capture.of("npc_name").accepts(invalid), invalid);
		}
		checkRow("访客中间缩写不会阻断新访客标记", " §6Madame Eleanor Q. Goldsworth III §b§lNEW!",
			" §6Madame Eleanor Q. Goldsworth III §b§l新!");
		checkRow("地皮编号颜色分别保留", " Plots: §b1§f, §b2§f, §b4§f, §b8",
			" 地皮: §b1§f, §b2§f, §b4§f, §b8");
		checkRow("播尘 Tab 分段译名", " Sowdust: §267,175", " 播尘: §267,175");
		checkRow("盛放剩余时间按时长翻译", " Blooming§f: §dfor 5m 56s ", " 盛放§f: §d剩余 5分56秒 ");
		check("褐铁尸体类型不借用矿物译名", "§6UMBER §bCORPSE LOOT!", Surface.CHAT, "§6褐铁§b尸体战利品!");
		check("Vanguard 尸体类型保留英文", "§6VANGUARD §bCORPSE LOOT!", Surface.CHAT, "§6Vanguard§b 尸体战利品!");
		check("矿物 Umber 仍为褐铁矿", "Umber", Surface.ITEM, "褐铁矿");
		for (String gem : List.of("Ruby", "Jade", "Topaz", "Amber", "Amethyst", "Sapphire", "Jasper", "Opal", "Aquamarine", "Citrine", "Onyx", "Peridot")) {
			check("集市宝石名保留英文: " + gem, "§b▶ §7" + gem, Surface.ITEM, "§b▶ §7" + gem);
		}
		report("分类名允许 Trick or Treat 里的连接词", Capture.of("category_name").accepts("Trick or Treat Enthusiast"),
			"Trick or Treat Enthusiast");
		report("型号例外不扩大分类名", !Capture.NAME.accepts("Gauss Carrot Shovel Mk. III"), "NAME");
		report("句点例外不扩大 raw", !Capture.PHRASE.accepts("L.A.S.R.'s Eye"), "PHRASE");
		Component fossil = Component.literal("§6Tusk Fossil");
		report("已翻译真实物品加 Lore 提示", OriginalTips.eligibleName(fossil, TooltipTranslator.translateItemName(fossil)), "Tusk Fossil");
		String bazaar = "§6[Bazaar] §eYour §aBuy Order §efor §a8§7x §5Bonzo Shard §ewas filled!";
		check("集市数量和商品名复用已有译文", bazaar, Surface.CHAT, "§6[集市] §e你挂的 §a8§7 个§5 Bonzo 碎片§e买单已成交!");
		report("集市已翻译的真实商品触发原文提示", OriginalTips.containsTranslatedItem(Component.literal(bazaar)), bazaar);
		String unknownBazaar = "§6[Bazaar] §eYour §aBuy Order §efor §a8§7x §5Unknown New Product §ewas filled!";
		report("未知集市商品的数量 x 不冒充物品 X", !OriginalTips.containsTranslatedItem(Component.literal(unknownBazaar)), unknownBazaar);
		report("纯属性或系统消息不提示", !OriginalTips.containsTranslatedItem(Component.literal("You gained +2 Sweep")), "Sweep");
		for (String line : List.of("  §f                                §8CXVII➡§eCXVIII", "                                CXVII ➡ CXVIII")) {
			Translator.Result result = Translator.translate(Component.literal(line), Surface.CHAT);
			report("截图等级行参与居中: " + line, Translator.centerChat(result), line);
			report("等级行核心不残留旧空格", result.core().getString().equals("CXVII ➡ CXVIII"), result.core().getString());
		}
		report("非横幅的等级行不强制居中", !Translator.centerChat(Translator.translate(Component.literal("CXVII ➡ CXVIII"), Surface.CHAT)), "unpadded");

		check("亲属关系不擅自区分堂表", "Jacob's brother-in-law and Trevor's cousin!!", Surface.CHAT,
			"我跟 Jacob 是姻亲,跟 Trevor 是堂表亲!!");
		check("钨矿等级与中文单位留空格", "You need a tool with a Breaking Power of 9 to mine Tungsten! Speak to Fragilis by the entrance to the Crystal Hollows to learn more!", Surface.CHAT,
			"挖掘钨需要工具的开采等级达到 9 级! 前往水晶残核入口找 Fragilis 了解详情!");
		check("暂存领取数量可变", "§eYou picked up §a17 §eitems from your item stash!", Surface.CHAT,
			"§e你从物品暂存区取出了 §a17 §e件物品!");
		check("暂存数量单数也匹配", "You still have 1 item in there!", Surface.CHAT, "暂存区里还剩 1 件物品!");
		check("拍卖购买完整名称不按 Relic 枚举", "You purchased Candy Relic for 25,500,000 coins!", Surface.CHAT,
			"你购买了 Candy Relic，花费 25,500,000 硬币!");
		check("粉末和精华数量可变", "You received §b+1,000 Glacite Powder §fand §6+20 Fossil Essence§f!", Surface.CHAT,
			"你获得了 §b+1,000 极冰粉末§f和 §6+20 化石精华§f!");
		check("自动宠物沿用既有译名", "§cAutopet §eequipped your §7[Lvl 100] §6Glacite Golem§e! §a§lVIEW RULE", Surface.CHAT,
			"§c自动宠物§e已为你装备 §7[100 级] §6极冰石魔§e! §a§l查看规则");
		check("吸收完整的多词碎片名", "You used Syphon on Zombie Soldier Shard!", Surface.CHAT,
			"你吸收了僵尸士兵碎片!");
		check("属性进度使用整名与可变数量", "+3 Catacombs Explorer Attribute (Level 5) - 3 more to upgrade!", Surface.CHAT,
			"+3 地牢探索者属性 (等级 5) - 再获得 3 个即可升级!");
		check("换一种属性仍匹配", "+6 Undead Resistance Attribute (Level 3) - 4 more to upgrade!", Surface.CHAT,
			"+6 亡灵抗性属性 (等级 3) - 再获得 4 个即可升级!");
		check("重生属性首次升级", "  ATTRIBUTE LEVEL UP Reborn I", Surface.CHAT, "  属性升级 重生 I");
		check("属性升级前后等级颜色", "  §b§lATTRIBUTE LEVEL UP §6Catacombs Graduate §8II➜§3III", Surface.CHAT,
			"  §b§l属性升级 §6地牢毕业生 §8II➜§3III");
		check("横扫奖励保留图标", "§7You gained §2+2 Sweep", Surface.CHAT, "§7你获得了 §2+2 横扫");
		check("炖汤完成沿用物品名", "§fYour §aMayfly Stew§f is ready!", Surface.CHAT, "§f你的§a蜉蝣炖汤§f炖好啦!");
		check("三怪人奖励归属不因姓名变化改变", "Both of them are telling the truth. Also, §cMorris §rhas the reward in their chest!", Surface.CHAT,
			"他们俩说的都是真话。而且,奖励在 §cMorris 的箱子里!");
		report("多行服务器消息中的已翻译物品也提示", OriginalTips.containsTranslatedItem(Component.literal(
			"Some banner\nI use a §5Void Sword§r, it's a very powerful weapon.")), "Void Sword");

		check("Duke 实测委托不残留英文作物名",
			"You seem new here. You should probably try to get some §aEnchanted Wheat §ffor me.", Surface.CHAT,
			"看着像是新来的啊。不如先帮我弄点§a附魔小麦§f吧。");
		Component dukeCompared = Translator.translate(Component.literal(
			"You seem new here. You should probably try to get some §aEnchanted Wheat §ffor me."),
			Surface.CHAT).padded();
		report("Duke 委托不再追加物品原文",
			"看着像是新来的啊。不如先帮我弄点§a附魔小麦§f吧。".equals(legacy(dukeCompared)),
			legacy(dukeCompared));
		check("随身余额不出现 Purse 或重复硬币", "§7Purse Coins: §65,179,288.8", Surface.ITEM,
			"§7硬币: §65,179,288.8");
		check("花园等级条件已修复，不是前往地点", "§eReach Garden Level IV", Surface.SCOREBOARD,
			"§e花园等级达到 IV 级");
		check("Melody 鞋子是伐木时运", "§7Foraging Fortune: §6+6", Surface.ITEM, "§7伐木时运: §6+6");
		check("博物馆数字里程碑保留实测进度颜色", "§7Progress to Milestone 4: §366%", Surface.ITEM,
			"§7升至里程碑 4 的进度: §366%");
		check("生物图鉴罗马数字里程碑仍可翻译", "§7Progress to Milestone CXVII: §e50%", Surface.ITEM,
			"§7升至里程碑 CXVII 的进度: §e50%");
		check("矿井随机残料增益保留项目符号与换序颜色", "§8 ■ §a+5% §7chance to find a §9Suspicious Scrap§7.",
			Surface.ITEM, "§8 ■ §7发现§9可疑残料§7的概率提高 §a5%");
		check("矿井时运增益保留项目符号", "§8 ■ §7Gain §6+100 Mining Fortune", Surface.ITEM,
			"§8 ■ §7获得 §6+100 挖掘时运");
		check("矿井速度增益保留项目符号", "§8 ■ §7Gain §6+200 Mining Speed", Surface.ITEM,
			"§8 ■ §7获得 §6+200 挖掘速度");
		check("矿井抗寒增益保留项目符号", "§8 ■ §7Gain §b+10 Cold Resistance", Surface.ITEM,
			"§8 ■ §7获得 §b+10 抗寒");
		for (String line : List.of("QUEST COMPLETE", "COLLECTION UNLOCKED Wheat", "+5 SkyBlock XP",
			"    +5 SkyBlock XP", "    +1,000 Mining Experience", "  LAPIS CORPSE LOOT! ",
			"  REWARDS", "    +2,000 Coins", "                 +5 SkyBlock XP")) {
			report("任务通知保持左对齐: " + line,
				!Translator.centerChat(Translator.translate(Component.literal(line), Surface.CHAT)), line);
		}
		report("短缩进的挖矿经验任务奖励保持左对齐",
			!Translator.centerChat(Translator.translate(Component.literal("    +10,000 Mining Experience"), Surface.CHAT)),
			"commission reward");
		report("抽奖箱挖矿经验奖励重新计算居中",
			Translator.centerChat(Translator.translate(Component.literal("                         +20,000 Mining Experience"), Surface.CHAT)),
			"raffle reward");
		for (String line : List.of("                          SKYBLOCK LEVEL UP", "                  RAFFLE STARTED!")) {
			report("真正的活动与等级横幅重新计算居中: " + line,
				Translator.centerChat(Translator.translate(Component.literal(line), Surface.CHAT)), line);
		}
	}

	/** User log translations, including live variants and style-sensitive Chinese word order. */
	private static void checkLogTranslations() {
		check("末地竞速开场标签与正文保留双色", "§d§lTHE END RACE §eRace started! Good luck!", Surface.CHAT,
			"§d§l末地竞速 §e比赛开始! 祝你好运!");
		for (String time : List.of("00:29.707", "01:08.123")) {
			check("末地竞速成绩保留毫秒与独立高亮 " + time,
				"§d§lTHE END RACE §eRace finished in §d" + time + "§e! §d§lPERSONAL BEST!", Surface.CHAT,
				"§d§l末地竞速 §e完赛用时: §d" + time + "§e! §d§l刷新个人最佳成绩!");
		}
		check("巨龙指南排名保留数值和实时颜色", "§7Most Damage: §a983,344 §7(Top §621.12%§7)", Surface.ITEM,
			"§7最高伤害: §a983,344§7 (前 §621.12%§7)");
		check("巨龙指南无数据保留红色", "§7Highest Rank: §cN/A", Surface.ITEM, "§7最高排名: §c暂无");
		check("巨龙指南序数去掉英文后缀", "§7Highest Rank: §a2nd", Surface.ITEM, "§7最高排名: §a第 2 名");
		check("巨龙指南时长支持分钟", "§7Fastest Kill: §a1m 02s", Surface.ITEM, "§7最快击杀: §a1分02秒");
		check("末地竞速目标支持秒数", "Run the race in 48s", Surface.SCOREBOARD, "在 48 秒内完成竞速");
		check("末地竞速目标支持分钟", "Run the race in 2m", Surface.SCOREBOARD, "在 2 分钟内完成竞速");
		check("Guber 对话玩家名不是采集者常量", "Not bad, OtherPlayer!", Surface.CHAT, "不错嘛，OtherPlayer!");
		check("龙巢传送台的多词地名整值翻译", "§5✦ §dWarp To §7Bedrock Point", Surface.HOLOGRAM,
			"§5✦ §d传送至§7基岩台");
		report("感叹号后可直接闭合选项括号", !hasUnspacedBang("[真神奇!]"), "右方括号不是正文");
		for (String quote : List.of("\"", "'", "”", "’")) {
			report("感叹号后可直接闭引号 " + quote, !hasUnspacedBang("玩火的家伙!" + quote), "闭引号是合法标点");
			report("引号内正文仍需空格 " + quote, hasUnspacedBang(quote + "停!继续" + quote)
				&& !hasUnspacedBang(quote + "停! 继续" + quote), "不能因引号放宽正文间距规则");
		}
		report("感叹号后接正文仍须空格", hasUnspacedBang("真神奇!继续")
			&& !hasUnspacedBang("真神奇! 继续"), "不能为修复选项而放宽正文间距规则");
		check("NPC 选项感叹号与括号", "§eSelect an option: §a[That's amazing!] ", Surface.CHAT,
			"§e请选择: §a[这也太神奇了!] ");
		ClickEvent decline = new ClickEvent.RunCommand("/test-decline");
		ClickEvent buy = new ClickEvent.RunCommand("/test-buy");
		Style optionStyle = Style.EMPTY.withColor(ChatFormatting.GREEN).withBold(true);
		Component choices = Component.empty()
			.append(Component.literal("Select an option: ").withStyle(ChatFormatting.YELLOW))
			.append(Component.literal("[").setStyle(optionStyle))
			.append(Component.literal("I am sure").setStyle(optionStyle.withClickEvent(decline)))
			.append(Component.literal("] [").setStyle(optionStyle))
			.append(Component.literal("Fine I'll buy your sword").setStyle(optionStyle.withClickEvent(buy)))
			.append(Component.literal("] ").setStyle(optionStyle));
		StyledText drawnChoices = StyledText.of(Translator.translateLine(choices, Surface.CHAT));
		report("NPC 选项保留各自绑定的点击事件",
			decline.equals(drawnChoices.styleAt(drawnChoices.plain().indexOf("我确定")).getClickEvent())
				&& buy.equals(drawnChoices.styleAt(drawnChoices.plain().indexOf("好吧")).getClickEvent()),
			"即使原文括号不可点击,两个选项文字仍分别执行原本的动作");
		check("Maxwell 稀有度提前且句号不染金",
			"§fAccessories add some §6§lACCESSORY POWER §fto the bag depending on their §drarity§f.",
			Surface.CHAT, "§f饰品会根据自身的§d稀有度§f,为饰品袋增加一定的§6§l饰品之力§f。");
		check("Maxwell 交错属性颜色与实测图标",
			"§fYes! The more §6Accessory Power§f, the more stats like §c\uE010 Health §for §b\uE003 Intelligence "
				+ "§fyou get from your §aAccessory Bag§f.", Surface.CHAT,
			"§f没错! §6饰品之力§f越高,你的§a饰品袋§f提供的§c\uE010 生命值§f、§b\uE003 法力§f等属性就越多。");
		check("末影八件套含护甲与装备", "§fYou should focus on getting all 8 pieces of the §5Ender Armor §rnow.",
			Surface.CHAT, "§f接下来,你该专心收齐全套 8 件§5末影套装了。");
		// legacy() omits Style.EMPTY, so assert the actual reset style rather than a printed §r.
		StyledText enderReset = StyledText.of(Translator.translateLine(Component.literal(
			"§fYou should focus on getting all 8 pieces of the §5Ender Armor §rnow."), Surface.CHAT));
		report("末影套装后的正文确实恢复默认样式",
			Style.EMPTY.equals(enderReset.styleAt(enderReset.plain().indexOf("了。"))), "不能被套装的紫色染色");
		check("Jotraeline 手机名称高亮与感叹号分色",
			"§b✆ §fHey it's very nice of you, but I can't take your ONLY §3Abiphone§f!", Surface.CHAT,
			"§b✆ §f嘿,你人是真好,可我不能收下你唯一的一台 §3Abiphone§f!");
		check("Jotraeline Basic 实测新台词",
			"§b✆ §fYou have an §3Abiphone§f! I've always wanted an §fAbiphone Basic§r!", Surface.CHAT,
			"§b✆ §f你有一台 §3Abiphone§f! 我一直都想要一台 Abiphone Basic!");
		check("Jotraeline Wiki 旧台词仍兼容", "✆ You have an Abiphone! I've always wanted one!", Surface.CHAT,
			"✆ 你有一台 Abiphone! 我一直都想要一台!");
		check("Pat 实测感叹号与沙砾译名",
			"§fMy brother is mining the gravel from the §cSpider's Den§f! We are the §7Flint Bros§f!", Surface.CHAT,
			"§f我兄弟正在§c蜘蛛巢穴§f挖沙砾! 我们是§7燧石兄弟§f!");
		for (String to : List.of("", "to ")) {
			check("神庙守门人兼容 to 变体 [" + to + "]",
				"This temple is locked, you will need to bring me a key " + to + "open the door!", Surface.CHAT,
				"这座神庙已经上锁,你得给我带一把钥匙来才能开门!");
		}
		check("商店购买按数量和价格模板匹配", "You bought Experience Bottle x64 for 1,920 Coins!", Surface.CHAT,
			"你购买了经验瓶 ×64,金额为 1,920 硬币!");
		check("商店出售小数价格", "You sold Oak Slab x13 for 6.5 Coins!", Surface.CHAT,
			"你出售了橡木台阶 ×13,金额为 6.5 硬币!");
		check("商店回购单数 Coin", "You bought back Stone x1 for 1 Coin!", Surface.CHAT,
			"你回购了石头 ×1,金额为 1 硬币!");
		check("商店宝石图标不丢失", "You sold \uE008 Flawed Amethyst Gemstone x3 for 720 Coins!", Surface.CHAT,
			"你出售了\uE008 有瑕 Amethyst 宝石 ×3,金额为 720 硬币!");
		check("符文出售独立处理固定图标", "You sold ◆ Zap Rune I x1 for 1 Coin!", Surface.CHAT,
			"你出售了 ◆ Zap 符文 I ×1,金额为 1 硬币!");
		check("合作档案类型的颜色", "§aYour profile was changed to: §ePapaya§b (Co-op)", Surface.CHAT,
			"§a已切换至档案: §ePapaya§b (合作)");
		check("山心升级标题的层级保色", "§5§lHEART OF THE MOUNTAIN §f§lTIER 4", Surface.CHAT,
			"§5§l山峦之心 §f§l4 级");
		check("山心代币数后保留空格", "    §7§8+§52 §5Token of the Mountain", Surface.CHAT,
			"    §8+§52 山心代币");
		for (int count : List.of(1, 2)) {
			check("山心聊天熔炉槽位单复数 " + count,
				"§8+§a" + count + " Forge Slot" + (count == 1 ? "" : "s"), Surface.CHAT,
				"§8+§a" + count + " 个熔炉槽位");
		}
		check("山心解锁区域保留紫色区别", "§dAccess to the §5Crystal Hollows", Surface.CHAT,
			"§d解锁§5水晶残核");
		check("快速传送目的地包含连接号", "You may now Fast Travel to Crystal Hollows - Entrance!", Surface.CHAT,
			"你现在可以快速传送至水晶残核 - 入口了!");
		check("收藏品首次解锁末影珍珠", "§6§lCOLLECTION UNLOCKED §eEnder Pearl", Surface.CHAT,
			"§6§l解锁收藏品 §e末影珍珠");
		check("末地石小人配方不枚举材料", "    §9End Stone Minion §7Recipes", Surface.CHAT,
			"    §9末地石小人§7配方");
		check("红宝石配方的品质和图标", "    §a\uE010 Flawed Ruby Gemstone §7Recipe", Surface.CHAT,
			"    §a\uE010 有瑕 Ruby 宝石§7配方");
		check("宝石配方换种类与品质", "§9\uE00C Fine Aquamarine Gemstone §7Recipes", Surface.CHAT,
			"§9\uE00C 精细 Aquamarine 宝石§7配方");
		checkNoMatch("宝石图标位不能吞入英文半句", "Please Flawed Ruby Gemstone Recipe", Surface.CHAT);
		check("新区域入口复用地名词表", "  §7\uE067 §eFishing Outpost", Surface.CHAT,
			"  §7\uE067 §e钓鱼前哨");
		check("公司名末尾句点的例外", "  \uE067 Abiphones & Co.", Surface.CHAT, "  \uE067 Abiphone 公司");
		check("龙巢地名复用", "\uE067 Dragon's Nest", Surface.CHAT, "\uE067 龙巢");
		check("小部件启用换区域", "The Stats Widget is now ENABLED when in the Crystal Hollows.", Surface.CHAT,
			"属性小部件现已在水晶残核中启用。");
		check("原区域小部件启用继续有效", "The Stats Widget is now ENABLED when in the Dwarven Mines.", Surface.CHAT,
			"属性小部件现已在矮人矿山中启用。");
		check("带 Rank 的伤害榜不混淆序数和玩家名", "1st Damager - [MVP+] Lynn0526 - 7,633,673", Surface.CHAT,
			"伤害第 1 名 - [MVP+] Lynn0526 - 7,633,673");
		check("不带 Rank 的伤害榜", "2nd Damager - sitif0 - 1,464,052", Surface.CHAT,
			"伤害第 2 名 - sitif0 - 1,464,052");
		check("玩家名不能作为 raw 查词表", "3rd Damager - Mining - 42", Surface.CHAT,
			"伤害第 3 名 - Mining - 42");
		check("带 Rank 的玩家名也不翻译", "3rd Damager - [VIP] Mining - 42", Surface.CHAT,
			"伤害第 3 名 - [VIP] Mining - 42");
		check("最后一击消息的玩家名不翻译", "Mining dealt the final blow.", Surface.CHAT,
			"Mining 完成了最后一击。");
		check("最后一击消息保留 Rank", "[VIP] mrflflfll dealt the final blow.", Surface.CHAT,
			"[VIP] mrflflfll 完成了最后一击。");
		check("个人伤害与名次的数字槽位", "Your Damage: 0 (Position #21)", Surface.CHAT,
			"你的伤害: 0 (第 21 名)");
		check("区域推荐等级不是准入等级", "The recommended level to enter Dragon's Nest is 14. You are Combat Level 12.",
			Surface.CHAT, "进入龙巢的建议战斗等级为 14 级,你目前为 12 级。");
		check("饰品袋能力名查词表", "You selected the Fortuitous power for your Accessory Bag!", Surface.CHAT,
			"你为饰品袋选择了幸运能力!");
		check("使节任务不把职务留在英文里", "  Talk to Emissary Braum", Surface.CHAT, "  与使节 Braum 交谈");
		check("再次交谈提示不把 Again 当成人名", "Talk to Lone Adventurer Again", Surface.CHAT,
			"再次与 Lone Adventurer 交谈");
		check("三行精华教学首行保留精华高亮", "§dEssence§e is a type of currency that is saved to your", Surface.CHAT,
			"§d精华§e是一种货币,会保存在你的");
		check("三行精华教学中行保留档案和天赋高亮", "§9Profile§e. Use it to upgrade Items or purchase §aPerks", Surface.CHAT,
			"§9档案§e中。可用于升级物品,或购买§a天赋");
		check("三行精华教学末行保留商店高亮", "§efrom §dEssence Shops§e!", Surface.CHAT,
			"§e——前往§d精华商店§e即可购买!");
		checkNoMatch("不翻译带相同内容的玩家聊天",
			"[42] example: You bought Experience Bottle x64 for 1,920 Coins!", Surface.CHAT);
		check("宝石收纳袋配方颜色", "§aSmall Gemstone Sack §7Recipe", Surface.CHAT,
			"§a小型宝石收纳袋§7配方");
		check("末地生物群系棒配方颜色", "§fEnd Biome Stick §7Recipe", Surface.CHAT,
			"§f末地生物群系棒§7配方");
		check("聊天奖励复用升天绳索名称", "    Ascension Rope", Surface.CHAT, "    升天绳索");
		report("新武器名称触发原文提示",
			OriginalTips.containsTranslatedItem(Component.literal("I use a §5Void Sword§r, it's a very powerful weapon.")),
			"保留玩家在商店或资料中搜索的原名");
		checkNoMatch("不将任意交易长句当作商品名",
			"You sold this is a whole sentence x1 for 10 Coins!", Surface.CHAT);
	}

	private static void checkSeptemberBoundaries() {
		checkNoMatch("物品数量不吞未知名称", "8x Unverified Object", Surface.ITEM);
		checkNoMatch("未知家具后缀不会成为新物品", "Bunny Unverified Story", Surface.ITEM);
		for (String name : List.of("Frozen Blaze Table", "Bunny Helmet", "Blaze Sofa", "Jungle Boots")) {
			checkNoMatch("已知后缀不能跨家族造物品 " + name, name, Surface.ITEM);
		}
		check("目录中的护甲家族仍匹配", "Frozen Blaze Helmet", Surface.ITEM, "冰冻烈焰头盔");
		check("目录中的家具家族仍匹配", "Bunny Sofa", Surface.ITEM, "兔子沙发");
		checkNoMatch("日期月份不接受倒置的普通数字", "28 May 2025", Surface.ITEM);
		checkNoMatch("日期日号不能超过31", "2025 May 99", Surface.ITEM);
		report("已登记的长物品名允许超过六词",
			Capture.of("catalog_item_name").accepts("Travel Scroll to the Glowing Mushroom Cave"), "只对离线目录的完整名称放宽");
		report("长物品名例外不扩展到未知句子",
			!Capture.of("catalog_item_name").accepts("Travel Scroll to Some Unverified Strange Island"), "未知长名称不能通用匹配");
		report("鱼饵种类拒绝返回按钮半句", !Capture.of("bait_kind").accepts("To Fish"), "必须组成已登记的鱼饵名称");
		report("碎片种类只接收目录中的基础名称", Capture.of("shard_kind").accepts("Phanpyre")
			&& Capture.of("shard_kind").accepts("Crocodile"), "与 Shard 拼接后必须命中目录");
		for (String unknown : List.of("Unverified Dragon", "To Catch", "Hasty Phanpyre", "you should catch this")) {
			report("碎片种类拒绝未知、重铸或半句 " + unknown, !Capture.of("shard_kind").accepts(unknown), "不以名称形状制造假命中");
		}
		report("存档名不借用食材词表", Translator.index().terms().translate("profile_name", "Apple") == null, "角色/档案身份保持原文");
		Component families = Translator.translateList(Component.literal("§9 Aquatic§7, §a Animal"), Surface.ITEM);
		report("海洋生物双族群逐项保留图标和颜色", families != null
			&& legacy(families).equals(legacy(Component.literal("§9 水生§7, §a 动物"))),
			families == null ? "没有识别列表" : legacy(families));
		Component labeled = Translator.translateList(Component.literal("§7Mob Types: §9 Aquatic§7, §a Animal"), Surface.ITEM);
		report("族群列表标题与首项颜色不混合", labeled != null
			&& legacy(labeled).equals(legacy(Component.literal("§7生物类型: §9 水生§7, §a 动物"))),
			labeled == null ? "没有识别列表" : legacy(labeled));
		report("普通逗号句不按族群拆分", LineShape.mobFamilies("Aquatic creatures, Animal food").isEmpty(), "每项必须带独立图标");
		check("屏幕真实物品名仍能译", "§5Sponge Boots", Surface.ITEM, "§5海绵靴子");
	}

	private static void checkNovemberDualCapture() {
		String ubik = "§e[NPC] Ubik Von Neumann: §fThe §910% §fof participants who will have a number closest to §chalf §fof the §6average §fwill obtain the reward.";
		String reward = "§e[NPC] Ubik Von Neumann: §f所选数字最接近§6平均值§f的§c一半§f的前 §910%§f 参与者，将获得奖励。";
		check("Ubik 实机带句尾空格的台词", ubik + " ", Surface.CHAT, reward + " ");
		check("Ubik 不带句尾空格的台词", ubik, Surface.CHAT, reward);
		check("染料广播保留等级和玩家名", "§d§lWOW! §6[MVP§c++§6] Arsech found a §bCeleste Dye§6!", Surface.CHAT,
			"§d§l哇! §6[MVP§c++§6] Arsech 找到了§b Celeste 染料§6！");
		check("猪猪商店浮空字", "§d§lYEAR OF THE PIG SHOP", Surface.HOLOGRAM, "§d§l猪猪商店");

		List<String> buffs = List.of(
			" §a+65 Rift Time", " §b+5 Intelligence", " §b+5 Mana Regen",
			"§7    §6+25 Farming Fortune", "§7    §3+1☯ Farming Wisdom",
			"§7    §6+25 Foraging Fortune", "§7    §3+1☯ Foraging Wisdom",
			"§7    §6+25 Mining Fortune", "§7    §3+1☯ Mining Wisdom",
			"§7    §b+25 Fishing Speed", "§7    §3+1☯ Fishing Wisdom",
			"§7    §c+25 Strength", "§7    §3+1☯ Combat Wisdom");
		List<String> expectedBuffs = List.of(
			"裂隙时间: +65", "法力: +5", "法力回复: +5",
			"农业时运: +25", "农业智慧: +1☯",
			"伐木时运: +25", "伐木智慧: +1☯",
			"挖掘时运: +25", "挖掘智慧: +1☯",
			"钓鱼速度: +25", "钓鱼智慧: +1☯",
			"力量: +25", "战斗智慧: +1☯");
		for (int i = 0; i < buffs.size(); i++) {
			var unit = io.github.bingkkni.skyzh.text.LoreTranslation.plan(List.of(Component.literal(buffs.get(i)))).getFirst();
			String actual = StyledText.of(unit.rendered()).plain().strip();
			report("饰品加成统一格式 " + buffs.get(i), expectedBuffs.get(i).equals(actual),
				"期望 [" + expectedBuffs.get(i) + "] 实际 [" + actual + "]");
		}

		List<String> magicBall = List.of("§7Every §aSkyBlock Season§7, the §5Magic 8",
			"§5Ball §7will grant one of the following", "§7bonuses:");
		List<String> mole = List.of("§7Grants §e+95.73 Mining Spread§7 when", "§7mining Hard Stone.");
		List<String> upgradedMole = List.of("§7Grants §e+97.49 Mining Spread §7when", "§7mining Hard Stone.");
		List<String> commission = List.of("§7Damage §cTreasure Hoarders §a10 §7times.");
		List<String> blowgun = List.of("§7Shoot an arrow. Doesn't deal damage. Except", "§7to chickens and Puffs.");
		checkSentence("鼹鼠仅适用于硬石", mole, "§7挖掘硬石时额外获得 §e+95.73 挖掘扩散§7。");
		checkSentence("鼹鼠升级预览保留新数值", upgradedMole, "§7挖掘硬石时额外获得 §e+97.49 挖掘扩散§7。");
		checkSentence("藏宝贼委托保留目标与次数颜色", commission, "§7攻击§c藏宝贼 §a10§7 次。");
		checkSentence("吹箭筒使用鼓气怪译名", blowgun, "§7射出一支箭，仅对鸡和鼓气怪造成伤害。");
		String bid = "§7Minimum bid: §d1,272,000 Motes";
		check("裂隙竞拍货币统一", bid, Surface.ITEM, "§7最低出价: §d1,272,000 微尘");
		var config = SkyZHConfig.get();
		boolean itemNames = config.translateItemNames;
		boolean mobNames = config.translateMobNames;
		boolean motes = config.translates(CurrencyName.MOTES);
		boolean skyBlockName = config.translateSkyBlockName;

		try {
			config.translateSkyBlockName = true;
			config.translateItemNames = false;
			checkSentence("魔法八号球物品名关闭", magicBall, "§7每个 §aSkyBlock 季节§7，§5Magic 8 Ball§7 提供以下增益之一:");
			checkSentence("硬石物品名关闭", mole, "§7挖掘 Hard Stone 时额外获得 §e+95.73 挖掘扩散§7。");
			checkSentence("物品名设置不影响鼓气怪", blowgun, "§7射出一支箭，仅对鸡和鼓气怪造成伤害。");

			config.translateMobNames = false;
			checkSentence("藏宝贼委托生物名关闭", commission, "§7攻击§c Treasure Hoarders §a10§7 次。");
			checkSentence("鼓气怪生物名关闭", blowgun, "§7射出一支箭，仅对鸡和 Puffs 造成伤害。");
			config.translate(CurrencyName.MOTES, false);
			check("微尘货币名关闭", bid, Surface.ITEM, "§7最低出价: §d1,272,000 Motes");
		} finally {
			config.translateItemNames = itemNames;
			config.translateMobNames = mobNames;
			config.translate(CurrencyName.MOTES, motes);
			config.translateSkyBlockName = skyBlockName;
		}

		checkSentence("矿井档案设置不借用矮人矿山的旧说明", List.of("§7You are currently only editing the",
			"§7Profile Widget settings for Mineshaft.", "§7Click this button to apply these",
			"§7settings to all other modes except", "§7the Rift."),
			"§7你当前只在编辑矿井的档案小部件。点击可将设置应用到裂隙以外的所有其他模式。");
		checkSentence("矿井属性说明保留动态属性", List.of("§7Shows your Mining Spread if the",
			"§7widget is enabled when in the", "§7Mineshaft."), "§7若此小部件在矿井中启用，则显示你的挖掘扩散。");
	}

	/** Fixed UI capture regression: ordered lore, term isolation, and clues that must survive translation. */
	private static void checkFixedMenus(Path corpusRoot) throws Exception {
		for (String file : List.of("capture-fixed-menus-cases.json", "dual-computer-cases.json", "takeover-repair-cases.json", "npc-fishing-september-cases.json", "fishing-npc-dialogue-cases.json", "release-0.6-cases.json", "crimson-quest-cases.json", "galatea-cases.json", "hunting-garden-capture-cases.json", "october-live-round-cases.json", "workshop-cases.json", "wiki-expansion-cases.json", "bazaar-item-names-cases.json", "rift-live-capture-cases.json", "rift-session-cases.json", "garden-weather-feast-cases.json", "village-living-cave-cases.json", "rift-post-build-cases.json", "castle-capture-cases.json", "slayer-rng-capture-cases.json", "spider-session-cases.json", "dual-live-round-cases.json", "moonglade-capture-cases.json", "slayer-current-capture-cases.json", "dual-computer-followup-cases.json", "mountaintop-live-capture-cases.json", "nov03-capture-cases.json", "nov04-combat-cases.json", "nov04-dungeons-cases.json", "nov04-skills-cases.json", "nov04-islands-cases.json", "nov04-hub-cases.json", "nov04-integration-cases.json", "runtime-followup-cases.json", "nov06-capture-cases.json", "nov07-capture-cases.json", "nov11-capture-cases.json", "nov12-capture-cases.json", "three-computer-capture-cases.json", "nov17-capture-cases.json", "mining-remastered-cases.json")) {
		Path path = corpusRoot.toAbsolutePath().getParent().resolve("tests/resources/" + file);
		JsonObject fixture = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
		for (JsonElement value : fixture.getAsJsonArray("cases")) {
			JsonObject test = value.getAsJsonObject();
			List<Component> input = new ArrayList<>();
			for (JsonElement source : test.getAsJsonArray("source")) input.add(Component.literal(source.getAsString()));
			String name = "固定菜单采集: " + text(test, "name");
			if (test.has("surface")) {
				Surface surface = Surface.fromDirectory(text(test, "surface"));
				if (test.has("row") && test.get("row").getAsBoolean()) {
					String actual = legacy(Translator.translateRow(input.getFirst(), surface));
					String expected = legacy(Component.literal(text(test, "expected")));
					report(name, expected.equals(actual), "期望 [" + expected + "] 实际 [" + actual + "]");
				} else if (test.has("miss") && test.get("miss").getAsBoolean()) {
					checkNoMatch(name, input.getFirst().getString(), surface);
				} else {
					check(name, input.getFirst().getString(), surface, legacy(Component.literal(text(test, "expected"))));
				}
				continue;
			}
			int start = test.has("start") ? test.get("start").getAsInt() : 0;
			LoreMatcher.Match match = LoreMatcher.find(Translator.index(), input, start);
			if (test.has("miss")) {
				report(name, match == null, "不完整段落不能消费任何行");
				continue;
			}
			String actual = match == null ? "<no match>" : legacy(match.render(Translator.index().terms()));
			String expected = legacy(Component.literal(text(test, "expected")));
			report(name, expected.equals(actual) && match.lines() == test.get("consumed").getAsInt(),
				"期望 " + expected + "，实际 " + actual);
		}
		}
		for (String suffix : List.of("Bro", "Cousin", "Sis", "Dog")) {
			report("兔子完整名称与动态称谓一致 " + suffix,
				Translator.index().terms().translate("category_name", "Rabbit " + suffix).equals(
					"兔子" + Translator.index().terms().translate("mob_name", suffix)), "菜单与升职提示沿用同一称谓");
		}
		report("Ghost of Goon 已登记为NPC专名以抑制名牌重复采集",
			Translator.index().isNpcName("Ghost of Goon"), "花园幽灵分支别名");
		checkNoMatch("竞赛档位拒绝未知词", "Unknown requires +19", Surface.SCOREBOARD);
		checkNoMatch("竞赛档位拒绝任意短语", "Something Strange with 30", Surface.SCOREBOARD);
		checkNoMatch("竞赛档位不扩展到普通聊天", "SILVER with 30", Surface.CHAT);
		report("竞赛档位不污染染料与锦标品质",
			"银牌".equals(Translator.index().terms().translate("contest_rank", "Silver"))
				&& "淡灰色".equals(Translator.index().terms().translate("category_name", "SILVER"))
				&& "银品质".equals(Translator.index().terms().translate("trophy_quality", "SILVER")), "各类型分别查词表");
		for (String source : List.of("§7Selected pet: §6Scatha", "§aCatching Frogs", "§aCatching Joydives",
			"§9§lRARE FISHING NET")) {
			Translator.Located found = Translator.locate(StyledText.of(Component.literal(source)), Surface.ITEM);
			report("保留专名或已有通名不再报混杂 " + source, found.matched()
				&& !found.entry().mixed(found.core(), found.match(), Translator.index().terms()).any(), "不翻译专名也不重复采集");
		}
		String upgraded = "§9Cultivating V §eon your §5Gauss Carrot Shovel Mk. III §ewas upgraded to §9Cultivating VI§e!";
		Translator.Located upgrade = Translator.locate(StyledText.of(Component.literal(upgraded)), Surface.CHAT);
		report("专属附魔升级等级不触发混杂", upgrade.matched()
			&& !upgrade.entry().mixed(upgrade.core(), upgrade.match(), Translator.index().terms()).any(), "附魔名与罗马等级分开捕获");
		boolean oldSkyBlockName = SkyZHConfig.get().translateSkyBlockName;
		try {
			SkyZHConfig.get().translateSkyBlockName = false;
			check("Galatea对白关闭玩法名汉化仍有中英空格",
				"§fHere in §2Moonglade Marsh§f, I\'ll reward your daily activities each SkyBlock day.", Surface.CHAT,
				"§f在§2月光沼泽§f,每个 SkyBlock 日我都会按你当天的活动表现发放奖励。");
			check("Galatea效果关闭玩法名汉化仍有中英空格",
				"§7Every SkyBlock day, you gain a random effect while on any §2Foraging Island§7.", Surface.LORE,
				"§7每个 SkyBlock 日,在任意§2伐木岛屿§7上获得一种随机效果。");
		} finally {
			SkyZHConfig.get().translateSkyBlockName = oldSkyBlockName;
		}
		for (String border : List.of("§a", "§d")) {
			Component input = Component.literal(border + ">§m-------§r §6Interest Tranches"
				+ border + " §m-------§r" + border + "<");
			LoreMatcher.Match match = LoreMatcher.find(Translator.index(), List.of(input), 0);
			StyledText rendered = match == null ? null : StyledText.of(match.render(Translator.index().terms()));
			report("银行边框后的重置空格不继承删除线 " + border, rendered != null
				&& Style.EMPTY.equals(rendered.styleAt(8)), "检查真实 Style,不能仅靠旧式色码快照判断默认颜色");
		}
		checkNoMatch("电话结构不扩展到物品", "✆ Oh, you are willing to help?", Surface.ITEM);
		checkNoMatch("未知电话正文不制造命中", "✆ This is an unrecorded sentence.", Surface.CHAT);
		for (String clue : List.of("grilled meat", "red and crunchy", "made of wheat", "from a cow",
			"red on the inside and green on the outside", "cooked potato", "meat from a fowl")) {
			Capture food = Capture.of("hungry_hiker_food");
			report("饥饿徒步者谜语仅接受来源闭集 " + clue,
				clue.matches(food.regex()) && food.accepts(clue), "谜面不等于任意长句或物品名称");
		}
		for (String unknown : List.of("", "Apple", "some other food", "grilled meat tomorrow",
			"red on the inside and green on the outside and more", "grilled meat\nred and crunchy")) {
			Capture food = Capture.of("hungry_hiker_food");
			report("饥饿徒步者谜语拒绝未知值 " + unknown,
				!unknown.matches(food.regex()) && !food.accepts(unknown), "不放宽 raw 的全局边界");
		}
		for (String clock : List.of("3:00", "20:59", "1:00:00")) {
			Capture duration = Capture.of("clock_duration");
			report("药水冒号时钟类型保持数字排版 " + clock,
				clock.matches(duration.regex()) && duration.accepts(clock)
					&& clock.equals(duration.renderValue(clock)), "不将时钟误拆为物品名或任意半句");
			check("药水时钟颜色与变化数值 " + clock, "§aRabbit VI §f(" + clock + ")", Surface.LORE,
				"§a兔子 VI §f(" + clock + ")");
		}
		for (String invalid : List.of("", "3:60", "3:99", "one minute", "3:00 tomorrow", "3:00\nnext")) {
			Capture duration = Capture.of("clock_duration");
			report("药水时钟拒绝非法或未知值 " + invalid,
				!invalid.matches(duration.regex()) && !duration.accepts(invalid), "精确有界时钟不是扩宽 raw");
		}
		report("长谜面不扩展普通raw", !Capture.of("raw").accepts("red on the inside and green on the outside"),
			"只有专用闭集类型允许这个九词谜面");
		for (String species : List.of("Common Frog", "Puddle Jumper", "Blobfish", "Obfuscated-3")) {
			report("锦标渔获闭集接受已核实物种 " + species,
				Capture.TROPHY_CATCH_NAME.accepts(species), "不枚举品质圆点的动态状态");
		}
		for (String unknown : List.of("Mystery Frog", "Common Frog tomorrow", "", "Treefrog")) {
			report("锦标渔获闭集拒绝未知内容 " + unknown,
				!Capture.TROPHY_CATCH_NAME.accepts(unknown), "不放宽普通名称或鱼名类型");
		}
		Component mobDialogue = Component.literal("§e[MOB] §bPuddle Jumper§f: Wow! You caught me!");
		for (var source : net.minecraft.client.multiplayer.chat.GuiMessageSource.values()) {
			var message = new net.minecraft.client.multiplayer.chat.GuiMessage(1, mobDialogue, null, source, null);
			boolean server = source == net.minecraft.client.multiplayer.chat.GuiMessageSource.SYSTEM_SERVER;
			boolean allowed = io.github.bingkkni.skyzh.text.ChatDisplayCache.isServerMessage(message);
			Component drawn = allowed ? Translator.translateChatBlock(message.content(), 320,
				text -> text.getString().length() * 5) : message.content();
			report("聊天消息来源决定MOB翻译边界 " + source, allowed == server
				&& legacy(drawn).equals(legacy(Component.literal(server
					? "§e[MOB] §bPuddle Jumper§f: 哇! 你钩住我啦!" : mobDialogue.getString())))
				&& message.content() == mobDialogue, "服务端可译，玩家与客户端文本及历史原样保留");
		}
		boolean oldItemNames = SkyZHConfig.get().translateItemNames;
		try {
			SkyZHConfig.get().translateItemNames = false;
			check("物品名关闭后详情标题保留原名", "Mosquito Shortbow", Surface.GUI_TITLE, "Mosquito Shortbow");
			check("物品名关闭后家族详情标题保留原名", "Primordial Helmet", Surface.GUI_TITLE, "Primordial Helmet");
			check("物品名关闭后燃料菜单仅翻类别", "Fuels ➜ Hyper Catalyst", Surface.GUI_TITLE, "燃料 ➜ Hyper Catalyst");
			check("物品名关闭后发现蛙名保留品质仍翻译",
				"§a§lNEW DISCOVERY: §fCommon Frog §7§lBRONZE", Surface.CHAT,
				"§a§l新发现: §fCommon Frog §7§l铜品质");
		} finally {
			SkyZHConfig.get().translateItemNames = oldItemNames;
		}
		for (String preservedItem : List.of("Miniaturized Tubulator", "Deathripper Dagger", "Flaming Flay")) {
			report("更新菜单不覆盖已有物品保留决定 " + preservedItem,
				TooltipTranslator.translateItemNameAvailable(Component.literal(preservedItem)).padded().getString().equals(preservedItem),
				"同名专名沿用原有 translate:false，不新增矛盾译名");
		}
		var nameConfig = SkyZHConfig.get();
		try {
			nameConfig.translate(CurrencyName.COINS, false);
			nameConfig.translate(CurrencyName.CHOCOLATE, false);
			check("巧克力不拆开宠物技能", "Chocolate Injections", Surface.LORE, "巧克力注射");
			check("保留钱包标签与余额颜色", "§fPurse: §61,111", Surface.SCOREBOARD, "§fPurse: §61,111");
			check("其他货币仍翻译", "§fBits: §b555", Surface.SCOREBOARD, "§f点券: §b555");
			check("不拆开技能名", "Ability: Coin Conversion RIGHT CLICK", Surface.ITEM, "技能: 金钱转化 右键");
			nameConfig.translate(CurrencyName.BITS, false);
			check("保留单数拼写", "§fBit: §b1", Surface.SCOREBOARD, "§fBit: §b1");
			nameConfig.translate(CurrencyName.MITHRIL, false);
			check("粉末种类由服务器值决定", "+5 ᠅ Mithril Powder", Surface.CHAT, "+5 ᠅ Mithril Powder");
			check("其他粉末保持中文", "+5 ᠅ Gemstone Powder", Surface.CHAT, "+5 ᠅ 宝石粉末");
			nameConfig.translate(CurrencyName.GLACITE, false);
			check("同句两种货币独立", "You received +1,111 Glacite Powder and +555 Fossil Essence!",
				Surface.CHAT, "你获得了 +1,111 Glacite Powder 和 +555 化石精华!");
			nameConfig.translateMapNames = false;
			checkJoined("跨行地名和独立粉末还原服务端颜色", List.of(
				"§7Obtain §2Mithril Powder §7by mining and", "§7taking part in events in the §2Dwarven", "§2Mines§7."),
				"§7通过挖矿并参与§2 Dwarven Mines§7 中的活动来获得§2 Mithril Powder§7。");
			check("委托只还原地点", "Royal Mines Mithril", Surface.ITEM, "Royal Mines - 秘银");
			checkRow("Tab 复合词只还原区域", " §fRoyal Mines Titanium: §640%", " §fRoyal Mines - 钛: §640%");
			check("岛屿例外", "⏣ Your Island", Surface.SCOREBOARD, "⏣ 你的岛屿");
			check("裂隙岛屿标签的引号保留", " \"Your\" Island", Surface.SCOREBOARD, " “你的”岛屿");
			check("玩家岛屿例外", "⏣ Alex's Island", Surface.SCOREBOARD, "⏣ Alex 的岛屿");
		} finally {
			nameConfig.translate(CurrencyName.COINS, true);
			nameConfig.translate(CurrencyName.CHOCOLATE, true);
			nameConfig.translate(CurrencyName.BITS, true);
			nameConfig.translate(CurrencyName.MITHRIL, true);
			nameConfig.translate(CurrencyName.GLACITE, true);
			nameConfig.translateMapNames = true;
		}
		boolean oldMobNames = SkyZHConfig.get().translateMobNames;
		try {
			for (String[] sample : new String[][] {
				{"本轮图鉴聊天", "§b§lWeaver Spider §bI", "CHAT", "Weaver Spider", "I"},
				{"占位符生物名", "§4§lSLAYER MINIBOSS! §7The §cTarantula Beast §7spawned!", "CHAT", "Tarantula Beast", "猎手精英!"},
				{"句中生物名引用", "§eThe §aVegan Crawler §eturned you into a §bChicken§e!", "CHAT", "Vegan Crawler", "变成了"},
				{"生物血条", "§c﴾ §8[§7Lv5§8] §cZombie §a100§f/§a100§c❤ §c﴿", "HOLOGRAM", "Zombie", ""},
				{"更新饰品来源九头海蛇", "§7Dropped rarely by §6Water Hydras§7.", "LORE", "Water Hydras", "有概率由"},
				{"更新饰品来源闪亮猪", "§7Dropped rarely from §6Shiny Pigs §7during the §dYear of the Pig§7.", "LORE", "Shiny Pigs", "掉落"},
				{"更新饰品来源寒刃骷髅", "§7Dropped rarely by killing §cChillblades §7and §cChillshots§7 on the ⏣ §2Moonglade Marsh§7.", "LORE", "Chillblades", "时有概率掉落"},
				{"更新饰品来源机关傀儡", "§7Grants §b+10 Magic Find §7on §9Automatons§7.", "LORE", "Automatons", "魔法寻宝"},
			}) {
				Component source = Component.literal(sample[1]);
				SkyZHConfig.get().translateMobNames = true;
				String on = sample[2].equals("HOLOGRAM") ? io.github.bingkkni.skyzh.hook.NameTag.mobName(source).getString()
					: Translator.translateLine(source, Surface.valueOf(sample[2])).getString();
				SkyZHConfig.get().translateMobNames = false;
				String off = sample[2].equals("HOLOGRAM") ? io.github.bingkkni.skyzh.hook.NameTag.mobName(source).getString()
					: Translator.translateLine(source, Surface.valueOf(sample[2])).getString();
				report("生物名关闭后保留原文: " + sample[0], !on.contains(sample[3]) && off.contains(sample[3]) && off.contains(sample[4]),
					"开 [" + on + "] 关 [" + off + "]");
			}
			for (String unchanged : List.of("§7[Lvl 100] §6Enderman", "§7Currently Selected: §aMage")) {
				SkyZHConfig.get().translateMobNames = true;
				String on = Translator.translateLine(Component.literal(unchanged), Surface.ITEM).getString();
				SkyZHConfig.get().translateMobNames = false;
				String off = Translator.translateLine(Component.literal(unchanged), Surface.ITEM).getString();
				report("生物名关闭不影响宠物与职业: " + unchanged, on.equals(off) && !on.equals(unchanged), "开 [" + on + "] 关 [" + off + "]");
			}
		} finally {
			SkyZHConfig.get().translateMobNames = oldMobNames;
		}
		checkNoMatch("书面时长拒绝普通短语", "Come back in some other time to pick it up!", Surface.CHAT);
		checkNoMatch("书面时长拒绝未声明单位", "Come back in 1 decade to pick it up!", Surface.CHAT);
		report("材料数量前缀仅剥离已知目录名", LineShape.candidates(Surface.ITEM, "✔ 1/1 Unknown Item").stream()
			.noneMatch(r -> r.start() == 6), "未知物品不借用数量结构");
		report("掉落概率后缀仅剥离已知目录名", LineShape.candidates(Surface.ITEM, "Unknown Item (1/20)").stream()
			.noneMatch(r -> r.end() == "Unknown Item".length()), "不把普通句子当成掉落物");
		for (String name : List.of("Aranya", "Kat", "Abiphone XIII Jade")) {
			report("固定联系人或型号保留且不再采集 " + name, Translator.index().preserved(Surface.ITEM, name), "使用真实保留记录而非假翻译");
		}
		for (String caller : List.of("✆ Elle ✆", "✆ Blacksmith ✆", "✆ UnknownCaller ✆")) {
			report("来电名字保留采集证据 " + caller,
				io.github.bingkkni.skyzh.capture.Classifier.of(io.github.bingkkni.skyzh.capture.CaptureSurface.CHAT_MESSAGE,
					StyledText.of(Component.literal(caller))) != null, "NPC 名单不再屏蔽未命中语料的文字");
		}
		checkNoMatch("书面时长第五组拒绝", "Come back in 1 day 2 hours 3 minutes 4 seconds 5 seconds to pick it up!", Surface.CHAT);
		check("同形魔法寻宝属性图标不丢失", "§b✯ Magic Find", Surface.ITEM, "§b✯ 魔法寻宝");
		check("魔法寻宝私用区字形不丢失", "§b\uE01A Magic Find", Surface.ITEM, "§b\uE01A 魔法寻宝");

		StyledText reset = StyledText.of(Translator.translateLine(Component.literal(
			"They are both telling the truth. The reward isn't in §cRose's §rchest."), Surface.CHAT));
		report("三怪人人名后的正文恢复默认颜色", Style.EMPTY.equals(reset.styleAt(reset.plain().indexOf("的箱子"))), "不把人名的红色延续到正文");
		StyledText skull = StyledText.of(Translator.translateLine(Component.literal(
			"§c[SKULL] §7Wither Skull:§r You need a Wither Key to open this door!"), Surface.CHAT));
		report("头颅门前缀后的正文恢复默认颜色", Style.EMPTY.equals(skull.styleAt(skull.plain().indexOf("得有"))), "不把前缀的灰色延续到正文");
		report("饰品能力与同名鱼饵类别隔离", 
			"冰封".equals(Translator.index().terms().translate("accessory_power", "Frozen"))
				&& "冰冻".equals(Translator.index().terms().translate("category_name", "Frozen")), "Frozen 按语境查表");
		report("日历月份与海洋生物分类隔离",
			"11 月".equals(Translator.index().terms().translate("skyblock_month", "Winter"))
				&& "寒冬".equals(Translator.index().terms().translate("category_name", "Winter")), "Winter 按语境查表");
		report("新类型仍拒绝句子作为能力名", !Capture.of("accessory_power").accepts("you choose to remain humble"), "使用有界名称形状");
		report("首字母终端必须显示英文线索", TooltipTranslator.requiresOriginalName(Component.literal("What starts with: 'G'?")), "原文标题触发");
		report("普通菜单不强制显示英文", !TooltipTranslator.requiresOriginalName(Component.literal("What starts with a story?")), "不匹配近似标题");
		checkNoMatch("The Watcher 不新增物品名称汉化", "The Watcher", Surface.ITEM);
		check("用户拍板 The Watcher 保留英文", "The Watcher", Surface.BOSS_BAR, "The Watcher");
		report("头颅门提示在采集侧仍是NPC",
			"Wither Skull".equals(io.github.bingkkni.skyzh.capture.ChatShape.npcName("[SKULL] Wither Skull: You need a Wither Key to open this door!")), "采集与渲染使用相同标签");
		checkNoMatch("未知项目符号后的物品不制造假命中", "◼ Unverified Object", Surface.ITEM);
		check("拍卖稀有度沿用共享译名", "§7Very Special", Surface.ITEM, "§7超级特殊");
		for (String query : List.of("Mithril", "123", "秘银", "god p", "General's Medallion", "a! b?", " Mithril ", "")) {
			check("拍卖搜索提示原样保留 " + query, "§7Filtered: §e" + query, Surface.ITEM,
				query.isEmpty() ? "§7搜索内容: " : "§7搜索内容: §e" + query);
			check("拍卖完整搜索标题原样保留 " + query, "Auctions: \"" + query + "\"", Surface.GUI_TITLE,
				"拍卖行: \"" + query + "\"");
			check("拍卖截断搜索标题原样保留 " + query, "Auctions: \"" + query, Surface.GUI_TITLE,
				"拍卖行: \"" + query);
		}
		check("搜索词跨色片段仍原样保色", "§7Filtered: §eMith§b ril", Surface.ITEM,
			"§7搜索内容: §eMith§b ril");
		check("搜索词长度边界", "Filtered: " + "a".repeat(64), Surface.ITEM, "搜索内容: " + "a".repeat(64));
		checkNoMatch("搜索词超过长度上限不匹配", "Filtered: " + "a".repeat(65), Surface.ITEM);
		checkNoMatch("搜索词不能跨换行", "Filtered: Mithril\nnext line", Surface.ITEM);
		checkNoMatch("搜索词不能跨回车", "Filtered: Mithril\rnext line", Surface.ITEM);
		checkNoMatch("搜索提示不扩展到聊天", "Filtered: Mithril", Surface.CHAT);
		report("搜索值不查词表而普通raw仍查表",
			Translator.index().terms().translate("search_query", "Mithril") == null
				&& "秘银".equals(Translator.index().terms().translate("raw", "Mithril")), "按用途隔离查询值");
	}

	/** Independently authored, complete live paragraphs; never count per-line hits as semantic coverage. */
	private static void checkPostBuildCapture(Path corpusRoot) throws Exception {
		Path path = corpusRoot.toAbsolutePath().getParent().resolve("tests/resources/post-build-2026-09-08-cases.json");
		JsonObject fixture;
		try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
			fixture = JsonParser.parseReader(reader).getAsJsonObject();
		}
		for (JsonElement value : fixture.getAsJsonArray("cases")) {
			JsonObject test = value.getAsJsonObject();
			List<String> inputs = new ArrayList<>();
			for (JsonElement input : test.getAsJsonArray("source")) inputs.add(input.getAsString());
			String name = "编译后采集: " + text(test, "name");
			if (test.has("surface")) {
				check(name, inputs.getFirst(), Surface.fromDirectory(text(test, "surface")), text(test, "expected"));
			} else {
				checkJoined(name, inputs, text(test, "expected"));
			}
		}
		checkNoMatch("鱼钩模板不重新翻译附魔Spiked Hook", "Spiked Hook", Surface.ITEM);
		checkNoMatch("勾号不绕过模板排除", "- Spiked Hook ✔", Surface.ITEM);
		check("正常鱼钩仍匹配", "§fCommon Hook", Surface.ITEM, "§f普通鱼钩");
		Map<String, JsonObject> miniature = Map.of("Fishing/GUI_Item/Excluded.json", JsonParser.parseString("""
			{"lines":[
			 {"id":"generic","text":"Test %s","zh":"测试 %s","exclude":["Test Name"],
			  "placeholders":[{"token":"%s","type":"category_name","example":"Other"}]},
			 {"id":"specific","text":"Test Name","zh":"专用译文"},
			 {"id":"reference","ref":"Fishing/GUI_Item/Excluded.json#generic"}
			]}
			""").getAsJsonObject());
		TranslationIndex isolated = TranslationLoader.compile(miniature);
		report("排除项只拒绝本模板,不阻止其他精确记录", "specific".equals(isolated.lookup(Surface.ITEM, "Test Name").id()), "exact wins");
		for (TranslationEntry entry : isolated.entries(Surface.ITEM)) {
			if (entry.id().equals("generic") || entry.id().equals("reference")) {
				report("排除项与ref使用相同原文边界 " + entry.id(), entry.match("Test Name") == null
					&& entry.match("Test Other") != null, entry.id());
			}
		}
	}

	/** A ref record's own exclude is never read (the target's is inherited); say so rather than ignore it. */
	private static void checkRefExclude(Map<String, JsonObject> files) {
		List<String> offenders = new ArrayList<>();
		for (Map.Entry<String, JsonObject> file : files.entrySet()) {
			for (JsonObject record : recordsOf(file.getValue())) {
				if (record.has("ref") && record.has("exclude")) offenders.add(file.getKey() + "#" + text(record, "id"));
			}
		}
		report("ref 记录不自带 exclude(引用方的排除项不会生效,应写在被引用记录上)", offenders.isEmpty(), String.join("; ", offenders));
	}

	/** Enchantment Guide coverage: complete paragraphs, name variants and the new bounded value shapes. */
	private static void checkEnchantmentGuide(Map<String, JsonObject> files, Path corpusRoot) throws Exception {
		Set<String> termKeys = new HashSet<>();
		List<String> duplicateTerms = new ArrayList<>();
		for (JsonElement element : files.get("_shared/Terms.json").getAsJsonArray("terms")) {
			JsonObject term = element.getAsJsonObject();
			List<String> types = new ArrayList<>();
			if (term.has("types")) {
				for (JsonElement type : term.getAsJsonArray("types")) types.add(type.getAsString());
			} else {
				types.add("*");
			}
			for (String type : types) {
				String key = type.toLowerCase(Locale.ROOT) + ":" + text(term, "en");
				if (!termKeys.add(key)) duplicateTerms.add(key);
			}
		}
		report("词表同一类型内没有重复精确英文键", duplicateTerms.isEmpty(), String.join("; ", duplicateTerms));
		List<String> nameSuffixes = new ArrayList<>(List.of("", " ✔", " ✖"));
		for (String tier : List.of("I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X")) {
			nameSuffixes.add(" " + tier);
			nameSuffixes.add(" " + tier + " ✔");
			nameSuffixes.add(" " + tier + " ✖");
		}
		List<String> nameFailures = new ArrayList<>();
		Set<String> checkedNames = new HashSet<>();
		// Independent vanilla allowlist: do not derive policy from the very translate flags under test.
		Set<String> vanillaNames = Set.of("Aqua Affinity", "Bane of Arthropods", "Blast Protection", "Depth Strider",
			"Efficiency", "Feather Falling", "Fire Aspect", "Fire Protection", "Flame", "Fortune", "Impaling",
			"Knockback", "Looting", "Luck of the Sea", "Lure", "Mending", "Piercing", "Power",
			"Projectile Protection", "Protection", "Punch", "Respiration", "Sharpness", "Silk Touch", "Smite",
			"Thorns", "Unbreaking");
		JsonObject names = files.get("Hub_General/GUI_Item/Enchantment_Names.json");
		for (JsonObject record : recordsOf(names)) {
			JsonObject source = resolveRef(record, files);
			String en = text(source, "text");
			boolean custom = !vanillaNames.contains(en);
			String zh = custom ? en : text(source, "zh");
			if (en.contains("%") || zh.isEmpty() || !checkedNames.add(en)) {
				continue;
			}
			for (String suffix : nameSuffixes) {
				String actual = Translator.translateLine(Component.literal(en + suffix), Surface.ITEM).getString();
				if (!(zh + suffix).equals(actual)) {
					nameFailures.add(en + suffix + " -> " + actual);
				}
			}
		}
		report("全部附魔基名I-X及勾叉结构", checkedNames.size() >= 140 && nameFailures.isEmpty(),
			"名称数=" + checkedNames.size() + "，每名变体=" + nameSuffixes.size() + "；"
				+ String.join("; ", nameFailures.stream().limit(8).toList()));
		for (String crop : List.of("Cacti", "Cane", "Carrot", "Cocoa", "Melon", "Moonflower", "Mushrooms",
			"Potato", "Pumpkin", "Rose", "Sunflower", "Warts", "Wheat")) {
			String en = "Turbo-" + crop;
			List<String> failures = new ArrayList<>();
			for (String suffix : nameSuffixes) {
				String actual = Translator.translateLine(Component.literal(en + suffix), Surface.ITEM).getString();
				if (!(en + suffix).equals(actual)) failures.add(en + suffix + " -> " + actual);
			}
			report("Turbo家族保持英文I-X及状态 " + en, failures.isEmpty(), String.join("; ", failures));
		}
		check("来源等级范围和高亮名称", "§7 - §6Ensnared Snail§7 (§aVI-VII§7)", Surface.ITEM,
			"§7 - §6缚网蜗牛§7 (§aVI-VII 级§7)");
		checkNoMatch("来源范围不接受NPC标签", "Bazaar (NPC)", Surface.ITEM);
		checkNoMatch("未知名称不因勾叉产生假命中", "Unverified Enchant VII ✔", Surface.ITEM);
		report("减号数值不当成列表项", LineShape.candidates(Surface.ITEM, "-25 Unknown").stream()
			.allMatch(range -> range.start() == 0), "只有带空格的列表短横线可以剥离");
		check("数字紧邻图标仍能正确捕获", "§7Grants §b+25\uE003 Intelligence§7.", Surface.ITEM,
			"§b\uE003 法力 +25§7。");
		check("农业时运保留实际字形而不是挖掘字形", "§7Grants §6+35\uE051 Moonflower Fortune§7.", Surface.ITEM,
			"§6\uE051 月光花时运 +35§7。");
		check("Timber统一为整树砍伐", "§7Grants §4+1\uE02E Timber§7.", Surface.ITEM,
			"§4\uE02E 整树砍伐 +1§7。");
		check("海洋生物几率alpha图标", "§7Grants §3+6\uE021 Sea Creature Chance§7.", Surface.ITEM,
			"§3\uE021 海洋生物几率 +6§7。");
		report("图标类型不吞数字和单词", !Pattern.matches(Capture.ICON.regex(), "25")
			&& !Pattern.matches(Capture.ICON.regex(), "Health") && Pattern.matches(Capture.ICON.regex(), "α")
			&& Pattern.matches(Capture.ICON.regex(), "\uE028"), "图标占位符必须由正则限定,不能等到捕获后再发现吞错数值");
		// Matching runs on the canonical spelling, where the pickaxe is punctuation and the ability-damage
		// mark is a Thai digit; a symbol-only class refused both and let the empty-icon template win.
		report("图标类型覆盖折算后不属于符号类别的字形", Pattern.matches(Capture.ICON.regex(), "⸕")
			&& Pattern.matches(Capture.ICON.regex(), "๑") && Pattern.matches(Capture.ICON.regex(), "᠅")
			&& Pattern.matches(Capture.ICON.regex(), "⫽") && !Pattern.matches(Capture.ICON.regex(), "a"),
			"Glyphs 把私用区图标折成 ⸕/๑ 这类非 Symbol 字符,匹配在折算后的文本上进行");
		check("技能伤害图标不被空图标模板吞进属性名", "§7Grants §a+5 §e Ability Damage§7.", Surface.ITEM,
			"§e 技能伤害 §a+5§7。");
		report("倍率转增量使用精确小数", "0.1".equals(Capture.MULTIPLIER_INCREASE.renderValue("1.1"))
			&& "0.5".equals(Capture.MULTIPLIER_INCREASE.renderValue("1.50"))
			&& "2".equals(Capture.MULTIPLIER_INCREASE.renderValue("3")), "遵守提升N-1倍,不产生浮点尾数");
		checkNoMatch("增量倍率拒绝小于1的减益", "Targets hit take 0.5x fire damage", Surface.ITEM);
		for (Map.Entry<String, String> name : Map.of("Expertise", "专精", "Cultivating", "耕耘",
			"Absorb", "吸收", "Champion", "冠军", "Hecatomb", "百牛祭", "Toxophilite", "弓术精通").entrySet()) {
			for (String suffix : List.of(" I", " I ✔", " I ✖")) {
				check("旧I级精确记录不截获 " + name.getKey() + suffix, "§9" + name.getKey() + suffix,
					Surface.ITEM, "§9" + name.getKey() + suffix);
			}
		}
		checkJoined("Wither首行变体保留伤害提升谓语", List.of(
			"§7Increases damage dealt to §8 Wither§7,",
			"§2 Undead §7and §f Skeletal§7 mobs by"),
			"§7对§8 凋灵§7、§2 亡灵§7和§f 骷髅§7类怪物造成的伤害提高 ");
		// Capture omits word-free lines, so these are deliberate synthetic tail values, NOT an
		// assertion that a particular percentage was present in the missing-text log. The actual
		// first two lines above must retain all prose without pretending the tail repeats 'mobs by'.
		for (String percentage : List.of("5", "40", "50", "62.5")) {
			String raw = "§a" + percentage + "%§7.";
			checkNoMatch("纯百分比尾行不引入通吃模板 " + percentage, raw, Surface.ITEM);
			check("纯百分比尾行保留数值颜色 " + percentage, raw, Surface.ITEM, raw);
		}
		check("Growth详情标题仅翻通用文字", "Enchant Item ➜ Growth", Surface.GUI_TITLE, "附魔物品 ➜ Growth");
		check("Experience详情标题仅翻通用文字", "Enchant Item ➜ Experience", Surface.GUI_TITLE, "附魔物品 ➜ Experience");
		for (String custom : List.of("Bank", "Inferno", "Compact", "Scavenger", "Wisdom", "Ice Cold", "The One", "Green Thumb")) {
			report("专属名不通过全局词表重新翻译 " + custom,
				Translator.index().terms().translate("enchantment_name", custom) == null, custom);
			check("专属附魔经验折扣 " + custom, "§9" + custom + " §7Exp Discount §a(-25%)", Surface.ITEM,
				"§9" + custom + "§7 附魔经验折扣 §a(-25%)");
			check("专属名短横线和勾号保留 " + custom, "§7- §d§l" + custom + " V §a✔", Surface.ITEM,
				"§7- §d§l" + custom + " V §a✔");
		}
		check("原版Knockback保留官方译名", "§9Knockback II", Surface.ITEM, "§9击退 II");
		check("原版Lure保留官方译名", "§9Lure V", Surface.ITEM, "§9饵钓 V");
		check("原版Luck of the Sea保留官方译名", "§9Luck of the Sea VI", Surface.ITEM, "§9海之眷顾 VI");

		Path casesPath = corpusRoot.toAbsolutePath().getParent().resolve("tests/resources/enchantment-guide-cases.json");
		JsonObject fixture;
		try (BufferedReader reader = Files.newBufferedReader(casesPath, StandardCharsets.UTF_8)) {
			fixture = JsonParser.parseReader(reader).getAsJsonObject();
		}
		for (JsonElement element : fixture.getAsJsonArray("cases")) {
			JsonObject test = element.getAsJsonObject();
			List<TranslationEntry.Matched> joined = new ArrayList<>();
			String error = null;
			for (JsonElement input : test.getAsJsonArray("source")) {
				Translator.Result result = Translator.translate(Component.literal(input.getAsString()), Surface.ITEM);
				if (!result.matched() || result.entry().continuation() != !joined.isEmpty()) {
					error = input.getAsString() + "：未匹配或首尾行标记错误";
					break;
				}
				joined.add(new TranslationEntry.Matched(result.entry(), result.matchedCore(), result.match()));
			}
			Component drawn = error == null ? TranslationEntry.renderJoined(joined, Translator.index().terms()) : null;
			String actual = error != null ? error : truthy(test, "legacy") ? legacy(drawn) : drawn.getString();
			String expected = text(test, "expected");
			report("Guide 整段: " + text(test, "name"), error == null && expected.equals(actual),
				"期望 [" + expected + "] 实际 [" + actual + "]");
		}
	}

	/** The September capture JSON adds live colour boundaries and real multi-line lore, not just chat. */
	private static void checkCaptureRound() {
		check("船舶任务确认选项不套用理解教学的答复", "Select an option: [Yep!] ", Surface.CHAT,
			"请选择: [是的!] ");
		for (String coins : List.of("89.5", "10,000")) {
			check("死亡损失措辞 " + coins, "You died and lost " + coins + " coins!", Surface.CHAT,
				"你因死亡损失了 " + coins + " 硬币!");
		}
		for (String level : List.of("12", "24")) {
			check("伐木入岛等级 " + level, "You must be at least Foraging Level " + level + " to join this island!",
				Surface.CHAT, "伐木等级至少达到 " + level + " 才能进入此岛屿!");
		}
		for (String material : List.of("Obsidian", "Diamonds")) {
			String chinese = material.equals("Obsidian") ? "黑曜石" : "钻石";
			check("采集任务聊天 " + material, "  §fCollect " + material, Surface.CHAT, "  §f收集" + chinese);
			check("采集任务侧栏 " + material, "§eCollect " + material, Surface.SCOREBOARD, "§e收集" + chinese);
			check("采集任务BossBar " + material, "§fObjective: §eCollect " + material, Surface.BOSS_BAR,
				"§f目标: §e收集" + chinese);
		}
		checkNoMatch("玩家自定义船名1234不作固定标题", "1234", Surface.GUI_TITLE);
		checkNoMatch("玩家自定义船名任意内容不套用船舶标题", "My Tiny Boat 2026", Surface.GUI_TITLE);
		check("实验台 RNG 计量表来源名", "§dExperimentation Table RNG Meter", Surface.ITEM,
			"§d实验台 RNG 计量表");
		check("猎手 RNG 计量表专名保留", "§dRevenant Horror RNG Meter", Surface.ITEM,
			"§dRevenant Horror RNG 计量表");
		check("实验难度 Beginner", "§7Stakes: §bBeginner", Surface.ITEM, "§7难度: §b入门");
		check("实验难度 Supreme", "§7Stakes: §6Supreme", Surface.ITEM, "§7难度: §6至高");
		check("实验难度 Transcendent", "§7Stakes: §dTranscendent", Surface.ITEM, "§7难度: §d超凡");
		check("实验物品名 Beginner", "§bBeginner Experiment", Surface.ITEM, "§b入门实验");
		check("实验物品名 Transcendent", "§dTranscendent Experiment", Surface.ITEM, "§d超凡实验");
		check("实验物品名 Metaphysical", "§5Metaphysical Experiment", Surface.ITEM, "§5玄奥实验");
		check("Superpairs 附魔经验范围保留两个 k", "§33.5k-50k Enchanting Exp", Surface.ITEM,
			"§33.5k-50k 附魔经验");
		check("Superpairs 附魔经验单值保留末尾 k", "§35k Enchanting Exp", Surface.ITEM,
			"§35k 附魔经验");
		check("集市小写搜索词标题", "Bazaar ➜ \"bottle\"", Surface.GUI_TITLE, "集市 ➜ \"bottle\"");
		check("集市带空格搜索词标题", "Bazaar ➜ \"bottle cap\"", Surface.GUI_TITLE,
			"集市 ➜ \"bottle cap\"");
		check("收藏品返回按钮不把 To 当成名称", "§7To Ender Pearl Collection", Surface.ITEM,
			"§7返回末影珍珠收藏品");
		check("收藏品返回按钮复数类别", "§7To Combat Collections", Surface.ITEM, "§7返回战斗收藏品");
		check("收藏品单数标题复用分类模板", "Bone Collection", Surface.GUI_TITLE, "骨头收藏品");
		check("收藏品奖励标题保留等级", "Ender Pearl VIII Rewards", Surface.GUI_TITLE, "末影珍珠 VIII 奖励");
		check("腐肉收藏品进度词表", "§7Progress to Rotten Flesh IV: §e59.4§6%", Surface.ITEM,
			"§7腐肉 IV 档进度: §e59.4§6%");
		check("末影珍珠收藏品进度补 raw 用途", "§7Progress to Ender Pearl I: §e22§6%", Surface.ITEM,
			"§7末影珍珠 I 档进度: §e22§6%");
		check("小人配方复用聊天模板及颜色", "  §9Enderman Minion §7Recipes", Surface.ITEM,
			"  §9末影人小人§7配方");
		check("宠物配方不把 Recipe 吞进宠物名", "  §7[Lvl 1] §fSkeleton §7Recipe", Surface.ITEM,
			"  §7[1 级] §f骷髅§7宠物配方");
		check("宠物配方复数与不同等级", "§7[Lvl 25] §9Spider §7Recipes", Surface.ITEM,
			"§7[25 级] §9蜘蛛§7宠物配方");
		check("普通宠物名继续查 mob_name", "§7[Lvl 100] §fBee", Surface.ITEM, "§7[100 级] §f蜜蜂");
		check("猫头鹰宠物用途补全", "§7[Lvl 100] §6Owl", Surface.ITEM, "§7[100 级] §6猫头鹰");
		check("已知自造宠物名仍保留", "§7[Lvl 100] §6Bal", Surface.ITEM, "§7[100 级] §6Bal");
		check("原版附魔折扣按既定译名", "§9Smite §7Exp Discount §a(-25%)", Surface.ITEM,
			"§9亡灵杀手§7附魔经验折扣 §a(-25%)");
		check("两词附魔名作为完整值", "§9Silk Touch §7Exp Discount §a(-10%)", Surface.ITEM,
			"§9精准采集§7附魔经验折扣 §a(-10%)");
		check("专属附魔折扣保留英文名称", "§9Infinite Quiver §7Exp Discount §a(-25%)", Surface.ITEM,
			"§9Infinite Quiver§7 附魔经验折扣 §a(-25%)");
		report("附魔专用词表不扩大普通值或物品名范围",
			Translator.index().terms().translate("raw", "Smite") == null
				&& Translator.index().terms().translate("enchantment_name", "Experience") == null
				&& Translator.index().terms().translate("item_name", "Rotten Flesh") == null,
			"只在指定附魔语境里查名称,商品原名仍受保护");
		check("收藏品技能经验保留数值颜色", "  §8+§320,000 §7Combat Experience", Surface.ITEM,
			"  §8+§320,000 §7战斗经验");
		check("箭袋奖励调整语序仍保色", "§8+§79 §aQuiver §7Slots", Surface.ITEM,
			"§a箭袋 §8+§79 个槽位");
		checkTooltipName("抓钩不再误入鱼钩模板", "§aGrappling Hook", "§a抓钩");
		checkTooltipName("抓钩仅显示译名", "§aGrappling Hook", "§a抓钩");
		check("带图标鱼钩不把图标吞进名称", "§cථ Puddle Jumper Hook", Surface.ITEM,
			"§cථ 水坑跃者鱼钩");
		check("分色鱼线不把图标吞进名称", "§9ꨃ §aSpeedy Line", Surface.ITEM,
			"§9ꨃ §a迅捷鱼线");
		checkJoined("抓钩说明不残留第二行", List.of("§7Travel around in style using this", "§7Grappling Hook."),
			"§7用这把抓钩潇洒地穿梭四方。");
		check("抓钩冷却兼容服务器错误单数", "§82 Second Cooldown", Surface.ITEM, "§8冷却时间: 2 秒");
		check("抓钩冷却兼容复数", "§83 Seconds Cooldown", Surface.ITEM, "§8冷却时间: 3 秒");
		checkJoined("收藏品未发现说明不重复奖励尾句", List.of("§7Find this item to add it to your",
			"§7collection and unlock collection", "§7progress and rewards!"),
			"§7找到此物品即可将它加入收藏品,并解锁其进度与奖励!");
		checkJoined("收藏品查看说明共享尾行不丢字", List.of("§7View all your §aBone Collection", "§7progress and rewards!"),
			"§7查看你的全部§a骨头收藏品§7进度与奖励!");
		checkJoined("青金石小人离线说明完整合并", List.of("§7Requires an open area to place lapis",
			"§7ore. Minions also work when you are", "§7offline!"),
			"§7需要一片可放置青金石矿石的开阔区域。你离线时小人也会继续工作!");
		checkJoined("煤炭小人共用尾行不重复离线说明", List.of("§7Requires an open area to place coal",
			"§7ore. Minions also work when you are", "§7offline!"),
			"§7需要一片可放置煤矿石的开阔区域。你离线时小人也会继续工作!");
		checkNoMatch("自动宠物模板仍不吞未知 The 名称", "The Unverified Object", Surface.ITEM);
		check("The One 保留英文和粗体", "§d§lThe One V", Surface.ITEM, "§d§lThe One V");
		checkJoined("自动宠物农业竞赛长行仍然可用", List.of("§7The §dJacob's Farming Contest", "§7event starts."),
			"§dJacob 的农业竞赛§7活动开始。");
		check("重铸中文与加成之间不夹空格", "§9Magnetic Bonus", Surface.ITEM, "§9磁力加成");
		check("远古重铸加成名称", "§9Ancient Bonus", Surface.ITEM, "§9远古加成");
		check("Fabled 重铸加成名称", "§9Fabled Bonus", Surface.ITEM, "§9虚幻加成");
		checkNoMatch("未核实 Bonus 标题不再由宽泛重铸模板吞掉", "§9Unverified Bonus", Surface.ITEM);
		check("Undead 重铸沿用亡灵", "§9Undead Bonus", Surface.ITEM, "§9亡灵加成");
		checkNoMatch("Composter 旧模板不吞陌生效果尾行", "§7consumed Potion by §a50%§7.", Surface.ITEM);
		checkNoMatch("Composter 旧模板不吞属性效果尾行", "§ePickaxe Ability §7by §a+10%§7.", Surface.ITEM);
		checkNoMatch("Composter 旧模板不吞特殊狂热末影人尾行", "§7special zealot by §52%§7.", Surface.ITEM);
		check("属性菜单动作使用精确记录", "§eClick to swap to the Attribute Menu!", Surface.ITEM,
			"§e点击切换至属性菜单!");
		check("批量吸收动作使用精确记录", "§eClick to mass Syphon!", Surface.ITEM, "§e点击批量吸收!");
		checkNoMatch("未知 Click to 动作不再由宽模板吞掉", "§eClick to unverified action!", Surface.ITEM);
		check("Overflow Mana 完整实测后翻译技能名并保留尾空格", "§6Ability: Overflow Mana ", Surface.ITEM,
			"§6技能: 溢出法力 ");
		checkNoMatch("未知技能标题不再由宽模板吞掉", "§6Ability: Unverified Effect ", Surface.ITEM);
		// A raw "Level %s" used to swallow the Combat Merchant's wrapped lore line as an HOTM level.
		check("山心天赋单个等级", "§7Level §a5", Surface.ITEM, "§7等级 §a5");
		check("山心天赋等级进度", "§7Level §a1/10", Surface.ITEM, "§7等级 §a1/10");
		checkNoMatch("等级模板不吞掉怪物等级的整句", "§7Level §a1 §7monsters will no longer", Surface.ITEM);
		// "%s Sword" used to answer every custom sword name as "<name> 剑".
		check("亡灵剑是精确记录", "§fUndead Sword", Surface.ITEM, "§f亡灵剑");
		check("已收录剑名整名匹配，不截断自造前缀", "§5Wither Cloak Sword", Surface.ITEM, "§5凋灵披风剑");
		check("已收录重铸剑名按完整名称翻译", "§5Heroic Wither Cloak Sword", Surface.ITEM, "§5英勇 凋灵披风剑");
		checkNoMatch("未知重铸剑名不被宽泛模板截断", "§5Heroic Unverified Example Sword", Surface.ITEM);
		checkNoMatch("同名谷仓与牲畜棚入口不全局误译", "§aThe Barn", Surface.ITEM);
		// Smite in the enchant table wraps as "Wither," + "Skeletal and Undead mobs by 5%." - the generic
		// family tail captured the whole "Skeletal and Undead" as one family and left it in English.
		checkJoined("凋灵首行接骷髅亡灵尾行带百分比", List.of(
			"§7Increases damage dealt to §8\uE085 Wither§7,", "§f\uE081 Skeletal §7and §2\uE084 Undead§7 mobs by §a5%§7."),
			"§7对§8\uE085 凋灵§7、§f\uE081 骷髅§7和§2\uE084 亡灵§7类怪物造成的伤害提高 §a5%§7。");
		checkJoined("凋灵首行接骷髅亡灵尾行不带百分比", List.of(
			"§7Increases damage dealt to §8\uE085 Wither§7,", "§f\uE081 Skeletal §7and §2\uE084 Undead§7 mobs by"),
			"§7对§8\uE085 凋灵§7、§f\uE081 骷髅§7和§2\uE084 亡灵§7类怪物造成的伤害提高 ");
		check("战利品共享碎片沿用中文语序和词表", "§e§lLOOT SHARE §fYou received a Lapis Zombie Shard for assisting §7michele27op§f!",
			Surface.CHAT, "§e§l战利品共享: §f你协助 §7michele27op§f 击杀，获得了青金石僵尸碎片!");
		check("战利品共享未知碎片名保留英文并补空格", "§e§lLOOT SHARE §fYou received a Unverified Mob Shard for assisting §7michele27op§f!",
			Surface.CHAT, "§e§l战利品共享: §f你协助 §7michele27op§f 击杀，获得了 Unverified Mob 碎片!");
		check("猎手彩蛋沿用寻兔行动的冒号前缀", "§d§lHOPPITY'S HUNT §dYou found a §cHitman Egg§d!", Surface.CHAT,
			"§d§lHoppity 的寻兔行动: §d你找到了一枚§c猎手彩蛋§d!");
		check("集市每组价格未知沿用既有标签", "§7Stack price: §8N/A", Surface.ITEM, "§7每组价格: §8暂无");
		check("地牢稀有度行的弓", "§6§lEPIC DUNGEON BOW", Surface.ITEM, "§6§l史诗地牢弓");
		check("地牢稀有度行的斧", "§a§lUNCOMMON DUNGEON AXE", Surface.ITEM, "§a§l罕见地牢斧");
		check("原版木剑用官方译名", "§fWooden Sword", Surface.ITEM, "§f木剑");
		check("终端里的原版灰色染料", "§fGray Dye", Surface.ITEM, "§fGray 染料");
		check("空岛染料名仍保留英文", "§aNyanza Dye", Surface.ITEM, "§aNyanza 染料");
		check("亡灵剑带数量", "§fUndead Sword §8x1", Surface.ITEM, "§f亡灵剑 §8x1");
		checkNoMatch("自造剑名带数量不再被截断", "§9Gentle Dreadlord Sword §8x1", Surface.ITEM);
		checkWidgets("饰品袋经验来源补全", "§b+3 SkyBlock XP §7(Accessory Bag)§b (53/100)",
			"§b+3 空岛经验 §7(饰品袋)§b (53/100)");
		check("符文制作技能说明不夹英文", "§7fuse runes to earn Runecrafting EXP!", Surface.ITEM,
			"§7熔合符文，获得符文制作经验!");
		check("三怪人保留两个逻辑断言", "[NPC] Melrose: My chest has the reward and I'm telling the truth!", Surface.CHAT,
			"[NPC] Melrose: 奖励在我的箱子里,我说的可是真话!");
		check("三怪人指认的人名可变且不改名", "They are both telling the truth, the reward is in §cHope's §fchest!",
			Surface.CHAT, "他们俩说的都是真话,奖励在§c Hope§f 的箱子里!");
		check("狂信徒斗士死亡广播", "§c☠ §bMining§7 was killed by Zealot Bruiser.", Surface.CHAT,
			"§c☠ §bMining§7 被狂热末影人 - 斗士杀死了。");
		check("地牢图鉴怪物名", "Scared Skeleton XV ➡ XVI", Surface.CHAT, "惊恐骷髅 XV ➡ XVI");
		check("图鉴硬币奖励去掉汉字之间的空格", "§8+§62% §aScared Skeleton §7coins", Surface.CHAT,
			"§8+§62% §a惊恐骷髅§7掉落的硬币");
		check("地牢技能名与专有 Boss 名分开", "Scarf's Soul Sand Blizzard hit you for 1,978.2 true damage.", Surface.CHAT,
			"Scarf 的灵魂沙暴命中了你，造成 1,978.2 点真实伤害。");
		check("召唤末影龙的紫色名称", "§fSummon the §5Ender Dragon§f!", Surface.CHAT, "§f召唤§5末影龙§f!");
		check("力量巨龙碎片使用精确物品名", "§6Power Dragon Shard", Surface.ITEM, "§6力量巨龙碎片");
		check("巅峰巨龙碎片使用精确物品名", "§6Apex Dragon Shard", Surface.ITEM, "§6巅峰巨龙碎片");
		check("巨龙之爪使用精确物品名", "Dragon Claw", Surface.ITEM, "巨龙之爪");
		checkNoMatch("未知巨龙碎片不再由宽模板吞掉", "Unverified Dragon Shard", Surface.ITEM);
		check("绯红城区域标题统一译名", "Scarleton", Surface.MISC, "绯红城");
		check("龙尾镇区域标题统一译名", "Dragontail", Surface.MISC, "龙尾镇");
		check("末地动作栏区域名称复用地点词表", "§7 §8Void Slate", Surface.ACTION_BAR,
			"§7 §8虚空石台");
		check("Galatea 动作栏区域名称复用地点词表", "§7 §bTangleburg's Path", Surface.ACTION_BAR,
			"§7 §b藤蔓堡小径");
		check("实机绯红岛区域任务保留颜色", "§7   ■ §fFight the §5§lMage Outlaw§f.", Surface.CHAT,
			"§7   ■ §f击败§5§l法师匪徒§f。");
		check("Wiki 区域任务在无颜色证据时仍按正文匹配", "   ■ Visit the Dojo.", Surface.CHAT,
			"   ■ 前往道场。");
		check("Tyzzo 龙族祭坛介绍按中文语序重排颜色", "§fSacrifice your items at this §cDraconic Altar §fto obtain §dDragon Essence §fand special items.",
			Surface.CHAT, "§c在这座龙族祭坛§f献祭物品,即可获得§d巨龙精华§f和特殊物品。");
		check("Tyzzo 巨龙精华商店介绍保留分色", "§fYou can then exchange this Essence with me for §dspecial perks §fthat will aid you in your quest to slay the mighty Dragons.",
			Surface.CHAT, "§f之后,你可以拿这些精华来找我兑换§d特殊天赋§f,它们会助你讨伐强大的巨龙。");
		check("蛞蝓图鉴单行横幅保留重置与等级颜色", "§6§lBESTIARY §r§b§lSlug §7§bI", Surface.CHAT,
			"§6§l生物图鉴 §b§l蛞蝓 §bI");
		check("育母蜘蛛已现身状态保留红色", " Broodmother: §4Alive!", Surface.TABLIST,
			" 育母蜘蛛: §4已现身!");
		check("育母蜘蛛已击杀状态保留黄色", " Broodmother: §eSlain", Surface.TABLIST,
			" 育母蜘蛛: §e已被击杀");
		check("未领取的等级奖励保留数量颜色", "§aYou have §b1 §aunclaimed leveling reward!", Surface.CHAT,
			"§a你有 §b1 份§a未领取的等级奖励!");
		check("等级奖励查看提示", "§eClick here to view it!", Surface.CHAT, "§e点击此处查看!");
		check("符文制作经验奖励", "Runecrafting: +168 XP", Surface.CHAT, "符文制作: +168 经验");
		check("David 战斗狩猎里程碑", "DAVID: You reached Milestone 10 in Combat Hunts!", Surface.CHAT,
			"DAVID: 你在战斗狩猎中达到了里程碑 10!");
		check("David 属性菜单里程碑", "DAVID: You reached Milestone 10 in Attribute Menu!", Surface.CHAT,
			"DAVID: 你在属性菜单中达到了里程碑 10!");
		checkComponent("末影龙出现横幅保留图标、动态名称与公告颜色",
			CaptureReplay.decode("§#AA00AA☬ §#FF55FF§lThe §c§lWise Dragon§#FF55FF§l has spawned!"), Surface.CHAT,
			"§5☬ §c§l智慧巨龙§d§l 出现了!");
		check("最后一只召唤之眼保留玩家名与进度颜色",
			"§5☬ §aMarinaSaltWater §dplaced a Summoning Eye! Brace yourselves! §7(§a8§7/§a8§7)",
			Surface.CHAT, "§5☬ §aMarinaSaltWater§d 放置了最后一只召唤之眼! 准备迎战! §7(§a8§7/§a8§7)");
		check("绯红岛法师计数按中文语序重排颜色", "§c0§7/§a4§f Mages", Surface.SCOREBOARD,
			"§f法师: §c0§7/§a4");
		check("Tab 效果命令保留金色", "§7Use \"§6/effects§7\" to see them!", Surface.TABLIST,
			"§7输入 \"§6/effects§7\" 查看!");
		check("Lumina 园艺锄名称与数量分色", "§9Advanced Gardening Hoe §8x1", Surface.ITEM,
			"§9进阶园艺锄 §8x1");
		check("访客南瓜灯数量前缀保持深灰", "§fJack o' Lantern §8x512", Surface.ITEM,
			"§f南瓜灯 §8x512");
		check("区域等级警告只加粗前缀", "§c§lBE CAREFUL! §cYou're below the recommended Combat Level for this zone!",
			Surface.CHAT, "§c§l小心! §c你的战斗等级低于此区域的建议等级!");
		String ranking = "§e§l1st Damager §7- §b[MVP§f+§b] Lynn0526§f §7- §e7,633,673";
		check("伤害榜灰色分隔符不继承名次粗体", ranking, Surface.CHAT,
			"§e§l伤害第 1 名§7 - §b[MVP§f+§b] Lynn0526§7 - §e7,633,673");
		checkColourLoss("伤害榜实测不再损失颜色", "1st Damager - [MVP+] Lynn0526 - 7,633,673", ranking, Surface.CHAT, false);
		check("手机不可添加联系人的图标高亮", "§7[§b✆§7] You cannot add this NPC as a contact...", Surface.CHAT,
			"§7[§b✆§7] 无法将这位 NPC 添加为联系人……");
		check("水晶残核设置重置标题", "§cReset All Crystal Hollows Settings", Surface.ITEM, "§c重置水晶残核的所有设置");
		checkJoined("水晶残核重置说明与旧尾行合并", List.of("§7Reset all Crystal Hollows Tablist",
			"§7Widget settings back to their default."), "§7将水晶残核的所有 Tab 列表小部件设置恢复默认值。");
		check("矮人矿山重置模板继续匹配", "Click to reset ALL Dwarven Mines settings!", Surface.ITEM,
			"点击重置矮人矿山的所有设置!");
		check("带页码的小部件区域标题", "(1/2) Widgets in Crystal Hollows", Surface.GUI_TITLE, "(1/2) 水晶残核小部件");
		check("小部件启用状态分色", "§7Currently: §aENABLED", Surface.ITEM, "§7当前: §a已启用");
		check("Taylor Collection 不是资源收藏品", "§aTaylor's Collection", Surface.ITEM, "§aTaylor 的常驻系列");
		checkJoined("Taylor 新品与返场颜色跨行保留", List.of("§7Every season, §bTaylor §7offers a",
			"§7selection of §6new §7and §areturning §7items", "§7for sale in a season-long bundle."),
			"§7每个季节,§bTaylor§7 都会推出季节礼包,内含§6新品§7与§a返场§7商品,整季开放购买。");
		checkJoined("Taylor 返场政策保留日期和红色否定", List.of("§7Starting §bWinter 2024§7, bundles will",
			"§7contain items that can return in", "§7future seasons. Previous §bbundle",
			"§7items §cwill not §7be returning in future", "§7bundles."),
			"§7从 §b2024 年冬季§7起,礼包中的商品将有机会在未来的季节返场。此前的§b礼包§7商品§c不会§7在今后的礼包中返场。");
		checkJoined("Taylor 常驻系列说明不残留英文尾行", List.of("§7Crafted by §aTaylor §7herself, these",
			"§7cosmetics will always be available in", "§7her collection."),
			"§7这些装饰品由§a Taylor§7 亲手制作,始终在她的常驻系列中出售。");
		check("Taylor 礼包现实季节不是空岛历", "§7Current bundle: §eSummer Bundle", Surface.ITEM,
			"§7当前礼包: §e夏季礼包");
		check("Taylor 剩余天数兼容单数", "§7Ends in: §61 Day", Surface.ITEM, "§7距结束: §61 天");
	}

	/** Capture examples that used to pass static coverage while rendering wrongly or not at all. */
	private static void checkHandoffIntegration() {
		checkProbe("Probe 无整行记录时仍翻译熔岩泉委托", " §fLava Springs Mithril: §e57.6%",
			Surface.TABLIST, " §f熔岩泉 - 秘银: §e57.6%");
		checkProbe("Probe 皇家矿区委托", " §fRoyal Mines Titanium: §c0%",
			Surface.TABLIST, " §f皇家矿区 - 钛: §c0%");
		checkProbe("Probe 上层矿区委托", " §fUpper Mines Mithril: §c0%",
			Surface.TABLIST, " §f上层矿区 - 秘银: §c0%");
		checkProbe("Probe 壁垒采石场委托", " §fRampart's Quarry Titanium: §c0%",
			Surface.TABLIST, " §f壁垒采石场 - 钛: §c0%");
		checkProbe("Probe 未覆盖原文仍可见", "§5Unverified Example Object",
			Surface.ITEM, "§5Unverified Example Object");
		checkProbe("Probe 附魔列表保留专属英文名称", "§9Protection V, Growth I",
			Surface.ITEM, "§9保护 V, Growth I");
		checkProbe("Probe 动作栏部件与运行时一致",
			"§62,610/2,235\uE010     §7\uE067 §bDwarven Base Camp     §265,321/100k Drill Fuel",
			Surface.ACTION_BAR, "§62,610/2,235\uE010     §7\uE067 §b矮人营地     §265,321/100k 钻头燃料");

		check("升级聊天复用宠物经验奖励", "     §fGain §816➜§a17%§f extra pet exp.", Surface.CHAT,
			"     §f宠物经验额外增加 §816➜§a17%§f。");
		check("升级聊天复用经验分享奖励", "   §8+§fGain §83.2➜§a3.4% §fExp Share rate.", Surface.CHAT,
			"   §8+§f经验分享比例提高 §83.2➜§a3.4%§f。");
		check("抢夺折扣不冒充 Experience 附魔", "    §9Looting §7Exp Discount §a(-25%)", Surface.CHAT,
			"    §9抢夺§7附魔经验折扣 §a(-25%)");
		check("Experience 附魔折扣与新名称同步", "  §9Experience §7Exp Discount §a(-25%)", Surface.ITEM,
			"  §9Experience §7附魔经验折扣 §a(-25%)");

		check("附魔材料名不能吞掉配方后缀", "  §aEnchanted Cobblestone §7Recipe", Surface.ITEM,
			"  §a附魔圆石§7配方");
		check("附魔配方复数与另一种材料", "§aEnchanted Iron Ingot §7Recipes", Surface.ITEM,
			"§a附魔铁锭§7配方");
		check("经验瓶配方沿用原版译名", "  §fExperience Bottle §7Recipe", Surface.ITEM,
			"  §f经验瓶§7配方");
		check("勘探护甲部件配方", "  §aProspecting Helmet §7Recipe", Surface.ITEM,
			"  §a勘探头盔§7配方");
		check("快速升级是按钮不是小人种类", "§aQuick-Upgrade Minion", Surface.ITEM, "§a快速升级小人");
		check("极冰收藏品门槛不能吞掉 Requires", "§cRequires Glacite Collection III", Surface.ITEM,
			"§c需要极冰收藏等级 III");
		check("钨收藏品门槛等级可变", "§cRequires Tungsten Collection IV", Surface.ITEM,
			"§c需要钨收藏等级 IV");
		check("收藏品进度只扩展完整金锭词条", "§7Progress to Gold Ingot VIII: §e56.5§6%", Surface.ITEM,
			"§7金锭 VIII 档进度: §e56.5§6%");
		check("共用进度行仍能翻译宾果目标", "§7Progress to Agricultural Revolution I: §e0§6%", Surface.ITEM,
			"§7农业革命 I 档进度: §e0§6%");
		report("词表不扩展短词或玩家物品占位符",
			Translator.index().terms().translate("raw", "Wall") == null
				&& Translator.index().terms().translate("raw", "March") == null
				&& Translator.index().terms().translate("item_name", "Gold Ingot") == null,
			"只扩展无歧义的完整材料名，不放宽通用短词和 item_name");
		report("SkyBlock 专属附魔按约定保留原文",
			"Ender Slayer".equals(Translator.index().terms().translate("enchantment_name", "Ender Slayer"))
				&& "Cubism".equals(Translator.index().terms().translate("enchantment_name", "Cubism"))
				&& "Woodsplitter".equals(Translator.index().terms().translate("enchantment_name", "Woodsplitter")),
			"仅原版附魔名称汉化");
		report("指南物品名只复用语料已有译名",
			"僵尸帽".equals(Translator.index().terms().translate("guide_item_name", "Zombie Hat"))
				&& "英勇 Bonzo 的法杖".equals(Translator.index().terms().translate("guide_item_name", "Heroic Bonzo's Staff"))
				&& "巨人之剑 ✪✪✪".equals(Translator.index().terms().translate("guide_item_name", "Giant's Sword ✪✪✪"))
				&& Translator.index().terms().translate("guide_item_name", "Unverified Item") == null
				&& "超级催化剂".equals(Translator.index().terms().translate("guide_item_name", "Hyper Catalyst"))
				&& "沉重头盔".equals(Translator.index().terms().translate("guide_item_name", "Heavy Helmet"))
				&& Translator.index().terms().translate("item_name", "Zombie Hat") == null,
			"精确收录名、重铸前缀与星级可继承,未收录名及普通 item_name 不猜译");

		for (String rebound : List.of("3", "9")) {
			checkJoined("荆棘概率与反伤比例 " + rebound, List.of(
				"§7Grants a §a50% §7chance to rebound §a" + rebound + "%",
				"§7of damage dealt back at the attacker."),
				"§7有 §a50% §7的概率向攻击者反弹所受伤害的 §a" + rebound + "%§7。");
		}
		for (String chance : List.of("2.1", "7")) {
			checkJoined("疯钛三行成句 " + chance, List.of(
				"§7When mining §2Mithril Ore§7, you have a",
				"§a" + chance + "% §7chance to convert the block", "§7into §fTitanium Ore§7."),
				"§7开采§2秘银矿石§7时,有 §a" + chance + "% §7的概率将方块转化成§f钛矿石§7。");
		}
		check("熔炉槽位单数", "§8+§a1 Forge Slot", Surface.ITEM, "§8+§a1 个熔炉槽位");
		check("熔炉槽位复数", "§8+§a2 Forge Slots", Surface.ITEM, "§8+§a2 个熔炉槽位");
		check("山心完整代币提示的红色不被名词吞掉",
			"§cYou don't have enough §5Token of the Mountain!", Surface.LORE, "§5山心代币§c不足!");
		check("Front Loaded 固定三倍按增量表述", " §8■ §d3x Gemstone Powder", Surface.ITEM,
			" §8■ §d宝石粉末获取量提升 2 倍");
		check("Daily Grind 低等级奖励", "§2Dwarven Mines§7: §a+1,500 §2Mithril Powder", Surface.ITEM,
			"§2矮人矿山§7: §a+1,500 §2秘银粉末");
		check("Daily Grind 高等级及另一种粉末", "§5Crystal Hollows§7: §a+5,000 §dGemstone Powder", Surface.ITEM,
			"§5水晶残核§7: §a+5,000 §d宝石粉末");
		checkJoined("宝石粉末十段跨行语序与颜色", List.of(
			"§7Obtain §dGemstone Powder §7by mining", "§dGemstones §7and opening §6Treasure",
			"§6Chests §7in the §5Crystal Hollows§7."),
			"§7开采§d宝石§7并打开§5水晶残核§7中的§6宝箱§7,即可获得§d宝石粉末§7。");
		checkJoined("秘银粉末说明结尾恢复灰色", List.of(
			"§7Obtain §2Mithril Powder §7by mining and", "§7taking part in events in the §2Dwarven", "§2Mines§7."),
			"§7通过挖矿并参与§2矮人矿山§7中的活动来获得§2秘银粉末§7。");
		checkJoined("代币解锁说明句号不染紫", List.of(
			"§8Unlock more §5Token of the Mountain", "§8by leveling up your Heart of the", "§8Mountain tiers."),
			"§8提升山峦之心层级可解锁更多§5山心代币§8。");
		check("抗热说明沿用炎热值且正文不染红",
			"§c Heat Resistance §7decreases how quickly §c Heat §7builds up. For every §c1 Heat Resistance "
				+ "§7you have, §c Heat §7builds up §a1% §7slower.", Surface.CHAT,
			"§7每拥有 §c1 抗热§7,§c 炎热值§7的积累速度就会降低 §a1%§7。");
		for (int days : List.of(1, 3)) {
			checkJoined("Kat 照顾天数变体 " + days, List.of(
				"§7Kat will take care of your §fRock §7for §9" + days,
				"§9" + (days == 1 ? "day" : "days") + "§7 then its §9rarity§7 will be upgraded!"),
				"§7Kat 会照顾你的§f石头宠物 §9" + days + " 天§7,之后它的§9稀有度§7会提升!");
		}
	}

	private static void checkProbe(String name, String input, Surface surface, String expected) {
		String actual = legacy(Probe.draw(Component.literal(input), surface));
		report(name, expected.equals(actual), "期望 [" + expected + "] 实际 [" + actual + "]");
	}

	/** A tab-list row, which is a label and a value rather than one sentence. */
	private static void checkRow(String name, String input, String expected) {
		String actual = legacy(Translator.translateRow(Component.literal(input), Surface.TABLIST));
		report(name, expected.equals(actual), "期望 [" + expected + "] 实际 [" + actual + "]");
	}

	/** The action bar, which goes through the widget split rather than a single lookup. */
	private static void checkWidgets(String name, String input, String expected) {
		String actual = legacy(Translator.translateWidgets(Component.literal(input), Surface.ACTION_BAR));
		report(name, expected.equals(actual), "期望 [" + expected + "] 实际 [" + actual + "]");
	}

	/**
	 * An item's enchantment line, which is several records rather than one.
	 *
	 * @param expected what the line should read as, or {@code null} to assert the line is left alone —
	 *                 the answer for prose that happens to have a comma in it, and the failure this
	 *                 whole path has to be held to
	 */
	private static void checkEnchantments(String name, String input, String expected) {
		Component actual = Translator.translateList(Component.literal(input), Surface.ITEM);

		if (expected == null) {
			report(name, actual == null, "本该原样不动，实际 [" + (actual == null ? "-" : legacy(actual)) + "]");
			return;
		}

		String drawn = actual == null ? "(原样不动)" : legacy(actual);
		report(name, expected.equals(drawn), "期望 [" + expected + "] 实际 [" + drawn + "]");
	}

	private static void checkCaptureFixes() {
		checkJoined("截图:升星加成不是技能伤害,三行语序和数值颜色完整",
			List.of("§7Each item level upgrade §6✪ §7grants a",
				"§a+2% §7stat bonus and a §a+10% §7bonus", "§7while in Dungeons."),
			"§7在地牢中，物品每升一级 §6✪§7，属性加成 §a+10%§7；其他场景为 §a+2%§7。");
		checkJoined("截图:升星分段读取实时颜色而不是 JSON 快照",
			List.of("§fEach item level upgrade §e✪ §fgrants a",
				"§b+2% §fstat bonus and a §d+10% §fbonus", "§fwhile in Dungeons."),
			"§f在地牢中，物品每升一级 §e✪§f，属性加成 §d+10%§f；其他场景为 §b+2%§f。");
		checkJoined("截图:TNT 说明三行完整且保留地名颜色",
			List.of("§7Blows up cracked brick walls and", "§7crypts, which are typically found in",
				"§cDungeons §7and the §5Crystal Hollows§7."),
			"§7炸开裂纹砖墙和墓穴，这些通常位于§c地牢§7和§5水晶残核§7。");
		checkJoined("绯红精华指南只说升级,不误加转换",
			List.of("§7View a list of items that can be", "§7upgraded using §cCrimson Essence§7."),
			"§7查看可用§c绯红精华§7升级的物品列表。");
		checkJoined("其他精华指南仍能转换和升级",
			List.of("§7View a list of items that can be", "§7converted and upgraded using", "§8Wither Essence§7."),
			"§7查看可用§8凋零精华§7转换和升级的物品列表。");
		for (String amount : List.of("1", "50,000", "123,456.5")) {
			check("精华费用分离数量和种类 " + amount, "§d" + amount + " Undead Essence", Surface.ITEM,
				"§d" + amount + " 亡灵精华");
			check("凋零精华费用 " + amount, "§d" + amount + " Wither Essence", Surface.ITEM,
				"§d" + amount + " 凋零精华");
		}
		check("精华数量和名称分别保留颜色", "§a50,000 §dUndead Essence", Surface.ITEM,
			"§a50,000§d 亡灵精华");
		check("集市不带数量的精华分类照旧", "§7Undead Essence", Surface.ITEM, "§7亡灵精华");
		Component cost = Component.literal("§d50,000 Undead Essence");
		Component output = Translator.translate(cost, Surface.ITEM).padded();
		report("精华费用不追加括号原文", "50,000 亡灵精华".equals(output.getString()), output.getString());
		report("翻译不改写原始组件", "§d50,000 Undead Essence".equals(cost.getString()), cost.getString());
		for (Map.Entry<String, String> skill : Map.of(
			"Farming", "农业", "Combat", "战斗", "Foraging", "伐木", "Alchemy", "炼药",
			"Hunting", "狩猎", "Slayer", "猎手", "Special", "特殊", "Enchanting", "附魔", "Carpentry", "木工"
		).entrySet()) {
			checkJoined("配方类别的长断行 " + skill.getKey(),
				List.of("§7View all of the §a" + skill.getKey() + " Recipes §7that", "§7you've unlocked!"),
				"§7查看已解锁的全部§a" + skill.getValue() + "配方§7!");
			checkJoined("配方类别的短断行 " + skill.getKey(),
				List.of("§7View all of the §a" + skill.getKey() + " Recipes", "§7that you've unlocked!"),
				"§7查看已解锁的全部§a" + skill.getValue() + "配方§7!");
		}
		check("配方搜索不是 Search 分类", "§aSearch Recipes", Surface.ITEM, "§a搜索配方");
		check("下一配方不是 Next 分类", "§aNext Recipe", Surface.ITEM, "§a下一个配方");
		check("配方返回按钮", "§7To Mining Recipes", Surface.ITEM, "§7返回挖矿配方");
		check("小人配方返回按钮", "§7To Lapis Minion Recipes", Surface.ITEM, "§7返回青金石小人配方");
		check("完整收藏品要求带感叹号", "§7Requires §aNether Quartz Collection III§7!", Surface.ITEM,
			"§7需要§a下界石英收藏品 III§7!");
		check("折行收藏品要求不会把 Requires 当作材料", "§7Requires §aNether Quartz Collection", Surface.ITEM,
			"§7需要§a下界石英收藏品");
		for (Map.Entry<String, String> place : Map.of("Gunpowder Mines", "火药矿区", "Pigmen's Den", "猪人巢穴",
			"Diamond Reserve", "钻石储藏区", "Archery Range", "射箭场").entrySet()) {
			check("动作栏地名 " + place.getKey(), "§7 §b" + place.getKey(), Surface.ACTION_BAR,
				"§7 §b" + place.getValue());
			check("侧边栏地名 " + place.getKey(), "§7 §b" + place.getKey(), Surface.SCOREBOARD,
				"§7 §b" + place.getValue());
		}
		for (Map.Entry<String, String> title : Map.of("Slimehill", "史莱姆山", "Diamond Reserve", "钻石储藏区",
			"Obsidian Sanctuary", "黑曜石圣所", "Archery Range", "射箭场").entrySet()) {
			check("新区域标题 " + title.getKey(), "§b" + title.getKey(), Surface.MISC, "§b" + title.getValue());
		}
		checkRow("三怪人 Tab 进度保留勾号", " Three Weirdos: §7[§a§l✔§7] ", " 三怪人: §7[§a§l✔§7] ");
		check("三怪人 Madelia 不添加答案", "[NPC] Madelia: One of the others is lying!", Surface.CHAT,
			"[NPC] Madelia: 另外两人中有一个在撒谎!");
		check("三怪人 Montgomery 保留全部为真声明",
			"[NPC] Montgomery: My chest doesn't have the reward. We are all telling the truth.", Surface.CHAT,
			"[NPC] Montgomery: 奖励不在我的箱子里。我们说的都是真话。");
		check("三怪人 Ramsey 保留至少一个",
			"[NPC] Ramsey: My chest doesn't have the reward. At least one of the others is telling the truth!", Surface.CHAT,
			"[NPC] Ramsey: 奖励不在我的箱子里。另外两人中，至少有一个说的是真话!");
		check("矿工僵尸死亡提示", "§c ☠ §7Someone was killed by Miner Zombie.", Surface.CHAT,
			"§c ☠ §7Someone 被矿工僵尸杀死了。");

		report("回放识别编号模板", CaptureReplay.isTemplate("§a%1$s Minion %2$d"), "模板不应作为真实未命中");
		report("回放识别未编号模板", CaptureReplay.isTemplate("Cost: %s"), "模板不应作为真实未命中");
		report("回放不把百分比当模板", !CaptureReplay.isTemplate("§a+10% bonus"), "普通百分号应正常回放");
		Component decoded = CaptureReplay.decode("§#12AB34§lText §#FF55FFmore§r plain");
		StyledText styled = StyledText.of(decoded);
		report("回放自定义 RGB 颜色不泄漏到正文", "Text more plain".equals(styled.plain()), styled.plain());
		report("回放 RGB 颜色和粗体", styled.styleAt(0).getColor().getValue() == 0x12AB34
			&& styled.styleAt(0).isBold() && styled.styleAt(5).getColor().getValue() == 0xFF55FF
			&& !styled.styleAt(5).isBold() && styled.styleAt(9).equals(Style.EMPTY), styled.plain());
		Style greenDefault = Style.EMPTY.withColor(0x55FF55);
		for (Style explicitFalse : List.of(greenDefault.withBold(false), greenDefault.withItalic(false),
			greenDefault.withUnderlined(false), greenDefault.withStrikethrough(false), greenDefault.withObfuscated(false))) {
			Component unsplit = Component.literal("ab").setStyle(greenDefault);
			Component split = Component.empty().append(Component.literal("a").setStyle(greenDefault))
				.append(Component.literal("b").setStyle(explicitFalse));
			report("回放忽略默认关闭与显式 false 的表示差异 " + explicitFalse,
				!CaptureReplay.changed(unsplit, split), "相同外观不应计为变化");
		}
		report("回放命名颜色与相同 RGB 等价", !CaptureReplay.changed(
			Component.literal("ab").withStyle(ChatFormatting.GREEN),
			Component.literal("ab").setStyle(greenDefault)), "相同颜色值不应计为变化");
		checkNoMatch("折行等级不被删除", "§aVIII§7!", Surface.ITEM);
		checkNoMatch("收藏品要求不吞任意尾句", "Requires Nether Quartz Collection III extra!", Surface.ITEM);
		Component normalized = Component.literal("§d§l§ka§r §d§lMYTHIC DRILL §d§l§ka");
		report("回放不把等价颜色码重写当翻译", !CaptureReplay.changed(CaptureReplay.decode(normalized.getString()), normalized),
			"§r 的序列化差异不应造成假变化");
		report("回放保留纯颜色变化", CaptureReplay.changed(Component.literal("x").withStyle(ChatFormatting.RED),
			Component.literal("x").withStyle(ChatFormatting.GREEN)), "同字异色仍应报告变化");
		Component list = CaptureReplay.decode("§9Execute V, Experience III, First Strike IV");
		report("回放专属附魔列表不改动原文", "Execute V, Experience III, First Strike IV".equals(Probe.draw(list, Surface.ITEM).getString()),
			Probe.draw(list, Surface.ITEM).getString());
		for (String raw : List.of("§aHello§r world", "§7Dwarven M§qines", "plain§", "§#nothex", "§a§lA§cB")) {
			report("回放兼容普通格式 " + raw, !CaptureReplay.changed(Component.literal(raw), CaptureReplay.decode(raw)), raw);
		}
		JsonObject escaped = new JsonObject();
		JsonObject metadata = new JsonObject();
		metadata.addProperty("raw_escaped", "§7" + (char) 92 + "uE067 §bDiamond Reserve");
		escaped.add("_capture", metadata);
		report("回放私用区转义", "§7 §bDiamond Reserve".equals(CaptureReplay.rawOf(escaped)), CaptureReplay.rawOf(escaped));

		TranslationEntry flat = TranslationEntry.compile(new TranslationEntry.Definition(
			"look_test", "test", List.of(new TranslationEntry.Segment("First second", "测试")),
			Map.of(), TranslationEntry.Options.DEFAULT
		));
		Style green = Style.EMPTY.withColor(0x55FF55);
		for (Style changed : List.of(green.withColor(0xFF5555), green.withBold(true), green.withItalic(true),
			green.withUnderlined(true), green.withStrikethrough(true), green.withObfuscated(true))) {
			StyledText input = StyledText.of(Component.empty().append(Component.literal("First ").setStyle(green))
				.append(Component.literal("second").setStyle(changed)));
			report("颜色检查保留所有可见样式差异 " + changed, flat.losesColour(input, flat.match(input.plain())), input.plain());
		}
		StyledText events = StyledText.of(Component.empty().append(Component.literal("First ").setStyle(green))
			.append(Component.literal("second").setStyle(green.withClickEvent(new ClickEvent.RunCommand("/ignored")))));
		report("颜色检查忽略非可见事件差异", !flat.losesColour(events, flat.match(events.plain())), events.plain());
	}

	/** Renders an opt-in chat block and asserts that its explicit newline disappeared. */
	/** A multi-line chat block whose lines translate independently, each keeping its own line. */
	private static void checkChatLines(String name, String source, String... expected) {
		Component drawn = Translator.translateChatBlock(Component.literal(source), 320, TranslationHarness::chatWidth);
		String[] actual = StyledText.of(drawn).plain().split("\n", -1);
		boolean ok = actual.length == expected.length;

		for (int i = 0; ok && i < expected.length; i++) {
			ok = expected[i].equals(actual[i].trim());
		}

		report(name, ok, "期望 " + List.of(expected) + " 实际 " + List.of(actual));
	}

	private static int chatWidth(Component component) {
		return StyledText.of(component).length() * 8;
	}

	/**
	 * A lore head plus its {@code continuation} tails, drawn the way {@link TooltipTranslator} draws
	 * them: every line looked up on its own, then rendered as one sentence through
	 * {@link TranslationEntry#renderJoined}. The only place a cross-line {@code segments[].order} can
	 * be seen doing its job — a single-line replay shows each half in isolation.
	 */
	private static void checkJoined(String name, List<String> lines, String expected) {
		List<TranslationEntry.Matched> joined = new ArrayList<>();

		for (String line : lines) {
			Translator.Result result = Translator.translate(Component.literal(line), Surface.ITEM);

			if (!result.matched()) {
				report(name, false, "[" + line + "] 没有记录应答");
				return;
			}

			if (result.entry().continuation() != !joined.isEmpty()) {
				report(name, false, "[" + line + "] 首行/continuation 标记与真实 Lore 合并路径不符");
				return;
			}

			joined.add(new TranslationEntry.Matched(result.entry(), result.matchedCore(), result.match()));
		}

		String actual = legacy(TranslationEntry.renderJoined(joined, Translator.index().terms()));
		report(name, expected.equals(actual), "期望 [" + expected + "] 实际 [" + actual + "]");
	}

	private static void checkSentence(String name, List<String> lines, String expected) {
		List<Component> input = lines.stream().<Component>map(Component::literal).toList();
		LoreMatcher.Match match = LoreMatcher.find(Translator.index(), input, 0);
		String actual = match == null ? "(unmatched)" : legacy(match.render(Translator.index().terms()));
		report(name, match != null && match.lines() == lines.size() && expected.equals(actual),
			"期望 [" + expected + "] 实际 [" + actual + "]");
	}

	private static void checkComponent(String name, Component input, Surface surface, String expected) {
		String actual = legacy(Translator.translateLine(input, surface));
		report(name, expected.equals(actual), "期望 [" + expected + "] 实际 [" + actual + "]");
	}

	/**
	 * Asserts whether a record would report that the line it matched has more colours in it than the
	 * record can reproduce — the warning that asks a translator to split the record into
	 * {@code segments}. Crying wolf here is expensive: it sends somebody to rewrite a record that was
	 * already rendering correctly.
	 *
	 * @param plain    the line as the corpus stores it, used to find the record
	 * @param coloured the same line as the game draws it
	 */
	private static void checkColourLoss(String name, String plain, String coloured, Surface surface, boolean expected) {
		checkColourLossComponent(name, plain, Component.literal(coloured), surface, expected);
	}

	/** The same, for a line whose runs carry more than a colour — a hover, a click, an insertion. */
	private static void checkColourLossComponent(
		String name, String plain, Component coloured, Surface surface, boolean expected
	) {
		TranslationEntry entry = Translator.index().lookup(surface, plain);

		if (entry == null) {
			report(name, false, "语料里找不到 [" + plain + "]");
			return;
		}

		StyledText styled = StyledText.of(coloured);
		var match = entry.match(styled.plain());
		boolean actual = match != null && entry.losesColour(styled, match);

		report(name, match != null && actual == expected,
			"匹配=" + (match != null) + " 期望颜色丢失=" + expected + " 实际=" + actual);
	}

	private static void checkLayout(
		Map<String, JsonObject> files, String file, String id, String expected
	) {
		JsonObject source = files.get(file);
		JsonObject found = null;

		if (source != null) {
			for (JsonObject record : recordsOf(source)) {
				if (id.equals(text(record, "id"))) {
					found = record;
					break;
				}
			}
		}

		String actual = found == null ? "" : text(found, "layout");
		report("居中布局标记 " + id, expected.equals(actual),
			found == null ? "未找到记录" : "期望 [" + expected + "] 实际 [" + actual + "]");
	}

	private static void checkDecemberFeedbackFixes() {
		// 1. 天界梅森罐及其他增益类物品属性行统一为「属性名: +数值图标」
		List<String> masonJar = List.of(
			"§8- §b+1✯ Magic Find",
			"§8- §d+5 Tracking",
			"§8- §3+3☯ Global Wisdom",
			"§8- §6+15☘ Farming Fortune",
			"§8- §6+15 Foraging Fortune",
			"§8- §6+15☘ Mining Fortune"
		);
		List<String> expectedMasonJar = List.of(
			"§8- §b魔法寻宝: +1✯",
			"§8- §d追踪: +5",
			"§8- §3全局智慧: +3☯",
			"§8- §6农业时运: +15☘",
			"§8- §6伐木时运: +15",
			"§8- §6挖掘时运: +15☘"
		);
		for (int i = 0; i < masonJar.size(); i++) {
			var unit = io.github.bingkkni.skyzh.text.LoreTranslation.plan(List.of(Component.literal(masonJar.get(i)))).getFirst();
			String actual = legacy(unit.rendered());
			String expected = legacy(Component.literal(expectedMasonJar.get(i)));
			report("天界梅森罐属性格式统一 " + (i + 1), expected.equals(actual),
				"期望 [" + expected + "] 实际 [" + actual + "]");
		}
		List<String> otherBuffs = List.of(
			"§8+§b1% §b Magic Find",
			"§8+§c3๑ Ability Damage",
			"§e+15 Overbloom",
			"§3+1☯ Carpentry Wisdom",
			"§3+1☯ Taming Wisdom",
			"§d+2.5 Tracking",
			"§9+1 Double Hook Chance",
			"§8• §2+5 Bonus Pest Chance",
			"§8• §e+2.5 Overbloom",
			" §8■ §6+150 Gemstone Fortune"
		);
		List<String> expectedOtherBuffs = List.of(
			"§b魔法寻宝: §8+§b1%",
			"§c技能伤害: §8+§c3๑",
			"§e过度绽放: +15",
			"§3木工智慧: +1☯",
			"§3驯养智慧: +1☯",
			"§d追踪: +2.5",
			"§9双钩几率: +1",
			"§8• §2额外害虫几率: +5",
			"§8• §e过度绽放: +2.5",
			" §8■ §6宝石时运: +150"
		);
		for (int i = 0; i < otherBuffs.size(); i++) {
			var unit = io.github.bingkkni.skyzh.text.LoreTranslation.plan(List.of(Component.literal(otherBuffs.get(i)))).getFirst();
			String actual = legacy(unit.rendered());
			String expected = legacy(Component.literal(expectedOtherBuffs.get(i)));
			report("其他增益物品属性格式统一 " + (i + 1), expected.equals(actual),
				"期望 [" + expected + "] 实际 [" + actual + "]");
		}
		// 技能等级奖励、地牢奖励与海洋生物图鉴加成不被物品增益宽模板遮蔽
		List<String> skillRewards = List.of(
			"  §8+§c0.5% Ability Damage",
			"§8+§a2 §c❤ Health",
			" §8+§a2 §c❤ Health",
			"§8+§a2 ❈ Defense",
			"§8+§a1 §d☘ Hunting Fortune",
			"§8+§b2  Magic Find"
		);
		List<String> expectedSkillRewards = List.of(
			"  §8+§c0.5% 技能伤害",
			"§8+§a2§8 §c❤ 生命值",
			" §8+§a2§8 §c❤ 生命值",
			"§8+§a2 ❈ 防御力",
			"§8+§a1§d ☘ 狩猎时运",
			"§8+§b2  魔法寻宝"
		);
		for (int i = 0; i < skillRewards.size(); i++) {
			var unit = io.github.bingkkni.skyzh.text.LoreTranslation.plan(List.of(Component.literal(skillRewards.get(i)))).getFirst();
			String actual = legacy(unit.rendered());
			String expected = legacy(Component.literal(expectedSkillRewards.get(i)));
			report("技能与图鉴奖励不被增益模板遮蔽 " + (i + 1), expected.equals(actual),
				"期望 [" + expected + "] 实际 [" + actual + "]");
		}

		// 2. 城市项目个人奖励三行跨行动态次数与颜色保真
		for (String count : List.of("10", "20")) {
			List<String> bonus = List.of(
				"§7Earn a unique §amemento §7item if you",
				"§7contribute at least §a" + count + " §7times to",
				"§7the project."
			);
			checkSentence("个人奖励三行整句动态次数 " + count, bonus,
				"§7为该项目贡献至少 §a" + count + "§7 次，即可获得一件独特的§a纪念品§7。");
		}
		check("城市项目点券与鱼饵名称", "§8Bits and Baits", Surface.ITEM, "§8点券与鱼饵");

		// 3. Hoppity Abiphone 来电及物品引用对白
		check("Hoppity 来电问候保留青色玩家名", "§e[NPC] §aHoppity§f: §b✆ §fWhat's up, §bQizhiz§f?", Surface.CHAT,
			"§e[NPC] §aHoppity§f: §b✆ §f最近咋样，§bQizhiz§f?");
		check("Hoppity 来电推销巧克力兔", "§e[NPC] §aHoppity§f: §b✆ §fI just got a new Chocolate Rabbit and was wondering if you wanted to buy it.",
			Surface.CHAT, "§e[NPC] §aHoppity§f: §b✆ §f我刚进了一只新的巧克力兔，想着问问你要不要买下它。");
		check("Hoppity 来电婉拒回应", "§e[NPC] §aHoppity§f: §b✆ §fAlright, maybe next time.", Surface.CHAT,
			"§e[NPC] §aHoppity§f: §b✆ §f好吧，那下次再说。");
		check("Hoppity 来电道别复用共享记录", "§e[NPC] §aHoppity§f: §b✆ §fSee you around!", Surface.CHAT,
			"§e[NPC] §aHoppity§f: §b✆ §f回头见!");
		check("Hoppity 巧克力蒸鱼物品引用", "§e[NPC] §aHoppity§f: §b✆ §fBring me a §5Fish Chocolat à la Vapeur §fand I'll give you my contact. Deal?",
			Surface.CHAT, "§e[NPC] §aHoppity§f: §b✆ §f帮我带一份§5巧克力蒸鱼§f来，我就把联系方式给你，成交不?");
	}

	private static void checkNoMatch(String name, String input, Surface surface) {
		Translator.Result result = Translator.translate(Component.literal(input), surface);
		report(name, !result.matched(), "本不该匹配，却匹配到了 " + (result.entry() == null ? "" : result.entry().id()));
	}

	private static void report(String name, boolean ok, String detail) {
		if (ok) {
			passed++;
			System.out.println("  [通过] " + name);
		} else {
			failed++;
			System.out.println("  [失败] " + name + " — " + detail);
		}
	}

	/** Re-encodes a component as a legacy string, so colours are visible in the console. */
	static String legacy(Component component) {
		StyledText styled = StyledText.of(component);
		StringBuilder out = new StringBuilder();
		Style previous = null;

		for (int i = 0; i < styled.length(); i++) {
			Style style = styled.styleAt(i);

			if (!style.equals(previous)) {
				out.append(codes(style));
				previous = style;
			}

			out.append(styled.plain().charAt(i));
		}

		return out.toString();
	}

	private static String codes(Style style) {
		StringBuilder out = new StringBuilder();

		if (style.getColor() != null) {
			for (ChatFormatting formatting : ChatFormatting.values()) {
				Style probe = Style.EMPTY.applyLegacyFormat(formatting);

				if (probe.getColor() != null && probe.getColor().equals(style.getColor())) {
					out.append(formatting);
					break;
				}
			}
		}

		if (style.isBold()) {
			out.append("\u00a7l");
		}

		if (style.isItalic()) {
			out.append("\u00a7o");
		}

		if (style.isUnderlined()) {
			out.append("\u00a7n");
		}

		if (style.isStrikethrough()) {
			out.append("\u00a7m");
		}

		if (style.isObfuscated()) {
			out.append("\u00a7k");
		}

		return out.toString();
	}
}
