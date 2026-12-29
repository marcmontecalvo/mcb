package com.vulpine.mcb.body;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.ParseContext;

/**
 * Runs one server command at once and hands back its result. The game's own performPrefixedCommand turns a failure
 * into a chat line, so a caller that must know what went wrong comes here.
 */
final class ServerCommand {
    private ServerCommand() {}

    static int run(CommandSourceStack source, String command) throws CommandSyntaxException {
        var chain = source.getServer().getCommands().parseBox().parse(command, ParseContext.of(source)).unpack();
        return chain.executeAll(source, (context, success, result) -> {});
    }
}
