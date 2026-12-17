package me.chrommob.minestore.classloader.updater;

import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class ReleaseManifestTest {
    private static KeyPair generateKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair();
    }

    private static Map<String, String> validEntries() {
        Map<String, String> entries = new HashMap<>();
        entries.put("manifest.version", "1");
        entries.put("key.id", "2026-primary");
        entries.put("release.id", "v3.9.2-b010");
        entries.put("release.version", "3.9.2");
        entries.put("release.channel", "stable");
        entries.put("release.serial", "10");
        entries.put("bootstrapper.min_api", "1");
        entries.put("artifact.MineStore-Common.url", "https://github.com/ChromMob/MineStoreRecode/releases/download/v3.9.2-b010/MineStore-Common.jarjar");
        entries.put("artifact.MineStore-Common.sha256", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa");
        entries.put("artifact.MineStore-Common.size", "1024");
        entries.put("artifact.MineStore-Bukkit.url", "https://github.com/ChromMob/MineStoreRecode/releases/download/v3.9.2-b010/MineStore-Bukkit.jarjar");
        entries.put("artifact.MineStore-Bukkit.sha256", "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb");
        entries.put("artifact.MineStore-Bukkit.size", "2048");
        entries.put("artifact.MineStore-Bukkit-Kyori-Native.url", "https://github.com/ChromMob/MineStoreRecode/releases/download/v3.9.2-b010/MineStore-Bukkit-Kyori-Native.jarjar");
        entries.put("artifact.MineStore-Bukkit-Kyori-Native.sha256", "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc");
        entries.put("artifact.MineStore-Bukkit-Kyori-Native.size", "512");
        entries.put("dep.common.0", "org.incendo:cloud-core:2.0.0|dddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddddd|maven");
        entries.put("dep.velocity-adventure.0", "net.kyori:adventure-text-minimessage:4.18.0|eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee|maven");
        return entries;
    }

    @Test
    public void verifiesValidSignatureAndRejectsTampering() throws Exception {
        KeyPair kp = generateKeyPair();
        String privB64 = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        byte[] canonical = ReleaseManifest.toCanonicalBytes(validEntries());
        String sig = ManifestTool.sign(canonical, privB64);

        Map<String, PublicKey> keys = Collections.singletonMap("2026-primary", kp.getPublic());
        assertTrue(ReleaseManifest.verifySignature(canonical, sig, keys));

        byte[] tampered = new String(canonical, StandardCharsets.UTF_8)
                .replace("3.9.2", "3.9.9")
                .getBytes(StandardCharsets.UTF_8);
        assertFalse(ReleaseManifest.verifySignature(tampered, sig, keys));

        ReleaseManifest parsed = ReleaseManifest.parse(canonical);
        assertEquals("v3.9.2-b010", parsed.getReleaseId());
        assertEquals(10L, parsed.getSerial());
        assertEquals(UpdaterConfig.Channel.STABLE, parsed.getChannel());

        PlatformSpec bukkitSpec = new PlatformSpec(
                "bukkit",
                Collections.singleton("kyori-native"),
                Collections.emptyMap(),
                null,
                "me.chrommob.minestore.platforms.bukkit.MineStoreBukkit",
                Arrays.asList("MineStore-Common", "MineStore-Bukkit", "MineStore-Bukkit-Kyori-Native")
        );
        MineStoreDependencies deps = parsed.buildDependenciesFor(bukkitSpec);
        assertEquals(4, deps.getDependencies().size());
        for (MineStorePluginDependency dep : deps.getDependencies()) {
            assertNotNull(dep.getExpectedSha256());
        }
    }

    @Test
    public void supportsKeyRotationWithBackupKey() throws Exception {
        KeyPair backup = generateKeyPair();
        String privB64 = Base64.getEncoder().encodeToString(backup.getPrivate().getEncoded());
        Map<String, String> entries = validEntries();
        entries.put("key.id", "2026-backup");
        byte[] canonical = ReleaseManifest.toCanonicalBytes(entries);
        String sig = ManifestTool.sign(canonical, privB64);

        Map<String, PublicKey> keys = new HashMap<>();
        keys.put("2026-primary", generateKeyPair().getPublic());
        keys.put("2026-backup", backup.getPublic());
        assertTrue(ReleaseManifest.verifySignature(canonical, sig, keys));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsPathTraversalInReleaseId() {
        Map<String, String> entries = validEntries();
        entries.put("release.id", "../evil");
        ReleaseManifest.parse(ReleaseManifest.toCanonicalBytes(entries));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsUntrustedArtifactHost() {
        Map<String, String> entries = validEntries();
        entries.put("artifact.MineStore-Common.url", "https://evil.example.com/MineStore-Common.jarjar");
        ReleaseManifest.parse(ReleaseManifest.toCanonicalBytes(entries));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNonHttpsArtifactUrl() {
        Map<String, String> entries = validEntries();
        entries.put("artifact.MineStore-Common.url", "http://github.com/ChromMob/MineStoreRecode/releases/download/x/MineStore-Common.jarjar");
        ReleaseManifest.parse(ReleaseManifest.toCanonicalBytes(entries));
    }

    @Test
    public void loadsEmbeddedPinnedPublicKeys() {
        Map<String, PublicKey> keys = OtaTrustAnchors.loadPinnedKeys();
        assertTrue(keys.containsKey("2026-primary"));
        assertTrue(keys.containsKey("2026-backup"));
        assertNotNull(keys.get("2026-primary"));
        assertNotNull(keys.get("2026-backup"));
    }

    @Test
    public void fabricInverseRelocationsAreIdempotent() {
        Map<String, String> fabricRelocs = new HashMap<>();
        fabricRelocs.put("me.chrommob.libs.incendo", "org.incendo.cloud");
        fabricRelocs.put("me.chrommob.libs.geantyref", "io.leangen.geantyref");

        MineStorePluginDependency dep = new MineStorePluginDependency("", "MineStore-Fabric", "", fabricRelocs, null);
        dep.applyAdditionalRelocations(fabricRelocs);

        assertEquals("me.chrommob.libs.mysql", dep.getRelocations().get("com.mysql"));
        assertEquals("me.chrommob.libs.gson", dep.getRelocations().get("com.google.gson"));
        assertFalse(dep.getRelocations().containsKey("org.incendo.cloud"));
        assertFalse(dep.getRelocations().containsKey("me.chrommob.libs.incendo"));
        assertFalse(dep.getRelocations().containsKey("io.leangen.geantyref"));
        assertFalse(dep.getRelocations().containsKey("me.chrommob.libs.geantyref"));
    }
}
