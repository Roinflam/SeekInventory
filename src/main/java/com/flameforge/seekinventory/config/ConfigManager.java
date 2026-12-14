package com.flameforge.seekinventory.config;

import com.flameforge.seekinventory.SeekInventory;
import org.bukkit.configuration.file.YamlConfiguration;
import pers.tany.yukinoaapi.interfacepart.configuration.IConfig;

import java.util.HashMap;
import java.util.Map;

/**
 * @author Tany天炎
 */
public class ConfigManager {

    private final SeekInventory plugin;

    private YamlConfiguration config;

    private boolean autoSave;

    private int saveInterval;

    private int maxSnapshots;

    private int pageSize;

    private int autoCleanDays;

    private int claimDefaultHours;

    private int claimLogKeepDays;

    private boolean claimAutoOpenOnGrant;

    private boolean claimJoinReminder;

    public ConfigManager(SeekInventory plugin) {
        this.plugin = plugin;
    }

    public void loadConfig() {
        config = IConfig.loadConfig(plugin, "", "config");

        if (config == null) {
            plugin.sendError(plugin.getLanguageManager().getMessage("error.config-load-failed"));
            config = new YamlConfiguration();
            setDefaults();
            return;
        }

        this.autoSave = config.getBoolean("auto-save", true);
        this.saveInterval = config.getInt("save-interval", 30);
        this.maxSnapshots = config.getInt("max-snapshots", 10);
        this.pageSize = config.getInt("page-size", 10);
        this.autoCleanDays = config.getInt("auto-clean-days", 3);

        // 老配置文件里没有这几项，缺了用默认值，不影响启动
        this.claimDefaultHours = config.getInt("claim.default-hours", 12);
        this.claimLogKeepDays = config.getInt("claim.log-keep-days", 30);
        this.claimAutoOpenOnGrant = config.getBoolean("claim.auto-open-on-grant", true);
        this.claimJoinReminder = config.getBoolean("claim.join-reminder", true);

        validateConfig();
    }

    private void setDefaults() {
        this.autoSave = true;
        this.saveInterval = 30;
        this.maxSnapshots = 10;
        this.pageSize = 10;
        this.autoCleanDays = 3;
        this.claimDefaultHours = 12;
        this.claimLogKeepDays = 30;
        this.claimAutoOpenOnGrant = true;
        this.claimJoinReminder = true;
    }

    private void validateConfig() {
        if (saveInterval < 1) {
            warnReset("save-interval", "30");
            saveInterval = 30;
        }

        if (maxSnapshots < 1) {
            warnReset("max-snapshots", "10");
            maxSnapshots = 10;
        }

        if (pageSize < 1) {
            warnReset("page-size", "10");
            pageSize = 10;
        }

        if (autoCleanDays < 1) {
            warnReset("auto-clean-days", "3");
            autoCleanDays = 3;
        }

        if (claimDefaultHours < 1 || claimDefaultHours > 8760) {
            warnReset("claim.default-hours", "12");
            claimDefaultHours = 12;
        }

        if (claimLogKeepDays < 1) {
            warnReset("claim.log-keep-days", "30");
            claimLogKeepDays = 30;
        }
    }

    private void warnReset(String field, String value) {
        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("field", field);
        placeholders.put("value", value);
        plugin.sendWarning(plugin.getLanguageManager().getMessage("config.invalid-value-reset", placeholders));
    }

    public boolean isAutoSave() {
        return autoSave;
    }

    public int getSaveInterval() {
        return saveInterval;
    }

    public int getMaxSnapshots() {
        return maxSnapshots;
    }

    public int getPageSize() {
        return pageSize;
    }

    public int getAutoCleanDays() {
        return autoCleanDays;
    }

    public int getClaimDefaultHours() {
        return claimDefaultHours;
    }

    public int getClaimLogKeepDays() {
        return claimLogKeepDays;
    }

    public boolean isClaimAutoOpenOnGrant() {
        return claimAutoOpenOnGrant;
    }

    public boolean isClaimJoinReminder() {
        return claimJoinReminder;
    }

    public YamlConfiguration getConfig() {
        return config;
    }
}
