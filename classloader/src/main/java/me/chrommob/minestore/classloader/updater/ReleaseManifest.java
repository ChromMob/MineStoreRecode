package me.chrommob.minestore.classloader.updater;

import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;
import me.chrommob.minestore.classloader.repository.MineStorePluginRepository;
import me.chrommob.minestore.classloader.repository.RepositoryRegistry;

import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

public final class ReleaseManifest {
    public static final int SUPPORTED_MANIFEST_VERSION = 1;
    private static final Pattern RELEASE_ID_PATTERN = Pattern.compile("^[A-Za-z0-9._-]+$");
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    public static final class ArtifactEntry {
        private final String name;
        private final String url;
        private final String sha256;
        private final long size;

        public ArtifactEntry(String name, String url, String sha256, long size) {
            this.name = name;
            this.url = url;
            this.sha256 = sha256;
            this.size = size;
        }

        public String getName() {
            return name;
        }

        public String getUrl() {
            return url;
        }

        public String getSha256() {
            return sha256;
        }

        public long getSize() {
            return size;
        }
    }

    public static final class DependencyEntry {
        private final String scope;
        private final String group;
        private final String name;
        private final String version;
        private final String sha256;
        private final String repoName;
        private final Map<String, String> relocations;

        public DependencyEntry(
                String scope,
                String group,
                String name,
                String version,
                String sha256,
                String repoName,
                Map<String, String> relocations
        ) {
            this.scope = scope;
            this.group = group;
            this.name = name;
            this.version = version;
            this.sha256 = sha256;
            this.repoName = repoName;
            this.relocations = relocations == null
                    ? Collections.emptyMap()
                    : Collections.unmodifiableMap(new HashMap<>(relocations));
        }

        public String getScope() {
            return scope;
        }

        public String getGroup() {
            return group;
        }

        public String getName() {
            return name;
        }

        public String getVersion() {
            return version;
        }

        public String getSha256() {
            return sha256;
        }

        public String getRepoName() {
            return repoName;
        }

        public Map<String, String> getRelocations() {
            return relocations;
        }
    }

    private final int manifestVersion;
    private final String keyId;
    private final String releaseId;
    private final String releaseVersion;
    private final UpdaterConfig.Channel channel;
    private final long serial;
    private final int minBootstrapperApi;
    private final Map<String, ArtifactEntry> artifacts;
    private final List<DependencyEntry> dependencies;
    private final Map<String, String> globalRelocations;

    private ReleaseManifest(
            int manifestVersion,
            String keyId,
            String releaseId,
            String releaseVersion,
            UpdaterConfig.Channel channel,
            long serial,
            int minBootstrapperApi,
            Map<String, ArtifactEntry> artifacts,
            List<DependencyEntry> dependencies,
            Map<String, String> globalRelocations
    ) {
        this.manifestVersion = manifestVersion;
        this.keyId = keyId;
        this.releaseId = releaseId;
        this.releaseVersion = releaseVersion;
        this.channel = channel;
        this.serial = serial;
        this.minBootstrapperApi = minBootstrapperApi;
        this.artifacts = Collections.unmodifiableMap(artifacts);
        this.dependencies = Collections.unmodifiableList(dependencies);
        this.globalRelocations = Collections.unmodifiableMap(globalRelocations);
    }

    public int getManifestVersion() {
        return manifestVersion;
    }

    public String getKeyId() {
        return keyId;
    }

    public String getReleaseId() {
        return releaseId;
    }

    public String getReleaseVersion() {
        return releaseVersion;
    }

    public UpdaterConfig.Channel getChannel() {
        return channel;
    }

    public long getSerial() {
        return serial;
    }

    public int getMinBootstrapperApi() {
        return minBootstrapperApi;
    }

    public Map<String, ArtifactEntry> getArtifacts() {
        return artifacts;
    }

    public List<DependencyEntry> getDependencies() {
        return dependencies;
    }

    public Map<String, String> getGlobalRelocations() {
        return globalRelocations;
    }

    public static byte[] toCanonicalBytes(Map<String, String> entries) {
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            if (entry.getKey().contains("\n") || entry.getKey().contains("\r") || entry.getKey().contains("=")
                    || entry.getValue().contains("\n") || entry.getValue().contains("\r")) {
                throw new IllegalArgumentException("Invalid newline or '=' in manifest entry: " + entry.getKey());
            }
            sorted.put(entry.getKey(), entry.getValue());
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            sb.append(entry.getKey()).append('=').append(entry.getValue()).append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static boolean verifySignature(byte[] manifestBytes, String base64Signature, Map<String, PublicKey> keys) {
        if (manifestBytes == null || base64Signature == null || keys == null || keys.isEmpty()) {
            return false;
        }
        try {
            Map<String, String> raw = parseKeyValue(manifestBytes);
            String keyId = raw.get("key.id");
            if (keyId == null || !keys.containsKey(keyId)) {
                return false;
            }
            byte[] sigBytes = Base64.getDecoder().decode(base64Signature.trim());
            Signature signature = Signature.getInstance("SHA256withECDSA");
            signature.initVerify(keys.get(keyId));
            signature.update(manifestBytes);
            return signature.verify(sigBytes);
        } catch (Exception e) {
            return false;
        }
    }

    public static ReleaseManifest parse(byte[] manifestBytes) {
        Map<String, String> raw = parseKeyValue(manifestBytes);
        int manifestVersion = parsePositiveInt(require(raw, "manifest.version"), "manifest.version");
        if (manifestVersion != SUPPORTED_MANIFEST_VERSION) {
            throw new IllegalArgumentException("Unsupported manifest.version: " + manifestVersion);
        }
        String keyId = require(raw, "key.id");
        String releaseId = require(raw, "release.id");
        if (!isValidReleaseId(releaseId)) {
            throw new IllegalArgumentException("Invalid release.id: " + releaseId);
        }
        String releaseVersion = require(raw, "release.version");
        String channelRaw = require(raw, "release.channel");
        UpdaterConfig.Channel channel = parseChannelStrict(channelRaw);
        long serial = parsePositiveLong(require(raw, "release.serial"), "release.serial");
        int minApi = parsePositiveInt(require(raw, "bootstrapper.min_api"), "bootstrapper.min_api");

        Map<String, Map<String, String>> artifactFields = new HashMap<>();
        Map<String, String> globalRelocations = new HashMap<>();
        List<DependencyEntry> deps = new ArrayList<>();

        TreeMap<String, String> sorted = new TreeMap<>(raw);
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key.startsWith("artifact.")) {
                String rest = key.substring("artifact.".length());
                int dot = rest.lastIndexOf('.');
                if (dot <= 0 || dot == rest.length() - 1) {
                    throw new IllegalArgumentException("Malformed artifact key: " + key);
                }
                String name = rest.substring(0, dot);
                String field = rest.substring(dot + 1);
                artifactFields.computeIfAbsent(name, k -> new HashMap<>()).put(field, value);
            } else if (key.startsWith("relocation.")) {
                String from = key.substring("relocation.".length());
                if (from.isEmpty() || value.isEmpty()) {
                    throw new IllegalArgumentException("Malformed relocation key: " + key);
                }
                globalRelocations.put(from, value);
            } else if (key.startsWith("dep.")) {
                deps.add(parseDependency(key, value));
            }
        }

        if (artifactFields.isEmpty()) {
            throw new IllegalArgumentException("Manifest contains no artifacts");
        }

        Map<String, ArtifactEntry> artifacts = new HashMap<>();
        for (Map.Entry<String, Map<String, String>> entry : artifactFields.entrySet()) {
            String name = entry.getKey();
            Map<String, String> fields = entry.getValue();
            String url = require(fields, "url");
            if (!OtaTrustAnchors.isTrustedHttpsUrl(url, null)) {
                throw new IllegalArgumentException("Untrusted or non-HTTPS artifact URL for " + name + ": " + url);
            }
            String sha256 = require(fields, "sha256").toLowerCase(Locale.ROOT);
            if (!SHA256_PATTERN.matcher(sha256).matches()) {
                throw new IllegalArgumentException("Invalid SHA-256 for artifact " + name);
            }
            long size = parsePositiveLong(require(fields, "size"), "artifact." + name + ".size");
            artifacts.put(name, new ArtifactEntry(name, url, sha256, size));
        }

        return new ReleaseManifest(
                manifestVersion,
                keyId,
                releaseId,
                releaseVersion,
                channel,
                serial,
                minApi,
                artifacts,
                deps,
                globalRelocations
        );
    }

    public MineStoreDependencies buildDependenciesFor(PlatformSpec spec) {
        Map<String, String> mergedRelocations = new HashMap<>(spec.getRelocations());
        mergedRelocations.putAll(globalRelocations);

        Set<MineStorePluginDependency> result = new HashSet<>();
        for (String artifactName : spec.getInnerArtifactNames()) {
            ArtifactEntry entry = artifacts.get(artifactName);
            if (entry == null) {
                throw new IllegalStateException("Release manifest " + releaseId + " is missing artifact " + artifactName);
            }
            result.add(MineStorePluginDependency.fromDirectUrl(
                    entry.getName(),
                    "",
                    entry.getUrl(),
                    entry.getSha256(),
                    entry.getSize(),
                    mergedRelocations
            ));
        }

        String platformId = spec.getPlatformId();
        String adventureScope = platformId + "-adventure";
        boolean needsAdventure = spec.hasCapability("no-adventure");

        for (DependencyEntry dep : dependencies) {
            String scope = dep.getScope();
            boolean matches = "common".equals(scope)
                    || platformId.equals(scope)
                    || (needsAdventure && adventureScope.equals(scope));
            if (!matches) {
                continue;
            }
            MineStorePluginRepository repository = findRepository(dep.getRepoName());
            Map<String, String> depRelocations = new HashMap<>(mergedRelocations);
            depRelocations.putAll(dep.getRelocations());
            result.add(MineStorePluginDependency.withExpectedHash(
                    dep.getGroup(),
                    dep.getName(),
                    dep.getVersion(),
                    depRelocations,
                    repository,
                    dep.getSha256()
            ));
        }
        return new MineStoreDependencies(result);
    }

    private static MineStorePluginRepository findRepository(String repoName) {
        for (RepositoryRegistry registry : RepositoryRegistry.values()) {
            if (registry.getRepository().getName().equalsIgnoreCase(repoName)) {
                return registry.getRepository();
            }
        }
        throw new IllegalArgumentException("Unknown repository in manifest: " + repoName);
    }

    private static DependencyEntry parseDependency(String key, String value) {
        String rest = key.substring("dep.".length());
        int dot = rest.lastIndexOf('.');
        if (dot <= 0) {
            throw new IllegalArgumentException("Malformed dependency key: " + key);
        }
        String scope = rest.substring(0, dot);
        String[] parts = value.split("\\|", -1);
        if (parts.length < 3) {
            throw new IllegalArgumentException("Malformed dependency value for " + key);
        }
        String[] coords = parts[0].split(":");
        if (coords.length != 3 || coords[0].isEmpty() || coords[1].isEmpty() || coords[2].isEmpty()) {
            throw new IllegalArgumentException("Malformed coordinates for " + key);
        }
        String sha256 = parts[1].trim().toLowerCase(Locale.ROOT);
        if (!SHA256_PATTERN.matcher(sha256).matches()) {
            throw new IllegalArgumentException("Invalid SHA-256 for " + key);
        }
        String repo = parts[2].trim();
        if (repo.isEmpty()) {
            throw new IllegalArgumentException("Missing repository for " + key);
        }
        Map<String, String> relocs = new HashMap<>();
        if (parts.length >= 4 && !parts[3].trim().isEmpty()) {
            for (String pair : parts[3].split(",")) {
                int eq = pair.indexOf('=');
                if (eq <= 0 || eq == pair.length() - 1) {
                    throw new IllegalArgumentException("Invalid relocation pair in " + key + ": " + pair);
                }
                relocs.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
            }
        }
        return new DependencyEntry(scope, coords[0], coords[1], coords[2], sha256, repo, relocs);
    }

    private static Map<String, String> parseKeyValue(byte[] bytes) {
        String content = new String(bytes, StandardCharsets.UTF_8);
        Map<String, String> map = new HashMap<>();
        for (String line : content.split("\r?\n")) {
            if (line.trim().isEmpty() || line.startsWith("#")) {
                continue;
            }
            int eq = line.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("Malformed manifest line: " + line);
            }
            String key = line.substring(0, eq).trim();
            String value = line.substring(eq + 1).trim();
            map.put(key, value);
        }
        return map;
    }

    public static boolean isValidReleaseId(String releaseId) {
        return releaseId != null
                && !releaseId.equals(".")
                && !releaseId.equals("..")
                && RELEASE_ID_PATTERN.matcher(releaseId).matches();
    }

    private static UpdaterConfig.Channel parseChannelStrict(String raw) {
        if ("stable".equalsIgnoreCase(raw)) {
            return UpdaterConfig.Channel.STABLE;
        }
        if ("dev".equalsIgnoreCase(raw)) {
            return UpdaterConfig.Channel.DEV;
        }
        throw new IllegalArgumentException("Invalid release.channel: " + raw);
    }

    private static String require(Map<String, String> map, String key) {
        String value = map.get(key);
        if (value == null || value.trim().isEmpty()) {
            throw new IllegalArgumentException("Missing required manifest field: " + key);
        }
        return value.trim();
    }

    private static int parsePositiveInt(String raw, String field) {
        try {
            int parsed = Integer.parseInt(raw);
            if (parsed <= 0) {
                throw new IllegalArgumentException(field + " must be > 0");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid integer for " + field + ": " + raw, e);
        }
    }

    private static long parsePositiveLong(String raw, String field) {
        try {
            long parsed = Long.parseLong(raw);
            if (parsed <= 0L) {
                throw new IllegalArgumentException(field + " must be > 0");
            }
            return parsed;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid long for " + field + ": " + raw, e);
        }
    }
}
