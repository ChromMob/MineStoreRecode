package me.chrommob.minestore.classloader;

import me.chrommob.minestore.classloader.dependency.MineStoreDependencies;
import me.chrommob.minestore.classloader.dependency.MineStorePluginDependency;
import me.chrommob.minestore.classloader.repository.RepositoryRegistry;
import me.chrommob.minestore.classloader.updater.MineStoreUpdater;

import java.io.File;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public class MineStoreClassLoader extends URLClassLoader {
    private final File folder;
    private final File relocatorFolder;
    private final RelocationHandler relocationHandler;
    private final Map<String, String> instanceAddonRelocations;
    private final Map<String, String> effectiveRelocations;
    private final Set<MineStoreDependencies> dependencies = new HashSet<>();
    private final Set<MineStoreDependencies> loadedDependencies = new HashSet<>();
    private final Set<File> used = new HashSet<>();
    private volatile MineStoreUpdater updater;

    static {
        ClassLoader.registerAsParallelCapable();
    }

    private static final Set<String> forceChildrenFirst = new HashSet<>();
    static {
        forceChildrenFirst.add("org.objectweb.asm");
        forceChildrenFirst.add("me.lucko.jarrelocator");
    }

    public static final Map<String, String> defaultRelocations;
    static {
        Map<String, String> base = new HashMap<>();
        base.put("com.mysql", "me.chrommob.libs.mysql");
        base.put("io.leangen.geantyref", "me.chrommob.libs.geantyref");
        base.put("org.incendo.cloud", "me.chrommob.libs.incendo");
        base.put("com.google.gson", "me.chrommob.libs.gson");
        defaultRelocations = Collections.unmodifiableMap(base);
    }

    public MineStoreClassLoader(ClassLoader parent, File folder, Map<String, String> addonRelocations) {
        this(parent, folder, new File(folder, "relocator"), addonRelocations, true, false);
    }

    public MineStoreClassLoader(ClassLoader parent, File folder) {
        this(parent, folder, new HashMap<>());
    }

    public MineStoreClassLoader(
            ClassLoader parent,
            File folder,
            File relocatorFolder,
            Map<String, String> addonRelocations,
            boolean includeGlobalDependencies
    ) {
        this(parent, folder, relocatorFolder, addonRelocations, includeGlobalDependencies, false);
    }

    private MineStoreClassLoader(
            ClassLoader parent,
            File folder,
            File relocatorFolder,
            Map<String, String> addonRelocations,
            boolean includeGlobalDependencies,
            boolean relocatorOnly
    ) {
        super(new URL[0], parent);
        this.folder = folder;
        this.relocatorFolder = relocatorFolder;
        this.instanceAddonRelocations = addonRelocations == null ? Collections.emptyMap() : new HashMap<>(addonRelocations);
        this.effectiveRelocations = new HashMap<>(defaultRelocations);
        this.effectiveRelocations.putAll(this.instanceAddonRelocations);
        removeNegatingRelocations(this.effectiveRelocations);

        loadRelocateDependencies();
        this.relocationHandler = new RelocationHandler(this);
        if (!relocatorOnly && includeGlobalDependencies) {
            add(getGlobalDependencies());
        }
    }

    public static MineStoreClassLoader createRelocatorOnly(ClassLoader parent, File relocatorFolder) {
        return new MineStoreClassLoader(parent, relocatorFolder, relocatorFolder, Collections.emptyMap(), false, true);
    }

    public RelocationHandler getRelocationHandler() {
        return relocationHandler;
    }

    public MineStoreUpdater getUpdater() {
        return updater;
    }

    public void setUpdater(MineStoreUpdater updater) {
        this.updater = updater;
    }

    public void addJarToClassLoader(URL url) {
        super.addURL(url);
    }

    public static void removeNegatingRelocations(Map<String, String> modifiedRelocations) {
        Set<String> keysToRemove = new HashSet<>();
        for (Map.Entry<String, String> entry : modifiedRelocations.entrySet()) {
            for (Map.Entry<String, String> secondEntry : modifiedRelocations.entrySet()) {
                if (entry.equals(secondEntry)) {
                    continue;
                }
                if (entry.getKey().equals(secondEntry.getValue()) && entry.getValue().equals(secondEntry.getKey())) {
                    keysToRemove.add(entry.getKey());
                }
            }
        }
        if (keysToRemove.isEmpty()) {
            return;
        }
        keysToRemove.forEach(modifiedRelocations::remove);
    }

    private boolean checkConflict() {
        List<MineStorePluginDependency> allDependencies = dependencies.parallelStream()
                .flatMap(depend -> depend.getDependencies().stream())
                .collect(Collectors.toList());

        return IntStream.range(0, allDependencies.size())
                .parallel()
                .anyMatch(i ->
                        IntStream.range(i + 1, allDependencies.size())
                                .anyMatch(j -> allDependencies.get(i).conflictsWith(allDependencies.get(j)))
                );
    }

    public void add(MineStoreDependencies dependencies) {
        for (MineStorePluginDependency dependency : dependencies.getDependencies()) {
            dependency.applyAdditionalRelocations(instanceAddonRelocations);
        }
        this.dependencies.add(dependencies);
    }

    public void loadDependencies() {
        if (checkConflict()) {
            throw new IllegalStateException("Conflicting dependencies found!");
        }

        for (MineStoreDependencies depend : dependencies) {
            if (loadedDependencies.contains(depend)) {
                continue;
            }
            File targetFolder = isRelocatorSet(depend) ? relocatorFolder : folder;
            for (URI dependencyJar : depend.getDependencyJars(targetFolder, used, relocationHandler)) {
                try {
                    addJarToClassLoader(dependencyJar.toURL());
                } catch (MalformedURLException e) {
                    e.printStackTrace();
                }
            }
            loadedDependencies.add(depend);
        }
    }

    private boolean isRelocatorSet(MineStoreDependencies depend) {
        for (MineStorePluginDependency dep : depend.getDependencies()) {
            if (!dep.isSkipDefault()) {
                return false;
            }
        }
        return !depend.getDependencies().isEmpty();
    }

    public void removeUnusedDependencies() {
        File[] files = folder.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isDirectory() || used.contains(file)) {
                continue;
            }
            System.out.println("Removing unused dependency: " + file.getName());
            file.delete();
        }
    }

    @Override
    public Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        // First, check if already loaded
        Class<?> c = findLoadedClass(name);

        if (c == null && forceChildrenFirst.stream().anyMatch(name::startsWith)) {
            return findClass(name);
        }

        // Try to load it from parent first
        if (c == null) {
            try {
                c = super.loadClass(name, resolve);
            } catch (ClassNotFoundException e) {
                c = findClass(name); // from the URLs in this classloader
            }
        }

        if (resolve) {
            resolveClass(c);
        }

        return c;
    }

    private void loadRelocateDependencies() {
        Set<MineStorePluginDependency> relocDeps = new HashSet<>();
        relocDeps.add(new MineStorePluginDependency("org.ow2.asm", "asm", "9.2", RepositoryRegistry.MAVEN.getRepository(), true));
        relocDeps.add(new MineStorePluginDependency("org.ow2.asm", "asm-commons", "9.2", RepositoryRegistry.MAVEN.getRepository(), true));
        relocDeps.add(new MineStorePluginDependency("me.lucko", "jar-relocator", "1.7", RepositoryRegistry.MAVEN.getRepository(), true));
        this.dependencies.add(new MineStoreDependencies(relocDeps));
        loadDependencies();
    }

    private MineStoreDependencies getGlobalDependencies() {
        Set<MineStorePluginDependency> globalDeps = new HashSet<>();

        globalDeps.add(new MineStorePluginDependency("org.incendo", "cloud-core", "2.0.0", RepositoryRegistry.MAVEN.getRepository()));
        globalDeps.add(new MineStorePluginDependency("org.incendo", "cloud-annotations", "2.0.0", RepositoryRegistry.MAVEN.getRepository()));
        globalDeps.add(new MineStorePluginDependency("org.incendo", "cloud-services", "2.0.0", RepositoryRegistry.MAVEN.getRepository()));
        globalDeps.add(new MineStorePluginDependency("org.mariadb.jdbc", "mariadb-java-client", "3.5.11", RepositoryRegistry.MAVEN.getRepository()));
        globalDeps.add(new MineStorePluginDependency("com.mysql", "mysql-connector-j", "9.3.0", RepositoryRegistry.MAVEN.getRepository()));
        globalDeps.add(new MineStorePluginDependency("io.leangen.geantyref", "geantyref", "1.3.15", RepositoryRegistry.MAVEN.getRepository()));

        return new MineStoreDependencies(globalDeps);
    }

    public void addCommonJar() {
        addCommonJar(new HashMap<>());
    }

    public void addCommonJar(Map<String, String> relocations) {
        Set<MineStorePluginDependency> commonDeps = new HashSet<>();
        commonDeps.add(new MineStorePluginDependency("", "MineStore-Common", "", relocations, null));
        add(new MineStoreDependencies(commonDeps));
    }

    public boolean relocateAddon() {
        return !effectiveRelocations.isEmpty();
    }

    public File remapAddon(File file) {
        File relocated = new File(folder, file.getName().replace(".jar", "-relocated.jar"));
        relocationHandler.relocate(file, relocated, effectiveRelocations);
        return relocated;
    }
}
