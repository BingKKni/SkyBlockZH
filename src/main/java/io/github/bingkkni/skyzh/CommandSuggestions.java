package io.github.bingkkni.skyzh;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.RootCommandNode;
import java.util.List;

/** Restore local suggestions whenever the server replaces the tree. Execution stays in the send hooks. */
public final class CommandSuggestions<S> {
	public void register(RootCommandNode<S> tree) {
		for (String alias : SkyZHCommand.ALIASES) {
			var root = node(alias);
			for (String plain : SkyZHCommand.PLAIN) root.then(node(plain));

			var update = node("updatecheck");
			for (String argument : SkyZHCommand.UPDATE_CHECK_ARGUMENTS) update.then(node(argument));
			root.then(update);

			var url = node("url");
			for (String protocol : List.of("http", "https", "socks5")) url.then(node(protocol).then(value("address")));
			var auth = node("auth");
			for (String field : List.of("account", "password")) auth.then(node(field).then(value("value")));
			root.then(node("proxy").then(url).then(auth).then(node("clear")));

			var flip = node("switch");
			for (String which : SkyZHCommand.SWITCHES) flip.then(node(which).then(node("on")).then(node("off")));
			tree.addChild(root.then(flip).build());
		}
	}

	// Brigadier only highlights executable nodes as valid.
	private LiteralArgumentBuilder<S> node(String word) {
		return LiteralArgumentBuilder.<S>literal(word).executes(context -> 0);
	}

	private RequiredArgumentBuilder<S, String> value(String name) {
		return RequiredArgumentBuilder.<S, String>argument(name, StringArgumentType.greedyString()).executes(context -> 0);
	}
}
