package me.chrommob.minestore.common.commands;

import me.chrommob.minestore.api.interfaces.user.AbstractUser;
import me.chrommob.minestore.api.stats.BuildConstats;
import me.chrommob.minestore.classloader.updater.MineStoreUpdater;
import me.chrommob.minestore.classloader.updater.OtaTrustAnchors;
import me.chrommob.minestore.classloader.updater.UpdateStatus;
import me.chrommob.minestore.common.MineStoreCommon;
import org.incendo.cloud.annotations.Command;
import org.incendo.cloud.annotations.Permission;

public class VersionCommand {
    @Permission("minestore.version")
    @Command("minestore|ms version")
    public void onVersion(AbstractUser abstractUser) {
        abstractUser.commonUser().sendMessage("MineStore website version: " + MineStoreCommon.version().toString());
        MineStoreUpdater updater = UpdateCommand.getUpdater();
        if (updater == null) {
            abstractUser.commonUser().sendMessage("MineStore plugin version: " + BuildConstats.VERSION);
            return;
        }
        UpdateStatus status = updater.getStatus();
        if (status.isRunningBundled()) {
            abstractUser.commonUser().sendMessage("MineStore plugin version: " + BuildConstats.VERSION + " (bundled)");
        } else {
            String channel = status.getActiveChannel() != null ? status.getActiveChannel().configName() : "unknown";
            abstractUser.commonUser().sendMessage("MineStore plugin version: " + BuildConstats.VERSION + " (" + channel + ")");
        }
        abstractUser.commonUser().sendMessage("MineStore loader version: " + status.getBootstrapperVersion() + " (api " + OtaTrustAnchors.BOOTSTRAPPER_API_VERSION + ")");
        if (status.getStagedReleaseVersion() != null) {
            abstractUser.commonUser().sendMessage("MineStore staged update (restart to apply): " + status.getStagedReleaseVersion());
        } else if (status.hasPendingUpdate()) {
            if (status.isAvailableRequiresNewBootstrapper()) {
                abstractUser.commonUser().sendMessage("MineStore update available (requires new loader jar): " + status.getAvailableReleaseVersion());
            } else {
                abstractUser.commonUser().sendMessage("MineStore update available (run /ms update): " + status.getAvailableReleaseVersion());
            }
        }
    }
}
