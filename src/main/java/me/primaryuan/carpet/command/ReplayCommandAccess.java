package me.primaryuan.carpet.command;

import me.primaryuan.carpet.CarpetPrimaryuanSettings;
import net.minecraft.commands.CommandSourceStack;

final class ReplayCommandAccess
{
    private ReplayCommandAccess() {}

    static boolean canRecord(CommandSourceStack source)
    {
        return canPlayPhantom(source) || canScript(source);
    }

    static boolean canPlayPhantom(CommandSourceStack source)
    {
        return CommandSupport.allowed(source, CarpetPrimaryuanSettings.playerReplay);
    }

    static boolean canScript(CommandSourceStack source)
    {
        return CommandSupport.allowed(source, CarpetPrimaryuanSettings.fakePlayerScript);
    }
}
