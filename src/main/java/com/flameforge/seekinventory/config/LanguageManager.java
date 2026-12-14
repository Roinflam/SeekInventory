package com.flameforge.seekinventory.config;

import com.flameforge.seekinventory.SeekInventory;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import pers.tany.yukinoaapi.interfacepart.configuration.IConfig;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * @author Tany天炎
 */
public class LanguageManager {

    private final SeekInventory plugin;

    private String currentLanguage;

    private FileConfiguration langConfig;

    private static final String DEFAULT_LANGUAGE = "en_us";

    private static final List<String> SUPPORTED_LANGUAGES = Arrays.asList(
            "en_us",
            "zh_cn"
    );

    public LanguageManager(SeekInventory plugin) {
        this.plugin = plugin;
    }

    public void loadLanguage() {
        handleConfigVersion();

        ensureAllLanguageFiles();

        String configLang = plugin.getConfig().getString("Language", DEFAULT_LANGUAGE);

        if ("default".equalsIgnoreCase(configLang)) {
            this.currentLanguage = detectSystemLanguage();
            plugin.getServer().getConsoleSender().sendMessage(
                    "§7[§bSeekInventory§7] §7Auto-detected system language: §e" + this.currentLanguage);
        } else {
            this.currentLanguage = configLang.toLowerCase();
        }

        YamlConfiguration targetLangConfig = IConfig.loadConfig(plugin, "lang", currentLanguage);

        if (targetLangConfig == null) {
            plugin.getServer().getConsoleSender().sendMessage(
                    "§e[SeekInventory] Failed to load language file '" + currentLanguage + "', using default language");
            this.currentLanguage = DEFAULT_LANGUAGE;
            targetLangConfig = IConfig.loadConfig(plugin, "lang", DEFAULT_LANGUAGE);
        }

        if (targetLangConfig == null) {
            plugin.getServer().getConsoleSender().sendMessage(
                    "§c[SeekInventory] Language file loading failed, using empty configuration");
            this.langConfig = new YamlConfiguration();
            return;
        }

        this.langConfig = targetLangConfig;

        try {
            // 小版本新增的键在服主已有的语言文件里没有，先回退到 jar 里同语言的那份，再回退英文
            FileConfiguration defConfig = loadBundled(DEFAULT_LANGUAGE);
            FileConfiguration sameLang = DEFAULT_LANGUAGE.equals(currentLanguage) ? null : loadBundled(currentLanguage);
            if (sameLang != null) {
                if (defConfig != null) {
                    sameLang.setDefaults(defConfig);
                }
                defConfig = sameLang;
            }
            if (defConfig != null) {
                langConfig.setDefaults(defConfig);
            }
        } catch (Exception e) {
            plugin.getServer().getConsoleSender().sendMessage(
                    "§e[SeekInventory] Failed to load default language backup: " + e.getMessage());
        }
    }

    private FileConfiguration loadBundled(String language) throws IOException {
        InputStream stream = plugin.getResource("lang/" + language + ".yml");
        if (stream == null) {
            return null;
        }
        try {
            return YamlConfiguration.loadConfiguration(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } finally {
            stream.close();
        }
    }

    private void ensureAllLanguageFiles() {
        IConfig.createDir(plugin, "lang");

        List<String> createdFiles = new ArrayList<>();

        for (String langCode : SUPPORTED_LANGUAGES) {
            String fileName = langCode + ".yml";
            File langFile = new File(plugin.getDataFolder(), "lang/" + fileName);

            if (!langFile.exists()) {
                boolean created = IConfig.createResource(plugin, "lang", fileName, false);

                if (created) {
                    createdFiles.add(fileName);
                } else {
                    plugin.getServer().getConsoleSender().sendMessage(
                            "§e[SeekInventory] Language file " + fileName + " not in jar, skipping");
                }
            }
        }

        if (!createdFiles.isEmpty()) {
            plugin.getServer().getConsoleSender().sendMessage(
                    "§a[SeekInventory] Auto-generated language files: §e" + String.join(", ", createdFiles));
        }
    }

    private String detectSystemLanguage() {
        Locale systemLocale = Locale.getDefault();
        String language = systemLocale.getLanguage().toLowerCase();
        String country = systemLocale.getCountry().toLowerCase();
        String langCode = language + "_" + country;

        File langFile = new File(plugin.getDataFolder(), "lang/" + langCode + ".yml");
        if (langFile.exists()) {
            return langCode;
        }

        String[] commonVariants = {
                language + "_" + language,
                language + "_cn",
                language + "_us",
                language + "_gb"
        };

        for (String variant : commonVariants) {
            File variantFile = new File(plugin.getDataFolder(), "lang/" + variant + ".yml");
            if (variantFile.exists()) {
                return variant;
            }
        }

        return DEFAULT_LANGUAGE;
    }

    private void handleConfigVersion() {
        String pluginVersion = plugin.getDescription().getVersion();
        File configFile = new File(plugin.getDataFolder(), "config.yml");
        boolean forceOverwrite = false;

        if (configFile.exists()) {
            YamlConfiguration existingConfig = YamlConfiguration.loadConfiguration(configFile);
            String configVersion = existingConfig.getString("ConfigVersion", "");

            int pluginMajor = extractMajorVersion(pluginVersion);
            int configMajor = extractMajorVersion(configVersion);

            if (pluginMajor != configMajor) {
                forceOverwrite = true;
                plugin.getServer().getConsoleSender().sendMessage(
                        "§e[SeekInventory] Major version change (" + configVersion + " → " + pluginVersion + "), overwriting config files");
            }
        } else {
            forceOverwrite = true;
        }

        IConfig.createResource(plugin, "", "config.yml", forceOverwrite);

        if (forceOverwrite) {
            IConfig.createDir(plugin, "lang");
            for (String langCode : SUPPORTED_LANGUAGES) {
                IConfig.createResource(plugin, "lang", langCode + ".yml", true);
            }

            if (configFile.exists()) {
                plugin.getServer().getConsoleSender().sendMessage(
                        "§a[SeekInventory] Config files updated to new version");
            }
        }
    }

    private int extractMajorVersion(String version) {
        if (version == null || version.isEmpty()) {
            return -1;
        }

        try {
            String[] parts = version.split("\\.");
            if (parts.length > 0) {
                return Integer.parseInt(parts[0].trim());
            }
        } catch (NumberFormatException e) {
            plugin.getServer().getConsoleSender().sendMessage(
                    "§e[SeekInventory] Unable to parse version number: " + version);
        }

        return -1;
    }

    public String getMessage(String path) {
        if (langConfig == null) {
            return "§c[Language Error] " + path;
        }

        String message = langConfig.getString(path);

        if (message == null) {
            plugin.getServer().getConsoleSender().sendMessage("§e[SeekInventory] Missing message: §7" + path);
            return "§c[Missing: " + path + "]";
        }

        return message;
    }

    public List<String> getMessageList(String path) {
        List<String> list = new ArrayList<>();
        if (langConfig == null) {
            list.add("§c[Language Error] " + path);
            return list;
        }

        List<String> messages = langConfig.getStringList(path);

        if (messages.isEmpty()) {
            plugin.getServer().getConsoleSender().sendMessage("§e[SeekInventory] Missing message list: §7" + path);
            list.add("§c[Missing: " + path + "]");
            return list;
        }

        return messages;
    }

    public String getMessage(String path, Map<String, String> placeholders) {
        String message = getMessage(path);

        if (placeholders != null) {
            for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                message = message.replace("{" + entry.getKey() + "}", entry.getValue());
            }
        }

        return message;
    }

    public String getMessage(String path, String key, String value) {
        return getMessage(path).replace("{" + key + "}", value);
    }

    public String getCurrentLanguage() {
        return currentLanguage;
    }

    public FileConfiguration getConfig() {
        return langConfig;
    }
}