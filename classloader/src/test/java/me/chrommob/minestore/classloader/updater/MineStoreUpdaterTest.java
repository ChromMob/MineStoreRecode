package me.chrommob.minestore.classloader.updater;

import me.chrommob.minestore.classloader.RelocationHandler;
import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MineStoreUpdaterTest {
    private static final String BASE_URL = "https://chrommob.github.io/MineStoreRecode";

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private KeyPair keyPair;
    private String privB64;
    private Map<String, PublicKey> pinnedKeys;
    private File dataFolder;
    private File depsFolder;
    private File configFile;
    private Map<String, byte[]> remoteFiles;
    private AtomicInteger networkCalls;
    private PlatformSpec spec;

    @Before
    public void setUp() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        keyPair = kpg.generateKeyPair();
        privB64 = Base64.getEncoder().encodeToString(keyPair.getPrivate().getEncoded());
        pinnedKeys = Collections.singletonMap("2026-primary", keyPair.getPublic());

        dataFolder = temp.newFolder("plugin");
        depsFolder = new File(dataFolder, "dependencies");
        configFile = new File(dataFolder, "config.yml");
        remoteFiles = new HashMap<>();
        networkCalls = new AtomicInteger();

        spec = new PlatformSpec(
                "velocity",
                Collections.emptySet(),
                Collections.emptyMap(),
                null,
                "me.chrommob.minestore.platforms.velocity.MineStoreVelocity",
                Arrays.asList("MineStore-Common", "MineStore-Velocity")
        );
    }

    private MineStoreUpdater newUpdater() {
        MineStoreUpdater.HttpFetcher fetcher = (url, c, r) -> {
            networkCalls.incrementAndGet();
            return Optional.ofNullable(remoteFiles.get(url));
        };
        RelocationHandler copyRelocator = new RelocationHandler() {
            @Override
            public boolean relocate(File file, File relocated, Map<String, String> relocations) {
                try {
                    Files.copy(file.toPath(), relocated.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    return true;
                } catch (Exception e) {
                    return false;
                }
            }
        };
        MineStoreUpdater.DependencyStager stager = (deps, stagingJarsDir, parent) -> {
            for (MineStorePluginDependency dep : deps.getDependencies()) {
                String url = dep.getDirectUrl();
                byte[] bytes = fetcher.get(url, 5000, 10000)
                        .orElseThrow(() -> new IllegalStateException("Missing remote artifact: " + url));
                if (dep.getExpectedSize() >= 0 && bytes.length != dep.getExpectedSize()) {
                    throw new IllegalStateException("Size mismatch for " + dep.getName());
                }
                if (dep.getExpectedSha256() != null
                        && !dep.getExpectedSha256().equalsIgnoreCase(MineStorePluginDependency.getSha256(bytes))) {
                    throw new IllegalStateException("SHA-256 mismatch for " + dep.getName());
                }
                File target = new File(stagingJarsDir, dep.getName() + (dep.getVersion().isEmpty() ? ".jar" : "-" + dep.getVersion() + ".jar"));
                Files.write(target.toPath(), bytes);
            }
            Set<File> used = new HashSet<>();
            deps.getDependencyJars(stagingJarsDir, used, copyRelocator);
        };
        return new MineStoreUpdater(depsFolder, fetcher, pinnedKeys, BASE_URL, stager);
    }

    private void publishRelease(String channelPath, String releaseId, String version, String channel, long serial, int minApi, byte[] commonJar, byte[] velocityJar) throws Exception {
        String commonUrl = BASE_URL + "/" + channelPath + "/" + releaseId + "/MineStore-Common.jarjar";
        String velUrl = BASE_URL + "/" + channelPath + "/" + releaseId + "/MineStore-Velocity.jarjar";
        remoteFiles.put(commonUrl, commonJar);
        remoteFiles.put(velUrl, velocityJar);

        Map<String, String> entries = new HashMap<>();
        entries.put("manifest.version", "1");
        entries.put("key.id", "2026-primary");
        entries.put("release.id", releaseId);
        entries.put("release.version", version);
        entries.put("release.channel", channel);
        entries.put("release.serial", Long.toString(serial));
        entries.put("bootstrapper.min_api", Integer.toString(minApi));
        entries.put("artifact.MineStore-Common.url", commonUrl);
        entries.put("artifact.MineStore-Common.sha256", MineStorePluginDependency.getSha256(commonJar));
        entries.put("artifact.MineStore-Common.size", Integer.toString(commonJar.length));
        entries.put("artifact.MineStore-Velocity.url", velUrl);
        entries.put("artifact.MineStore-Velocity.sha256", MineStorePluginDependency.getSha256(velocityJar));
        entries.put("artifact.MineStore-Velocity.size", Integer.toString(velocityJar.length));

        byte[] manifestBytes = ReleaseManifest.toCanonicalBytes(entries);
        byte[] sigBytes = (ManifestTool.sign(manifestBytes, privB64) + "\n").getBytes(StandardCharsets.UTF_8);

        remoteFiles.put(BASE_URL + "/" + channelPath + "/manifest.txt", manifestBytes);
        remoteFiles.put(BASE_URL + "/" + channelPath + "/manifest.txt.sig", sigBytes);
    }

    private void writeConfig(String mode, String channel) throws Exception {
        String yaml = "auto-update:\n  mode: " + mode + "\n  channel: " + channel + "\n";
        Files.write(configFile.toPath(), yaml.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    public void firstRunInstallsThenAskModeNotifiesAndStagesOnApproval() throws Exception {
        writeConfig("ask", "stable");
        publishRelease("stable", "v3.9.2-b001", "3.9.2", "stable", 1L, 1,
                "common-1".getBytes(StandardCharsets.UTF_8), "vel-1".getBytes(StandardCharsets.UTF_8));

        MineStoreUpdater firstBoot = newUpdater();
        firstBoot.prepareForBoot(spec, getClass().getClassLoader());
        List<String> candidates = firstBoot.getBootCandidates(spec);
        assertEquals(Collections.singletonList("v3.9.2-b001"), candidates);
        firstBoot.markBootSucceeded("v3.9.2-b001");

        // Publish newer release on stable channel.
        publishRelease("stable", "v3.9.3-b002", "3.9.3", "stable", 2L, 1,
                "common-2".getBytes(StandardCharsets.UTF_8), "vel-2".getBytes(StandardCharsets.UTF_8));

        MineStoreUpdater secondBoot = newUpdater();
        secondBoot.prepareForBoot(spec, getClass().getClassLoader());
        secondBoot.markBootSucceeded("v3.9.2-b001");
        assertEquals("v3.9.2-b001", secondBoot.getBootCandidates(spec).get(0));
        assertTrue(secondBoot.getStatus().hasPendingUpdate());
        assertEquals("v3.9.3-b002", secondBoot.getStatus().getAvailableReleaseId());

        // Admin approves via /ms update.
        MineStoreUpdater.ActionResult result = secondBoot.approveAndStageUpdate();
        assertTrue(result.isSuccess());
        assertFalse(secondBoot.getStatus().hasPendingUpdate());
        assertEquals("v3.9.3-b002", secondBoot.getStatus().getStagedReleaseId());

        // Next boot picks up staged release and keeps last-good as fallback.
        MineStoreUpdater thirdBoot = newUpdater();
        thirdBoot.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals(Arrays.asList("v3.9.3-b002", "v3.9.2-b001"), thirdBoot.getBootCandidates(spec));
    }

    @Test
    public void rejectsTamperedArtifactAndDowngrade() throws Exception {
        writeConfig("auto", "stable");
        publishRelease("stable", "v3.9.2-b010", "3.9.2", "stable", 10L, 1,
                "common-10".getBytes(StandardCharsets.UTF_8), "vel-10".getBytes(StandardCharsets.UTF_8));

        MineStoreUpdater firstBoot = newUpdater();
        firstBoot.prepareForBoot(spec, getClass().getClassLoader());
        firstBoot.markBootSucceeded("v3.9.2-b010");

        // Publish serial 11 with tampered bytes at the artifact URL.
        publishRelease("stable", "v3.9.3-b011", "3.9.3", "stable", 11L, 1,
                "common-11".getBytes(StandardCharsets.UTF_8), "vel-11".getBytes(StandardCharsets.UTF_8));
        remoteFiles.put(BASE_URL + "/stable/v3.9.3-b011/MineStore-Common.jarjar", "tampered!".getBytes(StandardCharsets.UTF_8));

        MineStoreUpdater tamperedBoot = newUpdater();
        tamperedBoot.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals(Collections.singletonList("v3.9.2-b010"), tamperedBoot.getBootCandidates(spec));

        // Publish lower serial 9 (downgrade attempt) with valid signature.
        publishRelease("stable", "v3.9.1-b009", "3.9.1", "stable", 9L, 1,
                "common-9".getBytes(StandardCharsets.UTF_8), "vel-9".getBytes(StandardCharsets.UTF_8));
        MineStoreUpdater downgradeBoot = newUpdater();
        downgradeBoot.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals(Collections.singletonList("v3.9.2-b010"), downgradeBoot.getBootCandidates(spec));
    }

    @Test
    public void disabledModeMakesZeroNetworkCalls() throws Exception {
        writeConfig("ask", "stable");
        publishRelease("stable", "v3.9.2-b001", "3.9.2", "stable", 1L, 1,
                "common-1".getBytes(StandardCharsets.UTF_8), "vel-1".getBytes(StandardCharsets.UTF_8));
        MineStoreUpdater firstBoot = newUpdater();
        firstBoot.prepareForBoot(spec, getClass().getClassLoader());
        firstBoot.markBootSucceeded("v3.9.2-b001");

        writeConfig("disabled", "stable");
        networkCalls.set(0);
        MineStoreUpdater disabledBoot = newUpdater();
        disabledBoot.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals(0, networkCalls.get());
        assertEquals(Collections.singletonList("v3.9.2-b001"), disabledBoot.getBootCandidates(spec));
    }

    @Test
    public void failedBootBlocksBadReleaseAndRollsBackToLastGood() throws Exception {
        writeConfig("auto", "stable");
        publishRelease("stable", "v3.9.2-b001", "3.9.2", "stable", 1L, 1,
                "common-1".getBytes(StandardCharsets.UTF_8), "vel-1".getBytes(StandardCharsets.UTF_8));
        MineStoreUpdater boot1 = newUpdater();
        boot1.prepareForBoot(spec, getClass().getClassLoader());
        boot1.markBootSucceeded("v3.9.2-b001");

        publishRelease("stable", "v3.9.3-b002", "3.9.3", "stable", 2L, 1,
                "common-2".getBytes(StandardCharsets.UTF_8), "vel-2".getBytes(StandardCharsets.UTF_8));
        MineStoreUpdater boot2 = newUpdater();
        boot2.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals(Arrays.asList("v3.9.3-b002", "v3.9.2-b001"), boot2.getBootCandidates(spec));

        boot2.markBootFailed("v3.9.3-b002");
        assertEquals(Collections.singletonList("v3.9.2-b001"), boot2.getBootCandidates(spec));

        // Even after restart, blocked release is not retried.
        MineStoreUpdater boot3 = newUpdater();
        boot3.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals(Collections.singletonList("v3.9.2-b001"), boot3.getBootCandidates(spec));
    }

    @Test
    public void rollbackCommandRestoresLastGoodAndSkipsIncompatibleMinApi() throws Exception {
        writeConfig("auto", "stable");
        publishRelease("stable", "v3.9.2-b001", "3.9.2", "stable", 1L, 1,
                "common-1".getBytes(StandardCharsets.UTF_8), "vel-1".getBytes(StandardCharsets.UTF_8));
        MineStoreUpdater boot1 = newUpdater();
        boot1.prepareForBoot(spec, getClass().getClassLoader());
        boot1.markBootSucceeded("v3.9.2-b001");

        publishRelease("stable", "v3.9.3-b002", "3.9.3", "stable", 2L, 1,
                "common-2".getBytes(StandardCharsets.UTF_8), "vel-2".getBytes(StandardCharsets.UTF_8));
        MineStoreUpdater boot2 = newUpdater();
        boot2.prepareForBoot(spec, getClass().getClassLoader());
        boot2.markBootSucceeded("v3.9.3-b002");

        // Publish min_api=99 (requires newer bootstrapper) -> should not stage.
        publishRelease("stable", "v4.0.0-b003", "4.0.0", "stable", 3L, 99,
                "common-3".getBytes(StandardCharsets.UTF_8), "vel-3".getBytes(StandardCharsets.UTF_8));
        MineStoreUpdater boot3 = newUpdater();
        boot3.prepareForBoot(spec, getClass().getClassLoader());
        boot3.markBootSucceeded("v3.9.3-b002");
        assertTrue(boot3.getStatus().isAvailableRequiresNewBootstrapper());
        assertFalse(boot3.approveAndStageUpdate().isSuccess());

        // Manual rollback command points back to v3.9.2-b001? Wait: markBootSucceeded("v3.9.3-b002") updated last-good to v3.9.3-b002.
        // Stage v3.9.4-b004, then test rollbackToLastGood() restores v3.9.3-b002 before v3.9.4-b004 is booted!
        publishRelease("stable", "v3.9.4-b004", "3.9.4", "stable", 4L, 1,
                "common-4".getBytes(StandardCharsets.UTF_8), "vel-4".getBytes(StandardCharsets.UTF_8));
        writeConfig("ask", "stable");
        MineStoreUpdater.ActionResult staged = boot3.approveAndStageUpdate();
        assertTrue(staged.isSuccess());
        MineStoreUpdater.ActionResult rolledBack = boot3.rollbackToLastGood();
        assertTrue(rolledBack.isSuccess());
        assertEquals("v3.9.3-b002", boot3.getBootCandidates(spec).get(0));
    }

    @Test
    public void devChannelFallsBackToNewerStableAndUpgradesBackToNewerDev() throws Exception {
        writeConfig("auto", "dev");
        publishRelease("dev", "v3.9.2-dev-b010", "3.9.2-dev", "dev", 10L, 1,
                "common-dev-10".getBytes(StandardCharsets.UTF_8), "vel-dev-10".getBytes(StandardCharsets.UTF_8));

        MineStoreUpdater boot1 = newUpdater();
        boot1.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals("v3.9.2-dev-b010", boot1.getBootCandidates(spec).get(0));
        boot1.markBootSucceeded("v3.9.2-dev-b010");

        // Stable gets a newer release (serial 12 > dev serial 10): dev channel should adopt stable.
        publishRelease("stable", "v3.10.0-b012", "3.10.0", "stable", 12L, 1,
                "common-stable-12".getBytes(StandardCharsets.UTF_8), "vel-stable-12".getBytes(StandardCharsets.UTF_8));
        MineStoreUpdater boot2 = newUpdater();
        boot2.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals("v3.10.0-b012", boot2.getBootCandidates(spec).get(0));
        boot2.markBootSucceeded("v3.10.0-b012");

        // Dev gets an even newer release (serial 13 > 12): should upgrade back to dev.
        publishRelease("dev", "v3.10.1-dev-b013", "3.10.1-dev", "dev", 13L, 1,
                "common-dev-13".getBytes(StandardCharsets.UTF_8), "vel-dev-13".getBytes(StandardCharsets.UTF_8));
        MineStoreUpdater boot3 = newUpdater();
        boot3.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals("v3.10.1-dev-b013", boot3.getBootCandidates(spec).get(0));
        boot3.markBootSucceeded("v3.10.1-dev-b013");

        // If dev disappears while stable is still older (serial 12 < 13), do not downgrade.
        remoteFiles.remove(BASE_URL + "/dev/manifest.txt");
        remoteFiles.remove(BASE_URL + "/dev/manifest.txt.sig");
        MineStoreUpdater boot4 = newUpdater();
        boot4.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals("v3.10.1-dev-b013", boot4.getBootCandidates(spec).get(0));
        boot4.markBootSucceeded("v3.10.1-dev-b013");
        MineStoreUpdater.ActionResult check = boot4.checkForUpdates();
        assertTrue(check.isSuccess());
        assertEquals(null, boot4.getStatus().getAvailableReleaseId());
        MineStoreUpdater.ActionResult stage = boot4.approveAndStageUpdate();
        assertTrue(stage.isSuccess());
        assertEquals(null, boot4.getStatus().getStagedReleaseId());
        assertEquals("v3.10.1-dev-b013", boot4.getBootCandidates(spec).get(0));
    }

    @Test
    public void devChannelUsesStableWhenDevManifestMissingOnFirstRun() throws Exception {
        writeConfig("ask", "dev");
        publishRelease("stable", "v3.10.0-b012", "3.10.0", "stable", 12L, 1,
                "common-stable-12".getBytes(StandardCharsets.UTF_8), "vel-stable-12".getBytes(StandardCharsets.UTF_8));

        MineStoreUpdater boot = newUpdater();
        boot.prepareForBoot(spec, getClass().getClassLoader());
        assertEquals("v3.10.0-b012", boot.getBootCandidates(spec).get(0));
    }
}
