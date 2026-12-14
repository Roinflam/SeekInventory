package com.flameforge.seekinventory.util;

import de.tr7zw.nbtapi.NBTCompound;
import de.tr7zw.nbtapi.NBTFile;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class PlayerDataFiles {

    // 26.x 的存档改为 players/data，旧存档的 playerdata 在升级时整个搬过去，之后服务端不再读 playerdata
    private static final String MODERN_DIR = "players" + File.separator + "data";
    private static final String LEGACY_DIR = "playerdata";

    // 从这个数据版本起，盔甲和副手不再放在 Inventory 的 100~103 / -106 槽，改存 equipment（原版 PlayerEquipmentFix）
    private static final int EQUIPMENT_DATA_VERSION = 4312;

    public static final String[] EQUIPMENT_KEYS = {"feet", "legs", "chest", "head", "offhand"};
    public static final int[] EQUIPMENT_LEGACY_SLOTS = {100, 101, 102, 103, -106};

    // NBT-API 新建的空存档只有二十来个字节，比这大的才可能装着物品
    private static final long EMPTY_FILE_SIZE = 64;

    private static volatile File folder;
    private static volatile File levelRoot;
    private static volatile boolean modern;
    private static final int SERVER_DATA_VERSION = detectDataVersion();

    private static final Map<Class<?>, Method> DATA_FILE_METHODS = new ConcurrentHashMap<>();
    private static final Method NO_METHOD;
    private static final Map<String, Object> LOCKS = new ConcurrentHashMap<>();

    static {
        try {
            NO_METHOD = Object.class.getMethod("hashCode");
        } catch (NoSuchMethodException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private PlayerDataFiles() {
    }

    public static void init() {
        File root = locateLevelRoot();
        levelRoot = root;
        File modernDir = new File(root, MODERN_DIR);
        modern = modernDir.isDirectory() || majorVersion() >= 26;
        folder = modern ? modernDir : new File(root, LEGACY_DIR);
    }

    public static File folder() {
        File f = folder;
        if (f == null) {
            init();
            f = folder;
        }
        return f;
    }

    // 先问服务端自己（CraftOfflinePlayer 的 getDataFile 就是它读写的那个文件），拿不到再按目录推
    public static File file(UUID uuid) {
        try {
            OfflinePlayer player = Bukkit.getOfflinePlayer(uuid);
            Method method = DATA_FILE_METHODS.computeIfAbsent(player.getClass(), PlayerDataFiles::findDataFileMethod);
            if (method != NO_METHOD) {
                Object result = method.invoke(player);
                if (result instanceof File) {
                    return (File) result;
                }
            }
        } catch (Throwable ignored) {
        }
        return new File(folder(), uuid.toString() + ".dat");
    }

    private static Method findDataFileMethod(Class<?> type) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Method method = c.getDeclaredMethod("getDataFile");
                if (method.getReturnType() == File.class) {
                    method.setAccessible(true);
                    return method;
                }
            } catch (Throwable ignored) {
            }
        }
        return NO_METHOD;
    }

    public static boolean isModernLayout() {
        folder();
        return modern;
    }

    // 新目录下的服务端已经不读 playerdata，旧版插件离线编辑写进去的物品只能留在那里
    public static int countStaleLegacyFiles() {
        if (!isModernLayout()) {
            return 0;
        }
        File[] files = legacyFolder().listFiles((dir, name) -> name.endsWith(".dat"));
        if (files == null) {
            return 0;
        }
        int count = 0;
        for (File file : files) {
            if (file.length() > EMPTY_FILE_SIZE) {
                count++;
            }
        }
        return count;
    }

    public static File legacyFolder() {
        if (levelRoot == null) {
            init();
        }
        return new File(levelRoot, LEGACY_DIR);
    }

    // 服务端数据版本取不到时按文件自己的版本判断，免得盔甲又写回 100~103 槽被服务端丢掉
    public static boolean usesEquipmentCompound(NBTCompound playerData) {
        if (SERVER_DATA_VERSION > 0) {
            return SERVER_DATA_VERSION >= EQUIPMENT_DATA_VERSION;
        }
        Integer version = playerData.hasKey("DataVersion") ? playerData.getInteger("DataVersion") : null;
        return version != null && version >= EQUIPMENT_DATA_VERSION;
    }

    // 存档还没被当前版本的服务端读写过时，里面的物品是旧格式。往里写新格式物品，玩家进服时数据修复器会按旧格式再转一遍，物品可能损坏。
    // 没有 DataVersion 的多半是旧版插件给没进过服的玩家建的空档，同样当旧格式处理
    public static boolean isOutdated(NBTCompound playerData) {
        if (SERVER_DATA_VERSION <= 0) {
            return false;
        }
        if (!playerData.hasKey("DataVersion")) {
            return true;
        }
        Integer version = playerData.getInteger("DataVersion");
        return version == null || version != SERVER_DATA_VERSION;
    }

    public interface Edit {
        // 返回 false 表示没改动，不写回
        boolean apply(NBTFile data) throws Exception;
    }

    // 在副本上改完再整体替换，服务端同时读这个文件时只会读到改前或改后的完整内容
    public static void edit(File target, Edit edit) throws Exception {
        synchronized (LOCKS.computeIfAbsent(target.getAbsolutePath(), k -> new Object())) {
            if (!target.isFile()) {
                throw new IOException("player data file not found: " + target.getPath());
            }
            File temp = new File(target.getParentFile(), target.getName() + ".seekinv-tmp");
            try {
                Files.copy(target.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
                NBTFile data = new NBTFile(temp);
                if (!edit.apply(data)) {
                    return;
                }
                data.save();
                try {
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp.toPath());
            }
        }
    }

    private static File locateLevelRoot() {
        List<World> worlds = Bukkit.getWorlds();
        if (worlds.isEmpty()) {
            return new File(Bukkit.getWorldContainer(), "world");
        }
        World main = worlds.get(0);
        File dir = main.getWorldFolder();
        if (new File(dir, "level.dat").isFile()) {
            return dir;
        }
        File byName = new File(Bukkit.getWorldContainer(), main.getName());
        if (new File(byName, "level.dat").isFile()) {
            return byName;
        }
        return dir;
    }

    private static int majorVersion() {
        try {
            String version = Bukkit.getBukkitVersion();
            return Integer.parseInt(version.split("[.\\-]")[0]);
        } catch (Exception e) {
            return 1;
        }
    }

    @SuppressWarnings("deprecation")
    private static int detectDataVersion() {
        try {
            return Bukkit.getUnsafe().getDataVersion();
        } catch (Throwable e) {
            return -1;
        }
    }
}
