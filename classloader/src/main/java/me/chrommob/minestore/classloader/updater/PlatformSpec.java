package me.chrommob.minestore.classloader.updater;

import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class PlatformSpec {
    private final String platformId;
    private final Set<String> capabilities;
    private final Map<String, String> relocations;
    private final MineStoreDependencies fallbackDependencies;
    private final String mainClass;
    private final List<String> innerArtifactNames;

    public PlatformSpec(
            String platformId,
            Set<String> capabilities,
            Map<String, String> relocations,
            MineStoreDependencies fallbackDependencies,
            String mainClass,
            List<String> innerArtifactNames
    ) {
        this.platformId = platformId;
        this.capabilities = capabilities == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new HashSet<>(capabilities));
        this.relocations = relocations == null
                ? Collections.emptyMap()
                : Collections.unmodifiableMap(new HashMap<>(relocations));
        this.fallbackDependencies = fallbackDependencies;
        this.mainClass = mainClass;
        this.innerArtifactNames = innerArtifactNames == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(innerArtifactNames));
    }

    public String getPlatformId() {
        return platformId;
    }

    public Set<String> getCapabilities() {
        return capabilities;
    }

    public boolean hasCapability(String capability) {
        return capabilities.contains(capability);
    }

    public Map<String, String> getRelocations() {
        return relocations;
    }

    public MineStoreDependencies getFallbackDependencies() {
        return fallbackDependencies;
    }

    public String getMainClass() {
        return mainClass;
    }

    public List<String> getInnerArtifactNames() {
        return innerArtifactNames;
    }
}
