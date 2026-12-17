package me.chrommob.minestore.platforms.bukkit;

import me.chrommob.minestore.classloader.MineStoreBootstrapper;
import me.chrommob.minestore.classloader.MineStoreLauncher;
import me.chrommob.minestore.classloader.MineStorePlugin;
import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;
import me.chrommob.minestore.classloader.repository.RepositoryRegistry;
import me.chrommob.minestore.classloader.updater.PlatformSpec;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public class MineStoreBukkitPlugin extends JavaPlugin implements MineStoreBootstrapper {
    private static final String MAIN_CLASS = "me.chrommob.minestore.platforms.bukkit.MineStoreBukkit";
    private MineStoreLauncher.LaunchResult launchResult;

    @Override
    public void onEnable() {
        try {
            Map<String, String> relocations = new HashMap<>();
            Set<String> capabilities = new HashSet<>();
            String kyoriArtifact;
            try {
                Class.forName("net.kyori.adventure.text.minimessage.MiniMessage");
                capabilities.add("kyori-native");
                kyoriArtifact = "MineStore-Bukkit-Kyori-Native";
            } catch (ClassNotFoundException e) {
                relocations.put("net.kyori", "me.chrommob.minestore.libs.net.kyori");
                capabilities.add("kyori-compat");
                kyoriArtifact = "MineStore-Bukkit-Kyori-Compat";
            }

            PlatformSpec spec = new PlatformSpec(
                    "bukkit",
                    capabilities,
                    relocations,
                    getDependencies(),
                    MAIN_CLASS,
                    Arrays.asList("MineStore-Common", "MineStore-Bukkit", kyoriArtifact)
            );
            launchResult = MineStoreLauncher.launch(
                    this.getClass().getClassLoader(),
                    getDataFolder().toPath().resolve("dependencies").toFile(),
                    spec,
                    mainClass -> mainClass.getDeclaredConstructor(JavaPlugin.class).newInstance(this),
                    true
            );
        } catch (Exception e) {
            getLogger().severe("MineStore failed to start: " + e.getMessage());
            e.printStackTrace();
            // Don't show as enabled while doing nothing.
            getServer().getPluginManager().disablePlugin(this);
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

    public MineStoreDependencies getDependencies() {
        Set<MineStorePluginDependency> dependencies = new HashSet<>();

        Map<String, String> relocations = new HashMap<>();
        try {
            Class.forName("net.kyori.adventure.text.minimessage.MiniMessage");
            dependencies.add(new MineStorePluginDependency("", "MineStore-Bukkit-Kyori-Native", "", relocations, null));
        } catch (ClassNotFoundException e) {
            relocations.put("net.kyori", "me.chrommob.minestore.libs.net.kyori");
            dependencies.add(new MineStorePluginDependency("", "MineStore-Bukkit-Kyori-Compat", "", relocations, null));
        }

        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-platform-bukkit", "4.3.4", relocations, RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-platform-api", "4.3.4", relocations, RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-platform-facet", "4.3.4", relocations, RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-text-serializer-gson-legacy-impl", "4.13.1", relocations, RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-nbt", "4.13.1", relocations, RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-text-serializer-gson", "4.13.1", relocations, RepositoryRegistry.MAVEN.getRepository()));

        dependencies.add(new MineStorePluginDependency("", "MineStore-Bukkit", "", relocations, null));

        MineStorePluginDependency cloudPaper = MineStorePluginDependency.fromGradle("org.incendo:cloud-paper:2.0.1", RepositoryRegistry.MAVEN.getRepository());
        MineStorePluginDependency cloudBukkit = MineStorePluginDependency.fromGradle("org.incendo:cloud-bukkit:2.0.1", RepositoryRegistry.MAVEN.getRepository());
        MineStorePluginDependency cloudBrigadier = MineStorePluginDependency.fromGradle("org.incendo:cloud-brigadier:2.0.1", RepositoryRegistry.MAVEN.getRepository());

        dependencies.add(cloudPaper);
        dependencies.add(cloudBukkit);
        dependencies.add(cloudBrigadier);
        return new MineStoreDependencies(dependencies);
    }
}
