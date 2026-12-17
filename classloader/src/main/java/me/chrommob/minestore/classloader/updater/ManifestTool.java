package me.chrommob.minestore.classloader.updater;

import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

public final class ManifestTool {
    private ManifestTool() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            throw new IllegalArgumentException("Usage: ManifestTool <keygen|build> ...");
        }
        String command = args[0];
        if ("keygen".equals(command)) {
            runKeygen();
            return;
        }
        if ("build".equals(command)) {
            runBuild(args);
            return;
        }
        throw new IllegalArgumentException("Unknown command: " + command);
    }

    private static void runKeygen() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair kp = kpg.generateKeyPair();
        String priv = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        String pub = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
        System.out.println("OTA_SIGNING_PRIVATE_KEY (keep secret, set in GitHub Actions secret):");
        System.out.println(priv);
        System.out.println();
        System.out.println("OTA_PUBLIC_KEY (embed in OtaTrustAnchors.java):");
        System.out.println(pub);
    }

    private static void runBuild(String[] args) throws Exception {
        Map<String, String> opts = parseArgs(args);
        File outputDir = new File(requireOpt(opts, "--output-dir"));
        String releaseId = requireOpt(opts, "--release-id");
        String releaseVersion = requireOpt(opts, "--release-version");
        String channel = requireOpt(opts, "--channel");
        String serial = requireOpt(opts, "--serial");
        String minApi = requireOpt(opts, "--min-api");
        String keyId = requireOpt(opts, "--key-id");
        String baseUrl = requireOpt(opts, "--base-url");
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        File artifactsDir = new File(requireOpt(opts, "--artifacts-dir"));
        String depsPath = opts.get("--deps-file");

        Map<String, String> entries = new HashMap<>();
        entries.put("manifest.version", Integer.toString(ReleaseManifest.SUPPORTED_MANIFEST_VERSION));
        entries.put("key.id", keyId);
        entries.put("release.id", releaseId);
        entries.put("release.version", releaseVersion);
        entries.put("release.channel", channel);
        entries.put("release.serial", serial);
        entries.put("bootstrapper.min_api", minApi);

        File[] files = artifactsDir.listFiles();
        if (files == null || files.length == 0) {
            throw new IllegalStateException("No artifacts found in " + artifactsDir.getAbsolutePath());
        }
        for (File file : files) {
            if (!file.isFile() || !file.getName().endsWith(".jarjar")) {
                continue;
            }
            String artifactName = file.getName().substring(0, file.getName().length() - ".jarjar".length());
            byte[] data = Files.readAllBytes(file.toPath());
            String sha256 = MineStorePluginDependency.getSha256(data);
            entries.put("artifact." + artifactName + ".url", baseUrl + "/" + file.getName());
            entries.put("artifact." + artifactName + ".sha256", sha256);
            entries.put("artifact." + artifactName + ".size", Integer.toString(data.length));
        }

        if (depsPath != null && !depsPath.isEmpty()) {
            File depsFile = new File(depsPath);
            if (depsFile.isFile()) {
                for (String line : Files.readAllLines(depsFile.toPath(), StandardCharsets.UTF_8)) {
                    if (line.trim().isEmpty() || line.startsWith("#")) {
                        continue;
                    }
                    int eq = line.indexOf('=');
                    if (eq <= 0) {
                        throw new IllegalArgumentException("Malformed dep line in " + depsPath + ": " + line);
                    }
                    entries.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                }
            }
        }

        byte[] canonical = ReleaseManifest.toCanonicalBytes(entries);
        // Validate our own output before writing.
        ReleaseManifest.parse(canonical);

        if (!outputDir.exists()) {
            outputDir.mkdirs();
        }
        File manifestFile = new File(outputDir, "manifest.txt");
        Files.write(manifestFile.toPath(), canonical);

        String privateKeyB64 = System.getenv("OTA_SIGNING_PRIVATE_KEY");
        if (privateKeyB64 != null && !privateKeyB64.trim().isEmpty()) {
            String sigB64 = sign(canonical, privateKeyB64.trim());
            File sigFile = new File(outputDir, "manifest.txt.sig");
            Files.write(sigFile.toPath(), (sigB64 + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    public static String sign(byte[] manifestBytes, String privateKeyBase64Pkcs8) throws Exception {
        byte[] encoded = Base64.getDecoder().decode(privateKeyBase64Pkcs8);
        PrivateKey privateKey = KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(encoded));
        Signature signature = Signature.getInstance("SHA256withECDSA");
        signature.initSign(privateKey);
        signature.update(manifestBytes);
        return Base64.getEncoder().encodeToString(signature.sign());
    }

    private static Map<String, String> parseArgs(String[] args) throws IOException {
        Map<String, String> opts = new HashMap<>();
        for (int i = 1; i < args.length; i += 2) {
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("Missing value for argument: " + args[i]);
            }
            opts.put(args[i], args[i + 1]);
        }
        return opts;
    }

    private static String requireOpt(Map<String, String> opts, String key) {
        String value = opts.get(key);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("Missing required argument: " + key);
        }
        return value.trim();
    }
}
