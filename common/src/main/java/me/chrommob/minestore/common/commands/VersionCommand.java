package me.chrommob.minestore.common.commands;

import me.chrommob.minestore.api.interfaces.user.AbstractUser;
import me.chrommob.minestore.api.stats.BuildConstats;
import me.chrommob.minestore.classloader.updater.MineStoreUpdater;
import me.chrommob.minestore.classloader.updater.UpdateStatus;
import me.chrommob.minestore.common.MineStoreCommon;
import org.incendo.cloud.annotations.Command;
import org.incendo.cloud.annotations.Permission;

public class VersionCommand {
    @Permission("minestore.version")
    @Command("minestore|ms version")
    public void onVersion(AbstractUser abstractUser) {
        abstractUser.commonUser().sendMessage("MineStore website version: " + MineStoreCommon.version().toString());
        abstractUser.commonUser().sendMessage("MineStore plugin version: " + BuildConstats.VERSION);
        MineStoreUpdater updater = UpdateCommand.getUpdater();
        if (updater == null) {
            return;
        }
        UpdateStatus status = updater.getStatus();
        abstractUser.commonUser().sendMessage("MineStore bootstrapper version: " + status.getBootstrapperVersion());
        if (status.isRunningBundled()) {
            abstractUser.commonUser().sendMessage("MineStore active release: bundled");
        } else if (status.getActiveReleaseId() != null) {
            String channel = status.getActiveChannel() != null ? status.getActiveChannel().configName() : "unknown";
            abstractUser.commonUser().sendMessage("MineStore active release: " + status.getActiveReleaseId() + " (" + channel + ")");
        }
        if (status.getStagedReleaseId() != null) {
            abstractUser.commonUser().sendMessage("MineStore staged update (restart to apply): " + status.getStagedReleaseId());
        } else if (status.hasPendingUpdate()) {
            if (status.isAvailableRequiresNewBootstrapper()) {
                abstractUser.commonUser().sendMessage("MineStore update available (requires new main jar): " + status.getAvailableReleaseVersion());
            } else {
                abstractUser.commonUser().sendMessage("MineStore update available (run /ms update): " + status.getAvailableReleaseVersion());
            }
        }
    }
}
