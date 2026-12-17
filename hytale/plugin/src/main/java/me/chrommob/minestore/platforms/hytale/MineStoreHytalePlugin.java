package me.chrommob.minestore.platforms.hytale;

import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import me.chrommob.minestore.classloader.MineStoreBootstrapper;
import me.chrommob.minestore.classloader.MineStoreLauncher;
import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;
import me.chrommob.minestore.classloader.repository.RepositoryRegistry;
import me.chrommob.minestore.classloader.updater.PlatformSpec;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public class MineStoreHytalePlugin extends JavaPlugin implements MineStoreBootstrapper {
    private static final String MAIN_CLASS = "me.chrommob.minestore.platforms.hytale.MineStoreHytale";
    private MineStoreLauncher.LaunchResult launchResult;

    public MineStoreHytalePlugin(JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup() {
        try {
            Set<String> capabilities = new HashSet<>();
            try {
                Class.forName("net.kyori.adventure.text.minimessage.MiniMessage");
            } catch (ClassNotFoundException e) {
                capabilities.add("no-adventure");
            }
            PlatformSpec spec = new PlatformSpec(
                    "hytale",
                    capabilities,
                    Collections.emptyMap(),
                    getDependencies(),
                    MAIN_CLASS,
                    Arrays.asList("MineStore-Common", "MineStore-Hytale")
            );
            launchResult = MineStoreLauncher.launch(
                    getClass().getClassLoader(),
                    getDataDirectory().resolve("dependencies").toFile(),
                    spec,
                    mainClass -> mainClass.getDeclaredConstructor(JavaPlugin.class).newInstance(this),
                    true
            );
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Override
    public MineStoreDependencies getDependencies() {
        Set<MineStorePluginDependency> dependencies = new HashSet<>();
        try {
            Class.forName("net.kyori.adventure.text.minimessage.MiniMessage");
        } catch (ClassNotFoundException e) {
            dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-text-minimessage", "4.18.0", null, RepositoryRegistry.MAVEN.getRepository()));
        }
        dependencies.add(new MineStorePluginDependency("", "MineStore-Hytale", "", null));
        return new MineStoreDependencies(dependencies);
    }
}
