package me.chrommob.minestore.classloader.updater;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

public final class UpdaterConfig {
    public enum Mode {
        ASK,
        AUTO,
        DISABLED;

        public static Mode fromString(String value) {
            if (value == null) {
                return ASK;
            }
            String normalized = value.trim().toUpperCase(Locale.ROOT);
            for (Mode mode : values()) {
                if (mode.name().equals(normalized)) {
                    return mode;
                }
            }
            return ASK;
        }
    }

    public enum Channel {
        STABLE("stable", "ota-stable"),
        DEV("dev", "ota-dev");

        private final String configName;
        private final String releaseTag;

        Channel(String configName, String releaseTag) {
            this.configName = configName;
            this.releaseTag = releaseTag;
        }

        public String configName() {
            return configName;
        }

        public String releaseTag() {
            return releaseTag;
        }

        public static Channel fromString(String value) {
            if (value == null) {
                return STABLE;
            }
            String normalized = value.trim().toLowerCase(Locale.ROOT);
            for (Channel channel : values()) {
                if (channel.configName.equals(normalized)) {
                    return channel;
                }
            }
            return STABLE;
        }
    }

    private final Mode mode;
    private final Channel channel;

    public UpdaterConfig(Mode mode, Channel channel) {
        this.mode = mode == null ? Mode.ASK : mode;
        this.channel = channel == null ? Channel.STABLE : channel;
    }

    public static UpdaterConfig defaults() {
        return new UpdaterConfig(Mode.ASK, Channel.STABLE);
    }

    public Mode getMode() {
        return mode;
    }

    public Channel getChannel() {
        return channel;
    }

    public static UpdaterConfig readFromConfigYml(File configYml) {
        if (configYml == null || !configYml.isFile()) {
            return defaults();
        }
        try {
            String content = new String(Files.readAllBytes(configYml.toPath()), StandardCharsets.UTF_8);
            String[] lines = content.split("\r?\n");
            Mode mode = Mode.ASK;
            Channel channel = Channel.STABLE;
            boolean inSection = false;
            int sectionIndent = -1;

            for (String rawLine : lines) {
                String line = stripComment(rawLine);
                if (line.trim().isEmpty()) {
                    continue;
                }
                int indent = countLeadingSpaces(line);
                String trimmed = line.trim();

                if (!inSection) {
                    if (indent == 0 && isSectionKey(trimmed, "auto-update")) {
                        inSection = true;
                        sectionIndent = indent;
                    }
                    continue;
                }

                if (indent <= sectionIndent) {
                    break;
                }

                int colon = trimmed.indexOf(':');
                if (colon <= 0) {
                    continue;
                }
                String key = trimmed.substring(0, colon).trim();
                String value = unquote(trimmed.substring(colon + 1).trim());
                if ("mode".equals(key)) {
                    mode = Mode.fromString(value);
                } else if ("channel".equals(key)) {
                    channel = Channel.fromString(value);
                }
            }
            return new UpdaterConfig(mode, channel);
        } catch (IOException e) {
            return defaults();
        }
    }

    private static boolean isSectionKey(String trimmed, String keyName) {
        if (!trimmed.startsWith(keyName + ":")) {
            return false;
        }
        String after = trimmed.substring(keyName.length() + 1).trim();
        return after.isEmpty();
    }

    private static int countLeadingSpaces(String line) {
        int count = 0;
        while (count < line.length() && line.charAt(count) == ' ') {
            count++;
        }
        return count;
    }

    private static String stripComment(String line) {
        boolean inSingle = false;
        boolean inDouble = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\'' && !inDouble) {
                inSingle = !inSingle;
            } else if (c == '"' && !inSingle) {
                inDouble = !inDouble;
            } else if (c == '#' && !inSingle && !inDouble) {
                if (i == 0 || Character.isWhitespace(line.charAt(i - 1))) {
                    return line.substring(0, i);
                }
            }
        }
        return line;
    }

    private static String unquote(String value) {
        if (value.length() >= 2) {
            char first = value.charAt(0);
            char last = value.charAt(value.length() - 1);
            if ((first == '\'' && last == '\'') || (first == '"' && last == '"')) {
                return value.substring(1, value.length() - 1);
            }
        }
        return value;
    }
}
