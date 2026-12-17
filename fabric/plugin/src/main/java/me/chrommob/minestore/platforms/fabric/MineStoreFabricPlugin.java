package me.chrommob.minestore.platforms.fabric;

import me.chrommob.minestore.classloader.MineStoreBootstrapper;
import me.chrommob.minestore.classloader.MineStoreLauncher;
import me.chrommob.minestore.classloader.MineStorePlugin;
import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;
import me.chrommob.minestore.classloader.repository.RepositoryRegistry;
import me.chrommob.minestore.classloader.updater.PlatformSpec;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class MineStoreFabricPlugin implements MineStoreBootstrapper, ModInitializer {
    private static final String MAIN_CLASS = "me.chrommob.minestore.platforms.fabric.MineStoreFabric";
    private MineStoreLauncher.LaunchResult launchResult;

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(this::onEnable);
        ServerLifecycleEvents.SERVER_STOPPED.register(this::onDisable);
        try {
            File config = FabricLoader.getInstance().getConfigDir().resolve("MineStore").resolve("dependencies").toFile();
            Map<String, String> relocations = new HashMap<>();
            relocations.put("me.chrommob.libs.incendo", "org.incendo.cloud");
            relocations.put("me.chrommob.libs.geantyref", "io.leangen.geantyref");
            PlatformSpec spec = new PlatformSpec(
                    "fabric",
                    Collections.emptySet(),
                    relocations,
                    getDependencies(),
                    MAIN_CLASS,
                    Arrays.asList("MineStore-Common", "MineStore-Fabric")
            );
            launchResult = MineStoreLauncher.launch(
                    getClass().getClassLoader(),
                    config,
                    spec,
                    mainClass -> mainClass.getConstructor().newInstance(),
                    false
            );
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void onEnable(MinecraftServer server) {
        // Loading failed in onInitialize, throwing here would crash the whole server.
        if (launchResult == null || launchResult.getPlugin() == null) {
            System.err.println("[MineStore] MineStore failed to load, it is disabled. See the error above.");
            return;
        }
        MineStorePlugin plugin = launchResult.getPlugin();
        try {
            plugin.getClass().getMethod("setServer", MinecraftServer.class).invoke(plugin, server);
            plugin.onEnable();
            launchResult.markEnabled();
        } catch (Throwable e) {
            e.printStackTrace(System.err);
            launchResult.markFailed();
        }
    }

    private void onDisable(MinecraftServer server) {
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
        dependencies.add(new MineStorePluginDependency("", "MineStore-Fabric", "", relocations, null));
        dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-text-minimessage", "4.18.0", null, RepositoryRegistry.MAVEN.getRepository()));
        return new MineStoreDependencies(dependencies);
    }
}
