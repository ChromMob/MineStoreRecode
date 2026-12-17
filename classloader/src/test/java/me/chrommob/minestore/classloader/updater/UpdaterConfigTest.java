package me.chrommob.minestore.classloader.updater;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;

public class UpdaterConfigTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void defaultsWhenMissingFile() {
        UpdaterConfig config = UpdaterConfig.readFromConfigYml(new File(temp.getRoot(), "missing.yml"));
        assertEquals(UpdaterConfig.Mode.ASK, config.getMode());
        assertEquals(UpdaterConfig.Channel.STABLE, config.getChannel());
    }

    @Test
    public void readsModeAndChannelIgnoringCommentsAndQuotes() throws Exception {
        File configFile = temp.newFile("config.yml");
        String yaml = ""
                + "debug: false\n"
                + "# auto-update:\n"
                + "#   mode: disabled\n"
                + "auto-update:\n"
                + "  # comment inside section\n"
                + "  mode: 'auto' # inline comment\n"
                + "  channel: \"dev\"\n"
                + "mysql:\n"
                + "  enabled: false\n";
        Files.write(configFile.toPath(), yaml.getBytes(StandardCharsets.UTF_8));

        UpdaterConfig config = UpdaterConfig.readFromConfigYml(configFile);
        assertEquals(UpdaterConfig.Mode.AUTO, config.getMode());
        assertEquals(UpdaterConfig.Channel.DEV, config.getChannel());
    }

    @Test
    public void fallsBackToDefaultsOnUnknownValues() throws Exception {
        File configFile = temp.newFile("config.yml");
        String yaml = ""
                + "auto-update:\n"
                + "  mode: invalid_mode\n"
                + "  channel: nightly\n";
        Files.write(configFile.toPath(), yaml.getBytes(StandardCharsets.UTF_8));

        UpdaterConfig config = UpdaterConfig.readFromConfigYml(configFile);
        assertEquals(UpdaterConfig.Mode.ASK, config.getMode());
        assertEquals(UpdaterConfig.Channel.STABLE, config.getChannel());
    }
}
