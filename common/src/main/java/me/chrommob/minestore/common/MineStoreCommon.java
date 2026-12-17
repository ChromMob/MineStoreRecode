package me.chrommob.minestore.common;

import me.chrommob.minestore.api.Registries;
import me.chrommob.minestore.api.event.MineStoreEventBus;
import me.chrommob.minestore.api.event.types.MineStoreDisableEvent;
import me.chrommob.minestore.api.event.types.MineStoreEnableEvent;
import me.chrommob.minestore.api.event.types.MineStoreLoadEvent;
import me.chrommob.minestore.api.event.types.MineStorePlayerJoinEvent;
import me.chrommob.minestore.api.event.types.MineStoreReloadEvent;
import me.chrommob.minestore.api.generic.ApiData;
import me.chrommob.minestore.api.generic.AuthData;
import me.chrommob.minestore.api.generic.MineStoreAddon;
import me.chrommob.minestore.api.generic.MineStoreVersion;
import me.chrommob.minestore.api.interfaces.playerInfo.DefaultPlayerInfoProvider;
import me.chrommob.minestore.api.interfaces.user.AbstractUser;
import me.chrommob.minestore.api.scheduler.MineStoreScheduledTask;
import me.chrommob.minestore.api.stats.BuildConstats;
import me.chrommob.minestore.api.web.WebContext;
import me.chrommob.minestore.classloader.MineStoreClassLoader;
import me.chrommob.minestore.classloader.updater.MineStoreUpdater;
import me.chrommob.minestore.classloader.updater.UpdateStatus;
import me.chrommob.minestore.common.api.ApiHandler;
import me.chrommob.minestore.common.authHolder.AuthHolder;
import me.chrommob.minestore.common.commandGetters.WebListener;
import me.chrommob.minestore.common.commandHolder.CommandStorage;
import me.chrommob.minestore.common.commandHolder.storage.CommandDumper;
import me.chrommob.minestore.common.commandHolder.storage.NewCommandDumper;
import me.chrommob.minestore.common.commands.*;
import me.chrommob.minestore.common.config.ConfigKeys;
import me.chrommob.minestore.common.config.PluginConfig;
import me.chrommob.minestore.common.db.DatabaseManager;
import me.chrommob.minestore.common.dumper.Dumper;
import me.chrommob.minestore.common.gui.data.GuiData;
import me.chrommob.minestore.common.gui.payment.PaymentHandler;
import me.chrommob.minestore.common.paynow.PayNowManager;
import me.chrommob.minestore.common.placeholder.PlaceHolderData;
import me.chrommob.minestore.common.playerInfo.LuckPermsPlayerInfoProvider;
import me.chrommob.minestore.common.stats.StatSender;
import me.chrommob.minestore.common.verification.VerificationManager;
import me.chrommob.minestore.common.verification.VerificationResult;
import me.chrommob.minestore.libs.me.chrommob.config.ConfigManager.ConfigManager;
import me.chrommob.minestore.libs.me.chrommob.config.ConfigManager.ConfigWrapper;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.incendo.cloud.annotations.AnnotationParser;
import org.jetbrains.annotations.NotNull;
import org.yaml.snakeyaml.Yaml;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class MineStoreCommon {
    private ApiHandler apiHandler;
    private ConfigManager configManager;
    private PluginConfig pluginConfig;
    private DatabaseManager databaseManager;
    private MiniMessage miniMessage;
    private WebListener webListener;
    private PayNowManager payNowManager;
    private CommandStorage commandStorage;
    private CommandDumper commandDumper;
    private NewCommandDumper newCommandDumper;
    private AuthHolder authHolder;
    private GuiData guiData;
    private PlaceHolderData placeHolderData;
    private StatSender statsSender;
    private BufferedWriter debugLogWriter;
    private File debugLogFile;
    private final PaymentHandler paymentHandler = new PaymentHandler(this);
    private final Dumper dumper = new Dumper();
    private static MineStoreVersion version;
    private volatile VerificationManager verificationManager;

    private final MineStoreVersion subscriptionCommandSince = new MineStoreVersion(3, 0, 8);
    private final MineStoreVersion chargeBalanceSince = new MineStoreVersion(3, 2, 5);
    private final MineStoreVersion payNowSince = new MineStoreVersion(3, 6, 0);
    private final MineStoreAddon internalAddon = new MineStoreAddon() {
        @Override
        public void onEnable() {}
        @Override
        public String getName() {
            return "InternalAddon";
        }
    };

    public MineStoreCommon() {
        Registries.CONFIG_FILE.listen(configFile -> {
            if (!configFile.getParentFile().exists()) {
                new File(configFile.getParentFile(), "lang").mkdirs();
            }
            File logFolder = new File(configFile.getParentFile(), "logs");
            if (!logFolder.exists()) {
                logFolder.mkdirs();
            }
            debugLogFile = new File(logFolder, "debug.log");
            if (debugLogFile.exists()) {
                File store = getDebugBackupFile(debugLogFile);
                store.mkdirs();
                try {
                    Files.copy(debugLogFile.toPath(), store.toPath(), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                }
                debugLogFile.delete();
            }
            try {
                debugLogFile.createNewFile();
                debugLogWriter = new BufferedWriter(new FileWriter(debugLogFile));
            } catch (IOException e) {
                e.printStackTrace(System.err);
            }
            configManager = new ConfigManager(configFile.getParentFile());
            pluginConfig = new PluginConfig(configManager, configFile);
            configManager.addConfig(pluginConfig);
        });
        Registries.COMMAND_MANAGER.listen(commandManager -> {
            annotationParser = new AnnotationParser(
                    /* Manager */ Registries.COMMAND_MANAGER.get(),
                    /* Command sender type */ AbstractUser.class);
        });
        // Registered once, so admins only see the current verification state and not every past one.
        MineStoreEventBus.registerListener(internalAddon, MineStorePlayerJoinEvent.class, event -> {
            VerificationManager manager = verificationManager;
            if (manager != null) {
                manager.onJoin(event.getUsername());
            }
            notifyAdminOfUpdate(event.getUsername());
        });
    }
    private static final DateTimeFormatter DEBUG_LOG_TIME_FORMAT =
            DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss-SSS");

    private File getDebugBackupFile(File debugLogFile) {
        String formattedTime = LocalDateTime.now().format(DEBUG_LOG_TIME_FORMAT);
        File file =  new File(debugLogFile.getParentFile(), "debug" + formattedTime + ".log");
        for (int i = 0; file.exists(); i++) {
            file = new File(file.getParentFile(), "debug" + formattedTime + "-" + i + ".log");
        }
        return file;
    }

    private final Set<MineStoreAddon> addons = new HashSet<>();
    private final Set<String> addonClasses = new HashSet<>();

    private boolean initialized = false;

    public void init(boolean reload) {
        apiHandler = new ApiHandler(new AuthData(ConfigKeys.STORE_URL.getValue(), ConfigKeys.API_KEYS.ENABLED.getValue(), ConfigKeys.API_KEYS.KEY.getValue()));
        registerAddons();
        statsSender = new StatSender(this);
        new MineStoreLoadEvent().call();
        miniMessage = MiniMessage.miniMessage();
        commandDumper = new CommandDumper(this);
        newCommandDumper = new NewCommandDumper(this);
        commandStorage = new CommandStorage(this);
        authHolder = new AuthHolder(this);
        commandStorage.init();
        webListener = new WebListener(this);
        payNowManager = new PayNowManager(this);
        guiData = new GuiData(this);
        version = MineStoreVersion.getMineStoreVersion();
        for (MineStoreAddon addon : addons) {
            addon.getApiData().setMineStoreVersion(version);
        }
        placeHolderData = new PlaceHolderData(this);
        if (ConfigKeys.MYSQL_KEYS.ENABLED.getValue()) {
            if (databaseManager == null) {
                databaseManager = new DatabaseManager(this);
            }
        }
        if (!reload)
            registerEssentialCommands();
        VerificationResult lastVerificationResult = verify();
        Component message = null;
        if (!lastVerificationResult.isValid()) {
            for (String er : lastVerificationResult.messages()) {
                Registries.LOGGER.get().log(er);
            }
            String dump = dumper().dump(readDebugLog(), this);
            if (dump != null) {
                message = Component.text("If you need assitance with debugging please send the following log to the support: ").append(Component.text(dump).clickEvent(ClickEvent.openUrl(dump)));
            } else {
                message = Component.text("Failed to dump log, send debug.log from plugins/MineStore/logs folder to the support.");
            }
            resetDebugLog();
        }
        verificationManager = new VerificationManager(this, lastVerificationResult, message);
        if (!verificationManager.isValid()) {
            restartAfterError(new WebContext("Verification failed, retrying..."), "Verification failed");
            return;
        }
        if (!reload) {
            if (Registries.PLACE_HOLDER_PROVIDER.get() != null) {
                boolean init = Registries.PLACE_HOLDER_PROVIDER.get().init();
                if (!init) {
                    log("Failed to register PlaceHolderAPI expansion!");
                }
            }
            if (ConfigKeys.MYSQL_KEYS.ENABLED.getValue()) {
                Registries.MINESTORE_SCHEDULER.get().addTask(databaseManager.updaterTask);
            }
        }
        if (Registries.COMMAND_MANAGER.get() != null && Registries.COMMAND_MANAGER.get().isCommandRegistrationAllowed()) {
            registerCommands();
        } else {
            log("Command registration is not allowed at this point. Please restart the server.");
            for (AbstractUser user : Registries.USER_GETTER.get().getAllPlayers()) {
                if (!user.commonUser().hasPermission("minestore.admin")) {
                    continue;
                }
                user.commonUser().sendMessage("[MineStore] Command registration is not allowed at this point. Please restart the server.");
            }
        }
        initialized = true;
        Registries.MINESTORE_SCHEDULER.get().addTask(statsSender.mineStoreScheduledTask);
        Registries.MINESTORE_SCHEDULER.get().addTask(guiData.mineStoreScheduledTask);
        Registries.MINESTORE_SCHEDULER.get().addTask(placeHolderData.mineStoreScheduledTask);
        Registries.MINESTORE_SCHEDULER.get().addTask(webListener.mineStoreScheduledTask);
        Registries.MINESTORE_SCHEDULER.get().addTask(authHolder.removeAndPost);

        if (payNowManager != null && payNowManager.isEnabled()) {
            Registries.MINESTORE_SCHEDULER.get().runDelayed(payNowManager.initTask);
            Registries.MINESTORE_SCHEDULER.get().addTask(payNowManager.mineStoreScheduledTask);
        }

        retryCount = 0;
        new MineStoreEnableEvent().call();
    }

    private final Map<MineStoreAddon, ConfigManager> addonConfigs = new HashMap<>();
    private void registerAddons() {
        File addonFolder = new File(Registries.CONFIG_FILE.get().getParentFile(), "addons");
        if (!addonFolder.exists()) {
            addonFolder.mkdir();
        }
        if (addonFolder.listFiles() == null) {
            return;
        }
        for (File file : addonFolder.listFiles()) {
            if (!file.getName().endsWith(".jar")) {
                continue;
            }
            try (ZipFile zipFile = new ZipFile(file)) {
                if (zipFile.getEntry("addon.yml") == null) {
                    log("Addon " + file.getName() + " does not contain addon.yml!");
                    continue;
                }
                ZipEntry zipEntry = zipFile.getEntry("addon.yml");
                Yaml yaml = new Yaml();
                HashMap<String, String> object = yaml.load(zipFile.getInputStream(zipEntry));
                String mainClass = object.get("main-class");
                String name = object.get("name");
                if (mainClass == null) {
                    log("Addon " + file.getName() + " does not contain main-class attribute!");
                    continue;
                }
                if (name == null) {
                    log("Addon " + file.getName() + " does not contain name attribute!");
                    continue;
                }
                ClassLoader dependencyClassLoader = getClass().getClassLoader();
                if (dependencyClassLoader instanceof MineStoreClassLoader) {
                    MineStoreClassLoader mineStoreClassLoader = (MineStoreClassLoader) dependencyClassLoader;
                    if (mineStoreClassLoader.relocateAddon()) {
                        file = mineStoreClassLoader.remapAddon(file);
                    }
                }
                URL[] urls = { new URL("jar:file:" + file.getPath() + "!/") };
                URLClassLoader urlClassLoader = URLClassLoader.newInstance(urls, dependencyClassLoader);
                Class<?> cls = urlClassLoader.loadClass(mainClass);
                if (!MineStoreAddon.class.isAssignableFrom(cls)) {
                    log("Addon " + file.getName() + " does not implement MineStoreAddon!");
                    continue;
                }
                if (addonClasses.contains(mainClass)) {
                    continue;
                }
                log("Loading addon " + name + " from " + file.getName() + "...");
                addonClasses.add(mainClass);
                File loadedAddonFolder = new File(addonFolder, name);
                loadedAddonFolder.mkdirs();
                ConfigManager configManager = new ConfigManager(loadedAddonFolder);
                configManager.reloadConfig("config");
                try {
                    MineStoreAddon addon = (MineStoreAddon) cls.getConstructor().newInstance();
                    ConfigWrapper configWrapper = new ConfigWrapper("config", addon.getConfigKeys());
                    configManager.addConfig(configWrapper);
                    ApiData apiData = new ApiData(loadedAddonFolder, new MineStoreVersion(BuildConstats.VERSION), version);
                    addon.setApiData(apiData);
                    annotationParser.parse(addon.getCommands());
                    addons.add(addon);
                    addonConfigs.put(addon, configManager);
                    addon.onEnable();
                    log("Loaded addon " + addon.getName() + " from " + file.getName());
                } catch (Exception e) {
                    e.printStackTrace();
                }
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public List<MineStoreAddon> getAddons() {
        return new ArrayList<>(addons);
    }

    public void notError() {
        if (verificationManager == null) {
            return;
        }
        verificationManager.safeIncrementSuccess();
    }

    long retryCount = 0;
    private MineStoreScheduledTask retryTask;
    // A single error right after startup or a reload should not restart everything.
    private static final int MIN_ERROR_RATE_SAMPLES = 10;
    public void handleError(WebContext error) {
        if (verificationManager == null) {
            return;
        }
        verificationManager.safeIncrementError();
        if (verificationManager.getSampleCount() < MIN_ERROR_RATE_SAMPLES || verificationManager.getErrorRate() < 0.15) {
            debug(this.getClass(), "[VerificationManager] Error rate is: " + verificationManager.getErrorRate() + ", continuing...");
            return;
        }
        restartAfterError(error, "Error rate reached: " + (int) (verificationManager.getErrorRate() * 100) + "%");
    }

    private void restartAfterError(WebContext error, String reason) {
        if (error.isCloudflare()) {
            log("[VerificationManager] Cloudflare blocked the request, not bothering to retry...");
            stopFeatures();
            verificationManager = new VerificationManager(this, new VerificationResult(false, Collections.singletonList("Cloudflare blocked the request, add cloudflare rule."), VerificationResult.TYPE.WEBSTORE), null);
            return;
        }
        log("[VerificationManager] " + reason + ", restarting... in 16 seconds...");
        stopFeatures();
        if (retryTask != null) {
            Registries.MINESTORE_SCHEDULER.get().removeTask(retryTask);
        }
        retryTask = getRetryTask();
        retryTask.delay(16_000);
        Registries.MINESTORE_SCHEDULER.get().addTask(retryTask);
    }

    private @NotNull MineStoreScheduledTask getRetryTask() {
        return new MineStoreScheduledTask("retry", (task) -> {
            VerificationResult verificationResult = verify();
            if (!verificationResult.isValid()) {
                retryCount++;
            } else {
                retryCount = 0;
                reload();
                retryTask = null;
                Registries.MINESTORE_SCHEDULER.get().removeTask(task);
                return;
            }
            if (retryCount > 5) {
                log("[VerificationManager] Too many failed attempts, stopping...");
                retryTask = null;
                Registries.MINESTORE_SCHEDULER.get().removeTask(task);
                return;
            }
            long delay = (long) ((Math.pow(2, 4 + retryCount)) * 1000);
            task.delay(delay);
            log("[VerificationManager] Retrying in " + delay / 1000 + " seconds...");
        });
    }

    private void stopFeatures() {
        if (statsSender != null)
            Registries.MINESTORE_SCHEDULER.get().removeTask(statsSender.mineStoreScheduledTask);
        if (guiData != null)
            Registries.MINESTORE_SCHEDULER.get().removeTask(guiData.mineStoreScheduledTask);
        if (placeHolderData != null) {
            Registries.MINESTORE_SCHEDULER.get().removeTask(placeHolderData.mineStoreScheduledTask);
            placeHolderData.stop();
        }
        if (authHolder != null)
            Registries.MINESTORE_SCHEDULER.get().removeTask(authHolder.removeAndPost);
        if (databaseManager != null)
            Registries.MINESTORE_SCHEDULER.get().removeTask(databaseManager.updaterTask);
        if (webListener != null)
            Registries.MINESTORE_SCHEDULER.get().removeTask(webListener.mineStoreScheduledTask);
        if (payNowManager != null) {
            Registries.MINESTORE_SCHEDULER.get().removeTask(payNowManager.mineStoreScheduledTask);
        }
        if (retryTask != null) {
            Registries.MINESTORE_SCHEDULER.get().removeTask(retryTask);
            retryTask = null;
        }
    }

    public void stop() {
        new MineStoreDisableEvent().call();
        log("Shutting down...");
        stopFeatures();
        Registries.MINESTORE_SCHEDULER.get().stop();
    }

    public void registerEssentialCommands() {
        if (Registries.COMMAND_MANAGER.get() == null) {
            return;
        }
        annotationParser.parse(new AutoSetupCommand(this));
        annotationParser.parse(new ReloadCommand(this));
        annotationParser.parse(new DumpCommand(this));
        annotationParser.parse(new SetupCommand(this));
        annotationParser.parse(new AddonCommand(this));
        annotationParser.parse(new VersionCommand());
        annotationParser.parse(new UpdateCommand());
    }

    private AnnotationParser<?> annotationParser;

    private void registerCommands() {
        if (Registries.COMMAND_MANAGER.get() == null) {
            return;
        }
        // commandManager.commandSuggestionProcessor().registerAsyncCompletion("configKeys",
        // c -> {
        // Set<String> keys = new HashSet<>();
        // for (ConfigKey key : ConfigKey.values()) {
        // keys.add(key.name().toUpperCase());
        // }
        // return keys;
        // });
        annotationParser.parse(new AuthCommand(this));
        if (ConfigKeys.STORE_COMMAND_KEYS.ENABLED.getValue()) {
            annotationParser.parse(new StoreCommand(this));
        }
        if (ConfigKeys.BUY_GUI_KEYS.ENABLED.getValue()) {
            annotationParser.parse(new BuyCommand(this));
        }
        if (version.requires(subscriptionCommandSince)) {
            annotationParser.parse(new SubscriptionsCommand(this));
        }
        if (version.requires(chargeBalanceSince)) {
            annotationParser.parse(new ChargeBalanceCommand(this));
        }
    }

    public void reload() {
        for (MineStoreAddon addon : addons) {
            addonConfigs.get(addon).reloadConfig("config");
        }
        new MineStoreReloadEvent().call();
        log("Reloading...");
        pluginConfig.reload();
        // Built after the config is read, so edits to the store URL or API key apply on this reload.
        apiHandler = new ApiHandler(new AuthData(ConfigKeys.STORE_URL.getValue(), ConfigKeys.API_KEYS.ENABLED.getValue(), ConfigKeys.API_KEYS.KEY.getValue()));
        version = MineStoreVersion.getMineStoreVersion();
        if (!initialized) {
            init(true);
            log("Enabled MineStore!");
            return;
        }
        if (ConfigKeys.MYSQL_KEYS.ENABLED.getValue()) {
            if (databaseManager == null) {
                databaseManager = new DatabaseManager(this);
            } else {
                Registries.MINESTORE_SCHEDULER.get().removeTask(databaseManager.updaterTask);
            }
        } else {
            if (databaseManager != null) {
                Registries.MINESTORE_SCHEDULER.get().removeTask(databaseManager.updaterTask);
            }
            databaseManager = null;
        }
        stopFeatures();
        verificationManager = null;
        VerificationResult verificationResult = verify();
        Component message = null;
        if (!verificationResult.isValid()) {
            String dump = dumper().dump(readDebugLog(), this);
            if (dump != null) {
                message = Component.text("If you need assitance with debugging please send the following log to the support: ").append(Component.text(dump).clickEvent(ClickEvent.openUrl(dump)));
            } else {
                message = Component.text("Failed to dump log, send debug.log from plugins/MineStore/logs folder to the support.");
            }
            resetDebugLog();
        }
        verificationManager = new VerificationManager(this, verificationResult, message);
        if (!verificationManager.isValid()) {
            log("Could not reload MineStore!");
            return;
        }
        Registries.MINESTORE_SCHEDULER.get().addTask(webListener.mineStoreScheduledTask);
        Registries.MINESTORE_SCHEDULER.get().addTask(guiData.mineStoreScheduledTask);
        Registries.MINESTORE_SCHEDULER.get().addTask(placeHolderData.mineStoreScheduledTask);
        Registries.MINESTORE_SCHEDULER.get().addTask(statsSender.mineStoreScheduledTask);
        Registries.MINESTORE_SCHEDULER.get().addTask(authHolder.removeAndPost);

        Registries.MINESTORE_SCHEDULER.get().runDelayed(payNowManager.initTask);
        if (payNowManager.isEnabled()) {
            Registries.MINESTORE_SCHEDULER.get().addTask(payNowManager.mineStoreScheduledTask);
        }

        if (ConfigKeys.MYSQL_KEYS.ENABLED.getValue() && databaseManager != null) {
            Registries.MINESTORE_SCHEDULER.get().addTask(databaseManager.updaterTask);
        }
        log("Reloaded MineStore!");
        retryCount = 0;
    }

    private VerificationResult verify() {
        if (Registries.PLAYER_JOIN_LISTENER.get() == null) {
            return new VerificationResult(false, Collections.singletonList("PlayerEventListener is not registered."), VerificationResult.TYPE.SUPPORT);
        }
        if (Registries.COMMAND_MANAGER.get() == null && !Registries.PLATFORM.get().equals("hytale")) {
            return new VerificationResult(false, Collections.singletonList("CommandManager is not registered."), VerificationResult.TYPE.SUPPORT);
        }
        if (configManager == null) {
            return new VerificationResult(false, Collections.singletonList("ConfigManager is not registered."), VerificationResult.TYPE.SUPPORT);
        }
        if (Registries.COMMAND_EXECUTER.get() == null) {
            return new VerificationResult(false, Collections.singletonList("CommandExecuter is not registered."), VerificationResult.TYPE.SUPPORT);
        }
        if (Registries.LOGGER.get() == null) {
            return new VerificationResult(false, Collections.singletonList("Logger is not registered."), VerificationResult.TYPE.SUPPORT);
        }
        if (webListener == null) {
            return new VerificationResult(false, Collections.singletonList("CommandGetter is not registered."), VerificationResult.TYPE.SUPPORT);
        }
        if (Registries.USER_GETTER.get() == null) {
            return new VerificationResult(false, Collections.singletonList("UserGetter is not registered."), VerificationResult.TYPE.SUPPORT);
        }
        VerificationResult guiDataVerification = VerificationResult.valid();
        try {
            guiData.load();
        } catch (WebContext e) {
            debug(GuiData.class, e);
            guiDataVerification = new VerificationResult(false, Collections.singletonList("Failed to load GUI data."), VerificationResult.TYPE.API_KEY);
        }
        if (!guiDataVerification.isValid()) {
            return guiDataVerification;
        }
        VerificationResult placeHolderDataVerification = placeHolderData.load();
        if (!placeHolderDataVerification.isValid()) {
            return placeHolderDataVerification;
        }
        VerificationResult webListenerVerification = webListener.load();
        if (!webListenerVerification.isValid()) {
            return webListenerVerification;
        }
        if (version.requires(payNowSince)) {
            VerificationResult payNowVerification = payNowManager.load();
            if (!payNowVerification.isValid()) {
                return payNowVerification;
            }
        }
        if (Registries.SCHEDULER.get() == null) {
            log("Scheduler is not registered.");
            return new VerificationResult(false, Collections.singletonList("Scheduler is not registered."), VerificationResult.TYPE.SUPPORT);
        }
        if (ConfigKeys.MYSQL_KEYS.ENABLED.getValue()) {
            if (databaseManager == null) {
                return new VerificationResult(false, Collections.singletonList("DatabaseManager is not registered."), VerificationResult.TYPE.SUPPORT);
            }
            VerificationResult databaseVerification = databaseManager.load();
            if (!databaseVerification.isValid()) {
                return databaseVerification;
            }
            // The registry starts with a default provider, so it is never null; replace only that default.
            if (Registries.PLAYER_INFO_PROVIDER.get() instanceof DefaultPlayerInfoProvider) {
                LuckPermsPlayerInfoProvider luckPermsPlayerInfoProvider = new LuckPermsPlayerInfoProvider(this);
                if (luckPermsPlayerInfoProvider.isInstalled()) {
                    Registries.PLAYER_INFO_PROVIDER.set(luckPermsPlayerInfoProvider);
                }
            }
        }
        return VerificationResult.valid();
    }

    public PluginConfig pluginConfig() {
        return pluginConfig;
    }

    public void log(Component message) {
        log(PlainTextComponentSerializer.plainText().serialize(message));
    }

    public void log(String message) {
        writeDebugLog(message + "\n");
        Registries.LOGGER.get().log(message);
    }

    private int differentCharacters(String s1, String s2) {
        int count = 0;
        for (int i = 0; i < s1.length(); i++) {
            if (i >= s2.length()) {
                return count + s1.length() - s2.length();
            }
            if (s1.charAt(i) != s2.charAt(i)) {
                count++;
            }
        }
        return count;
    }

    private Class<?> previousClass = null;
    public void debug(Class<?> c,String message) {
        StringBuilder debugLog = new StringBuilder();
        if (previousClass == null || (!previousClass.equals(c) && differentCharacters(previousClass.getName(), c.getName()) > 2)) {
            debugLog.append("================================================================================").append("\n");
            debugLog.append(c.getName()).append("\n");
            debugLog.append("================================================================================").append("\n");
            previousClass = c;

        }
        String[] lines = message.split(", ");
        for (String line : lines) {
            debugLog.append(line).append("\n");
        }
        if (ConfigKeys.DEBUG.getValue()) {
            log(debugLog.toString());
            return;
        }
        writeDebugLog(debugLog.toString());
    }

    private void writeDebugLog(String message) {
        String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
        try {
            debugLogWriter.write(time + ": " + message);
            debugLogWriter.flush();
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    public void debug(Class<?> c,Throwable e) {
        if (e.getMessage() != null) {
            debug(c, e.getMessage());
        }
        if (e.getStackTrace() != null) {
            debug(c, Arrays.toString(e.getStackTrace()));
        }
        if (e.getCause() != null) {
            debug(c, e.getCause().toString());
        }
    }

    public CommandStorage commandStorage() {
        return commandStorage;
    }

    public CommandDumper commandDumper() {
        return commandDumper;
    }

    public AuthHolder authHolder() {
        return authHolder;
    }

    public MiniMessage miniMessage() {
        return miniMessage;
    }

    public DatabaseManager databaseManager() {
        return databaseManager;
    }

    public GuiData guiData() {
        return guiData;
    }

    public PlaceHolderData placeHolderData() {
        return placeHolderData;
    }

    public Dumper dumper() {
        return dumper;
    }

    public WebListener webListener() {
        return webListener;
    }

    public void runOnMainThread(Runnable runnable) {
        Registries.SCHEDULER.get().run(runnable);
    }

    public File jarFile() {
        return new File(getClass().getProtectionDomain().getCodeSource().getLocation().getPath());
    }

    public static MineStoreVersion version() {
        return version;
    }

    public NewCommandDumper newCommandDumper() {
        return newCommandDumper;
    }

    public PaymentHandler paymentHandler() {
        return paymentHandler;
    }

    private void resetDebugLog() {
        if (!Registries.CONFIG_FILE.get().getParentFile().exists()) {
            new File(Registries.CONFIG_FILE.get().getParentFile(), "lang").mkdirs();
        }
        File logFolder = new File(Registries.CONFIG_FILE.get().getParentFile(), "logs");
        debugLogFile = new File(logFolder, "debug.log");
        if (debugLogFile.exists()) {
            File store = getDebugBackupFile(debugLogFile);
            store.mkdirs();
            try {
                Files.copy(debugLogFile.toPath(), store.toPath(), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
            }
            debugLogFile.delete();
        }
        try {
            debugLogFile.createNewFile();
            debugLogWriter = new BufferedWriter(new FileWriter(debugLogFile));
        } catch (IOException e) {
            e.printStackTrace(System.err);
        }
    }

    private String readDebugLog() {
        try {
            debugLogWriter.flush();
        } catch (IOException e) {
            e.printStackTrace();
        }
        try {
            return new String(Files.readAllBytes(Paths.get(debugLogFile.getAbsolutePath())));
        } catch (IOException e) {
            e.printStackTrace();
        }
        return null;
    }

    public MineStoreAddon getInternalAddon() {
        return internalAddon;
    }

    public ApiHandler apiHandler() {
        return apiHandler;
    }

    private void notifyAdminOfUpdate(String username) {
        MineStoreUpdater updater = UpdateCommand.getUpdater();
        if (updater == null || Registries.USER_GETTER.get() == null) {
            return;
        }
        UpdateStatus status = updater.getStatus();
        if (!status.hasPendingUpdate()) {
            return;
        }
        AbstractUser abstractUser = Registries.USER_GETTER.get().get(username);
        if (abstractUser == null || abstractUser.commonUser() == null || !abstractUser.commonUser().hasPermission("minestore.admin")) {
            return;
        }
        if (status.isAvailableRequiresNewBootstrapper()) {
            abstractUser.commonUser().sendMessage(Component.text("[MineStore] Update " + status.getAvailableReleaseVersion()
                    + " is available, but requires updating the main plugin jar."));
        } else {
            abstractUser.commonUser().sendMessage(Component.text("[MineStore] Update " + status.getAvailableReleaseVersion()
                    + " is available! Run /ms update to download and stage it for the next restart."));
        }
    }
}
