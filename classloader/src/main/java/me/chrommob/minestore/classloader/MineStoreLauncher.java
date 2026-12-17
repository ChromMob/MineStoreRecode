package me.chrommob.minestore.classloader;

import me.chrommob.minestore.classloader.updater.MineStoreUpdater;
import me.chrommob.minestore.classloader.updater.PlatformSpec;
import me.chrommob.minestore.classloader.updater.ReleaseManifest;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class MineStoreLauncher {
    public interface PluginFactory {
        MineStorePlugin create(Class<? extends MineStorePlugin> mainClass) throws Exception;
    }

    public static final class LaunchResult {
        private final MineStoreClassLoader classLoader;
        private final MineStorePlugin plugin;
        private final MineStoreUpdater updater;
        private final String activeReleaseId;

        private LaunchResult(
                MineStoreClassLoader classLoader,
                MineStorePlugin plugin,
                MineStoreUpdater updater,
                String activeReleaseId
        ) {
            this.classLoader = classLoader;
            this.plugin = plugin;
            this.updater = updater;
            this.activeReleaseId = activeReleaseId;
        }

        public MineStoreClassLoader getClassLoader() {
            return classLoader;
        }

        public MineStorePlugin getPlugin() {
            return plugin;
        }

        public MineStoreUpdater getUpdater() {
            return updater;
        }

        public String getActiveReleaseId() {
            return activeReleaseId;
        }

        public void markEnabled() {
            updater.markBootSucceeded(activeReleaseId);
        }

        public void markFailed() {
            updater.markBootFailed(activeReleaseId);
        }

        public void close() {
            try {
                classLoader.close();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    private MineStoreLauncher() {
    }

    public static LaunchResult launch(
            ClassLoader parent,
            File dependenciesFolder,
            PlatformSpec spec,
            PluginFactory factory,
            boolean invokeEnable
    ) {
        MineStoreUpdater updater = new MineStoreUpdater(dependenciesFolder);
        return launchWithUpdater(parent, dependenciesFolder, spec, factory, invokeEnable, updater);
    }

    public static LaunchResult launchWithUpdater(
            ClassLoader parent,
            File dependenciesFolder,
            PlatformSpec spec,
            PluginFactory factory,
            boolean invokeEnable,
            MineStoreUpdater updater
    ) {
        updater.prepareForBoot(spec, parent);
        List<String> candidates = updater.getBootCandidates(spec);
        Throwable lastFailure = null;

        for (String candidateId : candidates) {
            MineStoreClassLoader classLoader = null;
            try {
                if (MineStoreUpdater.BUNDLED_CANDIDATE.equals(candidateId)) {
                    classLoader = new MineStoreClassLoader(parent, dependenciesFolder, updater.getRelocatorDir(), spec.getRelocations(), true);
                    classLoader.add(spec.getFallbackDependencies());
                    classLoader.addCommonJar(spec.getRelocations());
                } else {
                    ReleaseManifest manifest = updater.loadVerifiedLocalManifest(candidateId);
                    Map<String, String> mergedRelocations = new HashMap<>(spec.getRelocations());
                    mergedRelocations.putAll(manifest.getGlobalRelocations());
                    File releaseJarsDir = updater.getReleaseJarsDir(candidateId);
                    classLoader = new MineStoreClassLoader(parent, releaseJarsDir, updater.getRelocatorDir(), mergedRelocations, false);
                    classLoader.add(manifest.buildDependenciesFor(spec));
                }

                classLoader.setUpdater(updater);
                classLoader.loadDependencies();
                classLoader.removeUnusedDependencies();

                @SuppressWarnings("unchecked")
                Class<? extends MineStorePlugin> mainClass = (Class<? extends MineStorePlugin>) classLoader.loadClass(spec.getMainClass());
                MineStorePlugin plugin = factory.create(mainClass);
                if (invokeEnable) {
                    plugin.onEnable();
                    updater.markBootSucceeded(candidateId);
                }
                return new LaunchResult(classLoader, plugin, updater, candidateId);
            } catch (Throwable t) {
                lastFailure = t;
                System.err.println("[MineStore] Failed to boot release '" + candidateId + "': " + t.getMessage());
                t.printStackTrace(System.err);
                if (classLoader != null) {
                    try {
                        classLoader.close();
                    } catch (IOException ignored) {
                    }
                }
                updater.markBootFailed(candidateId);
            }
        }

        throw new IllegalStateException("MineStore could not boot any release (tried " + candidates + ")", lastFailure);
    }
}
