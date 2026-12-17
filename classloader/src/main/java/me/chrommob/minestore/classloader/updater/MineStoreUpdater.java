package me.chrommob.minestore.classloader.updater;

import me.chrommob.minestore.classloader.ClassLoaderConstants;
import me.chrommob.minestore.classloader.MineStoreClassLoader;
import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

public class MineStoreUpdater {
    public static final String BUNDLED_CANDIDATE = "bundled";
    private static final int MANIFEST_CONNECT_TIMEOUT_MS = 5_000;
    private static final int MANIFEST_READ_TIMEOUT_MS = 10_000;

    public interface HttpFetcher {
        Optional<byte[]> get(String url, int connectTimeoutMs, int readTimeoutMs);
    }

    interface DependencyStager {
        void stage(MineStoreDependencies deps, File stagingJarsDir, ClassLoader parentClassLoader) throws Exception;
    }

    public static final class ActionResult {
        private final boolean success;
        private final String message;

        public ActionResult(boolean success, String message) {
            this.success = success;
            this.message = message;
        }

        public boolean isSuccess() {
            return success;
        }

        public String getMessage() {
            return message;
        }
    }

    private static final class VerifiedRemoteManifest {
        private final byte[] manifestBytes;
        private final byte[] signatureBytes;
        private final ReleaseManifest manifest;

        private VerifiedRemoteManifest(byte[] manifestBytes, byte[] signatureBytes, ReleaseManifest manifest) {
            this.manifestBytes = manifestBytes;
            this.signatureBytes = signatureBytes;
            this.manifest = manifest;
        }
    }

    private final File dependenciesFolder;
    private final File releasesDir;
    private final File relocatorDir;
    private final File configFile;
    private final File currentFile;
    private final File lastGoodFile;
    private final File blockedFile;
    private final File channelStateFile;
    private final HttpFetcher fetcher;
    private final DependencyStager stager;
    private final Map<String, PublicKey> pinnedKeys;
    private final String manifestBaseUrl;

    private volatile PlatformSpec platformSpec;
    private volatile ClassLoader bootstrapParentClassLoader;
    private volatile UpdateStatus status;

    public MineStoreUpdater(File dependenciesFolder) {
        this(
                dependenciesFolder,
                (url, connectMs, readMs) -> MineStorePluginDependency.downloadUrl(url, null, connectMs, readMs),
                OtaTrustAnchors.loadPinnedKeys(),
                OtaTrustAnchors.DEFAULT_OTA_BASE_URL
        );
    }

    public MineStoreUpdater(
            File dependenciesFolder,
            HttpFetcher fetcher,
            Map<String, PublicKey> pinnedKeys,
            String manifestBaseUrl
    ) {
        this(dependenciesFolder, fetcher, pinnedKeys, manifestBaseUrl, null);
    }

    MineStoreUpdater(
            File dependenciesFolder,
            HttpFetcher fetcher,
            Map<String, PublicKey> pinnedKeys,
            String manifestBaseUrl,
            DependencyStager stager
    ) {
        this.dependenciesFolder = dependenciesFolder;
        this.releasesDir = new File(dependenciesFolder, "releases");
        this.relocatorDir = new File(dependenciesFolder, "relocator");
        this.configFile = new File(dependenciesFolder.getParentFile(), "config.yml");
        this.currentFile = new File(dependenciesFolder, "current.txt");
        this.lastGoodFile = new File(dependenciesFolder, "last-good.txt");
        this.blockedFile = new File(dependenciesFolder, "blocked.txt");
        this.channelStateFile = new File(dependenciesFolder, "channel-state.properties");
        this.fetcher = fetcher;
        this.stager = stager != null ? stager : (deps, stagingJarsDir, parentClassLoader) -> {
            try (MineStoreClassLoader relocatorLoader = MineStoreClassLoader.createRelocatorOnly(parentClassLoader, relocatorDir)) {
                Set<File> used = new HashSet<>();
                deps.getDependencyJars(stagingJarsDir, used, relocatorLoader.getRelocationHandler());
            }
        };
        this.pinnedKeys = pinnedKeys == null ? Collections.emptyMap() : Collections.unmodifiableMap(new HashMap<>(pinnedKeys));
        this.manifestBaseUrl = manifestBaseUrl.endsWith("/") ? manifestBaseUrl.substring(0, manifestBaseUrl.length() - 1) : manifestBaseUrl;
        this.status = buildInitialStatus();
    }

    public File getRelocatorDir() {
        return relocatorDir;
    }

    public File getReleaseJarsDir(String releaseId) {
        return new File(new File(releasesDir, releaseId), "jars");
    }

    public UpdateStatus getStatus() {
        return status;
    }

    public synchronized void prepareForBoot(PlatformSpec spec, ClassLoader parentClassLoader) {
        this.platformSpec = spec;
        this.bootstrapParentClassLoader = parentClassLoader;
        ensureDirectories();

        UpdaterConfig config = UpdaterConfig.readFromConfigYml(configFile);
        Set<String> blocked = readBlockedIds();
        String currentId = readSingleLine(currentFile);
        String lastGoodId = readSingleLine(lastGoodFile);
        boolean hasValidLocal = findVerifiedLocalManifest(currentId, blocked) != null
                || findVerifiedLocalManifest(lastGoodId, blocked) != null;
        boolean bundledAvailable = hasBundledJars(spec);

        String availableId = null;
        String availableVersion = null;
        boolean requiresNewBootstrapper = false;
        String stagedId = null;
        String stagedVersion = null;
        String lastError = null;

        if (config.getMode() != UpdaterConfig.Mode.DISABLED) {
            boolean firstRunThin = !hasValidLocal && !bundledAvailable;
            if (firstRunThin || config.getMode() == UpdaterConfig.Mode.AUTO || config.getMode() == UpdaterConfig.Mode.ASK) {
                Optional<VerifiedRemoteManifest> remote = fetchTargetManifest(config.getChannel());
                if (remote.isPresent()) {
                    ReleaseManifest manifest = remote.get().manifest;
                    if (manifest.getMinBootstrapperApi() > OtaTrustAnchors.BOOTSTRAPPER_API_VERSION) {
                        requiresNewBootstrapper = true;
                        availableId = manifest.getReleaseId();
                        availableVersion = manifest.getReleaseVersion();
                        System.out.println("[MineStore] Update " + availableVersion + " is available, but requires updating the main plugin jar.");
                    } else if (isEligibleTarget(manifest, config.getChannel(), currentId, blocked)) {
                        if (firstRunThin || config.getMode() == UpdaterConfig.Mode.AUTO) {
                            ActionResult staged = stageAndActivate(remote.get(), spec, parentClassLoader);
                            if (staged.isSuccess()) {
                                currentId = manifest.getReleaseId();
                                stagedId = manifest.getReleaseId();
                                stagedVersion = manifest.getReleaseVersion();
                            } else {
                                lastError = staged.getMessage();
                                System.err.println("[MineStore] " + lastError);
                            }
                        } else {
                            availableId = manifest.getReleaseId();
                            availableVersion = manifest.getReleaseVersion();
                            System.out.println("[MineStore] Update " + availableVersion + " (" + manifest.getChannel().configName()
                                    + ") is available! Run /ms update to download and stage it for the next restart.");
                        }
                    }
                } else if (firstRunThin) {
                    lastError = "Failed to fetch signed initial release manifest for channel " + config.getChannel().configName();
                    System.err.println("[MineStore] " + lastError);
                }
            }
        }

        this.status = new UpdateStatus(
                ClassLoaderConstants.BOOTSTRAPPER_VERSION,
                null,
                null,
                null,
                false,
                config.getMode(),
                config.getChannel(),
                availableId,
                availableVersion,
                requiresNewBootstrapper,
                stagedId,
                stagedVersion,
                lastGoodId,
                lastError
        );
    }

    public List<String> getBootCandidates(PlatformSpec spec) {
        Set<String> blocked = readBlockedIds();
        LinkedHashSet<String> candidates = new LinkedHashSet<>();

        String currentId = readSingleLine(currentFile);
        if (findVerifiedLocalManifest(currentId, blocked) != null) {
            candidates.add(currentId);
        }

        String lastGoodId = readSingleLine(lastGoodFile);
        if (findVerifiedLocalManifest(lastGoodId, blocked) != null) {
            candidates.add(lastGoodId);
        }

        if (hasBundledJars(spec)) {
            candidates.add(BUNDLED_CANDIDATE);
        }
        return new ArrayList<>(candidates);
    }

    public ReleaseManifest loadVerifiedLocalManifest(String releaseId) {
        ReleaseManifest manifest = findVerifiedLocalManifest(releaseId, Collections.emptySet());
        if (manifest == null) {
            throw new IllegalStateException("Release " + releaseId + " is missing or failed signature verification");
        }
        return manifest;
    }

    public synchronized void markBootSucceeded(String releaseId) {
        UpdateStatus prev = this.status;
        if (BUNDLED_CANDIDATE.equals(releaseId)) {
            this.status = new UpdateStatus(
                    ClassLoaderConstants.BOOTSTRAPPER_VERSION,
                    BUNDLED_CANDIDATE,
                    ClassLoaderConstants.BOOTSTRAPPER_VERSION,
                    null,
                    true,
                    prev.getMode(),
                    prev.getConfiguredChannel(),
                    prev.getAvailableReleaseId(),
                    prev.getAvailableReleaseVersion(),
                    prev.isAvailableRequiresNewBootstrapper(),
                    prev.getStagedReleaseId(),
                    prev.getStagedReleaseVersion(),
                    prev.getLastGoodReleaseId(),
                    null
            );
            return;
        }

        ReleaseManifest manifest = findVerifiedLocalManifest(releaseId, Collections.emptySet());
        if (manifest != null) {
            writeTextAtomically(lastGoodFile, releaseId + "\n");
            recordChannelState(manifest);
            pruneOldReleases(releaseId, releaseId, prev.getStagedReleaseId());
            this.status = new UpdateStatus(
                    ClassLoaderConstants.BOOTSTRAPPER_VERSION,
                    releaseId,
                    manifest.getReleaseVersion(),
                    manifest.getChannel(),
                    false,
                    prev.getMode(),
                    prev.getConfiguredChannel(),
                    releaseId.equals(prev.getAvailableReleaseId()) ? null : prev.getAvailableReleaseId(),
                    releaseId.equals(prev.getAvailableReleaseId()) ? null : prev.getAvailableReleaseVersion(),
                    prev.isAvailableRequiresNewBootstrapper(),
                    null,
                    null,
                    releaseId,
                    null
            );
        }
    }

    public synchronized void markBootFailed(String releaseId) {
        if (releaseId == null || BUNDLED_CANDIDATE.equals(releaseId)) {
            return;
        }
        Set<String> blocked = readBlockedIds();
        blocked.add(releaseId);
        StringBuilder sb = new StringBuilder();
        for (String id : blocked) {
            sb.append(id).append('\n');
        }
        writeTextAtomically(blockedFile, sb.toString());

        String currentId = readSingleLine(currentFile);
        String lastGoodId = readSingleLine(lastGoodFile);
        if (releaseId.equals(currentId)) {
            if (lastGoodId != null && !lastGoodId.equals(releaseId) && !blocked.contains(lastGoodId)) {
                writeTextAtomically(currentFile, lastGoodId + "\n");
            } else {
                currentFile.delete();
            }
        }
    }

    public synchronized ActionResult checkForUpdates() {
        UpdaterConfig config = UpdaterConfig.readFromConfigYml(configFile);
        if (config.getMode() == UpdaterConfig.Mode.DISABLED) {
            UpdateStatus prev = this.status;
            this.status = withModeAndChannel(prev, config.getMode(), config.getChannel(), null, null, false, null);
            return new ActionResult(false, "Auto-update is disabled in config.yml.");
        }

        Optional<VerifiedRemoteManifest> remote = fetchTargetManifest(config.getChannel());
        if (!remote.isPresent()) {
            return new ActionResult(false, "Could not fetch or verify the release manifest for channel '" + config.getChannel().configName() + "'.");
        }

        ReleaseManifest manifest = remote.get().manifest;
        Set<String> blocked = readBlockedIds();
        UpdateStatus prev = this.status;
        String activeId = prev.getActiveReleaseId();

        if (manifest.getMinBootstrapperApi() > OtaTrustAnchors.BOOTSTRAPPER_API_VERSION) {
            this.status = withModeAndChannel(prev, config.getMode(), config.getChannel(),
                    manifest.getReleaseId(), manifest.getReleaseVersion(), true, null);
            return new ActionResult(false, "Update " + manifest.getReleaseVersion() + " requires updating the main plugin jar.");
        }

        if (!isEligibleTarget(manifest, config.getChannel(), activeId, blocked)) {
            this.status = withModeAndChannel(prev, config.getMode(), config.getChannel(), null, null, false, null);
            return new ActionResult(true, "You are already up to date on channel '" + config.getChannel().configName() + "'.");
        }

        this.status = withModeAndChannel(prev, config.getMode(), config.getChannel(),
                manifest.getReleaseId(), manifest.getReleaseVersion(), false, null);
        return new ActionResult(true, "Update available: " + manifest.getReleaseVersion() + " (" + manifest.getChannel().configName() + "). Run /ms update to stage it.");
    }

    public synchronized ActionResult approveAndStageUpdate() {
        if (platformSpec == null || bootstrapParentClassLoader == null) {
            return new ActionResult(false, "Updater is not initialized for this platform.");
        }
        UpdaterConfig config = UpdaterConfig.readFromConfigYml(configFile);
        if (config.getMode() == UpdaterConfig.Mode.DISABLED) {
            return new ActionResult(false, "Auto-update is disabled in config.yml.");
        }

        Optional<VerifiedRemoteManifest> remote = fetchTargetManifest(config.getChannel());
        if (!remote.isPresent()) {
            return new ActionResult(false, "Failed to fetch or verify the signed release manifest for channel '" + config.getChannel().configName() + "'.");
        }

        ReleaseManifest manifest = remote.get().manifest;
        if (manifest.getMinBootstrapperApi() > OtaTrustAnchors.BOOTSTRAPPER_API_VERSION) {
            UpdateStatus prev = this.status;
            this.status = withModeAndChannel(prev, config.getMode(), config.getChannel(),
                    manifest.getReleaseId(), manifest.getReleaseVersion(), true, null);
            return new ActionResult(false, "MineStore " + manifest.getReleaseVersion() + " requires updating the main plugin jar.");
        }

        Set<String> blocked = readBlockedIds();
        if (blocked.contains(manifest.getReleaseId())) {
            return new ActionResult(false, "Release " + manifest.getReleaseId() + " previously failed to start and is blocked.");
        }

        UpdateStatus prev = this.status;
        if (manifest.getReleaseId().equals(prev.getStagedReleaseId())) {
            return new ActionResult(true, "Release " + manifest.getReleaseVersion() + " is already staged. Restart the server to apply it.");
        }
        String currentTarget = readSingleLine(currentFile);
        if (!isEligibleTarget(manifest, config.getChannel(), prev.getActiveReleaseId(), blocked)) {
            if (manifest.getReleaseId().equals(currentTarget)) {
                return new ActionResult(true, "Release " + manifest.getReleaseVersion() + " is already active or staged.");
            }
            return new ActionResult(true, "You are already on the latest compatible release for channel '" + config.getChannel().configName() + "'.");
        }

        ActionResult result = stageAndActivate(remote.get(), platformSpec, bootstrapParentClassLoader);
        if (!result.isSuccess()) {
            this.status = withModeAndChannel(prev, config.getMode(), config.getChannel(),
                    manifest.getReleaseId(), manifest.getReleaseVersion(), false, result.getMessage());
            return result;
        }

        this.status = new UpdateStatus(
                prev.getBootstrapperVersion(),
                prev.getActiveReleaseId(),
                prev.getActiveReleaseVersion(),
                prev.getActiveChannel(),
                prev.isRunningBundled(),
                config.getMode(),
                config.getChannel(),
                null,
                null,
                false,
                manifest.getReleaseId(),
                manifest.getReleaseVersion(),
                prev.getLastGoodReleaseId(),
                null
        );
        return new ActionResult(true, "Staged MineStore " + manifest.getReleaseVersion() + ". Restart the server to apply it.");
    }

    public synchronized ActionResult rollbackToLastGood() {
        String lastGoodId = readSingleLine(lastGoodFile);
        if (lastGoodId == null) {
            return new ActionResult(false, "No previous working release is recorded to roll back to.");
        }
        Set<String> blocked = readBlockedIds();
        ReleaseManifest lastGoodManifest = findVerifiedLocalManifest(lastGoodId, blocked);
        if (lastGoodManifest == null) {
            return new ActionResult(false, "Recorded fallback release '" + lastGoodId + "' is missing or failed verification.");
        }
        String currentId = readSingleLine(currentFile);
        if (lastGoodId.equals(currentId)) {
            return new ActionResult(false, "Already pointing to the last known good release (" + lastGoodId + ").");
        }
        writeTextAtomically(currentFile, lastGoodId + "\n");
        UpdateStatus prev = this.status;
        this.status = new UpdateStatus(
                prev.getBootstrapperVersion(),
                prev.getActiveReleaseId(),
                prev.getActiveReleaseVersion(),
                prev.getActiveChannel(),
                prev.isRunningBundled(),
                prev.getMode(),
                prev.getConfiguredChannel(),
                prev.getAvailableReleaseId(),
                prev.getAvailableReleaseVersion(),
                prev.isAvailableRequiresNewBootstrapper(),
                null,
                null,
                lastGoodId,
                null
        );
        return new ActionResult(true, "Rolled back next boot target to " + lastGoodManifest.getReleaseVersion() + ". Restart the server to apply it.");
    }

    private ActionResult stageAndActivate(VerifiedRemoteManifest remote, PlatformSpec spec, ClassLoader parentClassLoader) {
        ensureDirectories();
        ReleaseManifest manifest = remote.manifest;
        String releaseId = manifest.getReleaseId();
        File releaseDir = new File(releasesDir, releaseId);

        if (findVerifiedLocalManifest(releaseId, Collections.emptySet()) == null || !allArtifactsPresent(releaseDir, manifest, spec)) {
            File stagingDir = new File(releasesDir, releaseId + ".staging");
            deleteRecursively(stagingDir);
            File stagingJarsDir = new File(stagingDir, "jars");
            if (!stagingJarsDir.mkdirs() && !stagingJarsDir.isDirectory()) {
                return new ActionResult(false, "Could not create staging directory: " + stagingJarsDir.getAbsolutePath());
            }

            try {
                MineStoreDependencies deps = manifest.buildDependenciesFor(spec);
                stager.stage(deps, stagingJarsDir, parentClassLoader);
            } catch (Throwable t) {
                deleteRecursively(stagingDir);
                return new ActionResult(false, "Failed to download or relocate update " + manifest.getReleaseVersion() + ": " + t.getMessage());
            }

            try {
                writeBytesAtomically(new File(stagingDir, "manifest.txt"), remote.manifestBytes);
                writeBytesAtomically(new File(stagingDir, "manifest.txt.sig"), remote.signatureBytes);
            } catch (IOException e) {
                deleteRecursively(stagingDir);
                return new ActionResult(false, "Failed to write manifest files in staging: " + e.getMessage());
            }

            if (releaseDir.exists()) {
                deleteRecursively(releaseDir);
            }
            try {
                moveDirectoryAtomically(stagingDir.toPath(), releaseDir.toPath());
            } catch (IOException e) {
                deleteRecursively(stagingDir);
                return new ActionResult(false, "Failed to finalize staged release directory: " + e.getMessage());
            }
        }

        writeTextAtomically(currentFile, releaseId + "\n");
        recordChannelState(manifest);
        return new ActionResult(true, "Staged release " + releaseId);
    }

    private boolean allArtifactsPresent(File releaseDir, ReleaseManifest manifest, PlatformSpec spec) {
        File jarsDir = new File(releaseDir, "jars");
        if (!jarsDir.isDirectory()) {
            return false;
        }
        MineStoreDependencies deps = manifest.buildDependenciesFor(spec);
        for (MineStorePluginDependency dep : deps.getDependencies()) {
            File jar = new File(jarsDir, dep.getName() + (dep.getVersion().isEmpty() ? ".jar" : "-" + dep.getVersion() + ".jar"));
            if (!dep.verifyLocalSha256(jar)) {
                return false;
            }
        }
        return true;
    }

    private Optional<VerifiedRemoteManifest> fetchTargetManifest(UpdaterConfig.Channel configuredChannel) {
        Optional<VerifiedRemoteManifest> primary = fetchAndVerifyManifest(configuredChannel);
        if (configuredChannel != UpdaterConfig.Channel.DEV) {
            return primary;
        }
        Optional<VerifiedRemoteManifest> stable = fetchAndVerifyManifest(UpdaterConfig.Channel.STABLE);
        if (!primary.isPresent()) {
            return stable;
        }
        if (stable.isPresent() && stable.get().manifest.getSerial() > primary.get().manifest.getSerial()) {
            return stable;
        }
        return primary;
    }

    private Optional<VerifiedRemoteManifest> fetchAndVerifyManifest(UpdaterConfig.Channel channel) {
        if (pinnedKeys.isEmpty()) {
            return Optional.empty();
        }
        String channelUrl = manifestBaseUrl + "/" + channel.configName();
        Optional<byte[]> manifestBytes = fetcher.get(channelUrl + "/manifest.txt", MANIFEST_CONNECT_TIMEOUT_MS, MANIFEST_READ_TIMEOUT_MS);
        Optional<byte[]> sigBytes = fetcher.get(channelUrl + "/manifest.txt.sig", MANIFEST_CONNECT_TIMEOUT_MS, MANIFEST_READ_TIMEOUT_MS);
        if (!manifestBytes.isPresent() || !sigBytes.isPresent()) {
            return Optional.empty();
        }
        String sigText = new String(sigBytes.get(), StandardCharsets.UTF_8).trim();
        if (!ReleaseManifest.verifySignature(manifestBytes.get(), sigText, pinnedKeys)) {
            System.err.println("[MineStore] Manifest signature verification failed for channel " + channel.configName());
            return Optional.empty();
        }
        try {
            ReleaseManifest parsed = ReleaseManifest.parse(manifestBytes.get());
            if (parsed.getChannel() != channel) {
                System.err.println("[MineStore] Manifest channel mismatch: expected " + channel.configName() + ", got " + parsed.getChannel().configName());
                return Optional.empty();
            }
            return Optional.of(new VerifiedRemoteManifest(manifestBytes.get(), sigBytes.get(), parsed));
        } catch (Exception e) {
            System.err.println("[MineStore] Invalid manifest for channel " + channel.configName() + ": " + e.getMessage());
            return Optional.empty();
        }
    }

    private boolean isEligibleTarget(ReleaseManifest remote, UpdaterConfig.Channel configuredChannel,
                                     String activeId, Set<String> blocked) {
        if (blocked.contains(remote.getReleaseId())) {
            return false;
        }
        if (remote.getReleaseId().equals(activeId)) {
            return false;
        }
        Properties state = readChannelState();
        String maxSerialKey = "maxSerial." + remote.getChannel().configName();
        long maxKnownForChannel = parseLongOrDefault(state.getProperty(maxSerialKey), 0L);
        if (remote.getSerial() < maxKnownForChannel) {
            return false;
        }
        ReleaseManifest activeManifest = activeId == null ? null : findVerifiedLocalManifest(activeId, Collections.emptySet());
        if (activeManifest != null
                && (configuredChannel == UpdaterConfig.Channel.DEV || activeManifest.getChannel() == remote.getChannel())) {
            return remote.getSerial() > activeManifest.getSerial();
        }
        return true;
    }

    private ReleaseManifest findVerifiedLocalManifest(String releaseId, Set<String> blocked) {
        if (releaseId == null || !ReleaseManifest.isValidReleaseId(releaseId) || blocked.contains(releaseId)) {
            return null;
        }
        if (pinnedKeys.isEmpty()) {
            return null;
        }
        File dir = new File(releasesDir, releaseId);
        File manifestFile = new File(dir, "manifest.txt");
        File sigFile = new File(dir, "manifest.txt.sig");
        if (!manifestFile.isFile() || !sigFile.isFile()) {
            return null;
        }
        try {
            byte[] manifestBytes = Files.readAllBytes(manifestFile.toPath());
            String sigText = new String(Files.readAllBytes(sigFile.toPath()), StandardCharsets.UTF_8).trim();
            if (!ReleaseManifest.verifySignature(manifestBytes, sigText, pinnedKeys)) {
                return null;
            }
            return ReleaseManifest.parse(manifestBytes);
        } catch (Exception e) {
            return null;
        }
    }

    private boolean hasBundledJars(PlatformSpec spec) {
        if (spec == null || spec.getInnerArtifactNames().isEmpty()) {
            return false;
        }
        for (String name : spec.getInnerArtifactNames()) {
            try (InputStream in = MineStoreUpdater.class.getResourceAsStream("/jars/" + name + ".jarjar")) {
                if (in == null) {
                    return false;
                }
            } catch (IOException e) {
                return false;
            }
        }
        return true;
    }

    private UpdateStatus buildInitialStatus() {
        UpdaterConfig config = UpdaterConfig.readFromConfigYml(configFile);
        return new UpdateStatus(
                ClassLoaderConstants.BOOTSTRAPPER_VERSION,
                null,
                null,
                null,
                false,
                config.getMode(),
                config.getChannel(),
                null,
                null,
                false,
                null,
                null,
                readSingleLine(lastGoodFile),
                null
        );
    }

    private static UpdateStatus withModeAndChannel(
            UpdateStatus prev,
            UpdaterConfig.Mode mode,
            UpdaterConfig.Channel channel,
            String availableId,
            String availableVersion,
            boolean requiresNewBootstrapper,
            String lastError
    ) {
        return new UpdateStatus(
                prev.getBootstrapperVersion(),
                prev.getActiveReleaseId(),
                prev.getActiveReleaseVersion(),
                prev.getActiveChannel(),
                prev.isRunningBundled(),
                mode,
                channel,
                availableId,
                availableVersion,
                requiresNewBootstrapper,
                prev.getStagedReleaseId(),
                prev.getStagedReleaseVersion(),
                prev.getLastGoodReleaseId(),
                lastError
        );
    }

    private void ensureDirectories() {
        if (!dependenciesFolder.exists()) {
            dependenciesFolder.mkdirs();
        }
        if (!releasesDir.exists()) {
            releasesDir.mkdirs();
        }
        if (!relocatorDir.exists()) {
            relocatorDir.mkdirs();
        }
    }

    private Properties readChannelState() {
        Properties props = new Properties();
        if (!channelStateFile.isFile()) {
            return props;
        }
        try (InputStream in = new ByteArrayInputStream(Files.readAllBytes(channelStateFile.toPath()))) {
            props.load(in);
        } catch (IOException ignored) {
        }
        return props;
    }

    private void recordChannelState(ReleaseManifest manifest) {
        Properties props = readChannelState();
        String key = "maxSerial." + manifest.getChannel().configName();
        long prevMax = parseLongOrDefault(props.getProperty(key), 0L);
        if (manifest.getSerial() > prevMax) {
            props.setProperty(key, Long.toString(manifest.getSerial()));
        }
        props.setProperty("active.channel", manifest.getChannel().configName());
        props.setProperty("active.version", manifest.getReleaseVersion());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            props.store(out, "MineStore OTA state");
            writeBytesAtomically(channelStateFile, out.toByteArray());
        } catch (IOException ignored) {
        }
    }

    private void pruneOldReleases(String keepA, String keepB, String keepC) {
        File[] children = releasesDir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (!child.isDirectory()) {
                continue;
            }
            String name = child.getName();
            if (name.equals(keepA) || name.equals(keepB) || name.equals(keepC)) {
                continue;
            }
            deleteRecursively(child);
        }
    }

    private Set<String> readBlockedIds() {
        Set<String> blocked = new LinkedHashSet<>();
        if (!blockedFile.isFile()) {
            return blocked;
        }
        try {
            String content = new String(Files.readAllBytes(blockedFile.toPath()), StandardCharsets.UTF_8);
            for (String line : content.split("\r?\n")) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty()) {
                    blocked.add(trimmed);
                }
            }
        } catch (IOException ignored) {
        }
        return blocked;
    }

    private static String readSingleLine(File file) {
        if (file == null || !file.isFile()) {
            return null;
        }
        try {
            String content = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim();
            return content.isEmpty() ? null : content;
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeTextAtomically(File target, String text) {
        try {
            writeBytesAtomically(target, text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            e.printStackTrace(System.err);
        }
    }

    private static void writeBytesAtomically(File target, byte[] bytes) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        File temp = new File(parent, target.getName() + ".tmp");
        Files.write(temp.toPath(), bytes);
        moveAtomically(temp.toPath(), target.toPath());
    }

    private static void moveDirectoryAtomically(Path source, Path target) throws IOException {
        moveAtomically(source, target);
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        file.delete();
    }

    private static long parseLongOrDefault(String raw, long defaultValue) {
        if (raw == null || raw.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
