package me.chrommob.minestore.classloader.dependency;

import me.chrommob.minestore.classloader.MineStoreClassLoader;
import me.chrommob.minestore.classloader.repository.MineStorePluginRepository;
import me.chrommob.minestore.classloader.updater.OtaTrustAnchors;

import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public class MineStorePluginDependency {
    private static final int CONNECT_TIMEOUT_MILLIS = 10_000;
    private static final int READ_TIMEOUT_MILLIS = 30_000;
    private static final int MAX_REDIRECTS = 5;

    public enum Verification {
        VALID,
        MISMATCH,
        // The checksums could not be fetched.
        UNKNOWN
    }

    private final String group;
    private final String name;
    private final String version;
    private final Map<String, String> customRelocations;
    private final Map<String, String> relocations;
    private final MineStorePluginRepository repository;
    private final boolean skipDefault;
    private final String expectedSha256;
    private final long expectedSize;
    private final String directUrl;

    public MineStorePluginDependency(String group, String name, String version, MineStorePluginRepository repository, boolean skipDefault) {
        this(group, name, version, new HashMap<>(), repository, skipDefault);
    }

    public MineStorePluginDependency(String group, String name, String version, MineStorePluginRepository repository) {
        this(group, name, version, new HashMap<>(), repository);
    }

    public MineStorePluginDependency(String group, String name, String version, Map<String, String> relocations, MineStorePluginRepository repository) {
        this(group, name, version, relocations, repository, false);
    }

    public MineStorePluginDependency(String group, String name, String version, Map<String, String> relocations, MineStorePluginRepository repository, boolean skipDefault) {
        this(group, name, version, relocations, repository, skipDefault, null, -1L, null);
    }

    public MineStorePluginDependency(
            String group,
            String name,
            String version,
            Map<String, String> relocations,
            MineStorePluginRepository repository,
            boolean skipDefault,
            String expectedSha256,
            long expectedSize,
            String directUrl
    ) {
        this.group = group;
        this.name = name;
        this.version = version;
        this.skipDefault = skipDefault;
        this.customRelocations = relocations == null ? new HashMap<>() : new HashMap<>(relocations);
        this.relocations = new HashMap<>(this.customRelocations);
        if (!skipDefault) {
            this.relocations.putAll(MineStoreClassLoader.defaultRelocations);
            MineStoreClassLoader.removeNegatingRelocations(this.relocations);
        }
        this.repository = repository;
        this.expectedSha256 = expectedSha256;
        this.expectedSize = expectedSize;
        this.directUrl = directUrl;
    }

    public static MineStorePluginDependency withExpectedHash(
            String group,
            String name,
            String version,
            Map<String, String> relocations,
            MineStorePluginRepository repository,
            String expectedSha256
    ) {
        return new MineStorePluginDependency(group, name, version, relocations, repository, false, expectedSha256, -1L, null);
    }

    public static MineStorePluginDependency fromDirectUrl(
            String name,
            String version,
            String directUrl,
            String expectedSha256,
            long expectedSize,
            Map<String, String> relocations
    ) {
        return new MineStorePluginDependency("", name, version, relocations, null, false, expectedSha256, expectedSize, directUrl);
    }

    public static MineStorePluginDependency fromGradle(String gradle, MineStorePluginRepository repository) {
        int start = gradle.indexOf('"');
        if (start == -1) {
            start = gradle.indexOf('\'');
        }
        int end = gradle.lastIndexOf('"');
        if (end == -1) {
            end = gradle.lastIndexOf('\'');
        }
        String dependency;
        if (start != -1 && end != -1) {
            dependency = gradle.substring(start + 1, end);
        } else {
            dependency = gradle;
        }
        String[] split = dependency.split(":");
        return new MineStorePluginDependency(split[0], split[1], split[2], repository);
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

    public boolean isSkipDefault() {
        return skipDefault;
    }

    public String getExpectedSha256() {
        return expectedSha256;
    }

    public long getExpectedSize() {
        return expectedSize;
    }

    public String getDirectUrl() {
        return directUrl;
    }

    public void applyAdditionalRelocations(Map<String, String> additionalRelocations) {
        if (skipDefault || additionalRelocations == null || additionalRelocations.isEmpty()) {
            return;
        }
        relocations.clear();
        relocations.putAll(MineStoreClassLoader.defaultRelocations);
        relocations.putAll(customRelocations);
        relocations.putAll(additionalRelocations);
        MineStoreClassLoader.removeNegatingRelocations(relocations);
    }

    public boolean conflictsWith(MineStorePluginDependency dependency) {
        return group.equals(dependency.group) && name.equals(dependency.name) && !version.equals(dependency.version);
    }

    public Optional<byte[]> download(MineStorePluginRepository repository) {
        String path = directUrl != null
                ? directUrl
                : repository.getUrl() + "/" + group.replace('.', '/') + "/" + name + "/" + version + "/" + name + "-" + version + ".jar";
        Optional<byte[]> downloaded = downloadUrl(path, repository, CONNECT_TIMEOUT_MILLIS, READ_TIMEOUT_MILLIS);
        if (!downloaded.isPresent()) {
            return Optional.empty();
        }
        byte[] bytes = downloaded.get();
        if (expectedSize >= 0 && bytes.length != expectedSize) {
            System.err.println("Size mismatch for " + name + ": expected " + expectedSize + ", got " + bytes.length);
            return Optional.empty();
        }
        if (expectedSha256 != null) {
            String actualSha256 = getSha256(bytes);
            if (!expectedSha256.equalsIgnoreCase(actualSha256)) {
                System.err.println("SHA-256 mismatch for " + name + ": expected " + expectedSha256 + ", got " + actualSha256);
                return Optional.empty();
            }
        }
        return downloaded;
    }

    public static Optional<byte[]> downloadUrl(String targetUrl, MineStorePluginRepository repository, int connectTimeoutMs, int readTimeoutMs) {
        Set<String> extraHosts = extraHostsForRepository(repository);
        HttpsURLConnection urlConnection = null;
        try {
            String currentUrl = targetUrl;
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                if (!OtaTrustAnchors.isTrustedHttpsUrl(currentUrl, extraHosts)) {
                    System.err.println("Refusing untrusted or non-HTTPS URL: " + currentUrl);
                    return Optional.empty();
                }
                URL url = new URL(currentUrl);
                urlConnection = (HttpsURLConnection) url.openConnection();
                urlConnection.setInstanceFollowRedirects(false);
                urlConnection.setConnectTimeout(connectTimeoutMs);
                urlConnection.setReadTimeout(readTimeoutMs);
                urlConnection.setRequestMethod("GET");
                urlConnection.setRequestProperty("User-Agent", "MineStore");
                urlConnection.connect();

                int code = urlConnection.getResponseCode();
                if (isRedirect(code)) {
                    String location = urlConnection.getHeaderField("Location");
                    urlConnection.disconnect();
                    urlConnection = null;
                    if (location == null || location.trim().isEmpty()) {
                        return Optional.empty();
                    }
                    currentUrl = URI.create(currentUrl).resolve(location.trim()).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    return Optional.empty();
                }
                try (InputStream in = urlConnection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    byte[] buffer = new byte[4096];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                    byte[] bytes = out.toByteArray();
                    if (bytes.length == 0) {
                        System.out.println("Could not download " + currentUrl + " because server returned empty");
                        return Optional.empty();
                    }
                    return Optional.of(bytes);
                }
            }
            System.err.println("Too many redirects downloading " + targetUrl);
            return Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        } finally {
            if (urlConnection != null) {
                urlConnection.disconnect();
            }
        }
    }

    private static boolean isRedirect(int code) {
        return code == HttpURLConnection.HTTP_MOVED_PERM
                || code == HttpURLConnection.HTTP_MOVED_TEMP
                || code == HttpURLConnection.HTTP_SEE_OTHER
                || code == 307
                || code == 308;
    }

    private static Set<String> extraHostsForRepository(MineStorePluginRepository repository) {
        if (repository == null || repository.getUrl() == null) {
            return Collections.emptySet();
        }
        try {
            String host = URI.create(repository.getUrl()).getHost();
            if (host == null) {
                return Collections.emptySet();
            }
            Set<String> hosts = new HashSet<>();
            hosts.add(host);
            return hosts;
        } catch (IllegalArgumentException e) {
            return Collections.emptySet();
        }
    }

    private Optional<String> getFromURL(String url) {
        Optional<byte[]> bytes = downloadUrl(url, repository, CONNECT_TIMEOUT_MILLIS, READ_TIMEOUT_MILLIS);
        if (!bytes.isPresent()) {
            return Optional.empty();
        }
        return Optional.of(new String(bytes.get(), StandardCharsets.UTF_8).replace("\r", "").replace("\n", ""));
    }

    public String getSha(InputStream file) {
        return digestHex(file, "SHA-1");
    }

    public String getSha(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            return getSha(fis);
        } catch (Exception e) {
            e.printStackTrace(System.err);
            return null;
        }
    }

    public String getSha256(InputStream file) {
        return digestHex(file, "SHA-256");
    }

    public String getSha256(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            return getSha256(fis);
        } catch (Exception e) {
            e.printStackTrace(System.err);
            return null;
        }
    }

    public static String getSha256(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return toHex(digest.digest(data));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    public boolean verifyLocalSha256(File file) {
        if (expectedSha256 == null || file == null || !file.isFile()) {
            return false;
        }
        if (expectedSize >= 0 && file.length() != expectedSize) {
            return false;
        }
        String actual = getSha256(file);
        return actual != null && expectedSha256.equalsIgnoreCase(actual);
    }

    public String getMd5(InputStream file) {
        return digestHex(file, "MD5");
    }

    public String getMd5(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            return getMd5(fis);
        } catch (Exception e) {
            e.printStackTrace(System.err);
            return null;
        }
    }

    private static String digestHex(InputStream stream, String algorithm) {
        if (stream == null) {
            return null;
        }
        try (InputStream fis = stream) {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            byte[] byteArray = new byte[4096];
            int bytesCount;
            while ((bytesCount = fis.read(byteArray)) != -1) {
                digest.update(byteArray, 0, bytesCount);
            }
            return toHex(digest.digest());
        } catch (Exception e) {
            e.printStackTrace(System.err);
            return null;
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    public Verification verify(File file, MineStorePluginRepository repository) {
        // URLs always use '/', File.separator would be a backslash on Windows.
        String sha = repository.getUrl() + "/" + group.replace('.', '/') + "/" + name + "/" + version + "/" + name + "-" + version + ".jar.sha1";
        String md5 = repository.getUrl() + "/" + group.replace('.', '/') + "/" + name + "/" + version + "/" + name + "-" + version + ".jar.md5";
        Optional<String> sha1 = getFromURL(sha);
        Optional<String> md52 = getFromURL(md5);
        if (!sha1.isPresent() || !md52.isPresent()) {
            return Verification.UNKNOWN;
        }
        if (!sha1.get().equals(getSha(file))) {
            return Verification.MISMATCH;
        }
        return md52.get().equals(getMd5(file)) ? Verification.VALID : Verification.MISMATCH;
    }

    public boolean verify(String newFile, File oldFile) {
        if (!oldFile.exists()) {
            return false;
        }
        String sha = getSha(getClass().getResourceAsStream(newFile));
        String md5 = getMd5(getClass().getResourceAsStream(newFile));
        if (sha == null || md5 == null) {
            return false;
        }
        String oldSha = getSha(oldFile);
        if (!sha.equals(oldSha)) {
            return false;
        }
        String oldMd5 = getMd5(oldFile);
        return md5.equals(oldMd5);
    }

    public void addRelocation(String from, String to) {
        customRelocations.put(from, to);
        relocations.put(from, to);
    }

    public Map<String, String> getRelocations() {
        return relocations;
    }

    public boolean hasRelocations() {
        return !relocations.isEmpty();
    }

    public MineStorePluginRepository getRepository() {
        return repository;
    }
}
