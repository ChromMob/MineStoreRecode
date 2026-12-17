package me.chrommob.minestore.common.commands;

import me.chrommob.minestore.api.interfaces.user.AbstractUser;
import me.chrommob.minestore.api.interfaces.user.CommonUser;
import me.chrommob.minestore.classloader.MineStoreClassLoader;
import me.chrommob.minestore.classloader.updater.MineStoreUpdater;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.incendo.cloud.annotations.Command;
import org.incendo.cloud.annotations.Permission;

@SuppressWarnings("unused")
public class UpdateCommand {
    @Permission("minestore.admin")
    @Command("minestore|ms update")
    public void onUpdate(AbstractUser abstractUser) {
        CommonUser user = abstractUser.commonUser();
        MineStoreUpdater updater = getUpdater();
        if (updater == null) {
            user.sendMessage(Component.text("OTA updater is not available in this environment.").color(NamedTextColor.RED));
            return;
        }
        user.sendMessage(Component.text("[MineStore] Checking and staging signed update...").color(NamedTextColor.YELLOW));
        runAsync("MineStore-Update", () -> {
            MineStoreUpdater.ActionResult result = updater.approveAndStageUpdate();
            sendResult(user, result);
        });
    }

    @Permission("minestore.admin")
    @Command("minestore|ms update check")
    public void onCheck(AbstractUser abstractUser) {
        CommonUser user = abstractUser.commonUser();
        MineStoreUpdater updater = getUpdater();
        if (updater == null) {
            user.sendMessage(Component.text("OTA updater is not available in this environment.").color(NamedTextColor.RED));
            return;
        }
        user.sendMessage(Component.text("[MineStore] Checking for signed updates...").color(NamedTextColor.YELLOW));
        runAsync("MineStore-UpdateCheck", () -> {
            MineStoreUpdater.ActionResult result = updater.checkForUpdates();
            sendResult(user, result);
        });
    }

    @Permission("minestore.admin")
    @Command("minestore|ms update rollback")
    public void onRollback(AbstractUser abstractUser) {
        CommonUser user = abstractUser.commonUser();
        MineStoreUpdater updater = getUpdater();
        if (updater == null) {
            user.sendMessage(Component.text("OTA updater is not available in this environment.").color(NamedTextColor.RED));
            return;
        }
        MineStoreUpdater.ActionResult result = updater.rollbackToLastGood();
        sendResult(user, result);
    }

    public static MineStoreUpdater getUpdater() {
        ClassLoader cl = UpdateCommand.class.getClassLoader();
        if (cl instanceof MineStoreClassLoader) {
            return ((MineStoreClassLoader) cl).getUpdater();
        }
        return null;
    }

    private static void sendResult(CommonUser user, MineStoreUpdater.ActionResult result) {
        NamedTextColor color = result.isSuccess() ? NamedTextColor.GREEN : NamedTextColor.RED;
        user.sendMessage(Component.text("[MineStore] " + result.getMessage()).color(color));
    }

    private static void runAsync(String threadName, Runnable task) {
        Thread thread = new Thread(task, threadName);
        thread.setDaemon(true);
        thread.start();
    }
}
