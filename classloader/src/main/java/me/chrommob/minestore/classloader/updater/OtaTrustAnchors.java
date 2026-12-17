package me.chrommob.minestore.classloader.updater;

import java.net.URI;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class OtaTrustAnchors {
    public static final int BOOTSTRAPPER_API_VERSION = 1;
    public static final String DEFAULT_REPO_OWNER = "ChromMob";
    public static final String DEFAULT_REPO_NAME = "MineStoreRecode";
    public static final String DEFAULT_OTA_BASE_URL = "https://chrommob.github.io/MineStoreRecode";

    private static final Map<String, String> PINNED_PUBLIC_KEY_B64;
    static {
        Map<String, String> keys = new HashMap<>();
        // Pinned ECDSA P-256 X.509 SPKI Base64 public keys (generate rotation keys via ./gradlew generateOtaKeypair).
        keys.put("2026-primary", "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEcrl41S+upj2gdOuFnR9q8Rdbxv9Wpy4NO41ObxrOno3CwrebhjfJXspAhRQQub+A5UgGR14rWvp5TnnJhgmBeg==");
        keys.put("2026-backup", "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE32MxnvALT/uSkLYrO/4RV99ZWXXPaE5f6cB27bNspxO/EQffYFenyfgHwiJD9Q1ESSqjz9IWxNg3v09BZr8cdw==");
        PINNED_PUBLIC_KEY_B64 = Collections.unmodifiableMap(keys);
    }

    private static final Set<String> TRUSTED_HOSTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "chrommob.github.io",
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "maven-central-eu.storage-download.googleapis.com",
            "repo1.maven.org",
            "jitpack.io",
            "s01.oss.sonatype.org"
    )));

    private OtaTrustAnchors() {
    }

    public static Map<String, PublicKey> loadPinnedKeys() {
        Map<String, PublicKey> keys = new HashMap<>();
        for (Map.Entry<String, String> entry : PINNED_PUBLIC_KEY_B64.entrySet()) {
            String value = entry.getValue();
            if (value == null || value.trim().isEmpty()) {
                continue;
            }
            keys.put(entry.getKey(), parsePublicKey(value.trim()));
        }
        return Collections.unmodifiableMap(keys);
    }

    public static PublicKey parsePublicKey(String base64Spki) {
        try {
            byte[] encoded = Base64.getDecoder().decode(base64Spki);
            KeyFactory keyFactory = KeyFactory.getInstance("EC");
            return keyFactory.generatePublic(new X509EncodedKeySpec(encoded));
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid ECDSA public key", e);
        }
    }

    public static boolean isTrustedHttpsUrl(String url, Set<String> extraHosts) {
        if (url == null || url.trim().isEmpty()) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            if (!"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            String host = uri.getHost();
            if (host == null) {
                return false;
            }
            String normalized = host.toLowerCase(Locale.ROOT);
            if (TRUSTED_HOSTS.contains(normalized)) {
                return true;
            }
            if (extraHosts != null) {
                for (String extra : extraHosts) {
                    if (extra != null && normalized.equals(extra.toLowerCase(Locale.ROOT))) {
                        return true;
                    }
                }
            }
            return false;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
