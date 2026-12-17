package me.chrommob.minestore.platforms.bungee;

import me.chrommob.minestore.classloader.MineStoreBootstrapper;
import me.chrommob.minestore.classloader.MineStoreLauncher;
import me.chrommob.minestore.classloader.MineStorePlugin;
import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;
import me.chrommob.minestore.classloader.repository.RepositoryRegistry;
import me.chrommob.minestore.classloader.updater.PlatformSpec;
import net.md_5.bungee.api.plugin.Plugin;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class MineStoreBungeePlugin extends Plugin implements MineStoreBootstrapper {
    private static final String MAIN_CLASS = "me.chrommob.minestore.platforms.bungee.MineStoreBungee";
    private MineStoreLauncher.LaunchResult launchResult;

    @Override
    public void onEnable() {
        try {
            Map<String, String> relocations = new HashMap<>();
            relocations.put("net.kyori", "me.chrommob.minestore.libs.net.kyori");
            PlatformSpec spec = new PlatformSpec(
                    "bungee",
                    Collections.emptySet(),
                    relocations,
                    getDependencies(),
                    MAIN_CLASS,
                    Arrays.asList("MineStore-Common", "MineStore-Bungee")
            );
            launchResult = MineStoreLauncher.launch(
                    this.getClass().getClassLoader(),
                    getDataFolder().toPath().resolve("dependencies").toFile(),
                    spec,
                    mainClass -> mainClass.getDeclaredConstructor(Plugin.class).newInstance(this),
                    true
            );
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public void onDisable() {
        if (launchResult == null) {
            return;
        }
        MineStorePlugin plugin = launchResult.getPlugin();
        if (plugin != null) {
            plugin.onDisable();
        }
        launchResult.close();
    }

    @Override
    public MineStoreDependencies getDependencies() {
        Set<MineStorePluginDependency> dependencies = new HashSet<>();

        Map<String, String> relocations = new HashMap<>();
        relocations.put("net.kyori", "me.chrommob.minestore.libs.net.kyori");

        dependencies.add(new MineStorePluginDependency("", "MineStore-Bungee", "", relocations, null));
        dependencies.add(new MineStorePluginDependency("org.incendo", "cloud-bungee", "2.0.0-beta.10", RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-text-minimessage", "4.18.0", relocations, RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-platform-bungeecord", "4.3.4", relocations, RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-platform-api", "4.3.4", relocations, RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-platform-facet", "4.3.4", relocations, RepositoryRegistry.MAVEN.getRepository()));
        return new MineStoreDependencies(dependencies);
    }
}
