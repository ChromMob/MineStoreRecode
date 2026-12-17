package me.chrommob.minestore.classloader.updater;

public final class UpdateStatus {
    private final String bootstrapperVersion;
    private final String activeReleaseId;
    private final String activeReleaseVersion;
    private final UpdaterConfig.Channel activeChannel;
    private final boolean runningBundled;
    private final UpdaterConfig.Mode mode;
    private final UpdaterConfig.Channel configuredChannel;
    private final String availableReleaseId;
    private final String availableReleaseVersion;
    private final boolean availableRequiresNewBootstrapper;
    private final String stagedReleaseId;
    private final String stagedReleaseVersion;
    private final String lastGoodReleaseId;
    private final String lastError;

    public UpdateStatus(
            String bootstrapperVersion,
            String activeReleaseId,
            String activeReleaseVersion,
            UpdaterConfig.Channel activeChannel,
            boolean runningBundled,
            UpdaterConfig.Mode mode,
            UpdaterConfig.Channel configuredChannel,
            String availableReleaseId,
            String availableReleaseVersion,
            boolean availableRequiresNewBootstrapper,
            String stagedReleaseId,
            String stagedReleaseVersion,
            String lastGoodReleaseId,
            String lastError
    ) {
        this.bootstrapperVersion = bootstrapperVersion;
        this.activeReleaseId = activeReleaseId;
        this.activeReleaseVersion = activeReleaseVersion;
        this.activeChannel = activeChannel;
        this.runningBundled = runningBundled;
        this.mode = mode;
        this.configuredChannel = configuredChannel;
        this.availableReleaseId = availableReleaseId;
        this.availableReleaseVersion = availableReleaseVersion;
        this.availableRequiresNewBootstrapper = availableRequiresNewBootstrapper;
        this.stagedReleaseId = stagedReleaseId;
        this.stagedReleaseVersion = stagedReleaseVersion;
        this.lastGoodReleaseId = lastGoodReleaseId;
        this.lastError = lastError;
    }

    public String getBootstrapperVersion() {
        return bootstrapperVersion;
    }

    public String getActiveReleaseId() {
        return activeReleaseId;
    }

    public String getActiveReleaseVersion() {
        return activeReleaseVersion;
    }

    public UpdaterConfig.Channel getActiveChannel() {
        return activeChannel;
    }

    public boolean isRunningBundled() {
        return runningBundled;
    }

    public UpdaterConfig.Mode getMode() {
        return mode;
    }

    public UpdaterConfig.Channel getConfiguredChannel() {
        return configuredChannel;
    }

    public String getAvailableReleaseId() {
        return availableReleaseId;
    }

    public String getAvailableReleaseVersion() {
        return availableReleaseVersion;
    }

    public boolean isAvailableRequiresNewBootstrapper() {
        return availableRequiresNewBootstrapper;
    }

    public String getStagedReleaseId() {
        return stagedReleaseId;
    }

    public String getStagedReleaseVersion() {
        return stagedReleaseVersion;
    }

    public String getLastGoodReleaseId() {
        return lastGoodReleaseId;
    }

    public String getLastError() {
        return lastError;
    }

    public boolean hasPendingUpdate() {
        return availableReleaseId != null && !availableReleaseId.equals(stagedReleaseId);
    }
}
