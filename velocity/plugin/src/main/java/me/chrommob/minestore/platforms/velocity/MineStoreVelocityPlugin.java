package me.chrommob.minestore.platforms.velocity;

import com.google.inject.Inject;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.ProxyServer;
import me.chrommob.minestore.classloader.ClassLoaderConstants;
import me.chrommob.minestore.classloader.MineStoreBootstrapper;
import me.chrommob.minestore.classloader.MineStoreLauncher;
import me.chrommob.minestore.classloader.MineStorePlugin;
import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;
import me.chrommob.minestore.classloader.repository.RepositoryRegistry;
import me.chrommob.minestore.classloader.updater.PlatformSpec;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.logging.Logger;

@Plugin(id = "minestore", name = "MineStore", version = ClassLoaderConstants.BOOTSTRAPPER_VERSION, description = "MineStore plugin for Velocity", authors = {"chrommob"})
public class MineStoreVelocityPlugin implements MineStoreBootstrapper {
    private static final String MAIN_CLASS = "me.chrommob.minestore.platforms.velocity.MineStoreVelocity";

    @Inject
    private Logger logger;
    @Inject
    private ProxyServer server;
    @Inject
    @DataDirectory
    private Path dataPath;

    private MineStoreLauncher.LaunchResult launchResult;

    @Subscribe
    private void onProxyInitialization(ProxyInitializeEvent event) {
        try {
            Set<String> capabilities = new HashSet<>();
            try {
                Class.forName("net.kyori.adventure.text.minimessage.MiniMessage");
            } catch (ClassNotFoundException e) {
                capabilities.add("no-adventure");
            }
            PlatformSpec spec = new PlatformSpec(
                    "velocity",
                    capabilities,
                    Collections.emptyMap(),
                    getDependencies(),
                    MAIN_CLASS,
                    Arrays.asList("MineStore-Common", "MineStore-Velocity")
            );
            launchResult = MineStoreLauncher.launch(
                    getClass().getClassLoader(),
                    dataPath.resolve("dependencies").toFile(),
                    spec,
                    mainClass -> mainClass.getDeclaredConstructor(Object.class, ProxyServer.class, Logger.class, Path.class)
                            .newInstance(this, server, logger, dataPath),
                    true
            );
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    @Subscribe
    public void onServerStop(ProxyShutdownEvent event) {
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
        try {
            Class.forName("net.kyori.adventure.text.minimessage.MiniMessage");
        } catch (ClassNotFoundException e) {
            dependencies.add(new MineStorePluginDependency("net.kyori", "adventure-text-minimessage", "4.18.0", null, RepositoryRegistry.MAVEN.getRepository()));
        }
        dependencies.add(new MineStorePluginDependency("", "MineStore-Velocity", "", null));
        dependencies.add(new MineStorePluginDependency("org.incendo", "cloud-velocity", "2.0.0-beta.10", RepositoryRegistry.MAVEN.getRepository()));
        dependencies.add(new MineStorePluginDependency("org.incendo", "cloud-brigadier", "2.0.0-beta.10", RepositoryRegistry.MAVEN.getRepository()));
        return new MineStoreDependencies(dependencies);
    }
}
